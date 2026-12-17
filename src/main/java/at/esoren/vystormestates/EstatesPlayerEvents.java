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

/** Bodies of the event handlers of {@link EstatesPlugin} (the handlers themselves stay there): writing a plot sign, entering a plot, leaving the server. Server thread only (player thread on Folia). */
final class EstatesPlayerEvents {
    private final EstatesPlugin ep;

    EstatesPlayerEvents(EstatesPlugin ep) { this.ep = ep; }

    void signWritten(SignChangeEvent event) {
        if (!EstatesPlugin.enabled(ep, Feature.SIGNS)) return; // signs.enabled off: [estate] signs stay plain signs
        Component first = SignText.line(event, 0);
        String header = first == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(first).trim();
        if (!header.equalsIgnoreCase("[estate]") && !header.equalsIgnoreCase("[plot]")) return;
        Player player = event.getPlayer();
        if (EstatesPlugin.storageBlocked(ep, player)) { event.setCancelled(true); return; }
        if (!player.hasPermission("vystormestates.admin")) { EstatesPlugin.lang(ep).send(player, "denied"); event.setCancelled(true); return; }
        Component second = SignText.line(event, 1);
        String name = second == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(second).trim();
        Plot plot = name.isEmpty() ? EstatesPlugin.plots(ep).at(event.getBlock().getWorld().getName(), event.getBlock().getX(), event.getBlock().getY() - 1, event.getBlock().getZ()) : EstatesPlugin.plots(ep).named(name);
        if (plot == null) { EstatesPlugin.lang(ep).send(player, "unknown-plot", "name", name); return; }
        Plot.SignAt at = EstatesBlocks.signAt(event.getBlock());
        if (EstatesPlugin.plots(ep).bySign(at) == null && event.getBlock().getState() instanceof Sign sign && sign.isWaxed())
            EstatesPlugin.plots(ep).previouslyWaxed.add(at);
        EstatesPlugin.plots(ep).link(plot, at);
        ep.save();
        EstatesPlugin.nextTick(ep, player, () -> EstatesPlugin.updateSigns(ep, plot));
        EstatesPlugin.lang(ep).send(player, "sign-linked", "name", plot.name);
    }

    void entered(Vystorm.vystorm_core.region.RegionEnterEvent event) {
        if (!EstatesPlugin.enterMessages(ep) && !EstatesPlugin.marketEnterButton(ep)) return;
        if (!"estate".equals(event.region().kind())) return;
        Plot plot = EstatesPlugin.plots(ep).named(event.region().id());
        if (plot == null) return;
        Player player = event.getPlayer();
        Location at = player.getLocation();
        if (EstatesPlugin.flags(ep) != EstateFlags.NONE && !EstatesBlocks.inside(plot, at)) {
            // Core can fire the entry from a move or teleport before Bukkit updates the player's location.
            EstatesPlugin.nextTick(ep, player, () -> {
                Location arrived = player.getLocation();
                if (player.isOnline() && EstatesPlugin.plots(ep).named(plot.name) == plot && EstatesBlocks.inside(plot, arrived))
                    EstatesPlugin.showEntry(ep, player, plot, arrived);
            });
            return;
        }
        EstatesPlugin.showEntry(ep, player, plot, at);
    }

    void quit(org.bukkit.event.player.PlayerQuitEvent event) {
        UUID player = event.getPlayer().getUniqueId();
        if (EstatesPlugin.closingInventories(ep) != null) EstatesPlugin.closingInventories(ep).remove(player);
        if (EstatesPlugin.signDialogs(ep) != null) EstatesPlugin.signDialogs(ep).remove(player);
        EstatesPlugin.enterButtons(ep).remove(player);
        if (EstatesPlugin.panelMenus(ep) != null) EstatesPlugin.panelMenus(ep).forget(player);
        if (EstatesPlugin.setupMenus(ep) != null) EstatesPlugin.setupMenus(ep).forget(player);
        if (EstatesPlugin.autoMode(ep) != null) EstatesPlugin.autoMode(ep).forget(player);
        if (EstatesPlugin.hubTeleports(ep) != null) EstatesPlugin.hubTeleports(ep).remove(player);
        EstatesPlugin.selections(ep).remove(player);
    }
}
