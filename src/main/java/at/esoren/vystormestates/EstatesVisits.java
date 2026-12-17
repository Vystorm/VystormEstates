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

/** Visits of {@link EstatesPlugin}: plot borders and entry notices, teleporting to plots and the hub. Server thread only (entity thread on Folia). */
final class EstatesVisits {
    private final EstatesPlugin ep;

    EstatesVisits(EstatesPlugin ep) { this.ep = ep; }

    /** Border of the plot as particles at the player's height for ten seconds. */
    void show(Player player, String[] args) {
        if (EstatesPlugin.off(ep, player, Feature.BORDER)) return;
        Plot plot = EstatesPlugin.target(ep, player, args, 1);
        if (plot != null) ep.showBorder(player, plot);
    }

    void showBorder(Player player, Plot plot) {
        if (EstatesPlugin.off(ep, player, Feature.BORDER)) return;
        if (!plot.world.equals(player.getWorld().getName())) { EstatesPlugin.lang(ep).send(player, "other-world"); return; }
        var previous = EstatesPlugin.borders(ep).remove(player.getUniqueId());
        if (previous != null) previous.cancel();
        double[] heights = ep.fullHeight(plot) ? new double[]{player.getLocation().getY() + 0.2} : new double[]{plot.minY + 0.1, plot.maxY + 0.9};
        double x0 = plot.minX, x1 = plot.maxX + 1, z0 = plot.minZ, z1 = plot.maxZ + 1;
        List<Vystorm.vystorm_core.visual.Point3> points = new ArrayList<>();
        int perEdgeX = (int) Math.clamp((x1 - x0) * 2, 4, 200), perEdgeZ = (int) Math.clamp((z1 - z0) * 2, 4, 200);
        for (double y : heights) {
            var p = (java.util.function.BiFunction<Double, Double, Vystorm.vystorm_core.visual.Point3>) (x, z) -> new Vystorm.vystorm_core.visual.Point3(x, y, z);
            points.addAll(EstatesPlugin.core(ep).particle().paths().line(p.apply(x0, z0), p.apply(x1, z0), perEdgeX));
            points.addAll(EstatesPlugin.core(ep).particle().paths().line(p.apply(x1, z0), p.apply(x1, z1), perEdgeZ));
            points.addAll(EstatesPlugin.core(ep).particle().paths().line(p.apply(x1, z1), p.apply(x0, z1), perEdgeX));
            points.addAll(EstatesPlugin.core(ep).particle().paths().line(p.apply(x0, z1), p.apply(x0, z0), perEdgeZ));
        }
        org.bukkit.Particle.DustOptions dust = new org.bukkit.Particle.DustOptions(plot.owned() ? org.bukkit.Color.fromRGB(0xE3B04B) : org.bukkit.Color.fromRGB(0x3A7D44), 1.4f);
        int[] runs = {0};
        org.bukkit.scheduler.BukkitTask[] handle = new org.bukkit.scheduler.BukkitTask[1];
        handle[0] = EstatesPlugin.tasks(ep).entityTimer(player, 0L, 10L, () -> {
            if (!player.isOnline() || !plot.world.equals(player.getWorld().getName()) || runs[0]++ >= 20) {
                handle[0].cancel();
                EstatesPlugin.borders(ep).remove(player.getUniqueId(), handle[0]);
                return;
            }
            EstatesPlugin.core(ep).particle().visuals().particles(player, org.bukkit.Particle.DUST, points, dust);
        });
        EstatesPlugin.borders(ep).put(player.getUniqueId(), handle[0]);
        EstatesPlugin.lang(ep).send(player, "showing", "name", plot.name);
    }

    boolean recentEntry(Player player, Plot plot, String kind, long now) {
        Map<String, Long> recent = EstatesPlugin.enterButtons(ep).computeIfAbsent(player.getUniqueId(), unused -> new HashMap<>());
        recent.values().removeIf(time -> now - time >= 600_000L);
        return recent.putIfAbsent(kind + "/" + plot.name, now) != null;
    }

    void notices(Player player, String kind) {
        if (!List.of("offers", "greetings", "auctions").contains(kind)) { EstatesPlugin.lang(ep).send(player, "notices-usage"); return; }
        var key = new org.bukkit.NamespacedKey(ep.owner(), "mute-" + kind);
        if (EstatesPlugin.muted(ep, player, kind)) player.getPersistentDataContainer().remove(key);
        else player.getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        EstatesPlugin.lang(ep).send(player, EstatesPlugin.muted(ep, player, kind) ? "notices-muted" : "notices-enabled", "kind", kind);
    }

