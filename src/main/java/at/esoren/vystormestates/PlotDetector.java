package at.esoren.vystormestates;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Automatic plot detection ({@code /estates detect}, 1.24.0): reads the surface of an existing world area and proposes
 * plots. First every existing building (connected built-up columns) becomes a plot with a margin around it, cut back
 * where a road would fall inside. Then flat, dry, empty squares are proposed, best first: flat ground scores high, a
 * road along the side scores higher, trees lower. Proposals keep a one-column gap. Pure: the world is sampled by
 * {@link AutoMode}.
 */
final class PlotDetector {
    enum Surface { GROUND, WATER, ROAD, BUILT, TREE, UNKNOWN }
    enum Kind { BUILDING, EMPTY }

    /** Columns of the area, row by row ({@code index = dz * width + dx}); heights are the top block's y. */
    record Terrain(int originX, int originZ, int width, int length, int[] heights, Surface[] surfaces) {
        Terrain {
            if (width <= 0 || length <= 0 || heights.length != width * length || surfaces.length != width * length)
                throw new IllegalArgumentException("terrain size");
        }
        Surface at(int x, int z) {
            int dx = x - originX, dz = z - originZ;
            return dx < 0 || dz < 0 || dx >= width || dz >= length ? Surface.UNKNOWN : surfaces[dz * width + dx];
        }
        int height(int x, int z) { return heights[(z - originZ) * width + (x - originX)]; }
        boolean inside(int x, int z) { return x >= originX && z >= originZ && x < originX + width && z < originZ + length; }
    }

    /**
     * @param size side of an empty plot; @param maxSlope highest allowed height difference inside it; @param margin
     * columns around a building; @param minBuilding/@param maxBuilding side limits of a building plot; @param limit most
     * proposals in total
     */
    record Settings(int size, int maxSlope, int margin, int minBuilding, int maxBuilding, int limit) {}

    record Proposal(AutoGrid.Rect rect, Kind kind, double score) {}

    private PlotDetector() {}

    /** What a top block means for plots, by its material name. */
    static Surface surface(String material, Set<String> roads) {
        if (material == null) return Surface.UNKNOWN;
        if (roads.contains(material)) return Surface.ROAD;
        if (material.equals("WATER") || material.equals("LAVA") || material.equals("BUBBLE_COLUMN")) return Surface.WATER;
        if (material.endsWith("_LEAVES") || material.endsWith("_LOG") || material.endsWith("_STEM") || material.equals("MANGROVE_ROOTS")) return Surface.TREE;
        for (String part : List.of("PLANKS", "BRICK", "GLASS", "WOOL", "CONCRETE", "TERRACOTTA", "DOOR", "STAIRS", "FENCE", "_WALL",
                "SLAB", "TORCH", "LANTERN", "_BED", "CHEST", "BARREL", "FURNACE", "CRAFTING_TABLE", "_WOOD", "QUARTZ", "BOOKSHELF",
                "CARPET", "BANNER", "SIGN", "POLISHED_", "SMOOTH_", "CUT_", "CHISELED_", "TILES", "BARS", "CAMPFIRE", "ANVIL"))
            if (material.contains(part)) return Surface.BUILT;
        return Surface.GROUND;
    }

    /**
     * A road block that lies clearly above the ground around it (a roof or wall of stone bricks, gravel or cobblestone) is a
     * building, not a road: such columns become BUILT. The ground is the lowest top block within {@code RAISED_WINDOW}.
     */
    static final int RAISED_WINDOW = 5, RAISED_HEIGHT = 4;

    static void liftRaisedRoads(Terrain t) {
        Surface[] copy = t.surfaces().clone();
        for (int dz = 0; dz < t.length(); dz++)
            for (int dx = 0; dx < t.width(); dx++) {
                if (copy[dz * t.width() + dx] != Surface.ROAD) continue;
                int here = t.heights()[dz * t.width() + dx], low = here;
                for (int z = Math.max(0, dz - RAISED_WINDOW); z <= Math.min(t.length() - 1, dz + RAISED_WINDOW) && low > here - RAISED_HEIGHT; z++)
                    for (int x = Math.max(0, dx - RAISED_WINDOW); x <= Math.min(t.width() - 1, dx + RAISED_WINDOW); x++)
                        if (copy[z * t.width() + x] != Surface.UNKNOWN) low = Math.min(low, t.heights()[z * t.width() + x]);
                if (here - low >= RAISED_HEIGHT) t.surfaces()[dz * t.width() + dx] = Surface.BUILT;
            }
    }

