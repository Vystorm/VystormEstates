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

/** Answers about plots for menus and tab completion of {@link EstatesPlugin}: auction rows, asking prices, minimum bids and name lists. Server thread only. */
final class EstatesQuotes {
    private final EstatesPlugin ep;

    EstatesQuotes(EstatesPlugin ep) { this.ep = ep; }

    List<String> auctionNames() { return EstatesPlugin.auctions(ep) == null ? List.of() : EstatesPlugin.auctions(ep).all().stream().map(Auctions.Auction::plot).toList(); }

    String left(CommandSender viewer, long millis) { return millis <= 0 ? EstatesPlugin.lang(ep).plain(viewer, "auction-awaiting") : Durations.format(millis); }

    /** The auction row of one plot (same text as {@code /estates auction}), or nothing when it is not up for auction. */
    Auctions.Auction marketAuction(Plot plot) {
        return EstatesPlugin.auctions(ep) != null && ep.auctionsEnabled() ? EstatesPlugin.auctions(ep).of(plot.name).orElse(null) : null;
    }

    double marketPrice(Plot plot) {
        Auctions.Auction offer = ep.marketAuction(plot);
        return offer == null ? Market.askedPrice(plot) : offer.hasBid() ? offer.bid() : offer.minimum();
    }

    double minimumBid(Auctions.Auction offer) {
        return Math.max(0.01, offer.next(Math.max(0.01, EstatesPlugin.finiteConfig(ep, "auctions.min-increment", 10))));
    }

    List<String> membershipNames(Player player) {
        return EstatesPlugin.plots(ep).all().stream().filter(plot -> plot.owned() && !player.getUniqueId().equals(plot.owner)
                && plot.members.contains(player.getUniqueId())).map(plot -> plot.name).sorted().toList();
    }

    List<String> plotNames() { return EstatesPlugin.plots(ep).all().stream().map(plot -> plot.name).toList(); }

    List<String> marketNames() { return EstatesPlugin.plots(ep).all().stream().filter(plot -> Market.onOffer(plot, EstatesPlugin.resaleEnabled(ep))
            && Bukkit.getWorld(plot.world) != null).map(plot -> plot.name).toList(); }

}
