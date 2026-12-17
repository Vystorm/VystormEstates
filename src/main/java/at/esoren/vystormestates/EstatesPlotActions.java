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

/** Plot menu actions of {@link EstatesPlugin}: the plot and market panels, renting, extending, leaving and resigning. Server thread only. */
final class EstatesPlotActions {
    private final EstatesPlugin ep;

    EstatesPlotActions(EstatesPlugin ep) { this.ep = ep; }

    boolean registerPanels() {
        try {
            EstatesPlugin.panelMenus(ep, new EstatesPanels(ep, EstatesPlugin.core(ep).gui().panels()));
            EstatesPlugin.panelMenus(ep).register();
            return true;
        } catch (RuntimeException failure) {
            if (EstatesPlugin.panelMenus(ep) != null) EstatesPlugin.panelMenus(ep).unregister();
            EstatesPlugin.panelMenus(ep, null);
            ep.getLogger().log(Level.FINE, "Panels unavailable; using chest menus", failure);
            return false;
        }
    }

    boolean openPlotPanel(Player player, Plot plot, boolean members) {
        if (EstatesPlugin.panelMenus(ep) == null) return false;
        try { return EstatesPlugin.panelMenus(ep).openPlots(player, plot, members); }
        catch (RuntimeException failure) {
            ep.getLogger().log(Level.FINE, "Plot panel unavailable; using chest menu", failure);
            return false;
        }
    }

    boolean openMarketPanel(Player player, Plot plot, Market.State state) {
        if (EstatesPlugin.panelMenus(ep) == null) return false;
        try { return EstatesPlugin.panelMenus(ep).openMarket(player, plot, state); }
        catch (RuntimeException failure) {
            ep.getLogger().log(Level.FINE, "Market panel unavailable; using chest menu", failure);
            return false;
        }
    }

    /** Runs {@code /estates <sub> <rest…>} for the player through the owner command checks. */
    void ownerAction(Player player, String sub, String... rest) {
        String[] args = new String[rest.length + 1];
        args[0] = sub;
        System.arraycopy(rest, 0, args, 1, rest.length);
        ep.ownerCommand(player, sub, args);
    }

    /** Money back for {@code /estates leave|sell} right now. */
    double leaveRefund(Plot plot) {
        return plot.refund(System.currentTimeMillis(), plot.mode == Plot.Mode.RENT ? EstatesPlugin.refundFraction(ep) : EstatesPlugin.sellFraction(ep));
    }

    void confirmLeave(Player player, Plot plot) {
        if (!ep.canManage(player, plot, Feature.LEAVE)) return;
        UUID owner = plot.owner;
        long quotedAt = System.currentTimeMillis();
        double fraction = plot.mode == Plot.Mode.RENT ? EstatesPlugin.refundFraction(ep) : EstatesPlugin.sellFraction(ep);
        double refund = plot.refund(quotedAt, fraction);
        long until = plot.until;
        double price = plot.price;
        boolean restore = ep.snapshotRestored(plot);
        ep.confirm(player, "leave-confirm-title", "qol-release", () -> {
            if (!ep.canManage(player, plot, Feature.LEAVE) || !owner.equals(plot.owner) || plot.until != until
                    || plot.price != price || restore != ep.snapshotRestored(plot)) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
            if (fraction != (plot.mode == Plot.Mode.RENT ? EstatesPlugin.refundFraction(ep) : EstatesPlugin.sellFraction(ep))
                    || plot.mode == Plot.Mode.RENT && System.currentTimeMillis() - quotedAt > 60_000L) {
                ep.confirmLeave(player, plot);
                return;
            }
            if (!EstatesPlugin.refund(ep, Bukkit.getOfflinePlayer(owner), refund)) { EstatesPlugin.lang(ep).send(player, "failed"); return; }
            EstatesPlugin.free(ep, plot);
            ep.save();
            EstatesPlugin.lang(ep).send(player, "left", "name", plot.name, "refund", ep.money(refund));
        }, "name", plot.name, "refund", ep.money(refund), "restore", EstatesPlugin.lang(ep).plain(player, restore ? "plots-yes" : "plots-no"));
    }

    boolean canManage(Player player, Plot plot, Feature feature) {
        return !EstatesPlugin.storageBlocked(ep, player) && EstatesPlugin.enabled(ep, feature) && player.hasPermission("vystormestates.use") && ep.plotNamed(plot.name) == plot
                && PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"));
    }

    void confirmResign(Player player, Plot plot) {
        ep.confirm(player, "qol-resign", "qol-resign-confirm", () -> {
            if (ep.plotNamed(plot.name) == plot) ep.resign(player, new String[]{"resign", plot.name});
            PlotMenu.overview(ep, player);
        }, "name", plot.name);
    }

    void promptMember(Player player, Plot plot) {
        if (EstatesPlugin.off(ep, player, Feature.MEMBERS)) return;
        ep.dialogs().prompt(ep.owner(), player, EstatesPlugin.lang(ep).ref("member-prompt-title"), EstatesPlugin.lang(ep).ref("member-prompt"), "",
                text -> { if (!text.isBlank()) ep.ownerAction(player, "add", text.trim(), plot.name); }, () -> { }, Player::isOnline);
    }

    /** Yes/cancel dialog through Core; {@code yes} runs on the server thread and must re-check everything. */
    void confirm(Player player, String titleKey, String messageKey, Runnable yes, Object... placeholders) {
        ep.dialog(player, titleKey, messageKey, yes, () -> {}, placeholders);
    }

