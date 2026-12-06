package at.esoren.vystormestates;

import java.util.Locale;
import java.util.function.Predicate;

/**
 * A plot being set up with the set-up bar ({@code /estates createbar}, 1.24.0): two corners, name, rent or buy,
 * price, rent period and renewal (how far ahead a tenant may pay), full height, and the info point where the sign
 * goes. Immutable: every change returns a new draft, so the bar keeps the earlier ones for undo.
 */
record PlotDraft(String world, Pos first, Pos second, String name, Plot.Mode mode, double price, long period, long renewal,
                 boolean fullHeight, String infoWorld, Pos info) {
    /** A block position. */
    record Pos(int x, int y, int z) {}

    static PlotDraft start(Plot.Mode mode, long period, long renewal, boolean fullHeight) {
        long safePeriod = period > 0 ? period : 7 * 86_400_000L;
        return new PlotDraft(null, null, null, null, mode, 0, safePeriod, Math.max(safePeriod, renewal), fullHeight, null, null);
    }

    /** The first corner; a corner in another world drops the second one. */
    PlotDraft withFirst(String in, int x, int y, int z) {
        Pos other = in.equals(world) ? second : null;
        return new PlotDraft(in, new Pos(x, y, z), other, name, mode, price, period, renewal, fullHeight, infoWorld, info);
    }

    PlotDraft withSecond(String in, int x, int y, int z) {
        Pos other = in.equals(world) ? first : null;
        return new PlotDraft(in, other, new Pos(x, y, z), name, mode, price, period, renewal, fullHeight, infoWorld, info);
    }

    PlotDraft withPrice(double value) {
        if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException("price");
        return new PlotDraft(world, first, second, name, mode, value, period, renewal, fullHeight, infoWorld, info);
    }

    PlotDraft withMode(Plot.Mode value) {
        return new PlotDraft(world, first, second, name, value, price, period, renewal, fullHeight, infoWorld, info);
    }

    PlotDraft nextMode() { return withMode(mode == Plot.Mode.RENT ? Plot.Mode.BUY : Plot.Mode.RENT); }

    /** Rent: one period and the renewal limit (paying ahead up to {@code ahead}); the renewal is never below one period. */
    PlotDraft withRent(long length, long ahead) {
        if (length <= 0) throw new IllegalArgumentException("period");
        if (ahead < length) throw new IllegalArgumentException("renewal");
        return new PlotDraft(world, first, second, name, mode, price, length, ahead, fullHeight, infoWorld, info);
    }

    PlotDraft withName(String value) {
        return new PlotDraft(world, first, second, cleanName(value), mode, price, period, renewal, fullHeight, infoWorld, info);
    }

    PlotDraft withFullHeight(boolean on) {
        return new PlotDraft(world, first, second, name, mode, price, period, renewal, on, infoWorld, info);
    }

    PlotDraft withInfo(String in, int x, int y, int z) {
        return new PlotDraft(world, first, second, name, mode, price, period, renewal, fullHeight, in, new Pos(x, y, z));
    }

    PlotDraft withoutInfo() {
        return new PlotDraft(world, first, second, name, mode, price, period, renewal, fullHeight, null, null);
    }

    /** A fresh selection with the same terms, for the next plot after one was created. */
    PlotDraft nextPlot() { return new PlotDraft(null, null, null, null, mode, price, period, renewal, fullHeight, null, null); }

    boolean selected() { return world != null && first != null && second != null; }

    int width() { return selected() ? Math.abs(first.x() - second.x()) + 1 : 0; }

    int length() { return selected() ? Math.abs(first.z() - second.z()) + 1 : 0; }

    long area() { return (long) width() * length(); }

    /** Rent plots on which a tenant may pay more than one period ahead. */
    boolean renewable() { return mode == Plot.Mode.RENT && renewal > period; }

    /** The limit of paid time ahead as stored in the plot. */
    long maxAhead() { return mode == Plot.Mode.RENT ? Math.max(period, renewal) : period; }

    /** Language key of what is still missing, or null when the draft can become a plot. */
    String problem(long maxArea) {
        if (!selected()) return "setup.need-corners";
        if (maxArea > 0 && area() > maxArea) return "setup.too-large";
        return null;
    }

    /** The plot this draft describes; {@code bottom}/{@code top} are the world's limits for full height. */
    Plot toPlot(String plotName, int bottom, int top) {
        if (!selected()) throw new IllegalStateException("no selection");
        int y1 = fullHeight ? bottom : first.y(), y2 = fullHeight ? top : second.y();
        return new Plot(plotName, world, first.x(), y1, first.z(), second.x(), y2, second.z(), mode, price, period, maxAhead());
    }

    /** A typed price: digits with a dot or comma, finite and not negative. */
    static double parsePrice(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("price");
        double value;
        try { value = Double.parseDouble(text.trim().replace(',', '.')); }
        catch (NumberFormatException wrong) { throw new IllegalArgumentException("price", wrong); }
        if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException("price");
        return value;
    }

    /** The name rules of {@code /estates create}: a-z, 0-9, _ and -, at most 32; blank = none (a name is picked). */
    static String cleanName(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String name = raw.trim().toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_-]{1,32}")) throw new IllegalArgumentException("name");
        return name;
    }

    /** {@code prefix-1}, {@code prefix-2} …: the first name nobody uses. */
    static String nextName(String prefix, Predicate<String> taken) {
        String base = prefix.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
        if (base.isEmpty()) base = "plot";
        if (base.length() > 24) base = base.substring(0, 24);
        for (int i = 1; ; i++) {
            String name = base + "-" + i;
            if (!taken.test(name)) return name;
        }
    }
}
