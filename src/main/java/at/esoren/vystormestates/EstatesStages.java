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

/** Stage registrations of {@link EstatesPlugin}: which handler runs at which stage of Core's shared events. Server thread only. */
final class EstatesStages {
    private final EstatesPlugin ep;

    EstatesStages(EstatesPlugin ep) { this.ep = ep; }

    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins: the
     * plot denies first (PROTECT), and a plot sign is only forgotten once its break is final (OBSERVE). None of the
     * handlers sees a cancelled event.
     */
    void handleBlockEvents(EventStages stages) {
        stages.handle(ep.owner(), BlockBreakEvent.class, EventStage.PROTECT, ep::onBreak);
        stages.handle(ep.owner(), BlockBreakEvent.class, EventStage.OBSERVE, ep::onSignBroken);
        stages.handle(ep.owner(), BlockPlaceEvent.class, EventStage.PROTECT, ep::onPlace);
    }

    /**
     * Every other event in which a plot protects something goes through Core's stages as well (PROTECT, skipped while
     * the event is cancelled), so no feature of another Vystorm plugin acts on what the plot denies. The click on a plot
     * sign is the plugin's own feature: ACT, and it also takes clicks that arrive cancelled.
     */
    void handleSharedEvents(EventStages stages) {
        stages.handle(ep.owner(), org.bukkit.event.server.ServiceRegisterEvent.class, EventStage.OBSERVE, event -> EstatesPlugin.economy(ep, null));
        stages.handle(ep.owner(), org.bukkit.event.server.ServiceUnregisterEvent.class, EventStage.OBSERVE, event -> EstatesPlugin.economy(ep, null));
        stages.handle(ep.owner(), org.bukkit.event.world.ChunkLoadEvent.class, EventStage.OBSERVE, event -> {
            if (EstatesPlugin.storageProblem(ep) != null) return;
            boolean changed = false;
            for (Plot.SignAt sign : EstatesPlugin.plots(ep).signsIn(event.getWorld().getName(), event.getChunk().getX(), event.getChunk().getZ())) {
                Plot active = EstatesPlugin.plots(ep).bySign(sign);
                if (active != null && EstatesPlugin.enabled(ep, Feature.SIGNS)) EstatesPlugin.updateSign(ep, active, sign);
                else if (EstatesPlugin.plots(ep).retiredSigns.remove(sign)) {
                    EstatesPlugin.clearSign(ep, sign);
                    EstatesPlugin.plots(ep).unlink(sign);
                    changed = true;
                }
            }
            if (changed) ep.save();
        });
        stages.handle(ep.owner(), PlayerInteractEvent.class, EventStage.PROTECT, ep::onUse);
        stages.handle(ep.owner(), PlayerInteractEvent.class, EventStage.ACT, true, ep::onSignClick);
        stages.handle(ep.owner(), PlayerInteractEntityEvent.class, EventStage.PROTECT, ep::onEntityUse);
        stages.handle(ep.owner(), PlayerBucketEmptyEvent.class, EventStage.PROTECT, ep::onBucketEmpty);
        stages.handle(ep.owner(), PlayerBucketFillEvent.class, EventStage.PROTECT, ep::onBucketFill);
        stages.handle(ep.owner(), InventoryOpenEvent.class, EventStage.PROTECT, ep::onInventoryOpen);
        stages.handle(ep.owner(), InventoryClickEvent.class, EventStage.PROTECT, ep::onInventoryClick);
        stages.handle(ep.owner(), InventoryDragEvent.class, EventStage.PROTECT, ep::onInventoryDrag);
        stages.handle(ep.owner(), EntityDamageByEntityEvent.class, EventStage.PROTECT, ep::onHit);
        stages.handle(ep.owner(), HangingBreakByEntityEvent.class, EventStage.PROTECT, ep::onHangingBreak);
        stages.handle(ep.owner(), VehicleDamageEvent.class, EventStage.PROTECT, ep::onVehicleDamage);
        stages.handle(ep.owner(), VehicleDestroyEvent.class, EventStage.PROTECT, ep::onVehicleDestroy);
        stages.handle(ep.owner(), EntityExplodeEvent.class, EventStage.PROTECT, ep::onEntityExplode);
        stages.handle(ep.owner(), BlockExplodeEvent.class, EventStage.PROTECT, ep::onBlockExplode);
        stages.handle(ep.owner(), BlockFromToEvent.class, EventStage.PROTECT, ep::onFlow);
        stages.handle(ep.owner(), org.bukkit.event.inventory.InventoryMoveItemEvent.class, EventStage.PROTECT, ep::onItemMove);
        stages.handle(ep.owner(), org.bukkit.event.entity.EntityChangeBlockEvent.class, EventStage.PROTECT, ep::onEntityChangeBlock);
        stages.handle(ep.owner(), org.bukkit.event.player.PlayerFishEvent.class, EventStage.PROTECT, ep::onFish);
        stages.handle(ep.owner(), org.bukkit.event.entity.EntityDamageEvent.class, EventStage.PROTECT, ep::onBlastDamage);
        stages.handle(ep.owner(), org.bukkit.event.hanging.HangingBreakEvent.class, EventStage.PROTECT, ep::onHangingBlast);
        stages.handle(ep.owner(), BlockPistonExtendEvent.class, EventStage.PROTECT, ep::onPistonExtend);
        stages.handle(ep.owner(), BlockPistonRetractEvent.class, EventStage.PROTECT, ep::onPistonRetract);
    }
}
