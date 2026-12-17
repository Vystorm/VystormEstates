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

/** Plot protection of {@link EstatesPlugin}: the stage handlers for breaking, placing, using, inventories, vehicles, blasts, flow and pistons. Server thread only (region thread on Folia). */
final class EstatesGuard {
    private final EstatesPlugin ep;

    EstatesGuard(EstatesPlugin ep) { this.ep = ep; }

    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void onBreak(BlockBreakEvent event) {
        if (!EstatesPlugin.enabled(ep, Feature.PROTECTION)) return;
        Block block = event.getBlock();
        if (EstatesPlugin.isSign(EstatesPlugin.core(ep).compat().platform(), block) && EstatesPlugin.plots(ep).bySign(EstatesBlocks.signAt(block)) != null) {
            // only an admin removes a plot sign; onSignBroken then takes the link away
            if (EstatesPlugin.storageBlocked(ep, event.getPlayer()) || !event.getPlayer().hasPermission("vystormestates.admin")) { event.setCancelled(true); ep.deny(event.getPlayer()); }
            return;
        }
        Plot.Role needed = !EstatesPlugin.allowed(ep, event.getPlayer(), block) ? Plot.Role.BUILD :
                EstatesPlugin.holdsInventory(EstatesPlugin.core(ep).compat().platform(), block) && !EstatesPlugin.allowed(ep, event.getPlayer(), block, Plot.Role.CONTAINER) ? Plot.Role.CONTAINER : null;
        if (needed != null) { event.setCancelled(true); ep.deny(event.getPlayer(), block, needed); }
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}: the plot sign is really gone, the plot loses its link. */
    public void onSignBroken(BlockBreakEvent event) {
        if (EstatesPlugin.storageProblem(ep) != null) return;
        Block block = event.getBlock();
        if (!EstatesPlugin.isSign(EstatesPlugin.core(ep).compat().platform(), block) || EstatesPlugin.plots(ep).bySign(EstatesBlocks.signAt(block)) == null) return;
        EstatesPlugin.plots(ep).unlink(EstatesBlocks.signAt(block));
        ep.save();
    }

    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void onPlace(BlockPlaceEvent event) {
        if (!EstatesPlugin.allowed(ep, event.getPlayer(), event.getBlock())) { event.setCancelled(true); ep.deny(event.getPlayer(), event.getBlock(), Plot.Role.BUILD); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onUse(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null) return;
        boolean relevant = event.getAction() == Action.PHYSICAL || event.getAction() == Action.RIGHT_CLICK_BLOCK && (block.getType().isInteractable() || event.getItem() != null && !event.getItem().getType().isBlock());
        if (!relevant || EstatesPlugin.isSign(EstatesPlugin.core(ep).compat().platform(), block) && EstatesPlugin.plots(ep).bySign(EstatesBlocks.signAt(block)) != null) return;
        Plot.Role right = EstatesPlugin.interactionRole(EstatesPlugin.core(ep).compat().platform(), block);
        if (!EstatesPlugin.allowed(ep, event.getPlayer(), block, right)) {
            event.setCancelled(true);
            if (event.getAction() != Action.PHYSICAL) ep.deny(event.getPlayer(), block, right);
        } else if (right != Plot.Role.BUILD && !EstatesPlugin.allowed(ep, event.getPlayer(), block)) {
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!EstatesPlugin.allowed(ep, event.getPlayer(), event.getBlock())) { event.setCancelled(true); ep.deny(event.getPlayer(), event.getBlock(), Plot.Role.BUILD); }
    }

    /** Recheck open containers too: a guest deadline or revocation can happen while the inventory stays open. */
    private boolean inventoryAllowed(Player player, org.bukkit.inventory.InventoryHolder holder) {
        if (holder instanceof org.bukkit.block.DoubleChest chest)
            return inventoryAllowed(player, chest.getLeftSide()) && inventoryAllowed(player, chest.getRightSide());
        if (holder instanceof org.bukkit.block.BlockState block) return EstatesPlugin.allowed(ep, player, block.getBlock(), Plot.Role.CONTAINER);
        if (holder instanceof Entity entity && !(entity instanceof org.bukkit.entity.HumanEntity))
            return EstatesPlugin.allowed(ep, player, entity.getLocation().getBlock(), Plot.Role.CONTAINER);
        return true;
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && !inventoryAllowed(player, event.getInventory().getHolder())) {
            event.setCancelled(true);
            ep.deny(player);
        }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && !inventoryAllowed(player, event.getInventory().getHolder())) {
            event.setCancelled(true);
            closeDenied(player, event.getInventory());
        }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && !inventoryAllowed(player, event.getInventory().getHolder())) {
            event.setCancelled(true);
            closeDenied(player, event.getInventory());
        }
    }

    private void closeDenied(Player player, org.bukkit.inventory.Inventory inventory) {
        if (!EstatesPlugin.closingInventories(ep).add(player.getUniqueId())) return;
        EstatesPlugin.lang(ep).send(player, "container-revoked");
        EstatesPlugin.nextTick(ep, player, () -> {
            EstatesPlugin.closingInventories(ep).remove(player.getUniqueId());
            if (player.isOnline() && inventory.getViewers().contains(player)) player.closeInventory();
        });
    }

    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!EstatesPlugin.allowed(ep, event.getPlayer(), event.getBlock())) { event.setCancelled(true); ep.deny(event.getPlayer(), event.getBlock(), Plot.Role.BUILD); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onHit(EntityDamageByEntityEvent event) {
        Player player = EstatesBlocks.playerBehind(event.getDamager());
        if (player == null || !EstatesBlocks.decoration(event.getEntity())) return;
        Block block = event.getEntity().getLocation().getBlock();
        if (!EstatesPlugin.allowed(ep, player, block) || event.getEntity() instanceof org.bukkit.inventory.InventoryHolder
                && !EstatesPlugin.allowed(ep, player, block, Plot.Role.CONTAINER)) { event.setCancelled(true); ep.deny(player); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        Player player = event.getRemover() == null ? null : EstatesBlocks.playerBehind(event.getRemover());
        if (!EstatesPlugin.allowed(ep, player, event.getEntity().getLocation().getBlock())) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onEntityUse(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (!(entity instanceof org.bukkit.entity.ItemFrame || entity instanceof org.bukkit.entity.ArmorStand || entity instanceof org.bukkit.entity.Villager
                || entity instanceof org.bukkit.entity.Vehicle || entity instanceof org.bukkit.entity.Animals)) return;
        Plot.Role right = entity instanceof org.bukkit.inventory.InventoryHolder ? Plot.Role.CONTAINER : Plot.Role.BUILD;
        if (!EstatesPlugin.allowed(ep, event.getPlayer(), entity.getLocation().getBlock(), right)) { event.setCancelled(true); ep.deny(event.getPlayer()); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onVehicleDamage(VehicleDamageEvent event) {
        Player player = event.getAttacker() == null ? null : EstatesBlocks.playerBehind(event.getAttacker());
        if (player != null && !vehicleAllowed(player, event.getVehicle())) { event.setCancelled(true); ep.deny(player); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        Player player = event.getAttacker() == null ? null : EstatesBlocks.playerBehind(event.getAttacker());
        if (player != null && !vehicleAllowed(player, event.getVehicle())) { event.setCancelled(true); ep.deny(player); }
    }

    private boolean vehicleAllowed(Player player, org.bukkit.entity.Vehicle vehicle) {
        Block block = vehicle.getLocation().getBlock();
        return EstatesPlugin.allowed(ep, player, block) && (!(vehicle instanceof org.bukkit.inventory.InventoryHolder)
                || EstatesPlugin.allowed(ep, player, block, Plot.Role.CONTAINER));
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onEntityExplode(EntityExplodeEvent event) {
        if (EstatesPlugin.protectExplosions(ep)) event.blockList().removeIf(block -> EstatesPlugin.plots(ep).at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()) != null);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onBlockExplode(BlockExplodeEvent event) {
        if (EstatesPlugin.protectExplosions(ep)) event.blockList().removeIf(block -> EstatesPlugin.plots(ep).at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()) != null);
    }

    /** A plot that protects its blocks: owned, or unowned while unowned plots are protected. */
    private boolean guarded(Plot plot) {
        return plot != null && (plot.owned() || EstatesPlugin.protectUnowned(ep)) && EstatesPlugin.enabled(ep, Feature.PROTECTION);
    }

    /**
     * Stage PROTECT, registered in {@link #handleSharedEvents}: a hopper or hopper minecart outside a plot (or in
     * another plot) cannot pull items out of a container inside it; a hopper inside may still push items out. Reads only the inventories' locations (no block
     * state copies), so busy hopper lines stay cheap; pushing items into a plot stays allowed.
     */
    public void onItemMove(org.bukkit.event.inventory.InventoryMoveItemEvent event) {
        if (!EstatesPlugin.protectHoppers(ep) || event.getInitiator() != event.getDestination()) return; // pushing out of a plot is the owner's own hopper
        Plot source = ep.plotAt(event.getSource().getLocation());
        if (source == null || !guarded(source)) return;
        if (ep.plotAt(event.getDestination().getLocation()) != source) event.setCancelled(true);
    }

    /**
     * Stage PROTECT, registered in {@link #handleSharedEvents}: endermen, withers, ravagers, the dragon and zombies
     * breaking doors change no blocks inside plots; a player's projectile (decorated pots, chorus flowers, candles)
     * needs the build right there. Sheep, rabbits and falling sand keep their vanilla behaviour.
     */
    public void onEntityChangeBlock(org.bukkit.event.entity.EntityChangeBlockEvent event) {
        Entity entity = event.getEntity();
        Block block = event.getBlock();
        if (entity instanceof Projectile && EstatesBlocks.playerBehind(entity) instanceof Player shooter) {
            if (!EstatesPlugin.allowed(ep, shooter, block)) event.setCancelled(true);
            return;
        }
        if (EstatesPlugin.protectMobGrief(ep) && EstatesBlocks.griefer(entity) && guarded(EstatesPlugin.plots(ep).at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ())))
            event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}: a fishing rod cannot pull animals, stands or vehicles out of a plot. */
    public void onFish(org.bukkit.event.player.PlayerFishEvent event) {
        Entity caught = event.getCaught();
        if (event.getState() != org.bukkit.event.player.PlayerFishEvent.State.CAUGHT_ENTITY || caught == null || caught instanceof Player || !EstatesBlocks.decoration(caught)) return;
        if (!EstatesPlugin.allowed(ep, event.getPlayer(), caught.getLocation().getBlock())) { event.setCancelled(true); ep.deny(event.getPlayer()); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}: blasts (creepers, TNT, beds, anchors) leave armour stands and item frames in plots alone. */
    public void onBlastDamage(org.bukkit.event.entity.EntityDamageEvent event) {
        Entity entity = event.getEntity();
        if (!EstatesPlugin.protectExplosions(ep) || !EstatesBlocks.blast(event.getCause()) || !(entity instanceof org.bukkit.entity.ArmorStand || entity instanceof org.bukkit.entity.Hanging)) return;
        if (guarded(ep.plotAt(entity.getLocation()))) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}: also blasts without an entity behind them (beds, respawn anchors). */
    public void onHangingBlast(org.bukkit.event.hanging.HangingBreakEvent event) {
        if (EstatesPlugin.protectExplosions(ep) && event.getCause() == org.bukkit.event.hanging.HangingBreakEvent.RemoveCause.EXPLOSION && guarded(ep.plotAt(event.getEntity().getLocation())))
            event.setCancelled(true);
    }

    /** Different plot (or plot vs. outside) on both sides → blocked. */
    private boolean crosses(Block from, Block to) {
        Plot a = EstatesPlugin.plots(ep).at(from.getWorld().getName(), from.getX(), from.getY(), from.getZ());
        Plot b = EstatesPlugin.plots(ep).at(to.getWorld().getName(), to.getX(), to.getY(), to.getZ());
        return a != b;
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onFlow(BlockFromToEvent event) {
        if (EstatesPlugin.protectFluids(ep) && crosses(event.getBlock(), event.getToBlock())) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!EstatesPlugin.protectFluids(ep)) return;
        for (Block block : event.getBlocks()) {
            if (crosses(event.getBlock(), block.getRelative(event.getDirection())) || crosses(event.getBlock(), block)) { event.setCancelled(true); return; }
        }
        if (crosses(event.getBlock(), event.getBlock().getRelative(event.getDirection()))) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!EstatesPlugin.protectFluids(ep)) return;
        for (Block block : event.getBlocks()) if (crosses(event.getBlock(), block)) { event.setCancelled(true); return; }
    }
}
