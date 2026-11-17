package at.esoren.vystormestates;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

/**
 * The look of a plot at one moment (snapshots/&lt;plot&gt;.bin, palette + indices, gzip). Restoring puts every block back,
 * a limited number per tick, so freed plots return to their original state without lag.
 */
final class PlotSnapshot {
    /** Box size in blocks, row order x, then z, then y. */
    record Data(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, List<String> palette, int[] blocks) {}

    private final Path folder;

    private final Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files;

    PlotSnapshot(Path folder, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files) { this.folder = folder; this.files = files; }

    Path file(String plot) { return folder.resolve(plot + ".bin"); }

    boolean exists(String plot) { return Files.exists(file(plot)); }

    /** Reads the plot's blocks from the world (server thread). Refuses boxes above {@code maxBlocks}. */
    static Data capture(World world, Plot plot, long maxBlocks) {
        int minY = Math.max(plot.minY, world.getMinHeight()), maxY = Math.min(plot.maxY, world.getMaxHeight() - 1);
        long sxLong = (long) plot.maxX - plot.minX + 1, syLong = (long) maxY - minY + 1, szLong = (long) plot.maxZ - plot.minZ + 1;
        int volume = volume(sxLong, syLong, szLong);
        int sx = (int) sxLong, sy = (int) syLong, sz = (int) szLong;
        if (volume > maxBlocks) throw new IllegalArgumentException(volume + " blocks > " + maxBlocks);
        Map<String, Integer> index = new HashMap<>();
        List<String> palette = new ArrayList<>();
        int[] blocks = new int[(int) volume];
        int i = 0;
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) {
            String data = world.getBlockAt(plot.minX + x, minY + y, plot.minZ + z).getBlockData().getAsString();
            Integer id = index.get(data);
            if (id == null) { id = palette.size(); palette.add(data); index.put(data, id); }
            blocks[i++] = id;
        }
        return new Data(plot.minX, minY, plot.minZ, sx, sy, sz, palette, blocks);
    }

    private static int volume(long sx, long sy, long sz) {
        if (sx <= 0 || sy <= 0 || sz <= 0 || sx > Integer.MAX_VALUE || sy > Integer.MAX_VALUE || sz > Integer.MAX_VALUE
                || sx * sy > Integer.MAX_VALUE || sx * sy * sz > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid snapshot dimensions");
        return (int) (sx * sy * sz);
    }

    void save(String plot, Data data) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(1);
            out.writeInt(data.minX()); out.writeInt(data.minY()); out.writeInt(data.minZ());
            out.writeInt(data.sizeX()); out.writeInt(data.sizeY()); out.writeInt(data.sizeZ());
            out.writeInt(data.palette().size());
            for (String entry : data.palette()) out.writeUTF(entry);
            for (int block : data.blocks()) out.writeInt(block);
        }
        Files.createDirectories(folder);
        files.write(file(plot), bytes.toByteArray());
    }

    Data load(String plot) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file(plot))))) {
            if (in.readInt() != 1) throw new IOException("Unknown snapshot version");
            int minX = in.readInt(), minY = in.readInt(), minZ = in.readInt();
            int sx = in.readInt(), sy = in.readInt(), sz = in.readInt();
            int volume;
            try { volume = volume(sx, sy, sz); }
            catch (IllegalArgumentException invalid) { throw new IOException(invalid.getMessage(), invalid); }
            if ((long) minX + sx - 1 > Integer.MAX_VALUE || (long) minY + sy - 1 > Integer.MAX_VALUE
                    || (long) minZ + sz - 1 > Integer.MAX_VALUE) throw new IOException("Snapshot coordinates overflow");
            int paletteSize = in.readInt();
            if (paletteSize <= 0 || paletteSize > volume) throw new IOException("Invalid snapshot palette size");
            List<String> palette = new ArrayList<>();
            for (int i = 0; i < paletteSize; i++) palette.add(in.readUTF());
            // Do not allocate from an untrusted header before the corresponding block data was read.
            List<int[]> chunks = new ArrayList<>();
            for (int read = 0; read < volume;) {
                int[] chunk = new int[Math.min(8192, volume - read)];
                for (int i = 0; i < chunk.length; i++) {
                    int id = in.readInt();
                    if (id < 0 || id >= paletteSize) throw new IOException("Invalid snapshot palette index");
                    chunk[i] = id;
                }
                chunks.add(chunk);
                read += chunk.length;
            }
            int[] blocks = new int[volume];
            int offset = 0;
            for (int[] chunk : chunks) { System.arraycopy(chunk, 0, blocks, offset, chunk.length); offset += chunk.length; }
            return new Data(minX, minY, minZ, sx, sy, sz, palette, blocks);
        }
    }

    /** A running restore: call {@link #step} every tick until it returns true. */
    static final class Restore {
        private final World world;
        private final Data data;
        private final BlockData[] parsed;
        private final java.util.function.Predicate<org.bukkit.block.Block> allowed;
        private int next;

        Restore(World world, Data data) {
            this(world, data, block -> true);
        }

        Restore(World world, Data data, java.util.function.Predicate<org.bukkit.block.Block> allowed) {
            this.world = world;
            this.data = data;
            this.allowed = allowed;
            this.parsed = new BlockData[data.palette().size()];
            for (int i = 0; i < parsed.length; i++) {
                try { parsed[i] = Bukkit.createBlockData(data.palette().get(i)); } catch (IllegalArgumentException unknown) { parsed[i] = null; }
            }
        }

        boolean step(int budget) {
            if (Bukkit.getWorld(world.getName()) != world) return true;
            int end = Math.min(data.blocks().length, next + budget);
            int layer = data.sizeX() * data.sizeZ();
            for (; next < end; next++) {
                BlockData wanted = parsed[data.blocks()[next]];
                if (wanted == null) continue;
                int y = next / layer, rest = next % layer, z = rest / data.sizeX(), x = rest % data.sizeX();
                if (data.minY() + y < world.getMinHeight() || data.minY() + y >= world.getMaxHeight()) continue;
                var block = world.getBlockAt(data.minX() + x, data.minY() + y, data.minZ() + z);
                if (!allowed.test(block)) continue;
                if (!block.getBlockData().equals(wanted)) block.setBlockData(wanted, false);
            }
            return next >= data.blocks().length;
        }
    }
}
