package at.esoren.vystormestates;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.compat.dialog.DialogInterface;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandContext;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.permissions.PermissionAttachmentInfo;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core._uiMethods.admin.AdminAction;
import Vystorm.vystorm_core._uiMethods.admin.AdminModule;
import org.bukkit.plugin.java.JavaPlugin;

/** Plot snapshots of {@link EstatesPlugin}: freeing a plot, taking a snapshot and restoring it step by step. Server thread only unless a method says otherwise. */
final class EstatesSnapshots {
    private final EstatesPlugin ep;

    EstatesSnapshots(EstatesPlugin ep) { this.ep = ep; }

    /** Owner gone: clear, update signs and, if a snapshot exists and restoring is on, put the plot back as it was. */
    void free(Plot plot) {
        UUID previous = plot.owner;
        plot.clearOwner();
        if (EstatesPlugin.restoreOnFree(ep) && EstatesPlugin.snapshots(ep).exists(EstatesPlugin.snapshotKey(ep, plot))) {
            plot.announceAfterRestore = true;
            restore(plot, null);
        } else ep.announceAvailable(plot, plot.price, false, previous);
        EstatesPlugin.updateSigns(ep, plot);
    }

    void restore(Plot plot, CommandSender report) {
        if (!plot.pendingRestore) {
            plot.pendingRestore = true;
            try { EstatesPlugin.plots(ep).saveConfirmed(); }
            catch (IOException failure) {
                ep.getLogger().log(Level.SEVERE, "Could not persist pending rebuild " + plot.name, failure);
                if (report != null) EstatesPlugin.lang(ep).send(report, "failed");
                return;
            }
        }
        if (report != null) {
            EstatesPlugin.restoreReports(ep).put(plot.name, report);
            EstatesPlugin.lang(ep).send(report, "restoring", "name", plot.name);
        }
        World world = Bukkit.getWorld(plot.world);
        if (world == null) {
            if (report != null) EstatesPlugin.lang(ep).send(report, "restore-wait", "name", plot.name);
            return;
        }
        try {
            PlotSnapshot.Restore job = new PlotSnapshot.Restore(world, EstatesPlugin.snapshots(ep).load(EstatesPlugin.snapshotKey(ep, plot)), block ->
                    EstatesPlugin.plots(ep).at(plot.world, block.getX(), block.getY(), block.getZ()) == plot);
            PlotSnapshot.Restore previous = EstatesPlugin.restoring(ep).put(plot.name.toLowerCase(Locale.ROOT), job);
            if (previous != null) EstatesPlugin.restores(ep).remove(previous);
            EstatesPlugin.restores(ep).add(job);

        } catch (IOException failure) {
            ep.getLogger().log(Level.WARNING, "Could not load snapshot of plot " + plot.name, failure);
            CommandSender recipient = EstatesPlugin.restoreReports(ep).remove(plot.name);
            if (recipient != null) EstatesPlugin.lang(ep).send(recipient, "failed");
        }
    }

    /**
     * {@code /estates snapshot}: copies the plot's chunks a few per tick on the server thread; reading the blocks,
     * packing and writing the file happen on the snapshot thread, and the reply comes back on the server thread.
     */
    void takeSnapshot(String name, String storageKey, PlotSnapshot.Capture capture, CommandSender sender) {
        EstatesPlugin.lang(ep).send(sender, "snapshot-queued", "name", name);
        if (EstatesPlugin.snapshotWriter(ep) == null) EstatesPlugin.snapshotWriter(ep, java.util.concurrent.Executors.newSingleThreadExecutor(job -> {
            Thread thread = new Thread(job, "VystormEstates snapshots");
            thread.setDaemon(true);
            return thread;
        }));
        java.util.concurrent.ExecutorService writer = EstatesPlugin.snapshotWriter(ep);
        boolean[] failed = {false};
        org.bukkit.scheduler.BukkitTask[] task = new org.bukkit.scheduler.BukkitTask[1];
        // Folia: the global clock hands one chunk at a time to the thread of its region; on Paper several per tick here
        boolean folia = Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded();
        java.util.concurrent.atomic.AtomicLong busySince = new java.util.concurrent.atomic.AtomicLong();
        task[0] = EstatesPlugin.tasks(ep).timer(1L, 1L, () -> {
            if (Bukkit.getWorld(capture.world().getName()) != capture.world()) { task[0].cancel(); EstatesPlugin.lang(ep).send(sender, "failed"); return; }
            if (!folia) { copySnapshotStep(name, storageKey, capture, sender, writer, failed, task[0], EstatesPlugin.SNAPSHOT_CHUNKS_PER_TICK); return; }
            if (busySince.get() != 0) return;
            int[] next = capture.nextChunk();
            if (next == null) return;
            busySince.set(System.currentTimeMillis());
            EstatesPlugin.tasks(ep).region(capture.world(), next[0], next[1], () -> {
                try { copySnapshotStep(name, storageKey, capture, sender, writer, failed, task[0], 1); }
                finally { busySince.set(0); }
            });
        });
    }

