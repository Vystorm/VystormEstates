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

/** Shared rules of {@link EstatesPlugin}: the plot a player stands on or names, plot limits, dates and deadlines, who may do what. Server thread only. */
final class EstatesRules {
    private final EstatesPlugin ep;

    EstatesRules(EstatesPlugin ep) { this.ep = ep; }

    Plot here(Player player) {
        Location at = player.getLocation();
        return EstatesPlugin.plots(ep).at(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    Plot target(Player player, String[] args, int index) {
        Plot plot = args.length > index ? EstatesPlugin.plots(ep).named(args[index]) : here(player);
        if (plot == null) EstatesPlugin.lang(ep).send(player, args.length > index ? "unknown-plot" : "not-in-plot", "name", args.length > index ? args[index] : "");
        return plot;
    }

    long reservedAndOwned(UUID player) {
        return EstatesPlugin.plots(ep).ownedBy(player) + (EstatesPlugin.auctions(ep) == null ? 0 : EstatesPlugin.auctions(ep).leading(player));
    }

    int limit(Player player) {
        if (!EstatesPlugin.enabled(ep, Feature.LIMIT)) return Integer.MAX_VALUE; // plot-limit.enabled off: no limit
        int best = -1;
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue() || !info.getPermission().startsWith("vystormestates.limit.")) continue;
            try { best = Math.max(best, Integer.parseInt(info.getPermission().substring("vystormestates.limit.".length()))); } catch (NumberFormatException ignored) { }
        }
        return best >= 0 ? best : EstatesPlugin.defaultLimit(ep);
    }

    String date(long millis) {
        SimpleDateFormat format;
        try { format = new SimpleDateFormat(EstatesPlugin.dateFormat(ep), Locale.ROOT); }
        catch (IllegalArgumentException invalid) {
            ep.getLogger().warning("Invalid date-format; using dd.MM. HH:mm.");
            EstatesPlugin.dateFormat(ep, "dd.MM. HH:mm");
            format = new SimpleDateFormat(EstatesPlugin.dateFormat(ep), Locale.ROOT);
        }
        return format.format(new Date(millis)) + " " + format.getTimeZone().getID();
    }

    String deadline(CommandSender viewer, long millis) {
        long left = Math.max(0, millis - System.currentTimeMillis());
        long seconds = left / 1000;
        String unit = seconds >= 86400 ? "days" : seconds >= 3600 ? "hours" : seconds >= 60 ? "minutes" : "seconds";
        long amount = switch (unit) { case "days" -> seconds / 86400; case "hours" -> seconds / 3600; case "minutes" -> seconds / 60; default -> seconds; };
        return ep.date(millis) + " (" + EstatesPlugin.lang(ep).plain(viewer, "remaining-" + unit, "n", amount) + ")";
    }

    /** Whether {@code player} may change blocks at the location (null player = environment). */
    boolean allowed(Player player, Block block) {
        return allowed(player, block, Plot.Role.BUILD);
    }

    boolean allowed(Player player, Block block, Plot.Role role) {
        if (!EstatesPlugin.enabled(ep, Feature.PROTECTION)) return true; // protection.enabled (or plots.enabled) off: plots protect nothing
        Plot plot = EstatesPlugin.plots(ep).at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (plot == null) return true;
        if (player != null && player.hasPermission("vystormestates.bypass")) return true;
        if (!plot.owned()) return !EstatesPlugin.protectUnowned(ep);
        return player != null && plot.may(player.getUniqueId(), role, System.currentTimeMillis(),
                EstatesPlugin.enabled(ep, Feature.MEMBERS), EstatesPlugin.enabled(ep, Feature.GUESTS), EstatesPlugin.enabled(ep, Feature.ROLES));
    }

    void deny(Player player, Block block, Plot.Role role) {
        Plot plot = EstatesPlugin.plots(ep).at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (plot == null) { ep.deny(player); return; }
        EstatesPlugin.core(ep).compat().platform().sendActionBar(player, EstatesPlugin.lang(ep).component(player, plot.owned() ? "access-needed" : "vacant-locked",
                "name", plot.name, "right", EstatesPlugin.lang(ep).plain(player, "roles-" + role.name().toLowerCase(Locale.ROOT))));
    }

    void deny(Player player) { EstatesPlugin.core(ep).compat().platform().sendActionBar(player, EstatesPlugin.lang(ep).component(player, "protected")); }






}
