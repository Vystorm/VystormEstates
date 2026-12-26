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

/** Plot creation and admin commands of {@link EstatesPlugin}, with the corner selections they use. Server thread only, except the selections map (synchronized). */
final class EstatesAdminActions {
    private final EstatesPlugin ep;

    EstatesAdminActions(EstatesPlugin ep) { this.ep = ep; }

    /** One corner of a selection; the selections themselves stay in {@link EstatesPlugin}. */
    record Corner(String world, int x, int y, int z) {}

    private record AdminPreview(String operation, Plot plot, UUID owner) {
        boolean current(EstatesPlugin plugin, CommandSender sender) {
            return sender.hasPermission("vystormestates.admin") && plugin.plotNamed(plot.name) == plot
                    && java.util.Objects.equals(plot.owner, owner) && EstatesPlugin.enabled(plugin, Feature.PLOTS)
                    && (!operation.equals("restore") || EstatesPlugin.enabled(plugin, Feature.SNAPSHOTS));
        }
    }

    /** The area for {@code /estates auto} and {@code detect}: the set-up bar's corners, else pos1 and pos2. */
    AutoMode.Area selectedArea(Player player) {
        PlotDraft draft = EstatesPlugin.setupBar(ep) == null ? null : EstatesPlugin.setupBar(ep).selection(player);
        if (draft != null) return new AutoMode.Area(draft.world(), draft.first().x(), draft.first().z(), draft.second().x(), draft.second().z());
        Corner[] corners = EstatesPlugin.selections(ep).get(player.getUniqueId());
        if (corners == null || corners[0] == null || corners[1] == null || !corners[0].world().equals(corners[1].world())) return null;
        return new AutoMode.Area(corners[0].world(), corners[0].x(), corners[0].z(), corners[1].x(), corners[1].z());
    }