    /** Copies the next {@code perStep} chunks of a snapshot (on the thread that owns them) and hands them to the writer. */
    private void copySnapshotStep(String name, String storageKey, PlotSnapshot.Capture capture, CommandSender sender,
                                  java.util.concurrent.ExecutorService writer, boolean[] failed, org.bukkit.scheduler.BukkitTask task, int perStep) {
        {
            List<org.bukkit.ChunkSnapshot> chunks;
            try { chunks = capture.copy(perStep); }
            catch (RuntimeException failure) {
                task.cancel();
                ep.getLogger().log(Level.WARNING, "Could not capture " + name, failure);
                EstatesPlugin.lang(ep).send(sender, "failed");
                return;
            }
            boolean last = capture.copied();
            if (last) task.cancel();
            try {
                writer.execute(() -> {
                    try { if (!failed[0]) for (var chunk : chunks) capture.read(chunk); }
                    catch (RuntimeException failure) {
                        failed[0] = true;
                        ep.getLogger().log(Level.WARNING, "Could not read the blocks of " + name, failure);
                    }
                    if (!last) return;
                    if (failed[0]) { ep.onServerThread(() -> EstatesPlugin.lang(ep).send(sender, "failed")); return; }
                    if (capture.omissions == 0) { writeSnapshot(name, storageKey, capture, sender); return; }
                    ep.onServerThread(() -> {
                        Runnable save = () -> {
                            Plot current = ep.plotNamed(name);
                            if (current != null && current.id.toString().equals(storageKey) && sender.hasPermission("vystormestates.admin")
                                    && EstatesPlugin.enabled(ep, Feature.SNAPSHOTS) && !EstatesPlugin.storageBlocked(ep, sender))
                                writer.execute(() -> writeSnapshot(name, storageKey, capture, sender));
                        };
                        if (sender instanceof Player player)
                            EstatesPlugin.nextTick(ep, player, () -> ep.confirm(player, "qol-admin", "snapshot-omissions", save, "name", name, "count", capture.omissions));
                        else {
                            EstatesPlugin.lang(ep).send(sender, "snapshot-omissions", "name", name, "count", capture.omissions);
                            save.run();
                        }
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException stopping) { task.cancel(); }
        }
    }

    private void writeSnapshot(String name, String storageKey, PlotSnapshot.Capture capture, CommandSender sender) {
        try {
            PlotSnapshot.Data data = capture.data();
            EstatesPlugin.snapshots(ep).save(storageKey, data);
            ep.onServerThread(() -> EstatesPlugin.lang(ep).send(sender, "snapshot-saved", "name", name, "blocks", Integer.toString(data.blocks().length), "kinds", Integer.toString(data.palette().size())));
        } catch (IOException | RuntimeException failure) {
            ep.getLogger().log(Level.WARNING, "Could not save snapshot of " + name, failure);
            ep.onServerThread(() -> EstatesPlugin.lang(ep).send(sender, "failed"));
        }
    }

    void restoreStep() {
        if (EstatesPlugin.storageProblem(ep) != null || EstatesPlugin.restores(ep).isEmpty() || !EstatesPlugin.enabled(ep, Feature.SNAPSHOTS)) return; // a running restore pauses while snapshots are off
        PlotSnapshot.Restore job = EstatesPlugin.restores(ep).peekFirst();
        if (job == null) return;
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) {
            // Folia: the global clock hands the next blocks to the thread of their region; one step at a time
            if (EstatesPlugin.restoreBusy(ep).get() != 0) return;
            Location next = job.worldAvailable() ? job.nextLocation() : null;
            if (next == null) { finishRestore(job, !job.worldAvailable()); return; }
            EstatesPlugin.restoreBusy(ep).set(System.currentTimeMillis());
            EstatesPlugin.tasks(ep).region(next, () -> {
                boolean done, failed = false;
                try { done = job.step(EstatesPlugin.restoreBlocksPerTick(ep), EstatesPlugin::owns); }
                catch (RuntimeException failure) {
                    ep.getLogger().log(Level.WARNING, "Rebuild interrupted, will retry", failure);
                    done = failed = true;
                }
                EstatesPlugin.restoreBusy(ep).set(0);
                if (done) { boolean unloaded = failed; ep.onServerThread(() -> finishRestore(job, unloaded)); }
            });
            return;
        }
        boolean unloaded = !job.worldAvailable();
        try {
            if (!unloaded && !job.step(EstatesPlugin.restoreBlocksPerTick(ep))) return;
        } catch (RuntimeException failure) {
            ep.getLogger().log(Level.WARNING, "Rebuild interrupted, will retry", failure);
            unloaded = true;
        }
        finishRestore(job, unloaded);
    }

    /** A rebuild ended (or its world is gone): the plot is told, saved and its signs updated. */
    private void finishRestore(PlotSnapshot.Restore job, boolean unloaded) {
        if (EstatesPlugin.restores(ep).peekFirst() != job) return;
        EstatesPlugin.restores(ep).removeFirst();
        String name = EstatesPlugin.restoring(ep).entrySet().stream().filter(e -> e.getValue() == job).map(Map.Entry::getKey).findFirst().orElse(null);
        if (name == null) return;
        EstatesPlugin.restoring(ep).remove(name);
        Plot plot = EstatesPlugin.plots(ep).named(name);
        if (plot == null) return;
        if (unloaded) {
            CommandSender report = EstatesPlugin.restoreReports(ep).get(name);
            if (report != null) EstatesPlugin.lang(ep).send(report, "restore-wait", "name", name);
            return;
        }
        plot.pendingRestore = false;
        boolean announce = plot.announceAfterRestore;
        plot.announceAfterRestore = false;
        try { EstatesPlugin.plots(ep).saveConfirmed(); }
        catch (IOException failure) {
            plot.pendingRestore = true;
            plot.announceAfterRestore = announce;
            ep.getLogger().log(Level.SEVERE, "Could not persist completed rebuild " + name, failure);
            return;
        }
        CommandSender report = EstatesPlugin.restoreReports(ep).remove(name);
        if (report != null) EstatesPlugin.lang(ep).send(report, "restore-finished", "name", name, "skipped", job.skipped);
        EstatesPlugin.updateSigns(ep, plot);
        if (announce && !plot.owned() && (EstatesPlugin.auctions(ep) == null || !EstatesPlugin.auctions(ep).running(plot.name))) ep.announceAvailable(plot, plot.price, false, null);
    }


}
