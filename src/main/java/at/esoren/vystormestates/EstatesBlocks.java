package at.esoren.vystormestates;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;

/** Pure block, entity and location checks of {@link EstatesPlugin}: no plugin state, any thread that may read the block. */
final class EstatesBlocks {
    private EstatesBlocks() {}

    static Plot.SignAt signAt(Block block) {
        return new Plot.SignAt(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    static boolean inside(Plot plot, Location at) {
        return plot.contains(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    /** On top of the plot's centre column, inside its height. */
    static Location centre(Plot plot) {
        World world = Bukkit.getWorld(plot.world);
        if (world == null) return null;
        int x = (plot.minX + plot.maxX) / 2, z = (plot.minZ + plot.maxZ) / 2;
        // Folia: a column of another region is not read; the top of the plot is the fallback
        int y = EstatesThreads.owns(new Location(world, x, 0, z)) ? world.getHighestBlockYAt(x, z, org.bukkit.HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1 : plot.maxY;
        if (y < plot.minY || y > plot.maxY) y = Math.clamp(y, plot.minY + 1, Math.max(plot.minY + 1, plot.maxY - 1));
        return new Location(world, x + 0.5, y, z + 0.5, 0, 0);
    }

    /** Type checks read only the state class, so the cheap non-snapshot state is enough (falls back to a snapshot on Spigot). */
    static boolean isSign(PlatformCompatInterface platform, Block block) {
        return platform.getState(block, false) instanceof Sign;
    }

    static boolean holdsInventory(PlatformCompatInterface platform, Block block) {
        return platform.getState(block, false) instanceof org.bukkit.inventory.InventoryHolder;
    }

    static Plot.Role interactionRole(PlatformCompatInterface platform, Block block) {
        if (holdsInventory(platform, block) || block.getType() == Material.ENDER_CHEST)
            return Plot.Role.CONTAINER;
        var data = block.getBlockData();
        if (data instanceof org.bukkit.block.data.Openable || data instanceof org.bukkit.block.data.type.Switch
                || org.bukkit.Tag.PRESSURE_PLATES.isTagged(block.getType())) return Plot.Role.VISITOR;
        return Plot.Role.BUILD;
    }

    static Player playerBehind(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) return shooter;
        return null;
    }

    static boolean decoration(Entity entity) {
        return entity instanceof org.bukkit.entity.Hanging || entity instanceof org.bukkit.entity.ArmorStand || entity instanceof org.bukkit.entity.Animals
                || entity instanceof org.bukkit.entity.Villager || entity instanceof org.bukkit.entity.Vehicle;
    }

    static boolean griefer(Entity entity) {
        return entity instanceof org.bukkit.entity.Enderman || entity instanceof org.bukkit.entity.Wither || entity instanceof org.bukkit.entity.Ravager
                || entity instanceof org.bukkit.entity.EnderDragon || entity instanceof org.bukkit.entity.Zombie;
    }

    static boolean blast(org.bukkit.event.entity.EntityDamageEvent.DamageCause cause) {
        return cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_EXPLOSION || cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
    }
}