    void dialog(Player player, String titleKey, String messageKey, Runnable yes, Runnable cancel, Object... placeholders) {
        ep.dialogs().open(ep.owner(), player, new Vystorm.vystorm_core.compat.dialog.DialogRequest(
                EstatesPlugin.lang(ep).component(player, titleKey, placeholders),
                List.of(Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(EstatesPlugin.lang(ep).component(player, messageKey, placeholders))), List.of(),
                List.of(new Vystorm.vystorm_core.compat.dialog.DialogButton(EstatesPlugin.lang(ep).component(player, "confirm-yes"), (who, response) -> yes.run())),
                Player::isOnline, cancel));
    }

    void take(Player player, Plot plot) {
        if (EstatesPlugin.storageBlocked(ep, player)) return;
        if (!player.isOnline()) return;
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        if (plot.pendingRestore || EstatesPlugin.restoring(ep).containsKey(plot.name.toLowerCase(Locale.ROOT))) { EstatesPlugin.lang(ep).send(player, "restoring", "name", plot.name); return; }
        if (EstatesPlugin.auctions(ep) != null && EstatesPlugin.auctions(ep).running(plot.name)) { EstatesPlugin.lang(ep).send(player, "auction.running", "name", plot.name); return; }
        if (EstatesPlugin.plots(ep).named(plot.name) != plot || plot.owned() || Bukkit.getWorld(plot.world) == null) {
            EstatesPlugin.lang(ep).send(player, "market-gone", "name", plot.name); return;
        }
        if (EstatesPlugin.reservedAndOwned(ep, player.getUniqueId()) >= EstatesPlugin.limit(ep, player)) { EstatesPlugin.lang(ep).send(player, "limit", "max", Integer.toString(EstatesPlugin.limit(ep, player))); return; }
        long now = System.currentTimeMillis();
        if (plot.mode == Plot.Mode.RENT && plot.extendedUntil(now) < 0) { EstatesPlugin.lang(ep).send(player, "max-ahead"); return; }
        if (!EstatesPlugin.pay(ep, player, plot, plot.price)) return;
        plot.owner = player.getUniqueId();
        plot.ownerName = player.getName();
        plot.members.clear();
        plot.guests.clear();
        plot.roles.clear();
        plot.acceptedRent = plot.price;
        plot.recordPayment(plot.mode == Plot.Mode.RENT ? now + plot.period : 0, plot.price);
        ep.save();
        EstatesPlugin.updateSigns(ep, plot);
        EstatesPlugin.inactivityPolicy(ep, player, plot);
        if (plot.mode == Plot.Mode.RENT) EstatesPlugin.lang(ep).send(player, "rented", "name", plot.name, "price", ep.money(plot.price), "until", ep.deadline(player, plot.until));
        else EstatesPlugin.lang(ep).send(player, "bought", "name", plot.name, "price", ep.money(plot.price));
    }

    void extend(Player player, Plot plot) {
        if (EstatesPlugin.storageBlocked(ep, player)) return;
        long next = plot.extendedUntil(System.currentTimeMillis());
        if (next < 0) {
            EstatesPlugin.lang(ep).send(player, "prepay-limit", "until", ep.deadline(player, plot.until), "next", ep.deadline(player, plot.until - (plot.maxAhead - plot.period)));
            return;
        }
        if (!EstatesPlugin.pay(ep, player, plot, plot.price)) return;
        plot.acceptedRent = plot.price;
        plot.recordPayment(next, plot.price);
        ep.save();
        EstatesPlugin.updateSigns(ep, plot);
        EstatesPlugin.lang(ep).send(player, "extended", "name", plot.name, "price", ep.money(plot.price), "until", ep.deadline(player, plot.until));
    }

    void info(CommandSender to, Plot plot) {
        List<String> names = new ArrayList<>();
        for (UUID member : List.copyOf(plot.members)) {
            String name = Bukkit.getOfflinePlayer(member).getName();
            names.add(name == null ? member.toString().substring(0, 8) : name);
        }
        EstatesPlugin.lang(ep).send(to, plot.mode == Plot.Mode.RENT ? "info" : "purchase-info", "name", plot.name, "mode", plot.mode == Plot.Mode.RENT ? EstatesPlugin.lang(ep).plain(to, "mode-rent") : EstatesPlugin.lang(ep).plain(to, "mode-buy"),
                "price", ep.money(plot.price), "period", Durations.format(plot.period), "owner", plot.owned() ? plot.ownerName : "-",
                "until", plot.until > 0 ? ep.deadline(to, plot.until) : "-", "members", names.isEmpty() ? "-" : String.join(", ", names),
                "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxY - plot.minY + 1) + "×" + (plot.maxZ - plot.minZ + 1));
        EstatesPlugin.inactivityPolicy(ep, to, plot);
        if (EstatesPlugin.resaleEnabled(ep) && plot.forResale()) EstatesPlugin.lang(ep).send(to, "info-resale", "name", plot.name, "owner", plot.ownerName, "price", ep.money(plot.resalePrice));
        ep.auctionLine(to, plot.name);
        EstatesPlugin.lang(ep).send(to, "info-bounds", "world", plot.world,
                "min", plot.minX + ", " + plot.minY + ", " + plot.minZ,
                "max", plot.maxX + ", " + plot.maxY + ", " + plot.maxZ);
    }



}
