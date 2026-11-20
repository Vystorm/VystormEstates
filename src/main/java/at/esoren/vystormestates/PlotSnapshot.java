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
import org.bukkit.ChunkSnapshot;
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

    /** Reads the plot's blocks from the world in one go (server thread). Refuses boxes above {@code maxBlocks}. */
    static Data capture(World world, Plot plot, long maxBlocks) {
        Capture capture = Capture.of(world, plot, maxBlocks);
        while (!capture.copied()) for (ChunkSnapshot chunk : capture.copy(Integer.MAX_VALUE)) capture.read(chunk);
        return capture.data();
    }

    /**
     * A snapshot taken in steps (1.19.2): {@link #copy} copies a few of the plot's chunks per tick on the server thread
     * (a cheap copy of the chunk's block palettes), {@link #read} puts their blocks into the box on one other thread,
     * in the order the copies were taken, and {@link #data} gives the result after the last chunk was read. Before
     * 1.19.2 all blocks were read and turned into text on the server thread in one tick.
     */
    static final class Capture {
        private final World world;
        private final int minX, minY, minZ, sx, sy, sz;
        private final int[] chunkX, chunkZ;
        private int nextChunk;
        private final Map<String, Integer> index = new HashMap<>();
        private final List<String> palette = new ArrayList<>();
        private final int[] blocks;

        private Capture(World world, int minX, int minY, int minZ, int sx, int sy, int sz) {
            this.world = world;
            this.minX = minX; this.minY = minY; this.minZ = minZ; this.sx = sx; this.sy = sy; this.sz = sz;
            int c0x = minX >> 4, c1x = (minX + sx - 1) >> 4, c0z = minZ >> 4, c1z = (minZ + sz - 1) >> 4;
            int count = (c1x - c0x + 1) * (c1z - c0z + 1);
            chunkX = new int[count]; chunkZ = new int[count];
            int i = 0;
            for (int cz = c0z; cz <= c1z; cz++) for (int cx = c0x; cx <= c1x; cx++) { chunkX[i] = cx; chunkZ[i++] = cz; }
            blocks = new int[sx * sy * sz];
        }

        /** Checks the size (server thread). Refuses boxes above {@code maxBlocks} and outside the world height. */
        static Capture of(World world, Plot plot, long maxBlocks) {
            int minY = Math.max(plot.minY, world.getMinHeight()), maxY = Math.min(plot.maxY, world.getMaxHeight() - 1);
            long sxLong = (long) plot.maxX - plot.minX + 1, syLong = (long) maxY - minY + 1, szLong = (long) plot.maxZ - plot.minZ + 1;
            int volume = volume(sxLong, syLong, szLong);
            if (volume > maxBlocks) throw new IllegalArgumentException(volume + " blocks > " + maxBlocks);
            return new Capture(world, plot.minX, minY, plot.minZ, (int) sxLong, (int) syLong, (int) szLong);
        }

        World world() { return world; }

        /** Server thread: copies up to {@code chunks} of the plot's chunks that were not copied yet (loads them if needed). */
        List<ChunkSnapshot> copy(int chunks) {
            List<ChunkSnapshot> out = new ArrayList<>();
            while (nextChunk < chunkX.length && out.size() < chunks) {
                out.add(world.getChunkAt(chunkX[nextChunk], chunkZ[nextChunk]).getChunkSnapshot(false, false, false));
                nextChunk++;
            }
            return out;
        }

        /** Whether every chunk was copied (server thread). */
        boolean copied() { return nextChunk >= chunkX.length; }

        /** Puts the blocks of one copied chunk into the box; one thread at a time, in copy order. */
        void read(ChunkSnapshot chunk) {
            int baseX = chunk.getX() << 4, baseZ = chunk.getZ() << 4;
            int x0 = Math.max(minX, baseX), x1 = Math.min(minX + sx - 1, baseX + 15);
            int z0 = Math.max(minZ, baseZ), z1 = Math.min(minZ + sz - 1, baseZ + 15);
            for (int y = 0; y < sy; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
                String data = chunk.getBlockData(x - baseX, minY + y, z - baseZ).getAsString();
                Integer id = index.get(data);
                if (id == null) { id = palette.size(); palette.add(data); index.put(data, id); }
                blocks[(y * sz + (z - minZ)) * sx + (x - minX)] = id;
            }
        }

        /** The box after the last {@link #read}, on the reading thread. */
        Data data() { return new Data(minX, minY, minZ, sx, sy, sz, List.copyOf(palette), blocks); }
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
