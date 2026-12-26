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

/** Plain commands of {@link EstatesPlugin}: the menu, reload, plot info, resigning and the names a player may manage. Server thread only. */
final class EstatesCommandActions {
    private final EstatesPlugin ep;

    EstatesCommandActions(EstatesPlugin ep) { this.ep = ep; }

    List<String> manageableNames(Player player, boolean rentals) {
        return ep.plotList().stream().filter(plot -> (!rentals || plot.mode == Plot.Mode.RENT)
                && PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass")))
                .map(plot -> plot.name).sorted().toList();
    }

    void menu(Player player) {
        if (!ep.plotMenuEnabled()) EstatesPlugin.lang(ep).send(player, "feature-off");
        else if (!player.hasPermission("vystormestates.use")) EstatesPlugin.lang(ep).send(player, "denied");
        else PlotMenu.overview(ep, player);
    }

    void reload(CommandSender sender) {
        EstatesPlugin.load(ep);
        if (EstatesPlugin.configProblem(ep) != null) { EstatesPlugin.lang(ep).send(sender, "config-broken", "file", "config.yml", "problem", EstatesPlugin.configProblem(ep)); return; }
        if (EstatesPlugin.storageBlocked(ep, sender)) return;
        if (!EstatesPlugin.durationProblems(ep).isEmpty()) EstatesPlugin.lang(ep).send(sender, "duration-fallback", "keys", EstatesPlugin.durationProblems(ep).trim());
        EstatesPlugin.auctions(ep, new Auctions(ep.getDataFolder().toPath().resolve("auctions.yml"), EstatesPlugin.core(ep).data().files(), EstatesPlugin.core(ep).data().yaml(), ep.getLogger()));
        if (!EstatesPlugin.auctions(ep).damagedNames().isEmpty()) EstatesPlugin.lang(ep).send(sender, "auction-repair", "name", String.join(", ", EstatesPlugin.auctions(ep).damagedNames()));
        EstatesPlugin.lang(ep).send(sender, "reloaded", "count", Integer.toString(EstatesPlugin.plots(ep).all().size()));
    }

    void infoCommand(CommandSender sender, String[] args) {
        if (EstatesPlugin.off(ep, sender, Feature.INFO)) return;
        if (args.length > 1) { Plot plot = EstatesPlugin.plots(ep).named(args[1]); if (plot == null) EstatesPlugin.lang(ep).send(sender, "unknown-plot", "name", args[1]); else EstatesPlugin.info(ep, sender, plot); }
        else if (sender instanceof Player player) { Plot plot = EstatesPlugin.target(ep, player, args, 1); if (plot != null) EstatesPlugin.info(ep, player, plot); }
        else EstatesPlugin.lang(ep).send(sender, "player-only");
    }

    /** Leave someone else's plot without changing its owner, rent or other members. */
    void resign(Player player, String[] args) {
        if (EstatesPlugin.off(ep, player, Feature.MEMBERS)) return;
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        Plot plot = EstatesPlugin.target(ep, player, args, 1);
        if (plot == null) return;
        if (player.getUniqueId().equals(plot.owner)) { EstatesPlugin.lang(ep).send(player, "resign-owner"); return; }
        if (!plot.resign(player.getUniqueId())) { EstatesPlugin.lang(ep).send(player, "resign-not-member", "name", plot.name); return; }
        try { EstatesPlugin.plots(ep).save(); }
        catch (IOException failure) { ep.getLogger().log(Level.SEVERE, "Could not save estates.yml", failure); }
        EstatesPlugin.lang(ep).send(player, "resigned", "name", plot.name);
    }
}
