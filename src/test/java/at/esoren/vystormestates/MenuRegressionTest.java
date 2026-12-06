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

    @Test void guestsKeepDurationAcrossPagesAndRemovalRequiresConfirmation() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class);
        when(plugin.guestDurations()).thenReturn(PlotPanel.GUEST_DURATIONS);
        Player player = mock(Player.class);
        var core = TestCore.api(); when(plugin.core()).thenReturn(core);
        when(plugin.lang()).thenReturn(mock(Lang.class));
        Plot plot = plot("shop", UUID.randomUUID());
        when(plugin.mayManageGuests(player, plot)).thenReturn(true);
        for (int i = 0; i < 46; i++) plot.guests.put(new UUID(0, i), Long.MAX_VALUE);
        List<PlotMenu> opened = new ArrayList<>();
        var guest = mock(org.bukkit.OfflinePlayer.class);
        try (var stacks = mockConstruction(ItemStack.class); var platform = mockStatic(PlatformCompat.class); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenReturn(guest);
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), anyInt(), isNull(Component.class)))
                    .thenAnswer(call -> { opened.add(call.getArgument(0)); return mock(Inventory.class); });
            PlotMenu.guestsChest(plugin, player, plot, "1d");
            actions(opened.getLast()).get(53).accept(player);
            verify(plugin.lang(), atLeastOnce()).plain(player, "guest-duration-1d");
            assertFalse(actions(opened.getLast()).containsKey(1));
            actions(opened.getLast()).get(0).accept(player);
            var yes = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(plugin).confirm(eq(player), eq("guest-remove-title"), eq("guest-remove-confirm"), yes.capture(), any(Object[].class));
            verify(plugin, never()).guestChange(any(), any(), any(), any(), any());
            yes.getValue().run();
            verify(plugin).guestChange(eq(player), eq(plot), any(UUID.class), anyString(), eq("off"));
        }
    }

    @Test void filteredAlertRowsAndPriceClearUseCommandHandlers() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class);
        Player player = mock(Player.class);
        var core = TestCore.api(); when(plugin.core()).thenReturn(core);
        when(player.hasPermission("vystormestates.use")).thenReturn(true);
        when(plugin.lang()).thenReturn(mock(Lang.class));
        when(plugin.alertSettings(player)).thenReturn(new PlotAlerts.Alerts());
        when(plugin.plotNames()).thenReturn(List.of("quarry", "harbour"));
        List<PlotMenu> opened = new ArrayList<>();
        try (var stacks = mockConstruction(ItemStack.class); var platform = mockStatic(PlatformCompat.class)) {
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), anyInt(), isNull(Component.class)))
                    .thenAnswer(call -> { opened.add(call.getArgument(0)); return mock(Inventory.class); });
            PlotMenu.alerts(plugin, player, "HAR", 0);
            assertFalse(actions(opened.getLast()).containsKey(1));
            actions(opened.getLast()).get(0).accept(player);
            verify(plugin).alertsCommand(player, "watch", "harbour");
            actions(opened.getLast()).get(50).accept(player);
            verify(plugin).alertsCommand(player, "price", "off");
        }
    }

    @Test void roleButtonsSendTheSelectedPlayerRightAndOppositeState() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class);
        Player player = mock(Player.class);
        var core = TestCore.api(); when(plugin.core()).thenReturn(core);
        when(plugin.lang()).thenReturn(mock(Lang.class));
        Plot plot = plot("shop", UUID.randomUUID());
        when(plugin.canManage(player, plot, Feature.ROLES)).thenReturn(true);
        var target = mock(org.bukkit.OfflinePlayer.class);
        UUID id = UUID.randomUUID(); when(target.getUniqueId()).thenReturn(id);
        plot.roles.put(id, Set.of(Plot.Role.VISITOR));
        List<PlotMenu> opened = new ArrayList<>();
        try (var stacks = mockConstruction(ItemStack.class); var platform = mockStatic(PlatformCompat.class)) {
            platform.when(() -> PlatformCompat.getOfflinePlayerIfCached("Alex")).thenReturn(target);
            platform.when(() -> PlatformCompat.createInventory(any(InventoryHolder.class), anyInt(), isNull(Component.class)))
                    .thenAnswer(call -> { opened.add(call.getArgument(0)); return mock(Inventory.class); });
            PlotMenu.roles(plugin, player, plot, "Alex");
            actions(opened.getLast()).get(2).accept(player);
            verify(plugin).role(player, new String[]{"role", "Alex", "visitor", "off", "shop"});
            actions(opened.getLast()).get(3).accept(player);
            verify(plugin).role(player, new String[]{"role", "Alex", "container", "on", "shop"});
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
            PlotMenu.detail(plugin, player, plot);
            when(player.hasPermission("vystormestates.teleport")).thenReturn(false);
            actions(opened.getLast()).get(14).accept(player);
            market.verify(() -> MarketMenu.teleport(plugin, player, plot), never());
        }
    }
}
