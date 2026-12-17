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

/** The {@code /estates} command tree for Vystorm Core and its node helpers. Built on the server thread; handlers run where Core calls them. */
final class EstatesCommands {
    private EstatesCommands() {}

    // ------------------------------------------------------------------ commands

    /**
     * {@code /estates} as a Vystorm Core command tree: names, aliases, usage and help come from {@code commands.estates.*}
     * in the language files (e.g. {@code /grundstuecke markt}, {@code /地产 市场}); English always works. The handlers get
     * the old argument array (subcommand first, keywords as English keys), so menus that call {@link #ownerAction} and
     * the command behave alike. {@code p} may be {@code null} in tests that only inspect names and help.
     */
    static CommandSpec commandSpec(EstatesPlugin p) {
        String admin = "vystormestates.admin", use = "vystormestates.use";
        return CommandSpec.command("estates")
                .aliases("estate")
                .executes(ctx -> {
                    if (!EstatesPlugin.enabled(p, Feature.PLOTS)) p.lang().send(ctx.sender(), "feature-off");
                    else if (ctx.sender() instanceof Player player && p.hubOnBareCommand(player)) p.setupMenus().openHub(player);
                    else if (ctx.sender() instanceof Player player && p.menuOnBareCommand()) p.menu(player);
                    else ctx.registration().help(ctx.sender(), ctx.label(), 1);
                })
                .sub("menu", s -> gate(s, p, Feature.PLOT_MENU).permission(use).playerOnly().executes(ctx -> p.menu(ctx.player())))
                .sub("hub", s -> gate(s, p, Feature.HUB).permission(use).playerOnly().executes(ctx -> p.setupMenus().openHub(ctx.player())))
                .sub("tp", s -> gate(s, p, Feature.TELEPORT).permission("vystormestates.teleport").playerOnly()
                        .arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames())).executes(ctx -> p.tpCommand(ctx.player(), ctx.get("plot"))))
                .sub("createbar", s -> gate(s, p, Feature.SETUP_BAR).permission(admin).playerOnly()
                        .arg(Arg.word("action").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("exit"))))
                        .executes(ctx -> p.setupBar().command(ctx.player(), ctx.get("action") != null)))
                .sub("admin", s -> gate(s, p, Feature.ADMIN_MENU).permission(admin).playerOnly().executes(ctx -> p.setupMenus().openAdmin(ctx.player())))
                .sub("auto", s -> gate(s, p, Feature.AUTO_GRID).permission(admin).playerOnly()
                        .arg(Arg.word("size").suggests((ctx, prefix) -> List.of("16", "32", ctx.valueName("apply"), ctx.valueName("undo"), ctx.valueName("cancel"))))
                        .arg(Arg.word("road").optional().suggests(List.of("3", "5", "7")))
                        .arg(Arg.word("road-block").optional().suggests(List.of("STONE_BRICKS", "DIRT_PATH", "GRAVEL")))
                        .arg(Arg.word("border-block").optional().suggests(List.of("SMOOTH_STONE_SLAB", "OAK_FENCE", "none")))
                        .executes(ctx -> p.autoMode().command(ctx.player(), keyword(ctx, legacy(ctx, "auto"), 1, "apply", "undo", "cancel"))))
                .sub("detect", s -> gate(s, p, Feature.DETECTION).permission(admin).playerOnly()
                        .arg(Arg.word("action").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("list"), ctx.valueName("accept"), ctx.valueName("skip"), ctx.valueName("all"), ctx.valueName("cancel"))))
                        .arg(Arg.word("number").optional().suggests(List.of("1", "2")))
                        .executes(ctx -> p.autoMode().detectCommand(ctx.player(), keyword(ctx, legacy(ctx, "detect"), 1, "list", "accept", "skip", "all", "cancel"))))
                .sub("info", s -> gate(s, p, Feature.INFO).arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.plotNames()))
                        .executes(ctx -> p.infoCommand(ctx.sender(), legacy(ctx, "info"))))
                .sub("list", s -> gate(s, p, Feature.INFO).arg(Arg.word("filter").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("all"), ctx.valueName("free"), ctx.valueName("mine"))))
                        .executes(ctx -> p.list(ctx.sender(), keyword(ctx, legacy(ctx, "list"), 1, "all", "free", "mine"))))
                .sub("market", s -> gate(s, p, Feature.MARKET).playerOnly().arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.marketNames()))
                        .executes(ctx -> p.market(ctx.player(), legacy(ctx, "market"))))
                .sub("notices", s -> gate(s, p, Feature.PLOTS).permission(use).playerOnly().arg(Arg.word("kind").suggests(List.of("offers", "greetings", "auctions")))
                        .executes(ctx -> p.notices(ctx.player(), ctx.<String>get("kind"))))
                .sub("alerts", s -> gate(s, p, Feature.ALERTS).permission(use).playerOnly().executes(ctx -> p.alertsCommand(ctx.player(), null, null))
                        .sub("watch", w -> w.arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.plotNames()))
                                .executes(ctx -> p.alertsCommand(ctx.player(), "watch", ctx.get("plot"))))
                        .sub("price", w -> w.arg(Arg.word("amount").suggests((ctx, prefix) -> List.of(ctx.valueName("off"))))
                                .executes(ctx -> p.alertsCommand(ctx.player(), "price", ctx.keyword(ctx.get("amount"), "off") != null ? "off" : ctx.get("amount")))))
                .sub("auction", s -> (p == null ? s : s.visibleWhen(() -> EstatesPlugin.enabled(p, Feature.PLOTS) && (EstatesPlugin.enabled(p, Feature.AUCTIONS) || !p.auctionNames().isEmpty()))).permission(use).executes(ctx -> p.auctionList(ctx.sender()))
                        .sub("bid", w -> w.playerOnly().arg(Arg.word("plot").suggests((ctx, prefix) -> p.auctionNames())).arg(Arg.word("amount").suggests((ctx, prefix) -> EstatesPlugin.bidSuggestion(p, ctx.get("plot"))))
                                .executes(ctx -> p.auctionBid(ctx.player(), ctx.get("plot"), ctx.get("amount"))))
                        .sub("start", w -> w.permission(admin).arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames())).arg(Arg.word("hours").suggests(List.of("6", "24", "72")))
                                .arg(Arg.word("minimum").optional().suggests(List.of("0", "100"))).executes(ctx -> p.auctionStart(ctx.sender(), ctx.get("plot"), ctx.get("hours"), ctx.get("minimum"))))
                        .sub("cancel", w -> w.permission(admin).arg(Arg.word("plot").suggests((ctx, prefix) -> p.auctionNames()))
                                .executes(ctx -> p.auctionCancel(ctx.sender(), ctx.get("plot")))))
                .sub("show", s -> gate(s, p, Feature.BORDER).playerOnly().arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.plotNames()))
                        .executes(ctx -> p.show(ctx.player(), legacy(ctx, "show"))))
                .sub("add", s -> owner(gate(s, p, Feature.MEMBERS), p, "add").arg(Arg.playerName("player")).arg(plotArg(p)))
                .sub("remove", s -> owner(gate(s, p, Feature.MEMBERS), p, "remove").arg(Arg.playerName("player")).arg(plotArg(p)))
                .sub("transfer", s -> owner(gate(s, p, Feature.TRANSFER), p, "transfer").arg(Arg.playerName("player")).arg(plotArg(p)))
                .sub("extend", s -> owner(gate(s, p, Feature.PLOTS), p, "extend").arg(plotArg(p, true)))
                .sub("autorenew", s -> owner(gate(s, p, Feature.AUTO_RENEW), p, "autorenew").arg(plotArg(p, true)))
                .sub("resell", s -> gate(s, p, Feature.RESALE).permission(use).playerOnly()
                        .arg(Arg.word("price").suggests((ctx, prefix) -> List.of(ctx.valueName("off"))))
                        .arg(plotArg(p))
                        .executes(ctx -> p.ownerCommand(ctx.player(), "resell", keyword(ctx, legacy(ctx, "resell"), 1, "off"))))
                .sub("greeting", s -> gate(s, p, Feature.GREETINGS).permission(use).playerOnly()
                        .arg(Arg.greedy("text").suggests((ctx, prefix) -> List.of(ctx.valueName("off"))))
                        .executes(ctx -> p.greeting(ctx.player(), ctx.get("text"), ctx.keyword(ctx.get("text"), "off") != null)))
                .sub("leave", s -> owner(gate(s, p, Feature.LEAVE), p, "leave").arg(plotArg(p)))
                .sub("sell", s -> owner(gate(s, p, Feature.LEAVE), p, "sell").arg(plotArg(p)))
                .sub("resign", s -> gate(s, p, Feature.MEMBERS).permission(use).playerOnly()
                        .arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.membershipNames(ctx.player())))
                        .executes(ctx -> p.resign(ctx.player(), legacy(ctx, "resign"))))
                .sub("guest", s -> gate(s, p, Feature.GUESTS).permission(use).playerOnly()
                        .arg(Arg.playerName("player"))
                        .arg(Arg.word("duration").suggests((ctx, prefix) -> List.of("1h", "1d", ctx.valueName("off"))))
                        .arg(plotArg(p))
                        .executes(ctx -> p.guest(ctx.player(), keyword(ctx, legacy(ctx, "guest"), 2, "off"))))
                .sub("guests", s -> gate(s, p, Feature.GUESTS).permission(use).playerOnly().arg(plotArg(p))
                        .executes(ctx -> p.guestList(ctx.player(), legacy(ctx, "guests"))))
                .sub("role", s -> gate(s, p, Feature.ROLES).permission(use).playerOnly().arg(Arg.playerName("player"))
                        .arg(Arg.word("right").suggests(List.of("visitor", "container", "build")))
                        .arg(Arg.word("state").suggests(List.of("on", "off"))).arg(plotArg(p))
                        .executes(ctx -> p.role(ctx.player(), legacy(ctx, "role"))))
                .sub("roles", s -> gate(s, p, Feature.ROLES).permission(use).playerOnly().arg(plotArg(p))
                        .executes(ctx -> p.roles(ctx.player(), legacy(ctx, "roles"))))
                .sub("pos1", s -> gate(s, p, Feature.PLOTS).permission(admin).playerOnly().executes(ctx -> p.adminCommand(ctx.sender(), "pos1", legacy(ctx, "pos1"))))
                .sub("pos2", s -> gate(s, p, Feature.PLOTS).permission(admin).playerOnly().executes(ctx -> p.adminCommand(ctx.sender(), "pos2", legacy(ctx, "pos2"))))
                .sub("create", s -> gate(s, p, Feature.PLOTS).permission(admin).playerOnly()
                        .arg(Arg.word("name").optional().suggests(List.of("plot-1")))
                        .arg(Arg.word("mode").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("rent"), ctx.valueName("buy"))))
                        .arg(Arg.word("price").optional().suggests(List.of("0", "100")))
                        .arg(Arg.word("period").optional().suggests(List.of("1d", "7d", "30d")))
                        .arg(Arg.word("max-ahead").optional().suggests(List.of("30d", "90d")))
                        .arg(Arg.word("full-height").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("true"), ctx.valueName("false"))))
                        .executes(ctx -> p.adminCommand(ctx.sender(), "create",
                                keyword(ctx, keyword(ctx, legacy(ctx, "create"), 2, "rent", "buy"), 6, "true", "false", "full"))))
                .sub("delete", s -> destructiveAdmin(gate(s, p, Feature.PLOTS), p, "delete"))
                .sub("setprice", s -> admin(gate(s, p, Feature.PLOTS), p, "setprice").arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames())).arg(Arg.word("price").suggests(List.of("0", "100"))))
                .sub("reset", s -> destructiveAdmin(gate(s, p, Feature.PLOTS), p, "reset"))
                .sub("snapshot", s -> admin(gate(s, p, Feature.SNAPSHOTS), p, "snapshot").arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames()))
                        .arg(Arg.word("min-y").optional()).arg(Arg.word("max-y").optional()))
                .sub("restore", s -> destructiveAdmin(gate(s, p, Feature.SNAPSHOTS), p, "restore"))
                .sub("reload", s -> s.permission(admin).executes(ctx -> p.reload(ctx.sender())))
                .build();
    }

    /**
     * Keeps a subcommand out of help and tab completion while its switch (or plots.enabled) is off, asked at every
     * completion so a switch applies at once; it still answers the off message.
     */
    static CommandSpec.Builder gate(CommandSpec.Builder sub, EstatesPlugin p, Feature feature) {
        return p == null ? sub : sub.visibleWhen(() -> EstatesPlugin.enabled(p, feature));
    }

    private static Arg<String> plotArg(EstatesPlugin p) { return plotArg(p, false); }

    private static Arg<String> plotArg(EstatesPlugin p, boolean rentals) {
        return Arg.word("plot").optional().suggests((ctx, prefix) -> p.manageableNames(ctx.player(), rentals));
    }

    /** Owner command node: in game, {@code vystormestates.use}, then the old owner checks. */
    private static CommandSpec.Builder owner(CommandSpec.Builder s, EstatesPlugin p, String sub) {
        return s.permission("vystormestates.use").playerOnly().executes(ctx -> p.ownerCommand(ctx.player(), sub, legacy(ctx, sub)));
    }

    /** Admin command node, also from the console. */
    private static CommandSpec.Builder admin(CommandSpec.Builder s, EstatesPlugin p, String sub) {
        return s.permission("vystormestates.admin").executes(ctx -> p.adminCommand(ctx.sender(), sub, legacy(ctx, sub)));
    }

    private static CommandSpec.Builder destructiveAdmin(CommandSpec.Builder node, EstatesPlugin plugin, String operation) {
        return admin(node, plugin, operation)
                .arg(Arg.word("plot").suggests((ctx, prefix) -> plugin.plotNames()))
                .arg(Arg.word("confirm").optional().suggests((ctx, prefix) ->
                        ctx.isPlayer() ? List.of() : List.of(ctx.<String>get("plot"))));
    }

    /** The old argument array: the subcommand's English id, then the typed arguments. */
    static String[] legacy(CommandContext ctx, String sub) {
        List<String> out = new ArrayList<>();
        out.add(sub);
        for (Arg<?> arg : ctx.node().args()) {
            Object value = ctx.get(arg.id());
            if (value == null) break;
            out.add(value.toString());
        }
        return out.toArray(String[]::new);
    }

    /** Replaces {@code args[index]} by its English keyword when it names one of {@code keys} in any language. */
    static String[] keyword(CommandContext ctx, String[] args, int index, String... keys) {
        if (index < args.length) {
            String key = ctx.keyword(args[index], keys);
            if (key != null) args[index] = key;
        }
        return args;
    }
}
