package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.AreaFlag;
import Vystorm.vystorm_core.region.RegionEnterEvent;
import java.io.File;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class EstateFlagsTest {
    private final EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
    private final org.bukkit.plugin.java.JavaPlugin owner = TestCore.bindOwner(plugin);
    private final Player player = mock(Player.class);
    private final Location at = new Location(null, 10, 70, 20);

    @Test void absentCapabilityAllowsBothActionsWithoutCore() {
        EstateFlags flags = EstateFlags.load(false, null, owner, null);
        assertTrue(flags.create().test(player, at));
        assertTrue(flags.enterMessages().test(player, at));
    }

    @Test void registeredFlagsUsePlayerChecksAndEveryBundleHasTheirTexts() {
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        var registry = core.area().flags();
        Lang lang = mock(Lang.class);
        when(lang.ref(anyString())).thenAnswer(call -> call.getArgument(0));
        var keys = new HashSet<String>();
        AreaFlag flag = mock(AreaFlag.class);
        when(registry.register(eq(owner), anyString(), eq(AreaFlag.Kind.PLAYER), anyString(), anyString()))
                .thenAnswer(call -> {
                    String id = call.getArgument(1);
                    for (String key : Set.of(id, id + "-desc")) keys.add(key);
                    assertEquals("area-flag." + id, call.getArgument(3, String.class));
                    assertEquals("area-flag." + id + "-desc", call.getArgument(4, String.class));
                    return flag;
                });
        EstateFlags flags = EstateFlags.load(true, core, owner, lang);
        flags.create().test(player, at);
        verify(flag).allowedOrTell(player, at);
        flags.enterMessages().test(player, at);
        verify(flag).allowed(player, at);
        assertEquals(Set.of("plot-create", "plot-create-desc", "plot-enter-messages", "plot-enter-messages-desc"), keys);
        for (File file : new File("src/main/resources/lang").listFiles()) {
            var section = YamlConfiguration.loadConfiguration(file).getConfigurationSection("area-flag");
            assertNotNull(section, file.toString());
            assertEquals(keys, section.getKeys(false), file.toString());
            for (String key : keys) assertFalse(section.getString(key, "").isBlank(), file + " " + key);
        }
    }

    private void field(String name, Object value) throws ReflectiveOperationException {
        var field = EstatesPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }

    @Test void deniedCreateStopsBeforePlotChangesOrMessages() throws Exception {
        when(player.getLocation()).thenReturn(at);
        Plots plots = mock(Plots.class);
        Lang lang = mock(Lang.class);
        field("plots", plots);
        field("lang", lang);
        field("flags", new EstateFlags((p, location) -> p != player || location != at, (p, location) -> true));
        plugin.adminCommand(player, "create", new String[]{"create", "shop", "buy", "0"});
        verify(player).getLocation();
        verifyNoInteractions(plots, lang);
        verify(plugin, never()).save();
    }

    @Test void deniedEntrySuppressesBothActionBarAndMarketButton() throws Exception {
        when(player.getLocation()).thenReturn(at);
        var event = mock(RegionEnterEvent.class, RETURNS_DEEP_STUBS);
        when(event.getPlayer()).thenReturn(player);
        when(event.region().kind()).thenReturn("estate");
        when(event.region().id()).thenReturn("shop");
        var plots = mock(Plots.class);
        var world = mock(org.bukkit.World.class);
        when(world.getName()).thenReturn("world");
        at.setWorld(world);
        var plot = new Plot("shop", "world", 10, 70, 20, 12, 72, 22, Plot.Mode.BUY, 0, 1, 1);
        when(plots.named("shop")).thenReturn(plot);
        var core = mock(API.class);
        field("core", core);
        field("plots", plots);
        field("marketEnterButton", true);
        field("enterMessages", true);
        field("flags", new EstateFlags((p, location) -> true, (p, location) -> p != player || location != at));
        Location outside = new Location(world, 9, 70, 20);
        when(player.getLocation()).thenReturn(outside, at);
        when(player.isOnline()).thenReturn(true);
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getScheduler).thenReturn(scheduler);
            plugin.onEnter(event);
            var task = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(owner), task.capture());
            task.getValue().run();
        }
        verify(player, times(2)).getLocation();
        verify(player, never()).hasPermission(anyString());
        verifyNoInteractions(core);
    }
}
