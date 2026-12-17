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

/** Plot auctions of {@link EstatesPlugin}: bids, starting, cancelling and settling auctions, refunds. Server thread only unless a method says otherwise. */
final class EstatesAuctionActions {
    private final EstatesPlugin ep;

    EstatesAuctionActions(EstatesPlugin ep) { this.ep = ep; }

    void promptBid(Player player, Plot plot) {
        Auctions.Auction offer = ep.marketAuction(plot);
        if (offer == null || ep.plotNamed(plot.name) != plot || !EstatesPlugin.enabled(ep, Feature.MARKET) || !player.hasPermission("vystormestates.use")) return;
        ep.auctionTerms(player, plot);
        double minimum = EstatesPlugin.minimumBid(ep, offer);
        ep.dialogs().prompt(ep.owner(), player, EstatesPlugin.lang(ep).ref("qol-bid"), EstatesPlugin.lang(ep).ref("panel.price"), Double.toString(minimum), text -> {
            double amount;
            try { amount = Double.parseDouble(text.trim().replace(',', '.')); }
            catch (NumberFormatException bad) { EstatesPlugin.lang(ep).send(player, "auction.usage"); return; }
            if (!Double.isFinite(amount) || amount <= 0 || amount < minimum) { EstatesPlugin.lang(ep).send(player, "auction.low", "next", ep.money(minimum)); return; }
            ep.confirm(player, "qol-bid", "qol-bid-confirm", () -> {
                if (EstatesPlugin.enabled(ep, Feature.MARKET) && player.hasPermission("vystormestates.use") && ep.plotNamed(plot.name) == plot && offer.equals(ep.marketAuction(plot)))
                    ep.auctionBid(player, plot.name, Double.toString(amount));
                else EstatesPlugin.lang(ep).send(player, "market-gone", "name", plot.name);
            }, "name", plot.name, "price", ep.money(amount));
        }, () -> {}, Player::isOnline);
    }

    void auctionLine(CommandSender sender, String plotName) {
        if (!ep.auctionsEnabled() || EstatesPlugin.auctions(ep) == null) return;
        Auctions.Auction a = EstatesPlugin.auctions(ep).of(plotName).orElse(null);
        if (a == null) return;
        double increment = Math.max(0.01, EstatesPlugin.finiteConfig(ep, "auctions.min-increment", 10));
        EstatesPlugin.lang(ep).send(sender, a.hasBid() ? "auction.row" : "auction.row-empty", "name", a.plot(), "bid", ep.money(a.bid()), "bidder", a.bidderName(),
                "next", ep.money(a.next(increment)), "time", ep.left(sender, a.end() - System.currentTimeMillis()), "bids", a.bids());
    }

    void auctionList(CommandSender sender) {
        if (!ep.auctionsEnabled() && !sender.hasPermission("vystormestates.admin")) { EstatesPlugin.lang(ep).send(sender, "feature-off"); return; }
        if (!EstatesPlugin.auctions(ep).damagedNames().isEmpty()) EstatesPlugin.lang(ep).send(sender, "auction-repair", "name", String.join(", ", EstatesPlugin.auctions(ep).damagedNames()));
        List<Auctions.Auction> all = EstatesPlugin.auctions(ep).all();
        if (all.isEmpty()) { EstatesPlugin.lang(ep).send(sender, "auction.none"); return; }
        long now = System.currentTimeMillis();
        double increment = Math.max(0.01, EstatesPlugin.finiteConfig(ep, "auctions.min-increment", 10));
        for (Auctions.Auction a : all) EstatesPlugin.lang(ep).send(sender, a.hasBid() ? "auction.row" : "auction.row-empty", "name", a.plot(), "bid", ep.money(a.bid()), "bidder", a.bidderName(),
                "next", ep.money(a.next(increment)), "time", ep.left(sender, a.end() - now), "bids", a.bids());
    }

    void auctionTerms(CommandSender viewer, Plot plot) {
        if (plot.mode == Plot.Mode.RENT)
            EstatesPlugin.lang(ep).send(viewer, "bid-rent-terms", "period", Durations.format(plot.period), "price", ep.money(plot.price));
        else EstatesPlugin.lang(ep).send(viewer, "bid-buy-terms");
    }

