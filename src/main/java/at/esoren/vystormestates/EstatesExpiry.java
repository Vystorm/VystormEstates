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

/** Expiry of {@link EstatesPlugin}: the clock tick that ends rents, gives plots back after inactivity and renews automatically. Server thread only (global thread on Folia). */
final class EstatesExpiry {
    private final EstatesPlugin ep;

    EstatesExpiry(EstatesPlugin ep) { this.ep = ep; }

    void tick() {
        if (EstatesPlugin.plots(ep).broken() != null || !EstatesPlugin.enabled(ep, Feature.PLOTS)) return; // plots.enabled off: rents, auctions and inactive owners wait
        long now = System.currentTimeMillis();
        if (EstatesPlugin.auctions(ep) != null) EstatesPlugin.payAuctionRefunds(ep);
        EstatesPlugin.settleAuctions(ep, now);
        boolean changed = false;
        for (Plot plot : EstatesPlugin.plots(ep).all()) {
            if (plot.owned() && plot.formerOwner != null) { plot.forgetFormer(); changed = true; }
            if (plot.pendingRestore && EstatesPlugin.enabled(ep, Feature.SNAPSHOTS) && !EstatesPlugin.restoring(ep).containsKey(plot.name.toLowerCase(Locale.ROOT))) EstatesPlugin.restore(ep, plot, null);
            if (plot.expireGuests(now)) changed = true;
            if (plot.expired(now)) {
                Player owner = Bukkit.getPlayer(plot.owner);
                EstatesPlugin.Renewal renewal = plot.autoRenew && EstatesPlugin.enabled(ep, Feature.AUTO_RENEW) ? autoRenew(plot) : null;
                if (renewal == EstatesPlugin.Renewal.PAID) {
                    if (owner != null) EstatesPlugin.lang(ep).send(owner, "auto-renewed", "name", plot.name, "price", ep.money(plot.price), "until", ep.date(plot.until));
                    EstatesPlugin.updateSigns(ep, plot);
                    changed = true;
                    continue;
                }
                if (renewal != null) {
                    String renewalFailure = renewal.name().toLowerCase(Locale.ROOT);
                    // A missing provider or rejected debit can be retried without releasing the land.
                    if (plot.recoveryUntil == 0 || !renewalFailure.equals(plot.recoveryReason)) {
                        plot.recoveryReason = renewalFailure;
                        plot.recoveryUntil = now + 86_400_000L;
                        if (!EstatesPlugin.tell(ep, plot.owner, "renew-" + renewalFailure, "name", plot.name, "until", ep.date(plot.recoveryUntil), "price", ep.money(plot.price))) {
                            plot.recoveryUntil = 0;
                            changed = true;
                            continue;
                        }
                        changed = true;
                    }
                    if (now < plot.recoveryUntil || renewal == EstatesPlugin.Renewal.OUTAGE) continue;
                }
                EstatesPlugin.tell(ep, plot.owner, "expired", "name", plot.name);
                ep.getLogger().info("Rent of plot " + plot.name + " by " + plot.ownerName + " ended.");
                EstatesPlugin.free(ep, plot);
                changed = true;
            } else if (plot.owned() && EstatesPlugin.enabled(ep, Feature.INACTIVE) && plot.abandoned(ep.lastSeen(plot), now, EstatesPlugin.freeInactiveAfter(ep))) {
                if (plot.inactivityWarning == 0) {
                    plot.inactivityWarning = now + 86_400_000L;
                    if (!EstatesPlugin.tell(ep, plot.owner, "inactive-warning", "name", plot.name, "until", ep.date(plot.inactivityWarning)))
                        plot.inactivityWarning = 0;
                    changed = true;
                    continue;
                }
                if (now < plot.inactivityWarning) continue;
                EstatesPlugin.tell(ep, plot.owner, "inactive-receipt", "name", plot.name, "until", ep.date(now));
                ep.getLogger().info("Plot " + plot.name + " of " + plot.ownerName + " is free again: nobody of owner and members was online for "
                        + Durations.format(EstatesPlugin.freeInactiveAfter(ep)) + ". An admin can give it back in /estates admin.");
                UUID formerOwner = plot.owner;
                String formerName = plot.ownerName;
                List<UUID> formerMembers = new ArrayList<>(plot.members);
                EstatesPlugin.free(ep, plot);
                plot.remember(formerOwner, formerName, formerMembers, now);
                changed = true;
            } else if (plot.inactivityWarning != 0) {
                plot.inactivityWarning = 0;
                changed = true;
            } else if (EstatesPlugin.enabled(ep, Feature.RENT_WARNINGS) && plot.endsSoon(now, EstatesPlugin.warnBefore(ep))) {
                if (plot.warningDeadline != plot.until) {
                    boolean delivered = EstatesPlugin.tell(ep, plot.owner, plot.autoRenew && EstatesPlugin.enabled(ep, Feature.AUTO_RENEW) && !(plot.price > plot.acceptedRent)
                            ? "scheduled-renewal" : "expires-soon", "name", plot.name, "until", ep.date(plot.until), "price", ep.money(plot.price));
                    if (delivered) { plot.warningDeadline = plot.until; changed = true; }
                }
            }
        }
        if (changed) ep.save();
    }