    /** How good a square is for an empty plot, 0..1; -1 when it holds water, buildings, unknown ground or too much slope. */
    static double score(Terrain t, AutoGrid.Rect r, Settings s) {
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE, trees = 0;
        for (int x = r.minX(); x <= r.maxX(); x++)
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                Surface surface = t.at(x, z);
                if (surface == Surface.UNKNOWN || surface == Surface.WATER || surface == Surface.BUILT || surface == Surface.ROAD) return -1;
                if (surface == Surface.TREE) trees++;
                int h = t.height(x, z);
                low = Math.min(low, h);
                high = Math.max(high, h);
            }
        int range = high - low;
        if (range > s.maxSlope()) return -1;
        double flat = 1 - range / (double) (s.maxSlope() + 1);
        int roads = 0;
        for (int x = r.minX() - 1; x <= r.maxX() + 1; x++)
            for (int z = r.minZ() - 1; z <= r.maxZ() + 1; z++)
                if ((x < r.minX() || x > r.maxX() || z < r.minZ() || z > r.maxZ()) && t.at(x, z) == Surface.ROAD) roads++;
        double road = Math.min(1, roads / (double) Math.max(r.width(), r.length()));
        double treeShare = trees / (double) (r.width() * r.length());
        return 0.55 * flat + 0.35 * road + 0.10 * (1 - treeShare);
    }

    /** Whether two rectangles touch or come closer than {@code gap} columns. */
    static boolean near(AutoGrid.Rect a, AutoGrid.Rect b, int gap) {
        return a.minX() - gap <= b.maxX() && a.maxX() + gap >= b.minX() && a.minZ() - gap <= b.maxZ() && a.maxZ() + gap >= b.minZ();
    }

    static List<Proposal> detect(Terrain t, Settings s) {
        List<Proposal> chosen = new ArrayList<>();
        for (Proposal building : buildings(t, s)) {
            if (chosen.size() >= s.limit()) return chosen;
            if (chosen.stream().noneMatch(p -> near(p.rect(), building.rect(), 1))) chosen.add(building);
        }
        int size = s.size();
        if (size < 1 || size > t.width() || size > t.length()) return chosen;
        int step = Math.max(1, size / 4);
        List<Proposal> candidates = new ArrayList<>();
        for (int dz = 0; dz + size <= t.length(); dz += step)
            for (int dx = 0; dx + size <= t.width(); dx += step) {
                AutoGrid.Rect r = new AutoGrid.Rect(t.originX() + dx, t.originZ() + dz, t.originX() + dx + size - 1, t.originZ() + dz + size - 1);
                double score = score(t, r, s);
                if (score > 0) candidates.add(new Proposal(r, Kind.EMPTY, Math.round(score * 1000) / 1000.0));
            }
        candidates.sort(Comparator.comparingDouble(Proposal::score).reversed()
                .thenComparingInt(p -> p.rect().minZ()).thenComparingInt(p -> p.rect().minX()));
        for (Proposal candidate : candidates) {
            if (chosen.size() >= s.limit()) break;
            if (chosen.stream().noneMatch(p -> near(p.rect(), candidate.rect(), 1))) chosen.add(candidate);
        }
        return chosen;
    }

    /** Every connected group of built columns (also diagonal) as a plot with margin; roads stay outside. */
    private static List<Proposal> buildings(Terrain t, Settings s) {
        boolean[] seen = new boolean[t.width() * t.length()];
        List<Proposal> out = new ArrayList<>();
        for (int i = 0; i < seen.length; i++) {
            if (seen[i] || t.surfaces()[i] != Surface.BUILT) continue;
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(i);
            seen[i] = true;
            while (!queue.isEmpty()) {
                int at = queue.poll(), dx = at % t.width(), dz = at / t.width();
                minX = Math.min(minX, dx); maxX = Math.max(maxX, dx); minZ = Math.min(minZ, dz); maxZ = Math.max(maxZ, dz);
                for (int ox = -1; ox <= 1; ox++)
                    for (int oz = -1; oz <= 1; oz++) {
                        int nx = dx + ox, nz = dz + oz;
                        if (nx < 0 || nz < 0 || nx >= t.width() || nz >= t.length()) continue;
                        int next = nz * t.width() + nx;
                        if (!seen[next] && t.surfaces()[next] == Surface.BUILT) { seen[next] = true; queue.add(next); }
                    }
            }
            int w = maxX - minX + 1, l = maxZ - minZ + 1;
            if (Math.min(w, l) < s.minBuilding() || Math.max(w, l) > s.maxBuilding()) continue;
            AutoGrid.Rect core = new AutoGrid.Rect(t.originX() + minX, t.originZ() + minZ, t.originX() + maxX, t.originZ() + maxZ);
            AutoGrid.Rect plot = withMargin(t, core, s.margin());
            if (plot != null) out.add(new Proposal(plot, Kind.BUILDING, 1.0));
        }
        return out;
    }

    /** The building's box grown by {@code margin} inside the area; each side is pulled back while a road lies on it. */
    private static AutoGrid.Rect withMargin(Terrain t, AutoGrid.Rect core, int margin) {
        int minX = Math.max(t.originX(), core.minX() - margin), maxX = Math.min(t.originX() + t.width() - 1, core.maxX() + margin);
        int minZ = Math.max(t.originZ(), core.minZ() - margin), maxZ = Math.min(t.originZ() + t.length() - 1, core.maxZ() + margin);
        while (true) {
            if (blocked(t, minX, minZ, maxX, maxZ) == 0) return new AutoGrid.Rect(minX, minZ, maxX, maxZ);
            // pull back the side with the most road on it (a road along one side must not cost the other sides)
            int west = minX < core.minX() ? blocked(t, minX, minZ, minX, maxZ) : 0, east = maxX > core.maxX() ? blocked(t, maxX, minZ, maxX, maxZ) : 0;
            int north = minZ < core.minZ() ? blocked(t, minX, minZ, maxX, minZ) : 0, south = maxZ > core.maxZ() ? blocked(t, minX, maxZ, maxX, maxZ) : 0;
            int most = Math.max(Math.max(west, east), Math.max(north, south));
            if (most == 0) return null;
            if (most == south) maxZ--;
            else if (most == north) minZ++;
            else if (most == east) maxX--;
            else minX++;
        }
    }

    /** Road or unknown columns in a rectangle. */
    private static int blocked(Terrain t, int minX, int minZ, int maxX, int maxZ) {
        int count = 0;
        for (int x = minX; x <= maxX; x++)
            for (int z = minZ; z <= maxZ; z++)
                if (t.at(x, z) == Surface.ROAD || t.at(x, z) == Surface.UNKNOWN) count++;
        return count;
    }
}
