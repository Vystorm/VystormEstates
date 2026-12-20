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

/** Owner commands of {@link EstatesPlugin}: plot lists, greetings, creation terms and the owner's plot settings. Server thread only. */
final class EstatesOwnerActions {
    private final EstatesPlugin ep;

    EstatesOwnerActions(EstatesPlugin ep) { this.ep = ep; }

    void list(CommandSender sender, String[] args) {
        if (EstatesPlugin.off(ep, sender, Feature.INFO)) return;
        String filter = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "all";
        List<Plot> shown = new ArrayList<>();
        for (Plot plot : EstatesPlugin.plots(ep).all()) {
            if (filter.equals("free") && plot.owned()) continue;
            if (filter.equals("mine") && !(sender instanceof Player player && (player.getUniqueId().equals(plot.owner) || plot.members.contains(player.getUniqueId())))) continue;
            shown.add(plot);
        }
        EstatesPlugin.lang(ep).send(sender, "list-header", "count", Integer.toString(shown.size()));
        for (Plot plot : shown)
            EstatesPlugin.lang(ep).send(sender, "list-entry", "name", plot.name, "price", ep.money(plot.price), "mode", EstatesPlugin.lang(ep).plain(sender, plot.mode == Plot.Mode.RENT ? "mode-rent" : "mode-buy"),
                    "owner", plot.owned() ? plot.ownerName : EstatesPlugin.lang(ep).plain(sender, "free"));
    }

    void clearSign(Plot.SignAt at) {
        World world = Bukkit.getWorld(at.world());
        if (world == null || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) {
            EstatesPlugin.plots(ep).retiredSigns.add(at);
            return;
        }
        EstatesPlugin.atPlace(ep, new Location(world, at.x(), at.y(), at.z()), () -> { // on the thread of its place (Folia)
            if (world.getBlockAt(at.x(), at.y(), at.z()).getState() instanceof Sign sign) {
                sign.setWaxed(EstatesPlugin.plots(ep).previouslyWaxed.contains(at));
                for (int i = 0; i < 4; i++) SignText.line(EstatesPlugin.core(ep).compat().platform(), sign.getSide(Side.FRONT), i, Component.empty());
                sign.update(true, false);
            }
        });
    }

    void createTerms(Player player, String mode) {
        if (!EstatesPlugin.mayCreate(ep, player)) return;
        List<DialogInput> fields = new ArrayList<>();
        fields.add(DialogInput.text("name", EstatesPlugin.lang(ep).component(player, "commands.estates.sub.create.args.name")).maxLength(32).build());
        fields.add(DialogInput.text("price", EstatesPlugin.lang(ep).component(player, "panel.price")).initial("0").build());
        String period = ep.getConfig().getString("defaults.period", "7d"), ahead = ep.getConfig().getString("defaults.max-ahead", "30d");
        if (mode.equals("rent")) {
            fields.add(DialogInput.text("period", EstatesPlugin.lang(ep).component(player, "commands.estates.sub.create.args.period")).initial(period).build());
            fields.add(DialogInput.text("ahead", EstatesPlugin.lang(ep).component(player, "commands.estates.sub.create.args.max-ahead")).initial(ahead).build());
        }
        fields.add(DialogInput.bool("height", EstatesPlugin.lang(ep).component(player, "commands.estates.sub.create.args.full-height"))
                .initial(ep.getConfig().getBoolean("defaults.full-height", true)).build());
        ep.dialogs().open(ep.owner(), player, new DialogRequest(EstatesPlugin.lang(ep).component(player, "qol-create"), List.of(), fields,
                List.of(new DialogButton(EstatesPlugin.lang(ep).component(player, "qol-preview"), (who, response) -> {
                    if (EstatesPlugin.mayCreate(ep, player)) EstatesPlugin.create(ep, player, new String[]{"create", java.util.Objects.toString(response.getText("name"), "").trim(), mode,
                            java.util.Objects.toString(response.getText("price"), "").trim(),
                            mode.equals("rent") ? response.getText("period") : period, mode.equals("rent") ? response.getText("ahead") : ahead,
                            String.valueOf(response.getBoolean("height"))}, true);
                })), viewer -> EstatesPlugin.mayCreate(ep, viewer), () -> {}));
    }

