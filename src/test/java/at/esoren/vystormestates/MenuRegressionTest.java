package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.lang.Lang;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;

class MenuRegressionTest {
    @SuppressWarnings("unchecked")
    private Map<Integer, Consumer<Player>> actions(PlotMenu menu) throws Exception {
        var field = PlotMenu.class.getDeclaredField("actions"); field.setAccessible(true);
        return (Map<Integer, Consumer<Player>>) field.get(menu);
    }

    private Plot plot(String name, UUID owner) {
        Plot plot = new Plot(name, "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 0, 1000, 10000);
        plot.owner = owner;
        return plot;
    }

    @Test void overviewKeepsPlotsBeyondTheFirst45Reachable() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player player = mock(Player.class);
        var core = TestCore.api(); when(plugin.core()).thenReturn(core);
        UUID owner = UUID.randomUUID(); when(player.getUniqueId()).thenReturn(owner);
        when(plugin.plotMenuEnabled()).thenReturn(true); when(player.hasPermission("vystormestates.use")).thenReturn(true);
        Lang lang = mock(Lang.class); when(plugin.lang()).thenReturn(lang);
        List<Plot> plots = new ArrayList<>();
        for (int i = 0; i < 46; i++) plots.add(plot(String.format("plot%02d", i), owner));
        when(plugin.plotList()).thenReturn(plots);
        List<PlotMenu> opened = new ArrayList<>();
        try (var stacks = mockConstruction(ItemStack.class); var platform = mockStatic(PlatformCompat.class)) {
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), anyInt(), any(Component.class)))
                    .thenAnswer(call -> { opened.add(call.getArgument(0)); return mock(Inventory.class); });
            // Null titles are sufficient for mocked inventory construction.
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), anyInt(), isNull(Component.class)))
                    .thenAnswer(call -> { opened.add(call.getArgument(0)); return mock(Inventory.class); });
            PlotMenu.overview(plugin, player);
            Consumer<Player> next = actions(opened.getLast()).get(53);
            assertNotNull(next, "There must be a way to reach plot 46");
            next.accept(player);
            assertEquals(2, opened.size());
            assertTrue(actions(opened.getLast()).containsKey(0));
            assertFalse(actions(opened.getLast()).containsKey(1));
        }
    }

    @Test void membersBeyondTheFirst45RemainReachable() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player player = mock(Player.class);
        var core = TestCore.api(); when(plugin.core()).thenReturn(core);
        UUID owner = UUID.randomUUID(); when(player.getUniqueId()).thenReturn(owner);
        when(plugin.plotMenuEnabled()).thenReturn(true); when(player.hasPermission("vystormestates.use")).thenReturn(true);
        Plot plot = plot("shop", owner); for (int i = 0; i < 46; i++) plot.members.add(UUID.randomUUID());
        when(plugin.plotNamed("shop")).thenReturn(plot); when(plugin.lang()).thenReturn(mock(Lang.class));
        List<PlotMenu> opened = new ArrayList<>();
        org.bukkit.OfflinePlayer member = mock(org.bukkit.OfflinePlayer.class); when(member.getName()).thenReturn("Member");
        try (var stacks = mockConstruction(ItemStack.class); var platform = mockStatic(PlatformCompat.class); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenReturn(member);
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), anyInt(), isNull(Component.class)))
                    .thenAnswer(call -> { opened.add(call.getArgument(0)); return mock(Inventory.class); });
            PlotMenu.members(plugin, player, plot);
            Consumer<Player> next = actions(opened.getLast()).get(53);
            assertNotNull(next, "There must be a way to reach member 46");
            next.accept(player);
            assertEquals(2, opened.size());
            assertTrue(actions(opened.getLast()).containsKey(0));
            assertFalse(actions(opened.getLast()).containsKey(1));
        }
    }

    @Test void plotTeleportRechecksPermissionAfterTheMenuOpened() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player player = mock(Player.class);
        var core = TestCore.api(); when(plugin.core()).thenReturn(core);
        UUID owner = UUID.randomUUID(); when(player.getUniqueId()).thenReturn(owner);
        when(plugin.plotMenuEnabled()).thenReturn(true); when(player.hasPermission("vystormestates.use")).thenReturn(true);
        when(player.hasPermission("vystormestates.teleport")).thenReturn(true);
        Plot plot = plot("shop", owner); when(plugin.plotNamed("shop")).thenReturn(plot);
        when(plugin.lang()).thenReturn(mock(Lang.class));
        List<PlotMenu> opened = new ArrayList<>();
        try (var stacks = mockConstruction(ItemStack.class); var platform = mockStatic(PlatformCompat.class); var market = mockStatic(MarketMenu.class)) {
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), anyInt(), isNull(Component.class)))
                    .thenAnswer(call -> { opened.add(call.getArgument(0)); return mock(Inventory.class); });
            org.bukkit.Location destination = mock(org.bukkit.Location.class);
            market.when(() -> MarketMenu.destination(plot)).thenReturn(destination);
            PlotMenu.detail(plugin, player, plot);
            when(player.hasPermission("vystormestates.teleport")).thenReturn(false);
            actions(opened.getLast()).get(14).accept(player);
            platform.verify(() -> PlatformCompat.teleportAsync(player, destination), never());
        }
    }
}
