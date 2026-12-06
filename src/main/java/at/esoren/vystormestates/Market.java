package at.esoren.vystormestates;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The plot market without Bukkit: which plots are on offer, the filters and sort orders of {@code /estates market},
 * paging, distance/direction and which purchase path a click leads to. {@link MarketMenu} only draws this.
 */
final class Market {
    private Market() {}

    /** Tab: free plots for rent, free plots for sale, player offers (resale) or everything. */
    enum Kind { ALL, RENT, BUY, RESALE }

    enum Sort { PRICE, SIZE, DISTANCE, NEWEST, PERIOD }

    enum SizeClass { ANY, SMALL, MEDIUM, LARGE }

    /** What a purchase click does: rent/buy a free plot, buy a player's offer, or nothing. */
    enum Route { TAKE, RESALE, NONE }

    /** Where the viewer stands (for distance sorting and the distance line). */
    record Origin(String world, double x, double z) {}

    /** Server settings: resale on, price preset limits (ascending), area limits for small/large, page size. */
    record Settings(boolean resale, List<Double> priceSteps, long smallArea, long largeArea, int pageSize) {
        Settings {
            priceSteps = priceSteps.stream().filter(step -> Double.isFinite(step) && step > 0).distinct().sorted().toList();
            smallArea = Math.max(1, smallArea);
            largeArea = Math.max(smallArea + 1, largeArea);
            pageSize = Math.clamp(pageSize, 9, 45);
        }

        /** Price presets: 0 = any, 1 = up to the first step, … , last = above the last step. */
        int priceRanges() { return priceSteps.isEmpty() ? 1 : priceSteps.size() + 2; }
    }

    /** One view of the market: tab, world (null = all), price preset, size class, sort order and page. */
    static final class State {
        Kind kind = Kind.ALL;
        String world;
        int price;
        SizeClass size = SizeClass.ANY;
        Sort sort = Sort.PRICE;
        int page;

        State(Sort sort) { this.sort = sort; }

        State copy() {
            State copy = new State(sort);
            copy.kind = kind;
            copy.world = world;
            copy.price = price;
            copy.size = size;
            copy.page = page;
            return copy;
        }
    }

    // ------------------------------------------------------------------ offers

    /** A free plot, or (with resale on) a plot its owner offers to other players. */
    static boolean onOffer(Plot plot, boolean resale) { return !plot.pendingRestore && (!plot.owned() || resale && plot.forResale()); }

    /** What a buyer pays: the resale price for player offers, else the plot price. */
    static double askedPrice(Plot plot) { return plot.forResale() ? plot.resalePrice : plot.price; }

    static long area(Plot plot) { return (long) (plot.maxX - plot.minX + 1) * (plot.maxZ - plot.minZ + 1); }

    static SizeClass sizeClass(Plot plot, Settings settings) {
        long area = area(plot);
        return area <= settings.smallArea() ? SizeClass.SMALL : area >= settings.largeArea() ? SizeClass.LARGE : SizeClass.MEDIUM;
    }

    /** Price preset {@code range} (see {@link Settings#priceRanges}) contains {@code price}. */
    static boolean inPriceRange(double price, int range, List<Double> steps) {
        if (range <= 0 || range >= steps.size() + 2) return true;
        double low = range == 1 ? Double.NEGATIVE_INFINITY : steps.get(range - 2);
        double high = range == steps.size() + 1 ? Double.POSITIVE_INFINITY : steps.get(range - 1);
        return price > low && price <= high;
    }

    static boolean matchesKind(Plot plot, Kind kind) {
        return switch (kind) {
            case ALL -> true;
            case RENT -> !plot.owned() && plot.mode == Plot.Mode.RENT;
            case BUY -> !plot.owned() && plot.mode == Plot.Mode.BUY;
            case RESALE -> plot.owned();
        };
    }

    /** Worlds that have offers (for the world filter), sorted. */
    static List<String> worlds(Collection<Plot> plots, Settings settings, Predicate<String> worldUsable) {
        TreeSet<String> worlds = new TreeSet<>();
        for (Plot plot : plots) if (onOffer(plot, settings.resale()) && worldUsable.test(plot.world)) worlds.add(plot.world);
        return List.copyOf(worlds);
    }

    /**
     * Offers matching the state, sorted. {@code plots} must be in creation order (the store keeps it), which is what
     * "newest" sorts by. Plots in worlds that are not loaded ({@code worldUsable}) never show.
     */
    static List<Plot> offers(Collection<Plot> plots, Settings settings, State state, Origin origin, Predicate<String> worldUsable) {
        Map<Plot, Integer> order = new IdentityHashMap<>();
        List<Plot> offers = new ArrayList<>();
        for (Plot plot : plots) {
            order.put(plot, order.size());
            if (!onOffer(plot, settings.resale()) || !worldUsable.test(plot.world) || !matchesKind(plot, state.kind)) continue;
            if (state.world != null && !state.world.equals(plot.world)) continue;
            if (!inPriceRange(askedPrice(plot), state.price, settings.priceSteps())) continue;
            if (state.size != SizeClass.ANY && sizeClass(plot, settings) != state.size) continue;
            offers.add(plot);
        }
        Comparator<Plot> byPrice = Comparator.comparingDouble(Market::askedPrice);
        Comparator<Plot> sort = switch (state.sort) {
            case PRICE -> byPrice;
            case SIZE -> Comparator.comparingLong(Market::area).reversed().thenComparing(byPrice);
            case DISTANCE -> Comparator.comparingDouble((Plot plot) -> distance(plot, origin)).thenComparing(byPrice);
            case NEWEST -> Comparator.comparingInt((Plot plot) -> -order.get(plot));
            // rent plots by period, shortest first; bought plots after them
            case PERIOD -> Comparator.comparingLong((Plot plot) -> plot.mode == Plot.Mode.RENT ? plot.period : Long.MAX_VALUE).thenComparing(byPrice);
        };
        offers.sort(sort.thenComparing(plot -> plot.name));
        return offers;
    }

