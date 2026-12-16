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
    record Data(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, List<String> palette, int[] blocks,
                Map<Integer, List<String>> signs, java.util.Set<Integer> containers) {
        Data(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, List<String> palette, int[] blocks) {
            this(minX, minY, minZ, sizeX, sizeY, sizeZ, palette, blocks, Map.of(), java.util.Set.of());
        }
    }

    private final Path folder;

    private final Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files;

    PlotSnapshot(Path folder, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files) { this.folder = folder; this.files = files; }

    Path file(String plot) {
        Path name = Path.of(plot + ".bin");
        if (name.getNameCount() != 1 || name.getRoot() != null) throw new IllegalArgumentException("Invalid snapshot name");
        return folder.resolve(name);
    }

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
        private final Map<Integer, List<String>> signs = new HashMap<>();
        private final java.util.Set<Integer> containers = new java.util.HashSet<>();
        int omissions;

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
                org.bukkit.Chunk chunk = world.getChunkAt(chunkX[nextChunk], chunkZ[nextChunk]);
                out.add(chunk.getChunkSnapshot(false, false, false));
                for (var state : chunk.getTileEntities()) {
                    int index = indexOf(state.getX(), state.getY(), state.getZ());
                    if (index < 0) continue;
                    if (state instanceof org.bukkit.block.Sign sign) {
                        List<String> lines = new ArrayList<>(8);
                        for (var side : org.bukkit.block.sign.Side.values()) lines.addAll(List.of(sign.getSide(side).getLines()));
                        signs.put(index, List.copyOf(lines));
                    } else if (state instanceof org.bukkit.block.Container container) {
                        containers.add(index);
                        if (!container.getSnapshotInventory().isEmpty()) omissions++;
                    } else omissions++;
                }
                for (var entity : chunk.getEntities()) {
                    var at = entity.getLocation();
                    if ((entity instanceof org.bukkit.entity.Hanging || entity instanceof org.bukkit.entity.ArmorStand)
                            && indexOf(at.getBlockX(), at.getBlockY(), at.getBlockZ()) >= 0) omissions++;
                }
                nextChunk++;
            }
            return out;
        }

        /** Whether every chunk was copied (server thread). */
        boolean copied() { return nextChunk >= chunkX.length; }

        /** The chunk {@link #copy} reads next ({x, z}), null when all are copied; on Folia it is copied on that chunk's thread. */
        int[] nextChunk() { return copied() ? null : new int[] {chunkX[nextChunk], chunkZ[nextChunk]}; }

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
        private int indexOf(int x, int y, int z) {
            if (x < minX || y < minY || z < minZ || x - minX >= sx || y - minY >= sy || z - minZ >= sz) return -1;
            return ((y - minY) * sz + z - minZ) * sx + x - minX;
        }

        Data data() { return new Data(minX, minY, minZ, sx, sy, sz, List.copyOf(palette), blocks, Map.copyOf(signs), java.util.Set.copyOf(containers)); }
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
            out.writeInt(2);
            out.writeInt(data.minX()); out.writeInt(data.minY()); out.writeInt(data.minZ());
            out.writeInt(data.sizeX()); out.writeInt(data.sizeY()); out.writeInt(data.sizeZ());
            out.writeInt(data.palette().size());
            for (String entry : data.palette()) out.writeUTF(entry);
            for (int block : data.blocks()) out.writeInt(block);
            out.writeInt(data.signs().size());
            for (var sign : data.signs().entrySet()) {
                out.writeInt(sign.getKey());
                for (String line : sign.getValue()) out.writeUTF(line);
            }
            out.writeInt(data.containers().size());
            for (int index : data.containers()) out.writeInt(index);
        }
        Files.createDirectories(folder);
        files.write(file(plot), bytes.toByteArray());
    }

    Data load(String plot) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file(plot))))) {
            int version = in.readInt();
            if (version != 1 && version != 2) throw new IOException("Unknown snapshot version");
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
            if (version == 1) return new Data(minX, minY, minZ, sx, sy, sz, palette, blocks);
            Map<Integer, List<String>> signs = new HashMap<>();
            int count = bounded(in.readInt(), volume);
            for (int i = 0; i < count; i++) {
                int index = bounded(in.readInt(), volume - 1);
                List<String> lines = new ArrayList<>(8);
                for (int line = 0; line < 8; line++) lines.add(in.readUTF());
                signs.put(index, lines);
            }
            java.util.Set<Integer> containers = new java.util.HashSet<>();
            count = bounded(in.readInt(), volume);
            for (int i = 0; i < count; i++) containers.add(bounded(in.readInt(), volume - 1));
            return new Data(minX, minY, minZ, sx, sy, sz, palette, blocks, signs, containers);
        }
    }

    private static int bounded(int number, int max) throws IOException {
        if (number < 0 || number > max) throw new IOException("Invalid snapshot block state reference");
        return number;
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

        int skipped;
        boolean worldAvailable() { return Bukkit.getWorld(world.getName()) == world; }

        boolean step(int budget) { return step(budget, at -> true); }

        /** Where the next block of the rebuild is (Folia: its region's thread runs the next step), null when done. */
        org.bukkit.Location nextLocation() {
            if (next >= data.blocks().length) return null;
            int layer = data.sizeX() * data.sizeZ();
            int y = next / layer, rest = next % layer, z = rest / data.sizeX(), x = rest % data.sizeX();
            return new org.bukkit.Location(world, data.minX() + x, data.minY() + y, data.minZ() + z);
        }

        /**
         * Puts back up to {@code budget} blocks; stops early (not done) at the first block this thread may not touch
         * ({@code owned} false: on Folia another region's), which the next step continues on that region's thread.
         */
        boolean step(int budget, java.util.function.Predicate<org.bukkit.Location> owned) {
            if (Bukkit.getWorld(world.getName()) != world) return true;
            int end = Math.min(data.blocks().length, next + budget);
            int layer = data.sizeX() * data.sizeZ();
            for (; next < end; next++) {
                BlockData wanted = parsed[data.blocks()[next]];
                if (wanted == null) { skipped++; continue; }
                int y = next / layer, rest = next % layer, z = rest / data.sizeX(), x = rest % data.sizeX();
                if (data.minY() + y < world.getMinHeight() || data.minY() + y >= world.getMaxHeight()) continue;
                if (!owned.test(new org.bukkit.Location(world, data.minX() + x, data.minY() + y, data.minZ() + z))) return false;
                var block = world.getBlockAt(data.minX() + x, data.minY() + y, data.minZ() + z);
                if (!allowed.test(block)) continue;
                if (!block.getBlockData().equals(wanted)) block.setBlockData(wanted, false);
                if (data.containers().contains(next) && block.getState() instanceof org.bukkit.block.Container container) {
                    container.getSnapshotInventory().clear();
                    container.update(false, false);
                }
                List<String> lines = data.signs().get(next);
                if (lines != null && block.getState() instanceof org.bukkit.block.Sign sign) {
                    int index = 0;
                    for (var side : org.bukkit.block.sign.Side.values())
                        for (int line = 0; line < 4; line++) sign.getSide(side).setLine(line, lines.get(index++));
                    sign.update(false, false);
                }
            }
            return next >= data.blocks().length;
        }
    }
}
