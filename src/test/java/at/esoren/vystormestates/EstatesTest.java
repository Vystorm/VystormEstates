package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EstatesTest {
    private static final long DAY = 86_400_000L;

    @TempDir Path folder;

    private static Plot plot(String name, int x1, int z1, int x2, int z2) {
        return new Plot(name, "world", x1, 0, z1, x2, 100, z2, Plot.Mode.RENT, 100, 7 * DAY, 30 * DAY);
    }

    @Test
    void durationsParseAndFormat() {
        assertEquals(7 * DAY, Durations.parse("7d"));
        assertEquals(DAY + 2 * 3_600_000L, Durations.parse("1d2h"));
        assertEquals(14 * DAY, Durations.parse("2w"));
        assertEquals("1d1h", Durations.format(DAY + 3_600_000L));
        assertEquals("30m", Durations.format(30 * 60_000L));
        assertThrows(IllegalArgumentException.class, () -> Durations.parse("7"));
        assertThrows(IllegalArgumentException.class, () -> Durations.parse("d"));
        assertThrows(IllegalArgumentException.class, () -> Durations.parse("0d"));
    }

    @Test
    void cornersAreNormalisedAndContainmentIsInclusive() {
        Plot plot = plot("a", 10, 10, 0, 0);
        assertEquals(0, plot.minX);
        assertTrue(plot.contains("world", 10, 50, 10));
        assertFalse(plot.contains("world", 11, 50, 10));
        assertFalse(plot.contains("nether", 5, 50, 5));
    }

    @Test
    void overlapDetection() {
        assertTrue(plot("a", 0, 0, 10, 10).overlaps(plot("b", 10, 10, 20, 20)));
        assertFalse(plot("a", 0, 0, 10, 10).overlaps(plot("b", 11, 0, 20, 10)));
    }

    @Test
    void rentExtendsFromNowForNewTenantsAndAppendsOtherwise() {
        Plot plot = plot("a", 0, 0, 5, 5);
        long now = 1_000_000_000L;
        assertEquals(now + 7 * DAY, plot.extendedUntil(now));
        plot.owner = UUID.randomUUID();
        plot.until = now + 7 * DAY;
        assertEquals(now + 14 * DAY, plot.extendedUntil(now));
        plot.until = now + 28 * DAY;
        assertEquals(-1, plot.extendedUntil(now), "would exceed 30 days ahead");
    }

    @Test
    void expiryAndRefund() {
        Plot plot = plot("a", 0, 0, 5, 5);
        long now = 5_000_000_000L;
        plot.owner = UUID.randomUUID();
        plot.until = now + 7 * DAY;
        assertFalse(plot.expired(now));
        assertTrue(plot.expired(now + 7 * DAY));
        assertEquals(50, plot.refund(now, 0.5), 1e-9);
        assertEquals(25, plot.refund(now + 3 * DAY + DAY / 2, 0.5), 1e-9);
        plot.mode = Plot.Mode.BUY;
        assertFalse(plot.expired(now + 100 * DAY));
        assertEquals(50, plot.refund(now, 0.5), 1e-9);
    }

    @Test
    void warningOnlyWhileTheRentEndsSoon() {
        Plot plot = plot("a", 0, 0, 5, 5);
        long now = 5_000_000_000L;
        assertFalse(plot.endsSoon(now, DAY), "free plot");
        plot.owner = UUID.randomUUID();
        plot.until = now + 2 * DAY;
        assertFalse(plot.endsSoon(now, DAY));
        assertTrue(plot.endsSoon(now + DAY + 1, DAY));
        assertFalse(plot.endsSoon(now + 2 * DAY, DAY), "already ended");
        plot.mode = Plot.Mode.BUY;
        assertFalse(plot.endsSoon(now + DAY + 1, DAY));
    }

    @Test
    void abandonedAfterInactivity() {
        Plot plot = plot("a", 0, 0, 5, 5);
        long now = 50_000_000_000L;
        assertFalse(plot.abandoned(now - 90 * DAY, now, 60 * DAY), "free plot");
        plot.owner = UUID.randomUUID();
        assertTrue(plot.abandoned(now - 60 * DAY, now, 60 * DAY));
        assertFalse(plot.abandoned(now - 59 * DAY, now, 60 * DAY));
        assertFalse(plot.abandoned(now - 90 * DAY, now, 0), "switched off");
        assertFalse(plot.abandoned(0, now, 60 * DAY), "never seen: keep");
        plot.mode = Plot.Mode.BUY;
        assertTrue(plot.abandoned(now - 90 * DAY, now, 60 * DAY), "bought plots too");
    }

    @Test
    void membersMayBuild() {
        Plot plot = plot("a", 0, 0, 5, 5);
        UUID owner = UUID.randomUUID(), friend = UUID.randomUUID(), stranger = UUID.randomUUID();
        plot.owner = owner;
        plot.members.add(friend);
        assertTrue(plot.mayBuild(owner));
        assertTrue(plot.mayBuild(friend));
        assertFalse(plot.mayBuild(stranger));
        plot.clearOwner();
        assertFalse(plot.mayBuild(friend));
    }

    @Test
    void unreadableStoreIsMovedAsideAndNeverOverwritten() throws Exception {
        File file = folder.resolve("estates.yml").toFile();
        String content = "plots:\n  big: [ unclosed\n";
        java.nio.file.Files.writeString(file.toPath(), content);
        Plots plots = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.load();
        assertTrue(plots.broken() != null && plots.broken().startsWith("estates.yml.broken-"));
        assertEquals(content, java.nio.file.Files.readString(folder.resolve(plots.broken())), "the original is kept unchanged");
        plots.add(plot("new", 0, 0, 10, 10));
        plots.save();
        assertFalse(file.exists(), "nothing is saved while the store is read-only");
    }

    @Test
    void refundsFollowTheRemainingPortionOfEachPaidPeriod() {
        Plot p = new Plot("Bay", "world", 0, 0, 0, 1, 1, 1, Plot.Mode.RENT, 100, 1000, 5000);
        p.owner = UUID.randomUUID();
        p.recordPayment(2000, 100);
        p.recordPayment(3000, 40);
        p.price = 600;
        assertEquals(90, p.refund(1500, 1));
        var row = new org.bukkit.configuration.file.YamlConfiguration();
        p.write(row);
        assertEquals(20, Plot.read("Bay", row).refund(2500, 1));
    }

    @Test
    void storeIndexesSavesAndLoads() throws Exception {
        File file = folder.resolve("estates.yml").toFile();
        Plots plots = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        Plot big = plot("big", 0, 0, 40, 40);
        Plot small = plot("small", 30, 30, 35, 35);
        big.owner = UUID.randomUUID();
        big.ownerName = "Alex";
        big.until = 123_456_789L;
        big.signs.add(new Plot.SignAt("world", 1, 64, 1));
        plots.add(big);
        plots.add(small);
        assertSame(small, plots.at("world", 32, 50, 32), "nested plot: smallest wins");
        assertSame(big, plots.at("world", 5, 50, 5));
        assertNull(plots.at("world", 41, 50, 5));
        assertTrue(plots.overlapping(plot("x", 33, 33, 50, 50)) != null);
        assertNull(plots.overlapping(plot("y", 50, 50, 60, 60)));
        plots.save();
        Plots loaded = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        loaded.load();
        Plot back = loaded.named("BIG");
        assertEquals("Alex", back.ownerName);
        assertEquals(123_456_789L, back.until);
        assertSame(back, loaded.bySign(new Plot.SignAt("world", 1, 64, 1)));
        assertEquals(7 * DAY, back.period);
    }

    @Test
    void resaleRulesAndHandOver() {
        Plot plot = plot("a", 0, 0, 5, 5);
        UUID seller = UUID.randomUUID(), buyer = UUID.randomUUID();
        assertFalse(plot.mayResell(true), "free plot");
        plot.resalePrice = 50;
        assertFalse(plot.forResale(), "nobody owns it");
        plot.owner = seller;
        plot.ownerName = "Seller";
        plot.until = 777L;
        plot.autoRenew = true;
        plot.members.add(UUID.randomUUID());
        assertTrue(plot.forResale());
        assertTrue(plot.mayResell(true));
        assertFalse(plot.mayResell(false), "rented plots only when allowed");
        plot.mode = Plot.Mode.BUY;
        assertTrue(plot.mayResell(false));
        plot.handOver(buyer, "Buyer");
        assertEquals(buyer, plot.owner);
        assertEquals("Buyer", plot.ownerName);
        assertEquals(777L, plot.until, "a rented plot keeps its paid time");
        assertTrue(plot.members.isEmpty());
        assertFalse(plot.autoRenew);
        assertFalse(plot.forResale());
        plot.resalePrice = 10;
        plot.clearOwner();
        assertEquals(0, plot.resalePrice);
        assertEquals(90, Plot.sellerShare(100, 0.1), 1e-9);
        assertEquals(100, Plot.sellerShare(100, -1), 1e-9);
        assertEquals(0, Plot.sellerShare(100, 5), 1e-9);
    }

    @Test
    void rentedOffersAreSuspendedAcrossSavesUntilReenabled() throws Exception {
        Plots plots = new Plots(folder.resolve("estates.yml").toFile(), Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        Plot rented = plot("rented", 0, 0, 5, 5);
        rented.owner = UUID.randomUUID();
        rented.resalePrice = 100;
        Plot bought = plot("bought", 10, 10, 15, 15);
        bought.mode = Plot.Mode.BUY;
        bought.owner = UUID.randomUUID();
        bought.resalePrice = 200;
        plots.add(rented);
        plots.add(bought);
        plots.applyRentedResale(false);
        assertFalse(rented.forResale());
        assertTrue(bought.forResale());
        plots.save();
        plots.load();
        plots.applyRentedResale(false);
        assertFalse(plots.named("rented").forResale());
        plots.applyRentedResale(true);
        assertTrue(plots.named("rented").forResale());
        assertEquals(100, plots.named("rented").resalePrice);
    }

    @Test
    void resalePriceIsSavedAndOldDataStillLoads() throws Exception {
        File file = folder.resolve("estates.yml").toFile();
        Plots plots = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        Plot offered = plot("offered", 0, 0, 5, 5);
        offered.owner = UUID.randomUUID();
        offered.ownerName = "Alex";
        offered.resalePrice = 250.5;
        plots.add(offered);
        plots.add(plot("plain", 10, 10, 15, 15));
        plots.save();
        Plots loaded = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        loaded.load();
        assertEquals(250.5, loaded.named("offered").resalePrice, 1e-9);
        assertEquals(0, loaded.named("plain").resalePrice);

        // estates.yml written by 1.1.0: no resale-price key at all
        java.nio.file.Files.writeString(file.toPath(), """
                plots:
                  old:
                    world: world
                    min: [0, 0, 0]
                    max: [5, 100, 5]
                    mode: buy
                    price: 100.0
                    period: 7d
                    max-ahead: 30d
                    owner: 4f8a3c1e-0000-4000-8000-000000000001
                    owner-name: Old
                    members: []
                    signs: [world;1;64;1]
                  stray:
                    world: world
                    min: [20, 0, 20]
                    max: [25, 100, 25]
                    mode: rent
                    price: 10.0
                    resale-price: 99.0
                """);
        loaded.load();
        Plot old = loaded.named("old");
        assertEquals("Old", old.ownerName);
        assertEquals(Plot.Mode.BUY, old.mode);
        assertFalse(old.forResale());
        assertEquals(0, loaded.named("stray").resalePrice, "free plots are never for resale");
    }

    @Test
    void marketListsFreeAndResalePlotsCheapestFirst() {
        Plot free = plot("free", 0, 0, 5, 5);
        free.price = 300;
        Plot resale = plot("resale", 10, 10, 15, 15);
        resale.price = 1000;
        resale.owner = UUID.randomUUID();
        resale.resalePrice = 200;
        Plot taken = plot("taken", 20, 20, 25, 25);
        taken.owner = UUID.randomUUID();
        var all = java.util.List.of(free, resale, taken);
        assertEquals(java.util.List.of(resale, free), Market.offers(all, settings(true), new Market.State(Market.Sort.PRICE), null, w -> true));
        assertEquals(200, Market.askedPrice(resale), 1e-9);
        assertEquals(java.util.List.of(free), Market.offers(all, settings(false), new Market.State(Market.Sort.PRICE), null, w -> true), "resale switched off");
        assertEquals(java.util.List.of(), Market.offers(all, settings(true), new Market.State(Market.Sort.PRICE), null, w -> !w.equals("world")), "unloaded world");
    }

    private static Market.Settings settings(boolean resale) {
        return new Market.Settings(resale, java.util.List.of(1000.0, 100.0, 100.0), 100, 400, 2);
    }

    private static Plot plot(String name, String world, int x, int z, int width, Plot.Mode mode, double price, long period) {
        return new Plot(name, world, x, 0, z, x + width - 1, 100, z + width - 1, mode, price, period, 30 * DAY);
    }

    @Test
    void marketTabsAndFilters() {
        Plot rent = plot("rent", "world", 0, 0, 5, Plot.Mode.RENT, 50, DAY);            // 25 m², small, ≤100
        Plot buy = plot("buy", "world", 100, 0, 15, Plot.Mode.BUY, 500, DAY);           // 225 m², medium, 100..1000
        Plot nether = plot("nether", "nether", 0, 0, 30, Plot.Mode.BUY, 5000, DAY);     // 900 m², large, >1000
        Plot resale = plot("resale", "world", 300, 0, 10, Plot.Mode.RENT, 10, DAY);     // 100 m², small (limit inclusive)
        resale.owner = UUID.randomUUID();
        resale.resalePrice = 1000;                                                       // 100..1000 (upper bound inclusive)
        Plot taken = plot("taken", "world", 500, 0, 5, Plot.Mode.RENT, 1, DAY);
        taken.owner = UUID.randomUUID();
        var all = java.util.List.of(rent, buy, nether, resale, taken);
        Market.Settings settings = settings(true);
        assertEquals(java.util.List.of(100.0, 1000.0), settings.priceSteps(), "steps sorted, duplicates dropped");
        assertEquals(4, settings.priceRanges());
        Market.State state = new Market.State(Market.Sort.PRICE);
        java.util.function.Supplier<java.util.List<Plot>> run = () -> Market.offers(all, settings, state, null, w -> true);
        assertEquals(java.util.List.of(rent, buy, resale, nether), run.get());
        state.kind = Market.Kind.RENT;
        assertEquals(java.util.List.of(rent), run.get());
        state.kind = Market.Kind.BUY;
        assertEquals(java.util.List.of(buy, nether), run.get());
        state.kind = Market.Kind.RESALE;
        assertEquals(java.util.List.of(resale), run.get());
        state.kind = Market.Kind.ALL;
        state.world = "nether";
        assertEquals(java.util.List.of(nether), run.get());
        state.world = null;
        state.price = 1;
        assertEquals(java.util.List.of(rent), run.get());
        state.price = 2;
        assertEquals(java.util.List.of(buy, resale), run.get());
        state.price = 3;
        assertEquals(java.util.List.of(nether), run.get());
        state.price = 0;
        state.size = Market.SizeClass.SMALL;
        assertEquals(java.util.List.of(rent, resale), run.get());
        state.size = Market.SizeClass.MEDIUM;
        assertEquals(java.util.List.of(buy), run.get());
        state.size = Market.SizeClass.LARGE;
        assertEquals(java.util.List.of(nether), run.get());
        assertEquals(java.util.List.of("nether", "world"), Market.worlds(all, settings, w -> true));
        assertEquals("nether", Market.cycleWorld(java.util.List.of("nether", "world"), null, false));
        assertEquals("world", Market.cycleWorld(java.util.List.of("nether", "world"), null, true));
        assertNull(Market.cycleWorld(java.util.List.of("nether", "world"), "world", false));
        assertEquals(Market.Kind.ALL, Market.cycle(Market.Kind.values(), Market.Kind.RESALE, false));
        assertEquals(Market.Kind.RESALE, Market.cycle(Market.Kind.values(), Market.Kind.ALL, true));
    }

    @Test
    void marketSortOrders() {
        Plot cheapFar = plot("cheapfar", "world", 1000, 0, 5, Plot.Mode.RENT, 10, 7 * DAY);
        Plot bigNear = plot("bignear", "world", 0, 0, 20, Plot.Mode.BUY, 900, 7 * DAY);
        Plot midDay = plot("midday", "world", 100, 0, 10, Plot.Mode.RENT, 300, DAY);
        Plot otherWorld = plot("away", "nether", 0, 0, 8, Plot.Mode.RENT, 200, 2 * DAY);
        var all = java.util.List.of(cheapFar, bigNear, midDay, otherWorld); // creation order
        Market.Settings settings = settings(true);
        Market.Origin origin = new Market.Origin("world", 0, 0);
        Market.State state = new Market.State(Market.Sort.PRICE);
        assertEquals(java.util.List.of(cheapFar, otherWorld, midDay, bigNear), Market.offers(all, settings, state, origin, w -> true));
        state.sort = Market.Sort.SIZE;
        assertEquals(java.util.List.of(bigNear, midDay, otherWorld, cheapFar), Market.offers(all, settings, state, origin, w -> true));
        state.sort = Market.Sort.DISTANCE;
        assertEquals(java.util.List.of(bigNear, midDay, cheapFar, otherWorld), Market.offers(all, settings, state, origin, w -> true), "other worlds last");
        state.sort = Market.Sort.NEWEST;
        assertEquals(java.util.List.of(otherWorld, midDay, bigNear, cheapFar), Market.offers(all, settings, state, origin, w -> true));
        state.sort = Market.Sort.PERIOD;
        assertEquals(java.util.List.of(midDay, otherWorld, cheapFar, bigNear), Market.offers(all, settings, state, origin, w -> true), "bought plots last");
        assertEquals(Market.Sort.DISTANCE, Market.parseSort(" Distance "));
        assertEquals(Market.Sort.PRICE, Market.parseSort("nonsense"));
        assertEquals("e", Market.direction(cheapFar, origin));
        assertEquals("n", Market.direction(plot("n", "world", -2, -100, 5, Plot.Mode.RENT, 1, DAY), origin));
        assertEquals("sw", Market.direction(plot("sw", "world", -100, 100, 5, Plot.Mode.RENT, 1, DAY), origin));
        assertEquals(1002.5, Market.distance(cheapFar, origin), 0.01);
    }

    @Test
    void marketPaging() {
        var items = java.util.List.of(1, 2, 3, 4, 5);
        assertEquals(3, Market.pages(5, 2));
        assertEquals(1, Market.pages(0, 2), "an empty market still has one page");
        assertEquals(java.util.List.of(1, 2), Market.page(items, 0, 2));
        assertEquals(java.util.List.of(5), Market.page(items, 2, 2));
        assertEquals(java.util.List.of(5), Market.page(items, 9, 2), "clamped to the last page");
        assertEquals(java.util.List.of(1, 2), Market.page(items, -1, 2));
        assertEquals(java.util.List.of(), Market.page(java.util.List.of(), 0, 2));
        assertEquals(45, new Market.Settings(true, java.util.List.of(), 1, 1, 500).pageSize());
        assertEquals(9, new Market.Settings(true, java.util.List.of(), 1, 1, 0).pageSize());
    }

    /** Records which purchase step the market button leads to; the dialog is answered at once. */
    private static class FakePurchases implements Market.Purchases<String> {
        final java.util.List<String> calls = new java.util.ArrayList<>();
        boolean confirm = true;

        @Override public void take(String player, Plot plot) { calls.add("take " + plot.name); plot.owner = UUID.randomUUID(); }
        @Override public void offerResale(String player, Plot plot) { calls.add("resale " + plot.name); }
        @Override public void confirmTake(String player, Plot plot, Runnable yes) { calls.add("confirm " + plot.name); if (confirm) yes.run(); }
        @Override public boolean stillOffered(Plot plot, Plot.Mode mode, double price) { return !plot.owned() && plot.mode == mode && plot.price == price; }
        @Override public void gone(String player, Plot plot) { calls.add("gone " + plot.name); }
    }

    @Test
    void marketPurchaseUsesTheSignPurchasePath() {
        UUID me = UUID.randomUUID();
        Plot free = plot("free", "world", 0, 0, 5, Plot.Mode.RENT, 100, DAY);
        Plot offer = plot("offer", "world", 10, 0, 5, Plot.Mode.BUY, 100, DAY);
        offer.owner = UUID.randomUUID();
        offer.resalePrice = 300;
        Plot mine = plot("mine", "world", 20, 0, 5, Plot.Mode.BUY, 100, DAY);
        mine.owner = me;
        mine.resalePrice = 300;

        FakePurchases purchases = new FakePurchases();
        assertEquals(Market.Route.TAKE, Market.purchase(purchases, "me", me, free, true));
        assertEquals(java.util.List.of("confirm free", "take free"), purchases.calls, "confirm first, then the sign's take");
        assertEquals(Market.Route.RESALE, Market.purchase(purchases, "me", me, offer, true));
        assertEquals("resale offer", purchases.calls.getLast(), "player offers go through the sign's resale dialog");
        purchases.calls.clear();
        assertEquals(Market.Route.NONE, Market.purchase(purchases, "me", me, mine, true), "own offer");
        assertEquals(Market.Route.NONE, Market.purchase(purchases, "me", me, offer, false), "resale switched off");
        assertEquals(Market.Route.NONE, Market.purchase(purchases, "me", me, free, true), "taken meanwhile");
        assertEquals(java.util.List.of(), purchases.calls);

        // dialog cancelled: nothing bought
        purchases.confirm = false;
        Market.purchase(purchases, "me", me, plot("cancel", "world", 30, 0, 5, Plot.Mode.BUY, 100, DAY), true);
        assertEquals(java.util.List.of("confirm cancel"), purchases.calls);

        // price changed while the dialog was open: refused
        Runnable[] held = new Runnable[1];
        Market.Purchases<String> holding = new FakePurchases() {
            @Override public void confirmTake(String player, Plot plot, Runnable yes) { held[0] = yes; }
        };
        Plot later = plot("later", "world", 40, 0, 5, Plot.Mode.BUY, 100, DAY);
        Market.purchase(holding, "me", me, later, true);
        later.price = 50;
        held[0].run();
        assertEquals(java.util.List.of("gone later"), ((FakePurchases) holding).calls);

        // the sign decides the same way
        assertEquals(Market.Route.TAKE, Market.route(plot("f", "world", 0, 0, 1, Plot.Mode.RENT, 1, DAY), me, true));
        assertEquals(Market.Route.RESALE, Market.route(offer, me, true));
        assertEquals(Market.Route.NONE, Market.route(offer, offer.owner, true), "the seller himself");
    }

    @Test
    void plotMenuShowsOwnPlotsFirstThenMemberships() {
        UUID me = UUID.randomUUID(), other = UUID.randomUUID();
        Plot zeta = plot("zeta", 0, 0, 5, 5);
        zeta.owner = me;
        Plot alpha = plot("alpha", 10, 10, 15, 15);
        alpha.owner = me;
        Plot friend = plot("beta", 20, 20, 25, 25);
        friend.owner = other;
        friend.members.add(me);
        Plot stranger = plot("gamma", 30, 30, 35, 35);
        stranger.owner = other;
        Plot free = plot("delta", 40, 40, 45, 45);
        free.members.add(me);
        assertEquals(java.util.List.of(alpha, zeta, friend), PlotMenu.plotsOf(java.util.List.of(zeta, friend, stranger, free, alpha), me));
        assertTrue(PlotMenu.manages(alpha, me, false));
        assertFalse(PlotMenu.manages(friend, me, false), "members only look");
        assertTrue(PlotMenu.manages(friend, me, true), "bypass manages owned plots");
        assertFalse(PlotMenu.manages(free, me, true), "nothing to manage on a free plot");
    }

    @Test
    void languageFilesHaveTheSameKeysAndNoRawArgumentTags() throws Exception {
        var en = new org.bukkit.configuration.file.YamlConfiguration();
        var de = new org.bukkit.configuration.file.YamlConfiguration();
        try (var in = getClass().getResourceAsStream("/lang/en.yml")) { en.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)); }
        try (var in = getClass().getResourceAsStream("/lang/de.yml")) { de.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)); }
        assertEquals(en.getKeys(true), de.getKeys(true));
        java.util.Set<String> styles = java.util.Set.of("gray", "red", "green", "yellow", "gold", "white", "aqua", "black", "dark_blue", "dark_green",
                "dark_red", "light_purple", "b");
        for (var yaml : java.util.List.of(en, de))
            for (String key : yaml.getKeys(true)) {
                var matcher = java.util.regex.Pattern.compile("</?([a-z_]+)>").matcher(String.valueOf(yaml.get(key)));
                while (matcher.find()) assertTrue(styles.contains(matcher.group(1)), key + " has a raw tag <" + matcher.group(1) + ">");
            }
    }

    @Test
    void playerMenuMemberEntryOnlyForTheOwnerOfTheCurrentPlot() {
        UUID owner = UUID.randomUUID(), friend = UUID.randomUUID(), admin = UUID.randomUUID();
        Plot plot = plot("a", 0, 0, 10, 10);
        assertFalse(EstatesMenuEntries.canToggleMember(null, owner, false, friend));
        assertFalse(EstatesMenuEntries.canToggleMember(plot, owner, true, friend));
        plot.owner = owner;
        assertTrue(EstatesMenuEntries.canToggleMember(plot, owner, false, friend));
        plot.members.add(friend);
        assertTrue(EstatesMenuEntries.canToggleMember(plot, owner, false, friend));
        assertFalse(EstatesMenuEntries.canToggleMember(plot, friend, false, admin));
        assertTrue(EstatesMenuEntries.canToggleMember(plot, admin, true, friend));
        assertFalse(EstatesMenuEntries.canToggleMember(plot, admin, true, owner));
    }

    @Test
    void backgroundSavesKeepTheNewestStateAndFinishOnClose() throws Exception {
        File file = folder.resolve("estates.yml").toFile();
        Plots plots = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.backgroundWrites();
        for (int i = 0; i < 300; i++) {
            plots.add(plot("p" + i, i * 10, 0, i * 10 + 5, 5));
            plots.save(); // returns at once, saves that pile up are merged
        }
        plots.close();
        Plots loaded = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        loaded.load();
        assertEquals(300, loaded.all().size(), "the newest state is on disk after close");
        plots.add(plot("late", 5000, 0, 5005, 5));
        plots.save(); // after close: written directly
        loaded.load();
        assertEquals(301, loaded.all().size());
    }

    @Test
    void reloadWaitsForQueuedSaves() throws Exception {
        File file = folder.resolve("estates.yml").toFile();
        Plots plots = new Plots(file, Logger.getLogger("test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.backgroundWrites();
        for (int i = 0; i < 200; i++) {
            plots.add(plot("q" + i, i * 10, 0, i * 10 + 5, 5));
            plots.save();
        }
        plots.load(); // /estates reload reads the file: it must not see an older state
        assertEquals(200, plots.all().size());
        plots.close();
    }
}