    // ------------------------------------------------------------------ paging

    static int pages(int count, int pageSize) { return Math.max(1, (count + pageSize - 1) / pageSize); }

    /** The entries of {@code page} (clamped to the existing pages). */
    static <T> List<T> page(List<T> all, int page, int pageSize) {
        int clamped = Math.clamp(page, 0, pages(all.size(), pageSize) - 1);
        int from = clamped * pageSize;
        return all.subList(Math.min(from, all.size()), Math.min(from + pageSize, all.size()));
    }

    /** Next (or with {@code back} previous) entry of a cycle, wrapping around. */
    static <E> E cycle(E[] values, E current, boolean back) {
        int index = java.util.Arrays.asList(values).indexOf(current);
        return values[Math.floorMod(index + (back ? -1 : 1), values.length)];
    }

    /** World filter cycle: all (null) → each world → all. */
    static String cycleWorld(List<String> worlds, String current, boolean back) {
        List<String> options = new ArrayList<>();
        options.add(null);
        options.addAll(worlds);
        int index = Math.max(0, options.indexOf(current));
        return options.get(Math.floorMod(index + (back ? -1 : 1), options.size()));
    }

    // ------------------------------------------------------------------ distance

    /** Horizontal distance to the plot centre; other worlds (or no origin) sort last. */
    static double distance(Plot plot, Origin origin) {
        if (origin == null || !plot.world.equals(origin.world())) return Double.MAX_VALUE;
        double dx = (plot.minX + plot.maxX + 1) / 2.0 - origin.x(), dz = (plot.minZ + plot.maxZ + 1) / 2.0 - origin.z();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Compass direction from the origin to the plot centre: n, ne, e, se, s, sw, w, nw (north = -Z). */
    static String direction(Plot plot, Origin origin) {
        double dx = (plot.minX + plot.maxX + 1) / 2.0 - origin.x(), dz = (plot.minZ + plot.maxZ + 1) / 2.0 - origin.z();
        double degrees = Math.toDegrees(Math.atan2(dx, -dz));
        String[] names = {"n", "ne", "e", "se", "s", "sw", "w", "nw"};
        return names[Math.floorMod((int) Math.round(degrees / 45), 8)];
    }

    static String key(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }

    static Sort parseSort(String text) {
        try { return Sort.valueOf(text.trim().toUpperCase(Locale.ROOT)); } catch (RuntimeException wrong) { return Sort.PRICE; }
    }

    // ------------------------------------------------------------------ purchase

    /** The same decision as a right-click on the plot sign: free → rent/buy, someone else's offer → resale. */
    static Route route(Plot plot, UUID viewer, boolean resale) {
        if (plot.pendingRestore) return Route.NONE;
        if (!plot.owned()) return Route.TAKE;
        if (resale && plot.forResale() && !viewer.equals(plot.owner)) return Route.RESALE;
        return Route.NONE;
    }

    /** The purchase steps the plugin offers; the sign and the market both go through them. */
    interface Purchases<P> {
        /** Rent or buy a free plot (limit, Vault, max-ahead checks inside). */
        void take(P player, Plot plot);

        /** Buy a player's offer: confirm dialog with seller and price, then the resale purchase. */
        void offerResale(P player, Plot plot);

        /** Yes/cancel dialog showing price and period; {@code yes} runs only after the player confirms. */
        void confirmTake(P player, Plot plot, Runnable yes);

        /** The plot is still the same offer it was when the dialog opened (not deleted, not taken, same price). */
        boolean stillOffered(Plot plot, Plot.Mode mode, double price);

        void gone(P player, Plot plot);
    }

    /**
     * Purchase button in the market: free plots get a confirm dialog and then exactly the sign's {@code take};
     * resale offers go to the sign's {@code offerResale} (which has its own dialog). Returns the route taken.
     */
    static <P> Route purchase(Purchases<P> purchases, P player, UUID viewer, Plot plot, boolean resale) {
        Route route = route(plot, viewer, resale);
        switch (route) {
            case TAKE -> {
                Plot.Mode mode = plot.mode;
                double price = plot.price;
                purchases.confirmTake(player, plot, () -> {
                    if (purchases.stillOffered(plot, mode, price)) purchases.take(player, plot);
                    else purchases.gone(player, plot);
                });
            }
            case RESALE -> purchases.offerResale(player, plot);
            case NONE -> { }
        }
        return route;
    }
}
