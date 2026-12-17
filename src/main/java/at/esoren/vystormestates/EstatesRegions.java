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

/** Publishes the plots of {@link EstatesPlugin} in Core's shared region register, rebuilding a region only when its plot changed. Server thread only. */
final class EstatesRegions {
    private final EstatesPlugin ep;

    EstatesRegions(EstatesPlugin ep) { this.ep = ep; }

    /**
     * Publishes every plot in Core's shared region register (kind {@code estate}), so other Vystorm plugins can ask
     * who owns a spot. Owner = UUID of the tenant/buyer; tags {@code estate} and {@code rent}/{@code buy};
     * attributes price, period, until.
     */
    /** What a plot's region was built from; the region is only built again when this changes. */
    record RegionKey(String name, UUID world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, double price, long period, long until,
                             String ownerName, UUID owner, boolean rent, double resalePrice) {}

    record CachedRegion(RegionKey key, Vystorm.vystorm_core.region.Region region) {}

    void syncRegions() {
        if (!EstatesPlugin.enabled(ep, Feature.REGIONS)) {
            // regions.enabled (or plots.enabled) off: withdraw the plots from Core's shared region register
            EstatesPlugin.regionCache(ep).clear();
            try { EstatesPlugin.core(ep).area().regions().sync(ep.owner(), "estate", List.of()); }
            catch (RuntimeException failure) { ep.getLogger().log(Level.FINE, "Core region register not available", failure); }
            return;
        }
        List<Vystorm.vystorm_core.region.Region> regions = new ArrayList<>();
        Map<String, CachedRegion> still = new HashMap<>();
        for (Plot plot : EstatesPlugin.plots(ep).all()) {
            World world = Bukkit.getWorld(plot.world);
            if (world == null) continue;
            RegionKey key = new RegionKey(plot.name, world.getUID(), plot.minX, plot.minY, plot.minZ, plot.maxX, plot.maxY, plot.maxZ, plot.price, plot.period,
                    plot.until, plot.ownerName, plot.owner, plot.mode == Plot.Mode.RENT, EstatesPlugin.resaleEnabled(ep) && plot.forResale() ? plot.resalePrice : -1);
            String name = plot.name.toLowerCase(Locale.ROOT);
            CachedRegion cached = EstatesPlugin.regionCache(ep).get(name);
            if (cached == null || !cached.key().equals(key)) cached = new CachedRegion(key, region(world, plot));
            still.put(name, cached);
            regions.add(cached.region());
        }
        EstatesPlugin.regionCache(ep).clear();
        EstatesPlugin.regionCache(ep).putAll(still);
        try { EstatesPlugin.core(ep).area().regions().sync(ep.owner(), "estate", regions); }
        catch (RuntimeException failure) { ep.getLogger().log(Level.FINE, "Core region register not available", failure); }
    }

    private Vystorm.vystorm_core.region.Region region(World world, Plot plot) {
        var shape = new Vystorm.vystorm_core.region.RegionShape.Box(world.getUID(), plot.minX, plot.minY, plot.minZ, plot.maxX, plot.maxY, plot.maxZ);
        Map<String, String> attributes = new HashMap<>();
        attributes.put("price", Double.toString(plot.price));
        attributes.put("period", Durations.format(plot.period));
        if (plot.until > 0) attributes.put("until", Long.toString(plot.until));
        if (plot.ownerName != null) attributes.put("owner-name", plot.ownerName);
        if (EstatesPlugin.resaleEnabled(ep) && plot.forResale()) attributes.put("resale-price", Double.toString(plot.resalePrice));
        var region = Vystorm.vystorm_core.region.Region.of("estate", plot.name, shape)
                .withTags(java.util.Set.of("estate", plot.mode == Plot.Mode.RENT ? "rent" : "buy"))
                .withAttributes(attributes);
        return plot.owner == null ? region : region.withOwner(plot.owner.toString());
    }

}
