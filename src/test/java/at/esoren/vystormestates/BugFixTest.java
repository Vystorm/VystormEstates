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
        Plots plots = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.add(plot);
        return plots;
    }

    private EstatesPlugin plugin(Plots plots) throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        field(plugin, "plots", plots);
        field(plugin, "lang", mock(Lang.class));
        field(plugin, "core", TestCore.api());
        field(plugin, "economy", mock(Money.class));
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

    @Test void warningSurvivesReloadAndDescribesScheduledDebit() throws Exception {
        Plot plot = plot();
        Player tenant = buyer();
        plot.owner = tenant.getUniqueId();
        plot.autoRenew = true;
        plot.until = System.currentTimeMillis() + 60_000;
        Plots plots = store(plot);
        EstatesPlugin plugin = plugin(plots);
        field(plugin, "warnBefore", 120_000L);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(plot.owner)).thenReturn(tenant);
            call(plugin, "tick", new Class<?>[0]);
            plots.load();
            call(plugin, "tick", new Class<?>[0]);
        }
        verify(plugin.lang(), times(1)).send(eq(tenant), eq("scheduled-renewal"), any(Object[].class));
        assertEquals(plot.until, plots.named(plot.name).warningDeadline);
    }

    @Test void rejectedRenewalKeepsTheTenantThroughOutageAndRecovers() throws Exception {
        Player tenant = buyer();
        Plot plot = plot();
        plot.owner = tenant.getUniqueId();
        plot.autoRenew = true;
        plot.until = 1;
        Plots plots = store(plot);
        EstatesPlugin plugin = plugin(plots);
        Money bank = mock(Money.class);
        when(bank.has(tenant, plot.price)).thenReturn(true);
        when(bank.withdraw(tenant, plot.price)).thenReturn(false, false, true);
        field(plugin, "economy", bank);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(tenant.getUniqueId())).thenReturn(tenant);
            bukkit.when(() -> Bukkit.getOfflinePlayer(tenant.getUniqueId())).thenReturn(tenant);
            call(plugin, "tick", new Class<?>[0]);
            assertEquals(tenant.getUniqueId(), plot.owner);
            assertTrue(plot.recoveryUntil > System.currentTimeMillis());
            plot.recoveryUntil = 1;
            call(plugin, "tick", new Class<?>[0]);
            assertEquals(tenant.getUniqueId(), plot.owner);
            call(plugin, "tick", new Class<?>[0]);
            assertTrue(plot.until > System.currentTimeMillis());
            assertEquals(0, plot.recoveryUntil);
        }
        verify(plugin.lang(), times(1)).send(eq(tenant), eq("renew-outage"), any(Object[].class));
    }

    @Test void higherRentRequiresAcceptanceAndARejectedDebitIsReported() throws Exception {
        Plot plot = plot();
        Player tenant = buyer();
        plot.owner = tenant.getUniqueId();
        plot.acceptedRent = plot.price - 1;
        EstatesPlugin plugin = plugin(store(plot));
        Money bank = mock(Money.class);
        field(plugin, "economy", bank);
        assertEquals(EstatesPlugin.Renewal.PRICE, call(plugin, "autoRenew", new Class<?>[]{Plot.class}, plot));
        verifyNoInteractions(bank);
        when(bank.has(tenant, plot.price)).thenReturn(true);
        assertEquals(false, call(plugin, "pay", new Class<?>[]{Player.class, Plot.class, double.class}, tenant, plot, plot.price));
        verify(plugin.lang()).send(eq(tenant), eq("charge-failed"), any(Object[].class));
    }

    @Test void signExtensionRejectsStalePricesAndDebitsOnlyOnce() throws Exception {
        Player player = buyer();
        Plot plot = plot();
        plot.owner = player.getUniqueId();
        plot.until = System.currentTimeMillis() + 1000;
        EstatesPlugin plugin = plugin(store(plot));
        field(plugin, "signDialogs", new HashMap<>());
        doNothing().when(plugin).save();
        Money bank = mock(Money.class);
        when(bank.has(eq(player), anyDouble())).thenReturn(true);
        when(bank.withdraw(eq(player), anyDouble())).thenReturn(true);
        field(plugin, "economy", bank);
        var accept = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        doNothing().when(plugin).dialog(eq(player), anyString(), eq("sign-rent"), accept.capture(), any(), any(Object[].class));
        Class<?>[] signature = {Player.class, Plot.class, boolean.class};
        call(plugin, "confirmSign", signature, player, plot, true);
        call(plugin, "confirmSign", signature, player, plot, true);
        assertEquals(1, accept.getAllValues().size());
        plot.price = 120;
        accept.getValue().run();
        verify(bank, never()).withdraw(any(), anyDouble());
        call(plugin, "confirmSign", signature, player, plot, true);
        accept.getValue().run();
        accept.getValue().run();
        verify(bank, times(1)).withdraw(player, 120);
    }

    @Test void cooldownRemembersEachPlotAndEachTypeOfNotice() throws Exception {
        Player player = buyer();
        Plot a = plot(), b = new Plot("bay", "world", 0, 0, 0, 1, 1, 1, Plot.Mode.BUY, 0, 1, 1);
        EstatesPlugin plugin = plugin(store(a));
        field(plugin, "enterButtons", new HashMap<>());
        Class<?>[] signature = {Player.class, Plot.class, String.class, long.class};
        assertEquals(false, call(plugin, "recentEntry", signature, player, a, "offer", 100L));
        assertEquals(false, call(plugin, "recentEntry", signature, player, b, "offer", 200L));
        assertEquals(true, call(plugin, "recentEntry", signature, player, a, "offer", 300L));
        assertEquals(false, call(plugin, "recentEntry", signature, player, a, "greeting", 300L));
        assertEquals(false, call(plugin, "recentEntry", signature, player, a, "offer", 600100L));
    }

    @Test void negativeListingPriceIsRejectedButExplicitZeroWorks() throws Exception {
        Plot plot = plot();
        EstatesPlugin plugin = plugin(store(plot));
        var admin = mock(org.bukkit.command.CommandSender.class);
        doNothing().when(plugin).save();
        plugin.adminCommand(admin, "setprice", new String[]{"setprice", plot.name, "-1"});
        assertEquals(100, plot.price);
        plugin.adminCommand(admin, "setprice", new String[]{"setprice", plot.name, "0"});
        assertEquals(0, plot.price);
    }

    @Test void shortGuestLimitsAndSubMinuteAuctionCountdowns() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        field(plugin, "guestMaxDuration", 900_000L);
        assertEquals(List.of("15m"), plugin.guestDurations());
        field(plugin, "guestMaxDuration", 7200_000L);
        assertEquals(List.of("1h", "2h"), plugin.guestDurations());
        Player viewer = buyer();
        assertEquals("4s", plugin.left(viewer, 4500));
        plugin.left(viewer, 0);
        verify(plugin.lang()).plain(viewer, "auction-awaiting");
    }

    @Test void sameNameCannotInheritAnAuctionAndPendingRebuildBlocksLite() throws Exception {
        Plot plot = plot();
        Plots plots = store(plot);
        plot.pendingRestore = true;
        plots.save(); plots.load();
        Plot reloaded = plots.named(plot.name);
        assertEquals(plot.id, reloaded.id);
        assertTrue(reloaded.pendingRestore);
        assertFalse(Market.onOffer(reloaded, true));
        assertEquals(Market.Route.NONE, Market.route(reloaded, UUID.randomUUID(), true));
        assertEquals("Plot restoration is pending.", LiteMode.take(reloaded, UUID.randomUUID(), "Buyer", 1000));
        Auctions auctions = new Auctions(folder.resolve("auctions.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        auctions.start(plot.name, plot.id, 1000, 1);
        var held = auctions.of(plot.name).orElseThrow();
        assertTrue(held.matches(reloaded));
        assertFalse(held.matches(plot()));
    }

    @Test void undergroundLandingNeedsFootingAndTwoClearBlocksInsideThePlot() {
        Plot plot = new Plot("cave", "world", 0, 5, 0, 0, 8, 0, Plot.Mode.BUY, 0, 1, 1);
        World world = mock(World.class);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getHighestBlockYAt(0, 0)).thenReturn(140);
        Block solid = mock(Block.class), air = mock(Block.class);
        var stone = mock(org.bukkit.block.data.BlockData.class);
        var empty = mock(org.bukkit.block.data.BlockData.class);
        when(solid.getBlockData()).thenReturn(stone);
        when(air.getBlockData()).thenReturn(empty);
        when(stone.isFaceSturdy(BlockFace.UP, org.bukkit.block.BlockSupport.FULL)).thenReturn(true);
        when(solid.getType()).thenReturn(Material.STONE);
        when(air.isEmpty()).thenReturn(true);
        when(world.getBlockAt(eq(0), anyInt(), eq(0))).thenReturn(solid);
        when(world.getBlockAt(0, 6, 0)).thenReturn(air);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            assertNull(MarketMenu.landing(plot));
            when(world.getBlockAt(0, 7, 0)).thenReturn(air);
            var landing = MarketMenu.landing(plot);
            assertFalse(landing.sign());
            assertEquals(6, landing.location().getBlockY());
        }
    }

    @Test void sellerAndPriceCrossingAlertsReachOnlyTheirOfflineRecipients() throws Exception {
        Plot plot = plot();
        plot.mode = Plot.Mode.BUY;
        plot.owner = UUID.randomUUID();
        UUID seller = plot.owner;
        plot.ownerName = "Seller";
        plot.resalePrice = 80;
        Player buyer = buyer();
        EstatesPlugin plugin = plugin(store(plot));
        doNothing().when(plugin).save();
        var core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        field(plugin, "core", core);
        var owner = TestCore.bindOwner(plugin);
        field(plugin, "resaleTax", .25);
        Money bank = mock(Money.class);
        field(plugin, "economy", bank);
        when(bank.format(anyDouble())).thenAnswer(call -> Money.plain(call.getArgument(0)));
        when(bank.has(buyer, 80)).thenReturn(true);
        when(bank.withdraw(buyer, 80)).thenReturn(true);
        OfflinePlayer recipient = mock(OfflinePlayer.class);
        when(bank.deposit(recipient, 60)).thenReturn(true);
        PlotAlerts alerts = new PlotAlerts();
        UUID crossed = UUID.randomUUID(), alreadyEligible = UUID.randomUUID();
        alerts.maxPrice(crossed, 90);
        alerts.maxPrice(alreadyEligible, 150);
        field(plugin, "alerts", alerts);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            bukkit.when(() -> Bukkit.getOfflinePlayer(seller)).thenReturn(recipient);
            call(plugin, "announceAvailable", new Class<?>[]{Plot.class, double.class, boolean.class, UUID.class, double.class},
                    plot, 80d, true, seller, 100d);
            call(plugin, "buyResale", new Class<?>[]{Player.class, Plot.class, UUID.class, double.class}, buyer, plot, seller, 80d);
        }
        var inbox = core.message().inbox();
        verify(inbox).send(eq(owner), eq(crossed), eq("alert.resale-inbox"), any(Object[].class));
        verify(inbox, never()).send(eq(owner), eq(alreadyEligible), anyString(), any(Object[].class));
        verify(inbox).send(owner, seller, "seller-receipt-inbox", "name", "shop", "player", "Buyer",
                "price", "80.00", "tax", "20.00", "share", "60.00");
    }

    @Test void inactivityWarningPrecedesReleaseAndReceipt() throws Exception {
        Plot plot = plot();
        plot.mode = Plot.Mode.BUY;
        plot.owner = UUID.randomUUID();
        UUID former = plot.owner;
        EstatesPlugin plugin = plugin(store(plot));
        var core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        field(plugin, "core", core);
        var owner = TestCore.bindOwner(plugin);
        var inbox = core.message().inbox();
        when(inbox.send(eq(owner), eq(former), anyString(), any(Object[].class))).thenReturn(true);
        OfflinePlayer inactive = mock(OfflinePlayer.class);
        when(inactive.getLastPlayed()).thenReturn(1L);
        field(plugin, "freeInactiveAfter", 1000L);
        doNothing().when(plugin).announceAvailable(any(), anyDouble(), anyBoolean(), any());
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(former)).thenReturn(inactive);
            call(plugin, "tick", new Class<?>[0]);
            assertEquals(former, plot.owner);
            assertTrue(plot.inactivityWarning > System.currentTimeMillis());
            plot.inactivityWarning = 1;
            call(plugin, "tick", new Class<?>[0]);
        }
        assertNull(plot.owner);
        verify(inbox).send(eq(owner), eq(former), eq("inactive-warning-inbox"), any(Object[].class));
        verify(inbox).send(eq(owner), eq(former), eq("inactive-receipt-inbox"), any(Object[].class));
    }

    @Test void plotInfoAndPrepaymentLimitUseTheRightTerms() throws Exception {
        Plot plot = plot();
        Player tenant = buyer();
        EstatesPlugin plugin = plugin(store(plot));
        plot.owner = tenant.getUniqueId();
        plot.mode = Plot.Mode.BUY;
        plugin.infoCommand(tenant, new String[]{"info", "shop"});
        verify(plugin.lang()).send(eq(tenant), eq("purchase-info"), any(Object[].class));
        plot.mode = Plot.Mode.RENT;
        plot.until = System.currentTimeMillis() + 15_000;
        doReturn("paid-through").when(plugin).deadline(tenant, plot.until);
        doReturn("try-again").when(plugin).deadline(tenant, plot.until - (plot.maxAhead - plot.period));
        call(plugin, "extend", new Class<?>[]{Player.class, Plot.class}, tenant, plot);
        verify(plugin.lang()).send(tenant, "prepay-limit", "until", "paid-through", "next", "try-again");
    }

    @Test void aFailedTeleportCannotAnnounceArrival() throws Exception {
        Plot plot = plot();
        Player visitor = buyer();
        when(visitor.hasPermission("vystormestates.teleport")).thenReturn(true);
        EstatesPlugin plugin = plugin(store(plot));
        var core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        field(plugin, "core", core);
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(plugin).onServerThread(any());
        Location target = mock(Location.class);
        var pending = new java.util.concurrent.CompletableFuture<Boolean>();
        when(core.compat().platform().teleportAsync(visitor, target)).thenReturn(pending);
        try (var menu = mockStatic(MarketMenu.class, CALLS_REAL_METHODS); var bukkit = mockStatic(Bukkit.class)) {
            menu.when(() -> MarketMenu.landing(plot)).thenReturn(new MarketMenu.Landing(target, false));
            MarketMenu.teleport(plugin, visitor, plot);
            verifyNoInteractions(plugin.lang());
            pending.complete(false);
            verify(plugin.lang()).send(visitor, "failed", "name", plot.name);
            when(core.compat().platform().teleportAsync(visitor, target)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(true));
            MarketMenu.teleport(plugin, visitor, plot);
            verify(plugin.lang()).send(visitor, "plot-teleported", "name", plot.name);
            verify(plugin.lang(), never()).send(eq(visitor), eq("market-teleport"), any(Object[].class));
        }
    }

    @Test void preferencesRestoreTheMarketFiltersOnTheNextVisit() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        var owner = TestCore.bindOwner(plugin);
        when(owner.namespace()).thenReturn("vystormestates");
        field(plugin, "marketSort", Market.Sort.NEWEST);
        Player viewer = buyer();
        var data = mock(org.bukkit.persistence.PersistentDataContainer.class, RETURNS_DEEP_STUBS);
        var saved = mock(org.bukkit.persistence.PersistentDataContainer.class);
        when(viewer.getPersistentDataContainer()).thenReturn(data);
        when(data.getAdapterContext().newPersistentDataContainer()).thenReturn(saved);
        var root = new org.bukkit.NamespacedKey(owner, "market-filters");
        var type = org.bukkit.persistence.PersistentDataType.TAG_CONTAINER;
        var string = org.bukkit.persistence.PersistentDataType.STRING;
        var integer = org.bukkit.persistence.PersistentDataType.INTEGER;
        var state = new Market.State(Market.Sort.SIZE);
        state.world = "nether";
        state.kind = Market.Kind.RENT;
        state.price = 2;
        state.size = Market.SizeClass.SMALL;
        plugin.rememberMarket(viewer, state);
        verify(data).set(root, type, saved);
        Map<String, String> values = Map.of("kind", "RENT", "size", "SMALL", "sort", "SIZE", "world", "nether");
        for (var entry : values.entrySet()) {
            var key = new org.bukkit.NamespacedKey(owner, entry.getKey());
            verify(saved).set(key, string, entry.getValue());
            when(saved.getOrDefault(eq(key), eq(string), anyString())).thenReturn(entry.getValue());
            when(saved.get(key, string)).thenReturn(entry.getValue());
        }
        var price = new org.bukkit.NamespacedKey(owner, "price");
        verify(saved).set(price, integer, 2);
        when(saved.getOrDefault(price, integer, 0)).thenReturn(2);
        when(data.get(root, type)).thenReturn(saved);
        var back = plugin.marketState(viewer);
        assertEquals(state.world, back.world);
        assertEquals(state.kind, back.kind);
        assertEquals(state.size, back.size);
        assertEquals(state.price, back.price);
        assertEquals(state.sort, back.sort);
    }

    @Test void borderReplacesThePreviousTaskAndUsesBothPlotHeights() throws Exception {
        Plot plot = plot();
        Player viewer = buyer();
        World world = mock(World.class);
        when(world.getName()).thenReturn(plot.world);
        when(viewer.getWorld()).thenReturn(world);
        EstatesPlugin plugin = plugin(store(plot));
        var core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        field(plugin, "core", core);
        when(core.particle().paths().line(any(), any(), anyInt())).thenReturn(List.of());
        doReturn(false).when(plugin).fullHeight(plot);
        field(plugin, "borders", new HashMap<>());
        var tasks = mock(Vystorm.vystorm_core.schedule.TaskGroup.class);
        field(plugin, "tasks", tasks);
        var prior = mock(org.bukkit.scheduler.BukkitTask.class);
        when(tasks.timer(anyLong(), anyLong(), any())).thenReturn(prior, mock(org.bukkit.scheduler.BukkitTask.class));
        plugin.showBorder(viewer, plot);
        plugin.showBorder(viewer, plot);
        verify(prior).cancel();
        var points = org.mockito.ArgumentCaptor.forClass(Vystorm.vystorm_core.visual.Point3.class);
        verify(core.particle().paths(), times(16)).line(points.capture(), any(), anyInt());
        assertEquals(Set.of(.1, 9.9), points.getAllValues().stream().map(Vystorm.vystorm_core.visual.Point3::y).collect(java.util.stream.Collectors.toSet()));
    }

    @Test void retiringAnUnloadedSignSurvivesRestartAndRelinking() throws Exception {
        Plot plot = plot();
        Plots plots = store(plot);
        var at = new Plot.SignAt("elsewhere", -40, 90, 64);
        plots.link(plot, at);
        plots.retiredSigns.add(at);
        plots.remove(plot);
        plots.save(); plots.load();
        assertTrue(plots.retiredSigns.contains(at));
        assertEquals(List.of(at), plots.signsIn("elsewhere", -3, 4));
        Plot replacement = plot();
        plots.add(replacement); plots.link(replacement, at);
        assertFalse(plots.retiredSigns.contains(at));
        assertSame(replacement, plots.bySign(at));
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
        TestCore.bindOwner(plugin);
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
            assertEquals(EstatesPlugin.Renewal.PAID, call(plugin, "autoRenew", new Class<?>[]{Plot.class}, plot));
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
        field(plugin, "selections", selections); field(plugin, "enterButtons", new HashMap<>());
        plugin.onQuit(new org.bukkit.event.player.PlayerQuitEvent(player, ""));
        assertTrue(selections.isEmpty());
    }

    @Test void marketCompletionHidesUnloadedWorlds() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        try (var bukkit = mockStatic(Bukkit.class)) { assertTrue(plugin.marketNames().isEmpty()); }
    }

    @Test void pendingRestorePreventsSellingThePlotToANewBuilder() throws Exception {
        Plot plot = plot(); plot.price = 0;
        Plots plots = store(plot); EstatesPlugin plugin = plugin(plots); Player player = buyer();
        PlotSnapshot snapshots = new PlotSnapshot(folder.resolve("snapshots"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        snapshots.save(plot.id.toString(), new PlotSnapshot.Data(0, 0, 0, 1, 1, 1, List.of("minecraft:stone"), new int[]{0}));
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
        var owner = TestCore.bindOwner(plugin);
        when(owner.getDataFolder()).thenReturn(folder.toFile());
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
        snapshots.save(plot.id.toString(), new PlotSnapshot.Data(0, 0, 0, 2, 1, 1, List.of("minecraft:stone"), new int[]{0, 0}));
        field(plugin, "snapshots", snapshots); field(plugin, "restoreReports", new HashMap<>()); field(plugin, "restoreBlocksPerTick", 100);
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
