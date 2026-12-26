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

/** Plot alerts of {@link EstatesPlugin}: who wants to hear about free plots, the announcements and {@code /estates alerts}. Server thread only. */
final class EstatesAlerts {
    private final EstatesPlugin ep;

    EstatesAlerts(EstatesPlugin ep) { this.ep = ep; }

    /** Reads alerts.yml once at start; a file with a YAML error is left as it is (and copied aside before a later write). */
    void loadAlerts(File file) {
        EstatesPlugin.alertsFile(ep, file);
        EstatesPlugin.alertsProblem(ep, EstatesPlugin.core(ep).data().yaml().problem(file));
        if (EstatesPlugin.alertsProblem(ep) != null) {
            ep.getLogger().severe("alerts.yml has a YAML error at " + EstatesPlugin.alertsProblem(ep) + "; plot alerts are not loaded. The file stays as it is until an alert changes, then it is copied aside first.");
            return;
        }
        if (file.exists()) EstatesPlugin.alerts(ep).load(org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file));
    }

    void saveAlerts() {
        if (EstatesPlugin.alertsFile(ep) == null || !EstatesPlugin.alerts(ep).dirty()) return;
        try {
            var yaml = EstatesPlugin.core(ep).data().yaml();
            File file = EstatesPlugin.alertsFile(ep);
            // never write over the broken file unless its copy exists (Core logs the copy or why it failed)
            if (EstatesPlugin.alertsProblem(ep) != null && file.exists() && yaml.backupBroken(file, ep.getLogger()) == null && yaml.problem(file) != null)
                throw new IOException("alerts.yml has a YAML error and could not be copied aside");
            EstatesPlugin.alertsProblem(ep, null);
            EstatesPlugin.core(ep).data().files().write(EstatesPlugin.alertsFile(ep).toPath(), EstatesPlugin.alerts(ep).save());
        } catch (IOException failure) { ep.getLogger().warning("Could not save alerts.yml: " + failure); }
    }

    /** Tells watchers and matching price alerts that a plot is available now (chat when online, else the Core inbox). */
    void announceAvailable(Plot plot, double price, boolean resale, UUID seller) {
        announceAvailable(plot, price, resale, seller, 0);
    }

    void announceAvailable(Plot plot, double price, boolean resale, UUID seller, double previousPrice) {
        if (!ep.alertsEnabled() || plot == null) return;
        for (UUID id : EstatesPlugin.alerts(ep).matches(plot.name, price, seller)) {
            if (previousPrice > 0 && (EstatesPlugin.alerts(ep).of(id).maxPrice < price || EstatesPlugin.alerts(ep).of(id).maxPrice >= previousPrice)) continue;
            Player online = Bukkit.getPlayer(id);
            String key = resale ? "alert.resale" : "alert.free";
            if (online != null) EstatesPlugin.core(ep).compat().platform().sendMessage(online, EstatesPlugin.lang(ep).component(online, key, "name", plot.name, "price", ep.money(price), "world", plot.world)
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/estates market " + plot.name)));
            else EstatesPlugin.core(ep).message().inbox().send(ep.owner(), id, key + "-inbox", "name", plot.name, "price", ep.money(price), "world", plot.world);
        }
    }

    void alertsCommand(Player player, String action, String value) {
        if (!ep.alertsEnabled()) { EstatesPlugin.lang(ep).send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        if (action == null) {
            PlotAlerts.Alerts mine = EstatesPlugin.alerts(ep).of(player.getUniqueId());
            if (mine.empty()) { EstatesPlugin.lang(ep).send(player, "alert.none"); return; }
            if (!mine.plots.isEmpty()) EstatesPlugin.lang(ep).send(player, "alert.watching", "plots", String.join(", ", mine.plots));
            if (mine.maxPrice > 0) EstatesPlugin.lang(ep).send(player, "alert.price-set", "price", ep.money(mine.maxPrice));
            return;
        }
        if (action.equals("watch")) {
            Plot plot = value == null ? EstatesPlugin.here(ep, player) : EstatesPlugin.plots(ep).named(value);
            if (plot == null) { EstatesPlugin.lang(ep).send(player, "unknown-plot", "name", value == null ? "" : value); return; }
            String result = EstatesPlugin.alerts(ep).toggle(player.getUniqueId(), plot.name);
            EstatesPlugin.lang(ep).send(player, "alert.watch-" + result, "name", plot.name, "max", PlotAlerts.MAX_WATCHED);
        } else if (action.equals("price")) {
            if (value == null || value.equalsIgnoreCase("off")) { EstatesPlugin.alerts(ep).maxPrice(player.getUniqueId(), 0); EstatesPlugin.lang(ep).send(player, "alert.price-off"); }
            else {
                double price;
                try { price = Double.parseDouble(value.replace(',', '.')); } catch (NumberFormatException bad) { price = -1; }
                if (!(price > 0) || Double.isInfinite(price)) { EstatesPlugin.lang(ep).send(player, "alert.usage"); return; }
                EstatesPlugin.alerts(ep).maxPrice(player.getUniqueId(), price);
                EstatesPlugin.lang(ep).send(player, "alert.price-set", "price", ep.money(price));
            }
        } else { EstatesPlugin.lang(ep).send(player, "alert.usage"); return; }
        ep.saveAlerts();
    }

}