    /** {@code /estates greeting TEXT|off}: the welcome line of the plot the owner stands in. */
    void greeting(Player player, String text, boolean off) {
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        if (!EstatesPlugin.greetingsOn(ep)) { EstatesPlugin.lang(ep).send(player, "feature-off"); return; }
        // a greeting is shown with the enter message, which needs Core's region register
        for (Feature needed : List.of(Feature.ENTER_MESSAGES, Feature.REGIONS))
            if (!EstatesPlugin.enabled(ep, needed)) { EstatesPlugin.lang(ep).send(player, "feature-needs", "switch", needed.path, "name", EstatesPlugin.lang(ep).plain(player, needed.label())); return; }
        Plot plot = EstatesPlugin.target(ep, player, new String[] {"greeting"}, 1);
        if (plot == null) return;
        greeting(player, plot, text, off);
    }

    /** Whether the plot menu offers "Greeting" to this player: greetings work on this server and the player owns the plot. */
    boolean greetingButton(Player player, Plot plot) {
        return plot != null && player.hasPermission("vystormestates.use") && EstatesPlugin.greetingsOn(ep)
                && EstatesPlugin.enabled(ep, Feature.ENTER_MESSAGES) && EstatesPlugin.enabled(ep, Feature.REGIONS)
                && (player.getUniqueId().equals(plot.owner) || player.hasPermission("vystormestates.bypass") && plot.owned());
    }

    /** "Greeting" of the plot menu (1.27.0): the current line to edit; an empty line removes it. Every check runs again. */
    void promptGreeting(Player player, Plot plot) {
        if (EstatesPlugin.off(ep, player, Feature.GREETINGS)) return;
        ep.dialogs().prompt(ep.owner(), player, EstatesPlugin.lang(ep).ref("greeting-prompt-title"), EstatesPlugin.lang(ep).ref("greeting-prompt"),
                plot.greeting == null ? "" : plot.greeting,
                text -> {
                    if (ep.plotNamed(plot.name) != plot) return;
                    if (text.isBlank() && plot.greeting == null) return;
                    greeting(player, plot, text, text.isBlank());
                }, () -> { }, Player::isOnline);
    }

    /** Sets or clears the welcome line of this plot after the same checks as the command. */
    void greeting(Player player, Plot plot, String text, boolean off) {
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        if (!EstatesPlugin.greetingsOn(ep)) { EstatesPlugin.lang(ep).send(player, "feature-off"); return; }
        for (Feature needed : List.of(Feature.ENTER_MESSAGES, Feature.REGIONS))
            if (!EstatesPlugin.enabled(ep, needed)) { EstatesPlugin.lang(ep).send(player, "feature-needs", "switch", needed.path, "name", EstatesPlugin.lang(ep).plain(player, needed.label())); return; }
        boolean owner = player.getUniqueId().equals(plot.owner) || player.hasPermission("vystormestates.bypass") && plot.owned();
        if (!owner) { EstatesPlugin.lang(ep).send(player, "not-owner"); return; }
        String cleaned = off ? null : Plot.cleanGreeting(text, EstatesPlugin.greetingMax(ep));
        plot.greeting = cleaned;
        ep.save();
        if (cleaned == null) EstatesPlugin.lang(ep).send(player, "greeting-cleared", "name", plot.name);
        else EstatesPlugin.lang(ep).send(player, "greeting-set", "name", plot.name, "greeting", net.kyori.adventure.text.Component.text(cleaned));
    }