    void adminCommand(CommandSender sender, String sub, String[] args) {
        if (EstatesPlugin.off(ep, sender, Feature.PLOTS)) return;
        if ((sub.equals("snapshot") || sub.equals("restore")) && EstatesPlugin.off(ep, sender, Feature.SNAPSHOTS)) return;
        if (List.of("delete", "reset", "restore").contains(sub)) {
            Plot plot = args.length > 1 ? EstatesPlugin.plots(ep).named(args[1]) : null;
            if (plot == null) { EstatesPlugin.lang(ep).send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
            if (sub.equals("restore") && !EstatesPlugin.snapshots(ep).exists(EstatesPlugin.snapshotKey(ep, plot))) { EstatesPlugin.lang(ep).send(sender, "no-snapshot", "name", plot.name); return; }
            AdminPreview preview = new AdminPreview(sub, plot, plot.owner);
            Object[] values = {"action", EstatesPlugin.lang(ep).plain(sender, "commands.estates.sub." + sub + ".description"), "operation", sub,
                    "name", plot.name, "world", plot.world, "owner", plot.ownerName == null ? EstatesPlugin.lang(ep).plain(sender, "free") : plot.ownerName};
            if (sender instanceof Player player) {
                ep.confirm(player, "qol-admin", "qol-admin-preview", () -> {
                    if (preview.current(ep, sender)) applyAdmin(sender, sub, args);
                    else EstatesPlugin.lang(ep).send(sender, "denied");
                }, values);
            } else if (preview.current(ep, sender)) applyAdmin(sender, sub, args);
            return;
        }
        applyAdmin(sender, sub, args);
    }

    private void applyAdmin(CommandSender sender, String sub, String[] args) {
        if (EstatesPlugin.storageBlocked(ep, sender)) return;
        switch (sub) {
            case "pos1", "pos2" -> {
                if (!(sender instanceof Player player)) { EstatesPlugin.lang(ep).send(sender, "player-only"); return; }
                Block block = player.getTargetBlockExact(6);
                Location at = block != null ? block.getLocation() : player.getLocation();
                Corner[] corners = EstatesPlugin.selections(ep).computeIfAbsent(player.getUniqueId(), ignored -> new Corner[2]);
                corners[sub.equals("pos1") ? 0 : 1] = new Corner(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
                EstatesPlugin.lang(ep).send(player, "corner-set", "corner", sub.substring(3), "x", Integer.toString(at.getBlockX()), "y", Integer.toString(at.getBlockY()), "z", Integer.toString(at.getBlockZ()));
            }
            case "create" -> create(sender, args);
            case "delete" -> {
                Plot plot = args.length > 1 ? EstatesPlugin.plots(ep).named(args[1]) : null;
                if (plot == null) { EstatesPlugin.lang(ep).send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                if (EstatesPlugin.auctions(ep) != null && EstatesPlugin.auctions(ep).running(plot.name)) {
                    if (EstatesPlugin.auctions(ep).damagedNames().contains(plot.name)) { EstatesPlugin.lang(ep).send(sender, "auction-repair", "name", plot.name); return; }
                    ep.auctionCancel(sender, plot.name);
                    if (EstatesPlugin.auctions(ep).running(plot.name)) return;
                }
                try {
                    if (EstatesPlugin.snapshots(ep) != null) {
                        java.nio.file.Files.deleteIfExists(EstatesPlugin.snapshots(ep).file(plot.id.toString()));
                        if (plot.legacySnapshot) java.nio.file.Files.deleteIfExists(EstatesPlugin.snapshots(ep).file(plot.name));
                    }
                }
                catch (IOException ex) { EstatesPlugin.lang(ep).send(sender, "failed"); return; }
                for (Plot.SignAt sign : List.copyOf(plot.signs)) EstatesPlugin.clearSign(ep, sign);
                EstatesPlugin.plots(ep).remove(plot);
                EstatesPlugin.alerts(ep).forget(plot.name);
                ep.saveAlerts();
                PlotSnapshot.Restore job = EstatesPlugin.restoring(ep).remove(plot.name.toLowerCase(Locale.ROOT));
                if (job != null) EstatesPlugin.restores(ep).remove(job);
                ep.save();
                EstatesPlugin.lang(ep).send(sender, "deleted", "name", plot.name);
            }
            case "setprice" -> {
                Plot plot = args.length > 2 ? EstatesPlugin.plots(ep).named(args[1]) : null;
                if (plot == null) { EstatesPlugin.lang(ep).send(sender, "usage-setprice"); return; }
                try {
                    double price = Double.parseDouble(args[2]);
                    if (!Double.isFinite(price) || price < 0) throw new NumberFormatException("non-finite price");
                    plot.price = price;
                } catch (NumberFormatException wrong) { EstatesPlugin.lang(ep).send(sender, "usage-setprice"); return; }
                ep.save();
                EstatesPlugin.updateSigns(ep, plot);
                EstatesPlugin.lang(ep).send(sender, "price-set", "name", plot.name, "price", ep.money(plot.price));
            }
            case "snapshot" -> {
                Plot plot = args.length > 1 ? EstatesPlugin.plots(ep).named(args[1]) : null;
                World world = plot == null ? null : Bukkit.getWorld(plot.world);
                if (plot == null || world == null) { EstatesPlugin.lang(ep).send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                PlotSnapshot.Capture capture;
                Plot bounds = plot;
                if (args.length > 2) {
                    try {
                        if (args.length != 4) throw new IllegalArgumentException();
                        int lo = Integer.parseInt(args[2]), hi = Integer.parseInt(args[3]);
                        if (lo < plot.minY || hi > plot.maxY || hi < lo) throw new IllegalArgumentException();
                        bounds = new Plot(plot.name, plot.world, plot.minX, lo, plot.minZ, plot.maxX, hi, plot.maxZ, plot.mode, plot.price, plot.period, plot.maxAhead);
                    } catch (IllegalArgumentException bad) {
                        EstatesPlugin.lang(ep).send(sender, "baseline-needed", "name", plot.name, "min", plot.minY, "max", plot.maxY);
                        return;
                    }
                }
                try { capture = PlotSnapshot.Capture.of(world, bounds, EstatesPlugin.maxSnapshotBlocks(ep)); }
                catch (IllegalArgumentException tooBig) { EstatesPlugin.lang(ep).send(sender, "snapshot-too-big", "max", Long.toString(EstatesPlugin.maxSnapshotBlocks(ep))); return; }
                EstatesPlugin.takeSnapshot(ep, plot.name, plot.id.toString(), capture, sender);
            }
            case "restore" -> {
                Plot plot = args.length > 1 ? EstatesPlugin.plots(ep).named(args[1]) : null;
                if (plot == null) { EstatesPlugin.lang(ep).send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                if (!EstatesPlugin.snapshots(ep).exists(EstatesPlugin.snapshotKey(ep, plot))) { EstatesPlugin.lang(ep).send(sender, "no-snapshot", "name", plot.name); return; }
                EstatesPlugin.restore(ep, plot, sender);
            }
            case "reset" -> {
                Plot plot = args.length > 1 ? EstatesPlugin.plots(ep).named(args[1]) : null;
                if (plot == null) { EstatesPlugin.lang(ep).send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                EstatesPlugin.free(ep, plot);
                ep.save();
                EstatesPlugin.lang(ep).send(sender, "reset", "name", plot.name);
            }
            default -> { }
        }
    }

    void createForm(Player player) {
        if (!EstatesPlugin.mayCreate(ep, player)) return;
        var buttons = new ArrayList<DialogButton>();
        for (String corner : List.of("pos1", "pos2"))
            buttons.add(new DialogButton(EstatesPlugin.lang(ep).component(player, "commands.estates.sub." + corner + ".description"), (who, response) -> {
                if (EstatesPlugin.mayCreate(ep, player)) ep.adminCommand(player, corner, new String[]{corner});
                ep.createForm(player);
            }));
        for (String mode : List.of("rent", "buy"))
            buttons.add(new DialogButton(EstatesPlugin.lang(ep).component(player, "mode-" + mode), (who, response) -> EstatesPlugin.createTerms(ep, player, mode)));
        ep.dialogs().open(ep.owner(), player, new DialogRequest(EstatesPlugin.lang(ep).component(player, "qol-create"), List.of(), List.of(), buttons, viewer -> EstatesPlugin.mayCreate(ep, viewer), () -> {}));
    }

    /** The mode word of {@code create} (already English after Core's keyword translation); anything else is null. */
    static Plot.Mode createMode(String word) {
        if ("rent".equalsIgnoreCase(word)) return Plot.Mode.RENT;
        if ("buy".equalsIgnoreCase(word)) return Plot.Mode.BUY;
        return null;
    }

    /** create <name> <rent|buy> <price> [period] [max-ahead] [full-height] */
    void create(CommandSender sender, String[] args) {
        create(sender, args, false);
    }

    void create(CommandSender sender, String[] args, boolean preview) {
        if (EstatesPlugin.storageBlocked(ep, sender)) return;
        if (!(sender instanceof Player player)) { EstatesPlugin.lang(ep).send(sender, "player-only"); return; }
        if (args.length == 1) { ep.createForm(player); return; }
        if (!EstatesPlugin.flags(ep).create().test(player, player.getLocation())) return;
        Corner[] corners = EstatesPlugin.selections(ep).get(player.getUniqueId());
        if (corners == null || corners[0] == null || corners[1] == null || !corners[0].world().equals(corners[1].world())) { EstatesPlugin.lang(ep).send(player, "select-first"); return; }
        if (args.length < 4) { EstatesPlugin.lang(ep).send(player, "usage-create"); return; }
        String name = args[1].toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_-]{1,32}")) { EstatesPlugin.lang(ep).send(player, "bad-name"); return; }
        if (EstatesPlugin.plots(ep).nameInUse(name)) { EstatesPlugin.lang(ep).send(player, "exists", "name", name); return; }
        Plot.Mode mode = createMode(args[2]);
        if (mode == null) { EstatesPlugin.lang(ep).send(player, "usage-create"); return; }
        double price;
        long period, maxAhead;
        try {
            price = Double.parseDouble(args[3]);
            if (!Double.isFinite(price) || price < 0) throw new IllegalArgumentException("Invalid price");
            period = args.length > 4 ? Durations.parse(args[4]) : Durations.parse(ep.getConfig().getString("defaults.period", "7d"));
            maxAhead = args.length > 5 ? Durations.parse(args[5]) : Durations.parse(ep.getConfig().getString("defaults.max-ahead", "30d"));
        } catch (IllegalArgumentException wrong) { EstatesPlugin.lang(ep).send(player, "usage-create"); return; }
        boolean fullHeight = args.length > 6 ? Boolean.parseBoolean(args[6]) || args[6].equalsIgnoreCase("full") : ep.getConfig().getBoolean("defaults.full-height", true);
        World world = Bukkit.getWorld(corners[0].world());
        int y1 = fullHeight && world != null ? world.getMinHeight() : corners[0].y(), y2 = fullHeight && world != null ? world.getMaxHeight() - 1 : corners[1].y();
        Plot plot = new Plot(name, corners[0].world(), corners[0].x(), y1, corners[0].z(), corners[1].x(), y2, corners[1].z(), mode, price, period, Math.max(period, maxAhead));
        Plot overlap = EstatesPlugin.plots(ep).overlapping(plot);
        if (overlap != null) { EstatesPlugin.lang(ep).send(player, "overlap", "name", overlap.name); return; }
        if (preview) {
            Corner[] selected = corners.clone();
            ep.confirm(player, "qol-create", "qol-create-preview", () -> {
                if (EstatesPlugin.mayCreate(ep, player) && java.util.Arrays.equals(selected, EstatesPlugin.selections(ep).get(player.getUniqueId()))) create(player, args);
                else EstatesPlugin.lang(ep).send(player, "select-first");
            }, "name", name, "world", plot.world, "bounds", plot.minX + "," + plot.minY + "," + plot.minZ + " — " + plot.maxX + "," + plot.maxY + "," + plot.maxZ,
                    "mode", EstatesPlugin.lang(ep).plain(player, mode == Plot.Mode.BUY ? "mode-buy" : "mode-rent"), "price", ep.money(price));
            return;
        }
        plot.resaleSuspended = plot.mode == Plot.Mode.RENT && !EstatesPlugin.resaleRented(ep);
        EstatesPlugin.plots(ep).add(plot);
        ep.save();
        if (EstatesPlugin.restoreOnFree(ep)) EstatesPlugin.lang(ep).send(player, "baseline-needed", "name", name, "min", plot.minY, "max", plot.maxY);
        EstatesPlugin.lang(ep).send(player, "created", "name", name, "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxY - plot.minY + 1) + "×" + (plot.maxZ - plot.minZ + 1));
    }


}
