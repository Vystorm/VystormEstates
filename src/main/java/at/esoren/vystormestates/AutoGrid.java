package at.esoren.vystormestates;

import java.util.ArrayList;
import java.util.List;

/**
 * The automatic plot grid ({@code /estates auto}, 1.24.0), like PlotSquared: from the smaller corner on, cells of
 * {@code plot + road} columns; each cell holds one square plot and the road behind it in both directions. Only cells
 * that fit completely are used. Road columns that touch a plot (also diagonally) are the border when the road is at
 * least two wide. Pure: the blocks are placed by {@link AutoMode}.
 */
final class AutoGrid {
    static final int MAX_PLOT = 256, MAX_ROAD = 32;

    enum Kind { NONE, PLOT, ROAD, BORDER }

    /** A ground rectangle, corners inclusive. */
    record Rect(int minX, int minZ, int maxX, int maxZ) {
        boolean contains(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
        int width() { return maxX - minX + 1; }
        int length() { return maxZ - minZ + 1; }
    }

    private final int originX, originZ, plot, road, cellsX, cellsZ;

    private AutoGrid(int originX, int originZ, int plot, int road, int cellsX, int cellsZ) {
        this.originX = originX; this.originZ = originZ; this.plot = plot; this.road = road; this.cellsX = cellsX; this.cellsZ = cellsZ;
    }

    static AutoGrid layout(int x1, int z1, int x2, int z2, int plotSize, int roadWidth) {
        if (plotSize < 1 || plotSize > MAX_PLOT) throw new IllegalArgumentException("plot size 1.." + MAX_PLOT);
        if (roadWidth < 0 || roadWidth > MAX_ROAD) throw new IllegalArgumentException("road width 0.." + MAX_ROAD);
        int minX = Math.min(x1, x2), minZ = Math.min(z1, z2);
        long width = (long) Math.max(x1, x2) - minX + 1, length = (long) Math.max(z1, z2) - minZ + 1;
        int cell = plotSize + roadWidth;
        // the last cell needs no road behind it
        int cellsX = (int) Math.max(0, (width + roadWidth) / cell), cellsZ = (int) Math.max(0, (length + roadWidth) / cell);
        return new AutoGrid(minX, minZ, plotSize, roadWidth, cellsX, cellsZ);
    }

    List<Rect> plots() {
        List<Rect> out = new ArrayList<>();
        int cell = plot + road;
        for (int cz = 0; cz < cellsZ; cz++)
            for (int cx = 0; cx < cellsX; cx++) {
                int x = originX + cx * cell, z = originZ + cz * cell;
                out.add(new Rect(x, z, x + plot - 1, z + plot - 1));
            }
        return out;
    }

    /** What the column at {@code (x, z)} becomes. */
    Kind kind(int x, int z) {
        int cell = plot + road;
        long dx = (long) x - originX, dz = (long) z - originZ;
        long spanX = (long) cellsX * cell - road, spanZ = (long) cellsZ * cell - road;
        if (dx < 0 || dz < 0 || dx >= spanX || dz >= spanZ) return Kind.NONE;
        int ix = (int) (dx % cell), iz = (int) (dz % cell);
        if (ix < plot && iz < plot) return Kind.PLOT;
        if (road < 2) return Kind.ROAD;
        for (int ox = -1; ox <= 1; ox++)
            for (int oz = -1; oz <= 1; oz++)
                if ((ox != 0 || oz != 0) && plot(x + ox, z + oz)) return Kind.BORDER;
        return Kind.ROAD;
    }

    private boolean plot(int x, int z) {
        int cell = plot + road;
        long dx = (long) x - originX, dz = (long) z - originZ;
        if (dx < 0 || dz < 0 || dx >= (long) cellsX * cell - road || dz >= (long) cellsZ * cell - road) return false;
        return dx % cell < plot && dz % cell < plot;
    }

    /** Columns that become road or border. */
    long roadColumns() {
        if (cellsX == 0 || cellsZ == 0) return 0;
        int cell = plot + road;
        long spanX = (long) cellsX * cell - road, spanZ = (long) cellsZ * cell - road;
        return spanX * spanZ - (long) cellsX * cellsZ * plot * plot;
    }

    /** The whole laid-out area (empty when nothing fits). */
    Rect span() {
        int cell = plot + road;
        return new Rect(originX, originZ, originX + cellsX * cell - road - 1, originZ + cellsZ * cell - road - 1);
    }

    boolean empty() { return cellsX == 0 || cellsZ == 0; }
}