    /** When an inactive owner's plot is freed, 0 when it is not (off, unknown, online); for the admin menu. */
    long freesAt(Plot plot) {
        if (!plot.owned() || EstatesPlugin.freeInactiveAfter(ep) <= 0 || !EstatesPlugin.enabled(ep, Feature.INACTIVE)) return 0;
        long seen = ep.lastSeen(plot);
        return seen <= 0 ? 0 : Math.max(seen + EstatesPlugin.freeInactiveAfter(ep), plot.inactivityWarning);
    }

    /** Admin button: the plot freed for inactivity goes back to its former owner and members. */
    boolean giveBack(CommandSender admin, Plot plot) {
        if (!admin.hasPermission("vystormestates.admin") || EstatesPlugin.plots(ep).named(plot.name) != plot || !plot.mayGiveBack()) { EstatesPlugin.lang(ep).send(admin, "denied"); return false; }
        if (plot.pendingRestore || EstatesPlugin.restoring(ep).containsKey(plot.name.toLowerCase(Locale.ROOT)) || EstatesPlugin.auctions(ep) != null && EstatesPlugin.auctions(ep).running(plot.name)) {
            EstatesPlugin.lang(ep).send(admin, "restoring", "name", plot.name);
            return false;
        }
        String former = plot.formerOwnerName;
        plot.giveBack(System.currentTimeMillis());
        ep.plotChanged(plot);
        EstatesPlugin.lang(ep).send(admin, "setup.given-back", "player", former, "name", plot.name);
        ep.getLogger().info("Plot " + plot.name + " was given back to " + former + " by " + admin.getName() + ".");
        return true;
    }

    /** Latest time the owner or a member was online (now when one of them is), 0 when unknown. */
    long lastSeen(Plot plot) {
        if (EstatesPlugin.freeInactiveAfter(ep) <= 0) return 0;
        long latest = 0;
        List<UUID> people = new ArrayList<>(plot.members);
        people.add(plot.owner);
        for (UUID id : people) {
            OfflinePlayer player = Bukkit.getOfflinePlayer(id);
            if (player.isOnline()) return System.currentTimeMillis();
            long seen = player.getLastPlayed();
            if (seen <= 0) return 0; // Unknown history must not cause reclamation.
            latest = Math.max(latest, seen);
        }
        return latest;
    }

    EstatesPlugin.Renewal autoRenew(Plot plot) {
        long next = plot.extendedUntil(System.currentTimeMillis());
        if (next < 0) return EstatesPlugin.Renewal.OUTAGE;
        if (plot.price > plot.acceptedRent) return EstatesPlugin.Renewal.PRICE;
        if (plot.price > 0) {
            Money bank = EstatesPlugin.eco(ep);
            if (bank == null) return EstatesPlugin.Renewal.OUTAGE;
            OfflinePlayer tenant = Bukkit.getOfflinePlayer(plot.owner);
            try {
                if (!bank.has(tenant, plot.price)) return EstatesPlugin.Renewal.FUNDS;
                if (!bank.withdraw(tenant, plot.price)) return EstatesPlugin.Renewal.OUTAGE;
            } catch (RuntimeException unavailable) {
                ep.getLogger().log(Level.WARNING, "Renewal payment unavailable for " + plot.name, unavailable);
                return EstatesPlugin.Renewal.OUTAGE;
            }
        }
        plot.acceptedRent = plot.price;
        plot.recordPayment(next, plot.price);
        ep.getLogger().info("Rent of plot " + plot.name + " by " + plot.ownerName + " renewed automatically.");
        return EstatesPlugin.Renewal.PAID;
    }
}
