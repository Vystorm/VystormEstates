package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core.lang.Lang;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BugFixTest {
    @TempDir Path folder;

    static void field(Object object, String name, Object value) throws Exception {
        var field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(object, value);
    }

    static Object call(Object object, String name, Class<?>[] types, Object... args) throws Exception {
        var method = object.getClass().getDeclaredMethod(name, types);
        method.setAccessible(true);
        try { return method.invoke(object, args); }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception cause) throw cause;
            throw failure;
        }
    }

    private Plot plot() {
        return new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000);
    }

    private Plots store(Plot plot) {
        Plots plots = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        plots.add(plot);
        return plots;
    }

    private EstatesPlugin plugin(Plots plots) throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        field(plugin, "plots", plots);
        field(plugin, "lang", mock(Lang.class));
        field(plugin, "core", TestCore.api());
        field(plugin, "economy", mock(Money.class));
        field(plugin, "warned", new HashMap<>());
        field(plugin, "regionCache", new HashMap<>());
        field(plugin, "restores", new LinkedList<>());
        field(plugin, "restoring", new HashMap<>());
        field(plugin, "defaultLimit", 3);
        field(plugin, "protectFluids", true);
        field(plugin, "resaleEnabled", true);
        field(plugin, "resaleRented", true);
        field(plugin, "dateFormat", "yyyy-MM-dd");
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        doReturn(new YamlConfiguration()).when(plugin).getConfig();
        return plugin;
    }

    private Player buyer() {
        Player buyer = mock(Player.class);
        when(buyer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(buyer.getName()).thenReturn("Buyer");
        when(buyer.isOnline()).thenReturn(true);
        when(buyer.hasPermission("vystormestates.use")).thenReturn(true);
        return buyer;
    }

    @Test void secondPrecisionRentTermsSurviveSaveAndReload() throws Exception {
        Plot plot = plot();
        plot.period = 90_000;
        plot.maxAhead = 125_000;
        Plots plots = store(plot);
        plots.save(); plots.load();
        assertEquals(90_000, plots.named("shop").period);
        assertEquals(125_000, plots.named("shop").maxAhead);
    }

    @Test void expiredGuestCanImmediatelyReceiveARole() {
        Plot plot = plot(); plot.owner = UUID.randomUUID();
        UUID guest = UUID.randomUUID(); plot.guests.put(guest, 1L);
        assertTrue(plot.grantRole(guest, Plot.Role.VISITOR, true));
        assertTrue(plot.may(guest, Plot.Role.VISITOR, System.currentTimeMillis()));
        assertFalse(plot.mayBuild(guest));
    }

    @Test void extendingCannotOverflowTheTimestamp() {
        Plot plot = plot(); plot.period = Long.MAX_VALUE - 100; plot.maxAhead = Long.MAX_VALUE;
        assertEquals(-1, plot.extendedUntil(1000));
        plot.owner = UUID.randomUUID(); plot.until = Long.MAX_VALUE - 500; plot.period = 1000;
        assertEquals(-1, plot.extendedUntil(1000));
    }

    @Test void caseCollidingRecordsArePreservedWithoutGhostProtection() throws Exception {
        Plot first = plot();
        Plot duplicate = new Plot("SHOP", "world", 100, 0, 100, 109, 9, 109, Plot.Mode.RENT, 200, 1000, 10000);
        YamlConfiguration yaml = new YamlConfiguration();
        first.write(yaml.createSection("plots.shop")); duplicate.write(yaml.createSection("plots.SHOP"));
        yaml.save(folder.resolve("estates.yml").toFile());
        Plots plots = store(first); plots.load();
        assertNull(plots.at("world", 105, 5, 105));
        assertEquals(100, plots.named("shop").price);
        plots.save();
        YamlConfiguration saved = YamlConfiguration.loadConfiguration(folder.resolve("estates.yml").toFile());
        assertEquals(200, saved.getDouble("plots.SHOP.price"));
        plots.remove(plots.named("shop"));
        assertNull(plots.at("world", 5, 5, 5));
    }

    @Test void nestedPlotsAreAllowedButPartialAndIdenticalOverlapsAreRejected() {
        Plot outer = plot(); Plots plots = store(outer);
        Plot inner = new Plot("inner", "world", 1, 1, 1, 8, 8, 8, Plot.Mode.BUY, 0, 1000, 10000);
        assertNull(plots.overlapping(inner));
        assertNotNull(plots.overlapping(plot()));
        assertNotNull(plots.overlapping(new Plot("partial", "world", 5, 0, 0, 15, 9, 9, Plot.Mode.BUY, 0, 1000, 10000)));
        plots.add(inner);
        assertSame(inner, plots.at("world", 2, 2, 2));
    }

    /** The plugin's handlers on a registry of Vystorm Core that is not connected to a server. */
    private static EventStageTesting stages(EstatesPlugin plugin) {
        doReturn("VystormEstates").when(plugin).getName();
        doReturn(true).when(plugin).isEnabled();
        EventStageTesting stages = EventStageTesting.detached();
        plugin.handleSharedEvents(stages.stages());
        return stages;
    }

    private Block block(World world, int x) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world); when(block.getX()).thenReturn(x);
        return block;
    }

    @Test void fluidsCannotLeaveAPlotButCanFlowWithinOne() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        World world = mock(World.class); when(world.getName()).thenReturn("world");
        BlockFromToEvent outgoing = new BlockFromToEvent(block(world, 9), block(world, 10));
        EventStageTesting stages = stages(plugin);
        stages.fire(outgoing); assertTrue(outgoing.isCancelled());
        BlockFromToEvent internal = new BlockFromToEvent(block(world, 8), block(world, 9));
        stages.fire(internal); assertFalse(internal.isCancelled());
    }

    @Test void pistonCannotPushBlocksOutOfItsPlot() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        World world = mock(World.class); when(world.getName()).thenReturn("world");
        Block piston = block(world, 8), moved = block(world, 9), outside = block(world, 10);
        when(piston.getRelative(BlockFace.EAST)).thenReturn(moved);
        when(moved.getRelative(BlockFace.EAST)).thenReturn(outside);
        BlockPistonExtendEvent event = new BlockPistonExtendEvent(piston, List.of(moved), BlockFace.EAST);
        stages(plugin).fire(event); assertTrue(event.isCancelled());
    }

    @Test void takeRechecksRevokedPermissionBeforeCharging() throws Exception {
        Plot plot = plot(); EstatesPlugin plugin = plugin(store(plot)); Player buyer = buyer();
        when(buyer.hasPermission("vystormestates.use")).thenReturn(false);
        Money money = mock(Money.class); field(plugin, "economy", money);
        when(money.has(buyer, plot.price)).thenReturn(true); when(money.withdraw(buyer, plot.price)).thenReturn(true);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            plugin.purchases().take(buyer, plot);
        }
        assertNull(plot.owner); verify(money, never()).withdraw(any(), anyDouble());
    }

    @Test void takeRejectsDisconnectedBuyers() throws Exception {
        Plot plot = plot(); plot.price = 0;
        EstatesPlugin plugin = plugin(store(plot)); Player buyer = buyer(); when(buyer.isOnline()).thenReturn(false);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            plugin.purchases().take(buyer, plot);
        }
        assertNull(plot.owner);
    }

    @Test void takeRejectsAnUnloadedWorld() throws Exception {
        Plot plot = plot(); plot.price = 0;
        EstatesPlugin plugin = plugin(store(plot)); Player buyer = buyer();
        try (var bukkit = mockStatic(Bukkit.class)) { plugin.purchases().take(buyer, plot); }
        assertNull(plot.owner);
    }

    @Test void resaleRechecksPermissionBeforeCharging() throws Exception {
        Plot plot = plot(); plot.mode = Plot.Mode.BUY; plot.owner = UUID.randomUUID(); plot.ownerName = "Seller"; plot.resalePrice = 50;
        UUID seller = plot.owner;
        EstatesPlugin plugin = plugin(store(plot)); Player buyer = buyer();
        when(buyer.hasPermission("vystormestates.use")).thenReturn(false);
        Money money = mock(Money.class); field(plugin, "economy", money);
        when(money.has(buyer, 50)).thenReturn(true); when(money.withdraw(buyer, 50)).thenReturn(true);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            bukkit.when(() -> Bukkit.getOfflinePlayer(seller)).thenReturn(mock(OfflinePlayer.class));
            call(plugin, "buyResale", new Class<?>[]{Player.class, Plot.class, UUID.class, double.class}, buyer, plot, seller, 50d);
        }
        assertEquals(seller, plot.owner); verify(money, never()).withdraw(any(), anyDouble());
    }

    @Test void autoRenewAfterDowntimeBuysAFullPeriod() throws Exception {
        Plot plot = plot(); plot.owner = UUID.randomUUID(); plot.price = 0; plot.period = 86_400_000; plot.maxAhead = 2 * plot.period; plot.until = 1;
        EstatesPlugin plugin = plugin(store(plot)); field(plugin, "economy", mock(Money.class));
        long now = System.currentTimeMillis();
        try (var bukkit = mockStatic(Bukkit.class)) {
            assertEquals(true, call(plugin, "autoRenew", new Class<?>[]{Plot.class}, plot));
        }
        assertTrue(plot.until >= now + plot.period);
    }

    @Test void unknownOwnerIsNotReclaimedBecauseAMemberHasAnOldVisit() throws Exception {
        Plot plot = plot(); plot.owner = UUID.randomUUID(); UUID member = UUID.randomUUID(); plot.members.add(member);
        EstatesPlugin plugin = plugin(store(plot)); field(plugin, "freeInactiveAfter", 1000L);
        OfflinePlayer owner = mock(OfflinePlayer.class), friend = mock(OfflinePlayer.class);
        when(friend.getLastPlayed()).thenReturn(1000L);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(plot.owner)).thenReturn(owner);
            bukkit.when(() -> Bukkit.getOfflinePlayer(member)).thenReturn(friend);
            assertEquals(0L, call(plugin, "lastSeen", new Class<?>[]{Plot.class}, plot));
        }
    }

    @Test void nonFiniteAdminPricesAreRejectedWithoutChangingThePlot() throws Exception {
        Plot plot = plot(); EstatesPlugin plugin = plugin(store(plot));
        field(plugin, "economy", mock(Money.class));
        try (var bukkit = mockStatic(Bukkit.class)) {
            for (String price : List.of("NaN", "Infinity", "-Infinity")) {
                plugin.adminCommand(mock(org.bukkit.command.CommandSender.class), "setprice", new String[]{"setprice", "shop", price});
                assertEquals(100, plot.price, price);
            }
        }
    }

    @Test void nonFiniteStoredPricesRemainInactiveAndPreserved() throws Exception {
        Plot plot = plot(); plot.price = Double.NaN;
        Plots plots = store(plot); plots.save(); plots.load();
        assertNull(plots.named("shop")); assertTrue(plots.nameInUse("shop"));
        plots.save();
        assertTrue(Double.isNaN(YamlConfiguration.loadConfiguration(folder.resolve("estates.yml").toFile()).getDouble("plots.shop.price")));
    }

    @Test void invalidDateFormatFallsBackInsteadOfCrashingMessages() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        field(plugin, "dateFormat", "invalid[");
        assertDoesNotThrow(() -> plugin.date(1000));
    }

    @Test void marketWithoutPriceStepsHasNoBrokenEmptyRange() {
        assertEquals(1, new Market.Settings(true, List.of(), 256, 1024, 45).priceRanges());
    }

    @Test void marketSettingsRejectInfiniteStepsAndRespectMinimumPageSize() {
        Market.Settings settings = new Market.Settings(true, List.of(100d, Double.POSITIVE_INFINITY), 256, 1024, 0);
        assertEquals(List.of(100d), settings.priceSteps());
        assertEquals(9, settings.pageSize());
    }

    @Test void quittingReleasesSelectionsAndWarningEntries() throws Exception {
        EstatesPlugin plugin = plugin(store(plot())); Player player = buyer(); UUID id = player.getUniqueId();
        Map<UUID, Object> selections = new HashMap<>(); selections.put(id, null);
        Map<String, UUID> warned = new HashMap<>(); warned.put("shop", id);
        field(plugin, "selections", selections); field(plugin, "warned", warned); field(plugin, "enterButtons", new HashMap<>());
        plugin.onQuit(new org.bukkit.event.player.PlayerQuitEvent(player, ""));
        assertTrue(selections.isEmpty()); assertTrue(warned.isEmpty());
    }

    @Test void marketCompletionHidesUnloadedWorlds() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        try (var bukkit = mockStatic(Bukkit.class)) { assertTrue(plugin.marketNames().isEmpty()); }
    }

    @Test void pendingRestorePreventsSellingThePlotToANewBuilder() throws Exception {
        Plot plot = plot(); plot.price = 0;
        Plots plots = store(plot); EstatesPlugin plugin = plugin(plots); Player player = buyer();
        PlotSnapshot snapshots = new PlotSnapshot(folder.resolve("snapshots"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        snapshots.save(plot.name, new PlotSnapshot.Data(0, 0, 0, 1, 1, 1, List.of("minecraft:stone"), new int[]{0}));
        field(plugin, "snapshots", snapshots);
        World world = mock(World.class); when(world.getName()).thenReturn("world");
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            call(plugin, "restore", new Class<?>[]{Plot.class, org.bukkit.command.CommandSender.class}, plot, null);
            plugin.purchases().take(player, plot);
            assertNull(plot.owner);
        }
    }

    @Test void nonFiniteRefundConfigurationUsesTheDefault() throws Exception {
        Plot plot = plot(); plot.mode = Plot.Mode.BUY;
        EstatesPlugin plugin = plugin(store(plot));
        YamlConfiguration config = new YamlConfiguration(); config.set("refund.sell-bought", Double.NaN);
        doReturn(config).when(plugin).getConfig(); doNothing().when(plugin).reloadConfig(); doNothing().when(plugin).saveConfig();
        try (var bukkit = mockStatic(Bukkit.class); var money = mockStatic(Money.class)) {
            call(plugin, "load", new Class<?>[]{});
        }
        assertEquals(50, plugin.leaveRefund(plot));
    }

    @Test void restoreDoesNotOverwriteNestedPlots() throws Exception {
        Plot plot = plot(); Plots plots = store(plot); EstatesPlugin plugin = plugin(plots);
        Plot nested = new Plot("nested", "world", 1, 0, 0, 1, 0, 0, Plot.Mode.BUY, 0, 1000, 10000);
        nested.owner = UUID.randomUUID(); plots.add(nested);
        PlotSnapshot snapshots = new PlotSnapshot(folder.resolve("snapshots"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        snapshots.save(plot.name, new PlotSnapshot.Data(0, 0, 0, 2, 1, 1, List.of("minecraft:stone"), new int[]{0, 0}));
        field(plugin, "snapshots", snapshots); field(plugin, "restoreBlocksPerTick", 100);
        World world = mock(World.class); when(world.getName()).thenReturn("world"); when(world.getMaxHeight()).thenReturn(256);
        Block outerBlock = block(world, 0), innerBlock = block(world, 1);
        var stone = mock(org.bukkit.block.data.BlockData.class); var air = mock(org.bukkit.block.data.BlockData.class);
        when(outerBlock.getBlockData()).thenReturn(air); when(innerBlock.getBlockData()).thenReturn(air);
        when(world.getBlockAt(0, 0, 0)).thenReturn(outerBlock); when(world.getBlockAt(1, 0, 0)).thenReturn(innerBlock);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            bukkit.when(() -> Bukkit.createBlockData("minecraft:stone")).thenReturn(stone);
            call(plugin, "restore", new Class<?>[]{Plot.class, org.bukkit.command.CommandSender.class}, plot, null);
            call(plugin, "restoreStep", new Class<?>[]{});
        }
        verify(outerBlock).setBlockData(stone, false);
        verify(innerBlock, never()).setBlockData(any(), anyBoolean());
    }

    @Test void openingADoubleChestChecksBothHalves() throws Exception {
        Plot plot = plot(); plot.owner = UUID.randomUUID(); EstatesPlugin plugin = plugin(store(plot)); Player player = buyer();
        World world = mock(World.class); when(world.getName()).thenReturn("world");
        org.bukkit.block.Chest left = mock(org.bukkit.block.Chest.class), right = mock(org.bukkit.block.Chest.class);
        Block outside = block(world, 10), inside = block(world, 9);
        when(left.getBlock()).thenReturn(outside); when(right.getBlock()).thenReturn(inside);
        org.bukkit.block.DoubleChest chest = mock(org.bukkit.block.DoubleChest.class);
        when(chest.getLeftSide()).thenReturn(left); when(chest.getRightSide()).thenReturn(right);
        org.bukkit.inventory.Inventory inventory = mock(org.bukkit.inventory.Inventory.class); when(inventory.getHolder()).thenReturn(chest);
        var event = mock(org.bukkit.event.inventory.InventoryOpenEvent.class);
        when(event.getPlayer()).thenReturn(player); when(event.getInventory()).thenReturn(inventory);
        // Dispatch through Core's stages like the server, so the test also detects a missing open handler.
        stages(plugin).fire(event);
        verify(event).setCancelled(true);
    }
}
