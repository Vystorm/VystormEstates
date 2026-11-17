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
