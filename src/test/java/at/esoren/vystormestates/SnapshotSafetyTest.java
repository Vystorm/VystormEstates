package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.*;
import java.nio.file.*;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SnapshotSafetyTest {
    @TempDir Path folder;

    private PlotSnapshot snapshot(int sx, int sy, int sz, int palette, int block) throws Exception {
        PlotSnapshot snapshots = new PlotSnapshot(folder, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        try (var out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(snapshots.file("shop"))))) {
            out.writeInt(1);
            out.writeInt(0); out.writeInt(0); out.writeInt(0);
            out.writeInt(sx); out.writeInt(sy); out.writeInt(sz); out.writeInt(palette);
            if (palette > 0) out.writeUTF("minecraft:stone");
            out.writeInt(block);
        }
        return snapshots;
    }

    @Test void versionTwoPreservesSignSidesAndPhysicalContainerPositions() throws Exception {
        PlotSnapshot snapshots = new PlotSnapshot(folder, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        var signs = java.util.Map.of(0, List.of("front", "", "", "", "back", "", "", ""));
        var chests = java.util.Set.of(1);
        snapshots.save("shop", new PlotSnapshot.Data(0, 0, 0, 2, 1, 1, List.of("sign", "chest"), new int[]{0, 1}, signs, chests));
        var loaded = snapshots.load("shop");
        assertEquals(signs, loaded.signs());
        assertEquals(chests, loaded.containers());
    }

    @Test void negativeDimensionsAreReportedAsUnreadable() throws Exception {
        PlotSnapshot snapshots = snapshot(-1, 1, 1, 1, 0);
        assertThrows(IOException.class, () -> snapshots.load("shop"));
    }

    @Test void overflowingDimensionsCannotBecomeAnEmptyRestore() throws Exception {
        PlotSnapshot snapshots = snapshot(65536, 65536, 1, 1, 0);
        assertThrows(IOException.class, () -> snapshots.load("shop"));
    }

    @Test void negativePaletteIsReportedAsUnreadable() throws Exception {
        PlotSnapshot snapshots = snapshot(1, 1, 1, -1, 0);
        assertThrows(IOException.class, () -> snapshots.load("shop"));
    }

    @Test void invalidPaletteIndexIsRejectedBeforeRestoration() throws Exception {
        PlotSnapshot snapshots = snapshot(1, 1, 1, 1, 5);
        assertThrows(IOException.class, () -> snapshots.load("shop"));
    }

    @Test void captureOutsideWorldHeightIsRefusedCleanly() {
        World world = mock(World.class);
        when(world.getMinHeight()).thenReturn(0); when(world.getMaxHeight()).thenReturn(256);
        Plot plot = new Plot("shop", "world", 0, 300, 0, 1, 310, 1, Plot.Mode.BUY, 0, 1000, 10000);
        assertThrows(IllegalArgumentException.class, () -> PlotSnapshot.capture(world, plot, 500000));
    }

    /** A world whose block at (x, y, z) reads "b<x>,<y>,<z>"; only chunk copies are answered, never world.getBlockAt. */
    private static World chunkWorld() {
        World world = mock(World.class);
        when(world.getMinHeight()).thenReturn(-64); when(world.getMaxHeight()).thenReturn(320);
        when(world.getChunkAt(anyInt(), anyInt())).thenAnswer(call -> {
            int cx = call.getArgument(0), cz = call.getArgument(1);
            org.bukkit.ChunkSnapshot copy = mock(org.bukkit.ChunkSnapshot.class);
            when(copy.getX()).thenReturn(cx); when(copy.getZ()).thenReturn(cz);
            when(copy.getBlockData(anyInt(), anyInt(), anyInt())).thenAnswer(read -> {
                int lx = read.getArgument(0), y = read.getArgument(1), lz = read.getArgument(2);
                org.bukkit.block.data.BlockData data = mock(org.bukkit.block.data.BlockData.class);
                when(data.getAsString()).thenReturn("b" + ((cx << 4) + lx) + "," + y + "," + ((cz << 4) + lz));
                return data;
            });
            org.bukkit.Chunk chunk = mock(org.bukkit.Chunk.class);
            when(chunk.getTileEntities()).thenReturn(new org.bukkit.block.BlockState[0]);
            when(chunk.getEntities()).thenReturn(new org.bukkit.entity.Entity[0]);
            when(chunk.getChunkSnapshot(false, false, false)).thenReturn(copy);
            return chunk;
        });
        return world;
    }

    @Test void givenAPlotAcrossChunksWhenCapturedInStepsThenEveryBlockIsInItsPlaceAndTheWorldIsNotReadBlockByBlock() {
        World world = chunkWorld();
        Plot plot = new Plot("shop", "world", 14, 70, -2, 17, 71, 1, Plot.Mode.BUY, 0, 1000, 10000); // chunks x 0..1, z -1..0
        PlotSnapshot.Capture capture = PlotSnapshot.Capture.of(world, plot, 500000);
        List<org.bukkit.ChunkSnapshot> first = capture.copy(1);
        assertEquals(1, first.size(), "a step copies no more chunks than asked");
        assertFalse(capture.copied());
        List<org.bukkit.ChunkSnapshot> rest = capture.copy(16);
        assertEquals(3, rest.size());
        assertTrue(capture.copied());
        assertTrue(capture.copy(16).isEmpty());
        for (var chunk : first) capture.read(chunk);
        for (var chunk : rest) capture.read(chunk);
        PlotSnapshot.Data data = capture.data();
        assertEquals(4 * 2 * 4, data.blocks().length);
        int i = 0;
        for (int y = 0; y < 2; y++) for (int z = 0; z < 4; z++) for (int x = 0; x < 4; x++)
            assertEquals("b" + (14 + x) + "," + (70 + y) + "," + (-2 + z), data.palette().get(data.blocks()[i++]), "row order x, then z, then y");
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());

        PlotSnapshot.Data once = PlotSnapshot.capture(world, plot, 500000);
        for (int b = 0; b < data.blocks().length; b++)
            assertEquals(data.palette().get(data.blocks()[b]), once.palette().get(once.blocks()[b]), "one-go capture gives the same blocks");
    }

    @Test void unloadedWorldStopsRestorationWithoutAccessingBlocks() {
        World world = mock(World.class); when(world.getName()).thenReturn("world");
        var data = new PlotSnapshot.Data(0, 0, 0, 1, 1, 1, List.of("minecraft:stone"), new int[]{0});
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createBlockData("minecraft:stone")).thenReturn(mock(org.bukkit.block.data.BlockData.class));
            PlotSnapshot.Restore restore = new PlotSnapshot.Restore(world, data);
            assertTrue(restore.step(100));
            verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        }
    }

    @Test void restorationSkipsBlocksOutsideTheCurrentWorldHeight() {
        World world = mock(World.class); when(world.getName()).thenReturn("world");
        when(world.getMinHeight()).thenReturn(0); when(world.getMaxHeight()).thenReturn(256);
        var data = new PlotSnapshot.Data(0, -64, 0, 1, 1, 1, List.of("minecraft:stone"), new int[]{0});
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            bukkit.when(() -> Bukkit.createBlockData("minecraft:stone")).thenReturn(mock(org.bukkit.block.data.BlockData.class));
            assertTrue(new PlotSnapshot.Restore(world, data).step(100));
            verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        }
    }
}