    void auctionStart(CommandSender sender, String name, String hoursText, String minimumText) {
        if (EstatesPlugin.storageBlocked(ep, sender)) return;
        if (!ep.auctionsEnabled()) { EstatesPlugin.lang(ep).send(sender, "feature-off"); return; }
        Plot plot = name == null ? null : EstatesPlugin.plots(ep).named(name);
        if (plot == null) { EstatesPlugin.lang(ep).send(sender, "unknown-plot", "name", name == null ? "?" : name); return; }
        if (plot.owned()) { EstatesPlugin.lang(ep).send(sender, "auction.owned", "name", plot.name); return; }
        if (EstatesPlugin.auctions(ep).running(plot.name)) { EstatesPlugin.lang(ep).send(sender, "auction.already", "name", plot.name); return; }
        int hours;
        double minimum;
        try { hours = Integer.parseInt(hoursText); minimum = minimumText == null ? plot.price : Double.parseDouble(minimumText.replace(',', '.')); }
        catch (NumberFormatException bad) { EstatesPlugin.lang(ep).send(sender, "auction.usage"); return; }
        if (hours < 1 || hours > 720 || !Double.isFinite(minimum) || minimum < 0) { EstatesPlugin.lang(ep).send(sender, "auction.usage"); return; }
        if (plot.pendingRestore || EstatesPlugin.restoring(ep).containsKey(plot.name.toLowerCase(Locale.ROOT))) { EstatesPlugin.lang(ep).send(sender, "restoring", "name", plot.name); return; }
        if (minimum > 0 && EstatesPlugin.eco(ep) == null) { EstatesPlugin.lang(ep).send(sender, "no-economy"); return; }
        try { EstatesPlugin.auctions(ep).start(plot.name, plot.id, System.currentTimeMillis() + hours * 3_600_000L, minimum); }
        catch (IOException failure) { ep.getLogger().log(Level.WARNING, "Could not save auctions.yml", failure); EstatesPlugin.lang(ep).send(sender, "auction.storage"); return; }
        EstatesPlugin.lang(ep).send(sender, "auction.started", "name", plot.name, "hours", hours, "minimum", ep.money(minimum));
        ep.auctionTerms(sender, plot);
        if (EstatesPlugin.enabled(ep, Feature.AUCTION_ANNOUNCE))
            for (Player online : Bukkit.getOnlinePlayers()) if (online.hasPermission("vystormestates.use") && !online.equals(sender) && !EstatesPlugin.muted(ep, online, "auctions")) {
                EstatesPlugin.lang(ep).send(online, "auction.announce", "name", plot.name, "world", plot.world, "minimum", ep.money(minimum), "hours", hours);
                ep.auctionTerms(online, plot);
            }
    }

    void auctionBid(Player player, String name, String amountText) {
        if (EstatesPlugin.storageBlocked(ep, player)) return;
        if (!ep.auctionsEnabled()) { EstatesPlugin.lang(ep).send(player, "feature-off"); return; }
        Plot plot = name == null ? null : EstatesPlugin.plots(ep).named(name);
        if (plot == null || !EstatesPlugin.auctions(ep).running(plot.name)) { EstatesPlugin.lang(ep).send(player, "auction.unknown", "name", name == null ? "?" : name); return; }
        if (EstatesPlugin.reservedAndOwned(ep, player.getUniqueId()) >= EstatesPlugin.limit(ep, player)) { EstatesPlugin.lang(ep).send(player, "limit", "max", Integer.toString(EstatesPlugin.limit(ep, player))); return; }
        double amount;
        try { amount = Double.parseDouble(amountText.replace(',', '.')); } catch (NumberFormatException | NullPointerException bad) { EstatesPlugin.lang(ep).send(player, "auction.usage"); return; }
        double increment = Math.max(0.01, EstatesPlugin.finiteConfig(ep, "auctions.min-increment", 10));
        Auctions.Auction current = EstatesPlugin.auctions(ep).of(plot.name).orElse(null);
        if (current == null || !current.matches(plot)) { EstatesPlugin.lang(ep).send(player, "auction-repair", "name", plot.name); return; }
        if (plot.pendingRestore) { EstatesPlugin.lang(ep).send(player, "restoring", "name", plot.name); return; }
        if (current.end() <= System.currentTimeMillis()) { EstatesPlugin.lang(ep).send(player, "auction.closed"); return; }
        if (player.getUniqueId().equals(current.bidder())) { EstatesPlugin.lang(ep).send(player, "auction.own"); return; }
        if (!Double.isFinite(amount) || amount < current.next(increment) || amount <= 0) { EstatesPlugin.lang(ep).send(player, "auction.low", "next", ep.money(current.next(increment))); return; }
        EstatesPlugin.inactivityPolicy(ep, player, plot);
        if (!EstatesPlugin.pay(ep, player, plot, amount)) return;
        long now = System.currentTimeMillis();
        long within = Math.clamp(ep.getConfig().getLong("auctions.extend-minutes", 2), 0, 60) * 60_000L;
        Auctions.BidResult result;
        try { result = EstatesPlugin.auctions(ep).bid(plot.name, player.getUniqueId(), player.getName(), amount, now, increment, within, within); }
        catch (IOException failure) { EstatesPlugin.refund(ep, player, amount); ep.getLogger().log(Level.WARNING, "Could not save auctions.yml", failure); EstatesPlugin.lang(ep).send(player, "auction.storage"); return; }
        if (!result.code().equals("ok")) { EstatesPlugin.refund(ep, player, amount); EstatesPlugin.lang(ep).send(player, "auction." + result.code(), "name", plot.name, "next", ep.money(current.next(increment))); return; }
        EstatesPlugin.lang(ep).send(player, "auction.bid", "name", plot.name, "bid", ep.money(amount), "time", ep.left(player, result.auction().end() - now));
        if (result.outbid() != null) payAuctionRefunds();
    }

