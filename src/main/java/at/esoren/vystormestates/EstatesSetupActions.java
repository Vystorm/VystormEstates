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

/** Plot set-up of {@link EstatesPlugin}: the set-up bar, adding plots, linking signs and assigning plots. Server thread only. */
final class EstatesSetupActions {
    private final EstatesPlugin ep;

    EstatesSetupActions(EstatesPlugin ep) { this.ep = ep; }

    /** The set-up bar, hub, admin menu, automatic modes, edge particles and holograms. */
    void startSetup() {
        EstatesPlugin.setupMenus(ep, new SetupMenus(ep));
        EstatesPlugin.setupMenus(ep).register();
        EstatesPlugin.looks(ep, new PlotWorldLooks(ep));
        EstatesPlugin.looks(ep).reload(ep.getConfig());
        EstatesPlugin.autoMode(ep, new AutoMode(ep));
        EstatesPlugin.setupBar(ep, new SetupBar(ep));
        EstatesPlugin.setupBar(ep).register(EstatesPlugin.core(ep).priority().stages());
        ep.getServer().getPluginManager().registerEvents(new SetupChest.Clicks(ep), ep.owner());
        // left-behind holograms: a scan of every world is not allowed on Folia (they are not saved, so only a crash leaves one)
        if (!Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) for (World world : Bukkit.getWorlds()) {
            try { EstatesPlugin.looks(ep).sweep(world); } catch (RuntimeException | LinkageError unsupported) { ep.getLogger().fine("Hologram sweep skipped: " + unsupported); }
        }
        EstatesPlugin.tasks(ep).timer(20L, 20L, EstatesPlugin.setupBar(ep)::tick);
        EstatesPlugin.tasks(ep).timer(40L, Math.clamp(ep.getConfig().getLong("edges.interval-ticks", 20L), 5L, 200L), EstatesPlugin.looks(ep)::tickEdges);
        EstatesPlugin.tasks(ep).timer(60L, 40L, EstatesPlugin.looks(ep)::tickHolograms);
    }

    String addPlot(Plot plot) { return ep.addPlot(plot, true); }

    /** Adds a new plot after the same checks as {@code /estates create}; the language key of the refusal, or null. */
    String addPlot(Plot plot, boolean saveNow) {
        if (EstatesPlugin.storageProblem(ep) != null) return "failed";
        if (!plot.name.matches("[a-z0-9_-]{1,32}")) return "bad-name";
        if (EstatesPlugin.plots(ep).nameInUse(plot.name)) return "exists";
        if (EstatesPlugin.plots(ep).overlapping(plot) != null) return "setup.overlaps";
        plot.resaleSuspended = plot.mode == Plot.Mode.RENT && !EstatesPlugin.resaleRented(ep);
        EstatesPlugin.plots(ep).add(plot);
        if (saveNow) ep.save();
        return null;
    }

    /** Links a sign block to a plot and writes it, like an admin's {@code [estate]} sign. */
    void linkSign(Plot plot, Block block) {
        Plot.SignAt at = EstatesBlocks.signAt(block);
        if (EstatesPlugin.plots(ep).bySign(at) == null && block.getState() instanceof Sign sign && sign.isWaxed()) EstatesPlugin.plots(ep).previouslyWaxed.add(at);
        EstatesPlugin.plots(ep).link(plot, at);
        ep.save();
        EstatesPlugin.updateSigns(ep, plot);
    }

    /** Saves a plot changed in the settings menu and writes its signs. */
    void plotChanged(Plot plot) {
        ep.save();
        EstatesPlugin.updateSigns(ep, plot);
    }

    /**
     * Deletes a plot nobody owns (undo of the set-up bar and the grid). False when it has an owner, an auction or a
     * pending rebuild; true when it is gone (also when it was already gone). {@code sender} null = no message.
     */
    boolean removeUnowned(CommandSender sender, Plot plot) {
        if (EstatesPlugin.plots(ep).named(plot.name) != plot) return true;
        if (plot.owned() || plot.pendingRestore || EstatesPlugin.restoring(ep).containsKey(plot.name.toLowerCase(Locale.ROOT))
                || EstatesPlugin.auctions(ep) != null && EstatesPlugin.auctions(ep).running(plot.name)) return false;
        try {
            if (EstatesPlugin.snapshots(ep) != null) java.nio.file.Files.deleteIfExists(EstatesPlugin.snapshots(ep).file(plot.id.toString()));
        } catch (IOException failure) { ep.getLogger().log(Level.WARNING, "Snapshot of " + plot.name + " not deleted", failure); }
        for (Plot.SignAt sign : List.copyOf(plot.signs)) EstatesPlugin.clearSign(ep, sign);
        EstatesPlugin.plots(ep).remove(plot);
        EstatesPlugin.alerts(ep).forget(plot.name);
        ep.saveAlerts();
        ep.save();
        if (sender != null) EstatesPlugin.lang(ep).send(sender, "deleted", "name", plot.name);
        return true;
    }

    /** The settings menu's "Set owner": the typed player owns the plot from now on (rent: one period, no payment). */
    void adminAssign(Player admin, Plot plot, String name) {
        if (!admin.hasPermission("vystormestates.admin") || EstatesPlugin.plots(ep).named(plot.name) != plot) { EstatesPlugin.lang(ep).send(admin, "denied"); return; }
        OfflinePlayer target = SetupMenus.findPlayer(name);
        if (target == null || target.getName() == null) { EstatesPlugin.lang(ep).send(admin, "setup.owner-unknown", "player", name == null ? "" : name.trim()); return; }
        if (plot.pendingRestore || EstatesPlugin.auctions(ep) != null && EstatesPlugin.auctions(ep).running(plot.name)) { EstatesPlugin.lang(ep).send(admin, "restoring", "name", plot.name); return; }
        if (plot.owned()) plot.handOver(target.getUniqueId(), target.getName());
        else {
            plot.owner = target.getUniqueId();
            plot.ownerName = target.getName();
            plot.members.clear();
            plot.guests.clear();
            plot.roles.clear();
            plot.acceptedRent = plot.price;
            plot.recordPayment(plot.mode == Plot.Mode.RENT ? System.currentTimeMillis() + plot.period : 0, 0);
        }
        ep.plotChanged(plot);
        EstatesPlugin.lang(ep).send(admin, "setup.owner-set", "player", target.getName(), "name", plot.name);
    }
}
