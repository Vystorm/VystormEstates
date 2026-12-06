package at.esoren.vystormestates;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * How a plot looks in the world (1.24.0): its state for the colour code of the edge particles and map markers, the
 * points of its outline near a player, and the corner its hologram stands on. Pure.
 */
final class PlotLooks {
    /** Free = nobody owns it; for sale = its owner offers it; rented/sold = owned; owned = the viewer's own or a membership. */
    enum State { FREE, FOR_SALE, RENTED, SOLD, OWNED }

    static final Map<State, Integer> DEFAULT_COLORS;
    static {
        Map<State, Integer> colors = new EnumMap<>(State.class);
        colors.put(State.FREE, 0x3FBF5F);
        colors.put(State.FOR_SALE, 0xE3B04B);
        colors.put(State.RENTED, 0x4A80FF);
        colors.put(State.SOLD, 0xE03C3C);
        colors.put(State.OWNED, 0xB466F0);
        DEFAULT_COLORS = Collections.unmodifiableMap(colors);
    }

    private PlotLooks() {}

    static State state(Plot plot, UUID viewer, boolean resaleOn) {
        if (!plot.owned()) return State.FREE;
        if (viewer != null && (viewer.equals(plot.owner) || plot.members.contains(viewer))) return State.OWNED;
        if (resaleOn && plot.forResale()) return State.FOR_SALE;
        return plot.mode == Plot.Mode.RENT ? State.RENTED : State.SOLD;
    }

    /** {@code #RRGGBB} or {@code RRGGBB}; anything else gives {@code fallback}. */
    static int color(String text, int fallback) {
        if (text == null) return fallback;
        String hex = text.trim().startsWith("#") ? text.trim().substring(1) : text.trim();
        if (!hex.matches("[0-9a-fA-F]{6}")) return fallback;
        return Integer.parseInt(hex, 16);
    }

    /**
     * Points {x, z} on the plot's outline (block edges, so the line runs between the plot and its neighbour) within
     * {@code radius} of {@code (px, pz)}, {@code spacing} blocks apart, nearest first, at most {@code budget}.
     */
    static List<double[]> edgePoints(Plot plot, double px, double pz, double radius, double spacing, int budget) {
        return edgePoints(plot, px, pz, radius, 0, spacing, budget);
    }

    /** As above, without the points closer than {@code minDistance} to {@code (px, pz)} (so a viewer inside a plot is not walled in). */
    static List<double[]> edgePoints(Plot plot, double px, double pz, double radius, double minDistance, double spacing, int budget) {
        double x0 = plot.minX, x1 = plot.maxX + 1, z0 = plot.minZ, z1 = plot.maxZ + 1;
        // quick reject: the player is farther than the radius from the whole box
        double dx = Math.max(0, Math.max(x0 - px, px - x1)), dz = Math.max(0, Math.max(z0 - pz, pz - z1));
        if (dx * dx + dz * dz > radius * radius || budget <= 0) return List.of();
        List<double[]> points = new ArrayList<>();
        double step = Math.max(0.25, spacing);
        for (double x = x0; x < x1; x += step) { add(points, x, z0, px, pz, radius, minDistance); add(points, x1 - (x - x0), z1, px, pz, radius, minDistance); }
        for (double z = z0; z < z1; z += step) { add(points, x1, z, px, pz, radius, minDistance); add(points, x0, z1 - (z - z0), px, pz, radius, minDistance); }
        if (points.size() > budget) {
            points.sort(java.util.Comparator.comparingDouble(p -> (p[0] - px) * (p[0] - px) + (p[1] - pz) * (p[1] - pz)));
            return List.copyOf(points.subList(0, budget));
        }
        return points;
    }

    private static void add(List<double[]> points, double x, double z, double px, double pz, double radius, double minDistance) {
        double d = (x - px) * (x - px) + (z - pz) * (z - pz);
        if (d <= radius * radius && d >= minDistance * minDistance) points.add(new double[] {x, z});
    }

    /** The ground corner {x, z} of the hologram: the one nearest the plot's first sign, else the north-west corner. */
    static int[] corner(Plot plot) {
        int[][] corners = {{plot.minX, plot.minZ}, {plot.maxX, plot.minZ}, {plot.minX, plot.maxZ}, {plot.maxX, plot.maxZ}};
        if (plot.signs.isEmpty()) return corners[0];
        Plot.SignAt sign = plot.signs.getFirst();
        int[] best = corners[0];
        long bestDistance = Long.MAX_VALUE;
        for (int[] c : corners) {
            long d = (long) (c[0] - sign.x()) * (c[0] - sign.x()) + (long) (c[1] - sign.z()) * (c[1] - sign.z());
            if (d < bestDistance) { bestDistance = d; best = c; }
        }
        return best;
    }
}