    void payAuctionRefunds() {
        try {
            EstatesPlugin.auctions(ep).payRefunds(r -> EstatesPlugin.refund(ep, Bukkit.getOfflinePlayer(r.player()), r.amount()),
                    r -> EstatesPlugin.tell(ep, r.player(), r.nextBid() > 0 ? "auction.outbid" : "auction.cancelled",
                            "name", r.plot(), "bid", ep.money(r.nextBid()), "refund", ep.money(r.amount())));
        } catch (IOException failure) { ep.getLogger().log(Level.SEVERE, "Could not record auction refund", failure); }
    }

    void auctionCancel(CommandSender sender, String name) {
        if (EstatesPlugin.storageBlocked(ep, sender)) return;
        if (EstatesPlugin.auctions(ep) == null) return;
        Auctions.Auction held = name == null ? null : EstatesPlugin.auctions(ep).of(name).orElse(null);
        Plot awarded = held == null ? null : EstatesPlugin.plots(ep).named(held.plot());
        if (held != null && held.matches(awarded) && (held.end() + "/" + held.bidder() + "/" + held.bid()).equals(awarded.lastAuctionAward)) {
            settleAuctions(System.currentTimeMillis());
            return;
        }
        Auctions.Auction a;
        try { a = name == null ? null : EstatesPlugin.auctions(ep).remove(name, true); }
        catch (IOException failure) { EstatesPlugin.lang(ep).send(sender, "auction.storage"); return; }
        if (a == null) { EstatesPlugin.lang(ep).send(sender, "auction.unknown", "name", name == null ? "?" : name); return; }
        if (a.hasBid()) payAuctionRefunds();
        EstatesPlugin.lang(ep).send(sender, "auction.cancel-done", "name", a.plot());
    }

    /** Deadlines: the highest bidder gets the plot; without bids it simply stays free. */
    void settleAuctions(long now) {
        if (EstatesPlugin.auctions(ep) == null) return;
        for (Auctions.Auction a : EstatesPlugin.auctions(ep).due(now)) {
            Plot plot = EstatesPlugin.plots(ep).named(a.plot());
            String award = a.end() + "/" + a.bidder() + "/" + a.bid();
            boolean awarded = a.matches(plot) && award.equals(plot.lastAuctionAward);
            try {
                if (!a.hasBid()) { EstatesPlugin.auctions(ep).remove(a.plot()); continue; }
                if (!awarded && a.matches(plot) && !plot.owned() && plot.pendingRestore) continue;
                if (!awarded && (!a.matches(plot) || plot.owned())) {
                    EstatesPlugin.auctions(ep).remove(a.plot(), true);
                    payAuctionRefunds();
                    continue;
                }
                if (!awarded) {
                    plot.owner = a.bidder();
                    plot.ownerName = a.bidderName();
                    plot.acceptedRent = plot.price;
                    plot.recordPayment(plot.mode == Plot.Mode.RENT ? now + plot.period : 0, a.bid());
                    plot.lastAuctionAward = award;
                    try { EstatesPlugin.plots(ep).saveConfirmed(); }
                    catch (IOException failure) {
                        plot.clearOwner();
                        plot.lastAuctionAward = null;
                        throw failure;
                    }
                }
                EstatesPlugin.auctions(ep).remove(a.plot());
            } catch (IOException failure) {
                ep.getLogger().log(Level.SEVERE, "Could not settle auction " + a.plot(), failure);
                continue;
            }
            EstatesPlugin.syncRegions(ep);
            EstatesPlugin.updateSigns(ep, plot);
            ep.getLogger().info("Auction of plot " + plot.name + " won by " + a.bidderName() + " for " + Money.plain(a.bid()) + ".");
            EstatesPlugin.tell(ep, a.bidder(), plot.mode == Plot.Mode.RENT ? "auction-rented" : "auction.won", "name", plot.name, "bid", ep.money(a.bid()),
                    "until", ep.date(plot.until), "price", ep.money(plot.price), "period", Durations.format(plot.period));
        }
    }
}
