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

/** Guests and member roles of {@link EstatesPlugin}: adding and removing guests, their panel and the role commands. Server thread only. */
final class EstatesGuests {
    private final EstatesPlugin ep;

    EstatesGuests(EstatesPlugin ep) { this.ep = ep; }

    /** Temporary builders use member protection checks, but never gain management rights. */
    void guest(Player player, String[] args) {
        if (EstatesPlugin.off(ep, player, Feature.GUESTS)) return;
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        Plot plot = EstatesPlugin.target(ep, player, args, 3);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) {
            EstatesPlugin.lang(ep).send(player, "not-owner"); return;
        }
        OfflinePlayer other = EstatesPlugin.core(ep).compat().platform().getOfflinePlayerIfCached(args[1]);
        if (other == null) { EstatesPlugin.lang(ep).send(player, "unknown-player", "player", args[1]); return; }
        ep.guestChange(player, plot, other.getUniqueId(), args[1], args[2]);
    }

    /**
     * The guest change itself, shared by {@code /estates guest}, the guests menu and its player picker (1.21.0):
     * {@code duration} is "off" or a duration such as 1h or 1d. The caller has checked the switch and the plot owner.
     */
    List<String> guestDurations() {
        if (EstatesPlugin.guestMaxDuration(ep) >= 86_400_000L) return PlotPanel.GUEST_DURATIONS;
        if (EstatesPlugin.guestMaxDuration(ep) > 3_600_000L) return List.of("1h", Durations.format(EstatesPlugin.guestMaxDuration(ep)));
        return List.of(Durations.format(EstatesPlugin.guestMaxDuration(ep)));
    }

    void guestChange(Player player, Plot plot, UUID guest, String guestName, String duration) {
        if (duration.equalsIgnoreCase("off")) {
            boolean removed = plot.guests.remove(guest) != null;
            persistGuests();
            if (removed) EstatesPlugin.tell(ep, guest, "access-removed", "name", plot.name);
            EstatesPlugin.lang(ep).send(player, "guest-removed", "name", plot.name, "player", guestName);
            return;
        }
        long millis;
        try { millis = Durations.parse(duration); }
        catch (IllegalArgumentException wrong) { EstatesPlugin.lang(ep).send(player, "guest-duration", "max", Durations.format(EstatesPlugin.guestMaxDuration(ep))); return; }
        if (millis > EstatesPlugin.guestMaxDuration(ep)) { EstatesPlugin.lang(ep).send(player, "guest-duration", "max", Durations.format(EstatesPlugin.guestMaxDuration(ep))); return; }
        long now = System.currentTimeMillis();
        Long old = plot.guests.get(guest);
        if (old != null && now + millis < old) {
            long proposed = now + millis;
            EstatesPlugin.nextTick(ep, player, () -> ep.confirm(player, "guest-duration-label", "guest-shorten", () -> {
                long remaining = proposed - System.currentTimeMillis();
                if (ep.mayManageGuests(player, plot) && ep.plotNamed(plot.name) == plot && old.equals(plot.guests.get(guest)) && remaining > 0)
                    applyGuest(player, plot, guest, guestName, System.currentTimeMillis(), remaining);
            }, "player", guestName, "name", plot.name, "old", ep.deadline(player, old), "next", ep.deadline(player, proposed)));
            return;
        }
        applyGuest(player, plot, guest, guestName, now, millis);
    }

    private void applyGuest(Player player, Plot plot, UUID guest, String guestName, long now, long millis) {
        if (!plot.grantGuest(guest, now, millis, EstatesPlugin.guestMaxDuration(ep), EstatesPlugin.guestLimit(ep))) {
            EstatesPlugin.lang(ep).send(player, "guest-refused", "max", Integer.toString(EstatesPlugin.guestLimit(ep))); return;
        }
        persistGuests();
        EstatesPlugin.tell(ep, guest, "guest-rights", "name", plot.name, "until", ep.date(plot.guests.get(guest)));
        EstatesPlugin.lang(ep).send(player, "guest-added", "name", plot.name, "player", guestName, "until", ep.deadline(player, plot.guests.get(guest)));
    }

    /** The guests menu may change this plot's guests: switch on, permission, owner or bypass (same as the command). */
    boolean mayManageGuests(Player player, Plot plot) {
        return !EstatesPlugin.storageBlocked(ep, player) && EstatesPlugin.enabled(ep, Feature.GUESTS) && player.hasPermission("vystormestates.use") && plot != null && EstatesPlugin.plots(ep).named(plot.name) == plot
                && PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"));
    }

    /** "Add guest" without the player picker: the name in a Core text prompt, then the guests menu again. */
    void promptGuest(Player player, Plot plot, String duration) {
        ep.promptGuest(player, plot, duration, () -> PlotMenu.guests(ep, player, plot, duration));
    }

    void promptGuest(Player player, Plot plot, String duration, Runnable back) {
        if (EstatesPlugin.off(ep, player, Feature.GUESTS)) return;
        ep.dialogs().prompt(ep.owner(), player, EstatesPlugin.lang(ep).ref("guest-prompt-title"), EstatesPlugin.lang(ep).ref("guest-prompt"), "",
                text -> {
                    if (!text.isBlank() && ep.mayManageGuests(player, plot)) ep.guest(player, new String[]{"guest", text.trim(), duration, plot.name});
                    if (player.isOnline()) back.run();
                }, () -> { if (player.isOnline()) back.run(); }, Player::isOnline);
    }

    boolean openGuestsPanel(Player player, Plot plot) {
        if (EstatesPlugin.panelMenus(ep) == null) return false;
        try { return EstatesPlugin.panelMenus(ep).openGuests(player, plot); }
        catch (RuntimeException failure) {
            ep.getLogger().log(Level.FINE, "Guests panel unavailable; using chest menu", failure);
            return false;
        }
    }

    void guestList(Player player, String[] args) {
        if (EstatesPlugin.off(ep, player, Feature.GUESTS)) return;
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        Plot plot = EstatesPlugin.target(ep, player, args, 1);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) {
            EstatesPlugin.lang(ep).send(player, "not-owner"); return;
        }
        long now = System.currentTimeMillis();
        EstatesPlugin.lang(ep).send(player, "guests-header", "name", plot.name,
                "count", Long.toString(List.copyOf(plot.guests.values()).stream().filter(end -> end > now).count()));
        plot.guests.forEach((id, end) -> {
            if (end <= now) return;
            String name = Bukkit.getOfflinePlayer(id).getName();
            EstatesPlugin.lang(ep).send(player, "guests-entry", "player", name == null ? id.toString() : name, "until", ep.deadline(player, end));
        });
    }

    private void persistGuests() {
        try { EstatesPlugin.plots(ep).save(); }
        catch (IOException failure) { ep.getLogger().log(Level.SEVERE, "Could not save estates.yml", failure); }
    }

    void role(Player player, String[] args) {
        if (EstatesPlugin.off(ep, player, Feature.ROLES)) return;
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        if (args.length < 4) { EstatesPlugin.lang(ep).send(player, "roles-usage"); return; }
        Plot plot = EstatesPlugin.target(ep, player, args, 4);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) { EstatesPlugin.lang(ep).send(player, "not-owner"); return; }
        OfflinePlayer other = EstatesPlugin.core(ep).compat().platform().getOfflinePlayerIfCached(args[1]);
        if (other == null) { EstatesPlugin.lang(ep).send(player, "unknown-player", "player", args[1]); return; }
        Plot.Role right;
        try { right = Plot.Role.valueOf(args[2].toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException invalid) { EstatesPlugin.lang(ep).send(player, "roles-usage"); return; }
        if (!args[3].equalsIgnoreCase("on") && !args[3].equalsIgnoreCase("off")) { EstatesPlugin.lang(ep).send(player, "roles-usage"); return; }
        Map<UUID, java.util.Set<Plot.Role>> before = new java.util.LinkedHashMap<>(plot.roles);
        if (!plot.grantRole(other.getUniqueId(), right, args[3].equalsIgnoreCase("on"))) { EstatesPlugin.lang(ep).send(player, "roles-refused"); return; }
        try { EstatesPlugin.plots(ep).saveConfirmed(); }
        catch (IOException failure) {
            plot.roles.clear(); plot.roles.putAll(before); EstatesPlugin.lang(ep).send(player, "roles-storage");
            ep.getLogger().log(Level.SEVERE, "Could not save plot roles", failure); return;
        }
        EstatesPlugin.tell(ep, other.getUniqueId(), "access-role", "name", plot.name, "role", right.name().toLowerCase(Locale.ROOT), "state", args[3]);
        EstatesPlugin.lang(ep).send(player, "roles-saved", "player", args[1], "name", plot.name);
    }

    void roles(Player player, String[] args) {
        if (EstatesPlugin.off(ep, player, Feature.ROLES)) return;
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        Plot plot = EstatesPlugin.target(ep, player, args, 1);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) { EstatesPlugin.lang(ep).send(player, "not-owner"); return; }
        EstatesPlugin.lang(ep).send(player, "roles-header", "name", plot.name);
        plot.roles.forEach((id, rights) -> {
            String name = Bukkit.getOfflinePlayer(id).getName();
            EstatesPlugin.lang(ep).send(player, "roles-entry", "player", name == null ? id.toString() : name,
                    "rights", String.join(", ", rights.stream().sorted().map(r -> EstatesPlugin.lang(ep).plain(player, "roles-" + r.name().toLowerCase(Locale.ROOT))).toList()));
        });
    }

    void roleMenu(Player player, Plot plot) {
        ep.pickManagerTarget(player, plot, false);
    }

    void pickManagerTarget(Player player, Plot plot, boolean transfer) {
        Feature feature = transfer ? Feature.TRANSFER : Feature.ROLES;
        if (!ep.canManage(player, plot, feature)) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        String title = transfer ? "qol-transfer" : "roles-title";
        java.util.function.Consumer<String> selected = name -> {
            if (!ep.canManage(player, plot, feature)) return;
            if (transfer) ep.ownerAction(player, "transfer", name, plot.name);
            else PlotMenu.roles(ep, player, plot, name);
        };
        if (CoreApi.has("player-picker")) EstatesPicks.manager(ep, player, plot, title, selected);
        else ep.dialogs().prompt(ep.owner(), player, EstatesPlugin.lang(ep).ref(title), EstatesPlugin.lang(ep).ref("qol-player"), "", selected,
                () -> PlotMenu.detail(ep, player, plot), Player::isOnline);
    }
}