    void ownerCommand(Player player, String sub, String[] args) {
        Feature needed = switch (sub) {
            case "add", "remove" -> Feature.MEMBERS;
            case "autorenew" -> Feature.AUTO_RENEW;
            case "transfer" -> Feature.TRANSFER;
            case "leave", "sell" -> Feature.LEAVE;
            case "resell" -> Feature.RESALE;
            default -> Feature.PLOTS;
        };
        if (EstatesPlugin.off(ep, player, needed)) return;
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        boolean memberCommand = sub.equals("add") || sub.equals("remove") || sub.equals("transfer") || sub.equals("resell");
        if (memberCommand && args.length < 2) {
            EstatesPlugin.lang(ep).send(player, sub.equals("resell") ? "usage-resell" : sub.equals("transfer") ? "qol-transfer-usage" : "usage-members");
            return;
        }
        Plot plot = EstatesPlugin.target(ep, player, args, memberCommand ? 2 : 1);
        if (plot == null) return;
        boolean owner = player.getUniqueId().equals(plot.owner) || player.hasPermission("vystormestates.bypass") && plot.owned();
        if (!owner) { EstatesPlugin.lang(ep).send(player, "not-owner"); return; }
        switch (sub) {
            case "add", "remove" -> {
                OfflinePlayer other = EstatesPlugin.core(ep).compat().platform().getOfflinePlayerIfCached(args[1]);
                if (other == null) { EstatesPlugin.lang(ep).send(player, "unknown-player", "player", args[1]); return; }
                UUID otherId = other.getUniqueId();
                String shown = other.getName() == null ? args[1] : other.getName();
                // the owner is no member of their own plot; removing someone without access must not message them
                if (sub.equals("add") && otherId.equals(plot.owner)) { EstatesPlugin.lang(ep).send(player, "member-owner", "player", shown, "name", plot.name); return; }
                if (sub.equals("remove") && !plot.members.contains(otherId) && !plot.guests.containsKey(otherId) && !plot.roles.containsKey(otherId)) {
                    EstatesPlugin.lang(ep).send(player, "member-none", "player", shown, "name", plot.name);
                    return;
                }
                if (sub.equals("add")) plot.members.add(other.getUniqueId());
                else plot.members.remove(other.getUniqueId());
                plot.guests.remove(other.getUniqueId());
                plot.roles.remove(other.getUniqueId());
                ep.save();
                EstatesPlugin.tell(ep, other.getUniqueId(), sub.equals("add") ? "member-rights" : "access-removed", "name", plot.name);
                EstatesPlugin.lang(ep).send(player, sub.equals("add") ? "member-added" : "member-removed", "player", other.getName() == null ? args[1] : other.getName(), "name", plot.name);
            }
            case "extend" -> {
                if (plot.mode != Plot.Mode.RENT) { EstatesPlugin.lang(ep).send(player, "not-rent"); return; }
                EstatesPlugin.extend(ep, player, plot);
            }
            case "autorenew" -> {
                if (plot.mode != Plot.Mode.RENT) { EstatesPlugin.lang(ep).send(player, "not-rent"); return; }
                plot.autoRenew = !plot.autoRenew;
                if (plot.autoRenew) plot.acceptedRent = plot.price;
                ep.save();
                EstatesPlugin.lang(ep).send(player, plot.autoRenew ? "auto-renew-on" : "auto-renew-off", "name", plot.name, "price", ep.money(plot.price));
            }
            case "resell" -> EstatesPlugin.resell(ep, player, plot, args[1]);
            case "transfer" -> {
                OfflinePlayer other = EstatesPlugin.core(ep).compat().platform().getOfflinePlayerIfCached(args[1]);
                if (other == null) { EstatesPlugin.lang(ep).send(player, "unknown-player", "player", args[1]); return; }
                UUID previousOwner = plot.owner;
                if (previousOwner.equals(other.getUniqueId()) || player.getUniqueId().equals(other.getUniqueId())) { EstatesPlugin.lang(ep).send(player, "qol-self"); return; }
                ep.confirm(player, "qol-transfer", "qol-transfer-confirm", () -> {
                    if (!ep.canManage(player, plot, Feature.TRANSFER) || !previousOwner.equals(plot.owner)) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
                    Player online = other.getPlayer();
                    if (online != null && EstatesPlugin.reservedAndOwned(ep, online.getUniqueId()) >= EstatesPlugin.limit(ep, online)) { EstatesPlugin.lang(ep).send(player, "limit-other", "player", online.getName()); return; }
                    plot.warningDeadline = plot.inactivityWarning = plot.recoveryUntil = 0;
                    plot.owner = other.getUniqueId();
                    plot.ownerName = other.getName() == null ? args[1] : other.getName();
                    plot.members.clear();
                    plot.guests.clear();
                    plot.roles.clear();
                    plot.autoRenew = false;
                    plot.resalePrice = 0;
                    plot.greeting = null;
                    ep.save();
                    EstatesPlugin.updateSigns(ep, plot);
                    EstatesPlugin.lang(ep).send(player, "transferred", "name", plot.name, "player", plot.ownerName);
                    if (online != null) EstatesPlugin.lang(ep).send(online, "received", "name", plot.name, "player", player.getName());
                }, "name", plot.name, "player", args[1]);
            }
            case "leave", "sell" -> ep.confirmLeave(player, plot);
            default -> { }
        }
    }

}