    void showEntry(Player player, Plot plot, Location at) {
        if (!EstatesPlugin.flags(ep).enterMessages().test(player, at)) return;
        EstatesPlugin.enterButton(ep, player, plot);
        if (!EstatesPlugin.enterMessages(ep) || EstatesPlugin.muted(ep, player, "greetings") || recentEntry(player, plot, "greeting", System.currentTimeMillis())) return;
        if (plot.owned() && EstatesPlugin.resaleEnabled(ep) && plot.forResale())
            EstatesPlugin.core(ep).compat().platform().sendActionBar(player, EstatesPlugin.lang(ep).component(player, "enter-resale", "name", plot.name, "owner", plot.ownerName, "price", ep.money(plot.resalePrice)));
        else if (plot.owned() && EstatesPlugin.greetingsOn(ep) && plot.greeting != null)
            EstatesPlugin.core(ep).compat().platform().sendActionBar(player, EstatesPlugin.lang(ep).component(player, "enter-greeting", "name", plot.name, "owner", plot.ownerName, "greeting", net.kyori.adventure.text.Component.text(plot.greeting)));
        else if (plot.owned()) EstatesPlugin.core(ep).compat().platform().sendActionBar(player, EstatesPlugin.lang(ep).component(player, "enter-owned", "name", plot.name, "owner", plot.ownerName));
        else EstatesPlugin.core(ep).compat().platform().sendActionBar(player, EstatesPlugin.lang(ep).component(player, plot.mode == Plot.Mode.RENT ? "enter-rent" : "enter-buy", "name", plot.name,
                "price", ep.money(plot.price), "period", Durations.format(plot.period)));
    }

    /** {@code /estates tp PLOT}. */
    void tpCommand(Player player, String name) {
        Plot plot = EstatesPlugin.plots(ep).named(name);
        if (plot == null) { EstatesPlugin.lang(ep).send(player, "unknown-plot", "name", name == null ? "" : name); return; }
        ep.hubTeleport(player, plot, false);
    }

    /**
     * Teleport from the hub, {@code /estates tp} or the admin menu: needs {@code teleport.enabled} and
     * {@code vystormestates.teleport}; players wait {@code hub.teleport-cooldown} between teleports (admins and
     * {@code vystormestates.bypass} do not). Lands in front of the plot's sign, else on top of its centre.
     */
    void hubTeleport(Player player, Plot plot, boolean adminView) {
        if (!EstatesPlugin.enabled(ep, Feature.TELEPORT)) { EstatesPlugin.lang(ep).send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormestates.teleport") && !(adminView && player.hasPermission("vystormestates.admin"))) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        long cooldown = adminView || player.hasPermission("vystormestates.bypass") ? 0 : ep.teleportCooldown();
        long now = System.currentTimeMillis();
        Long last = EstatesPlugin.hubTeleports(ep).get(player.getUniqueId());
        if (cooldown > 0 && last != null && now - last < cooldown) {
            EstatesPlugin.lang(ep).send(player, "setup.hub-cooldown", "left", Durations.format(cooldown - (now - last)));
            return;
        }
        EstatesPlugin.hubTeleports(ep).put(player.getUniqueId(), now);
        // the landing is looked up on the thread of the plot's place (Folia), the reply comes on the player's thread
        EstatesPlugin.atPlace(ep, MarketMenu.middle(plot), () -> {
            MarketMenu.Landing landing = MarketMenu.landing(plot);
            Location target = landing != null ? landing.location() : EstatesBlocks.centre(plot);
            if (target == null) { EstatesPlugin.hubTeleports(ep).remove(player.getUniqueId(), now); EstatesPlugin.lang(ep).send(player, "no-landing", "name", plot.name); return; }
            EstatesPlugin.core(ep).compat().platform().teleportAsync(player, target).whenComplete((ok, failure) -> {
                if (failure != null || !Boolean.TRUE.equals(ok)) EstatesPlugin.hubTeleports(ep).remove(player.getUniqueId(), now);
                EstatesPlugin.nextTick(ep, player, () -> {
                    if (!player.isOnline()) return;
                    if (failure != null || !Boolean.TRUE.equals(ok)) EstatesPlugin.lang(ep).send(player, "failed");
                    else EstatesPlugin.lang(ep).send(player, "plot-teleported", "name", plot.name);
                });
            });
        });
    }

    long teleportCooldown() {
        String raw = ep.getConfig().getString("hub.teleport-cooldown", "30s");
        if (raw == null || raw.isBlank() || raw.trim().matches("0+[a-zA-Z]?") || raw.equalsIgnoreCase("off")) return 0;
        try { return Durations.parse(raw); } catch (IllegalArgumentException wrong) { return 30_000L; }
    }

}
