package at.esoren.vystormestates;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

/** One free, full-height chunk per new sign. Existing plot boundaries and prices are respected. */
final class LiteMode implements Listener {
    static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: https://www.spigotmc.org/resources/vystorm-core.139848/";
    private final JavaPlugin plugin;
    private final Plots plots;
    private final YamlConfiguration auctions = new YamlConfiguration();
    private boolean auctionsReadable = true;

    private LiteMode(JavaPlugin plugin) {
        this.plugin = plugin;
        plots = new Plots(new File(plugin.getDataFolder(), "estates.yml"), plugin.getLogger(), LiteMode::write);
        plots.load();
        File file = new File(plugin.getDataFolder(), "auctions.yml");
        if (file.exists()) {
            try { auctions.load(file); }
            catch (IOException | InvalidConfigurationException failure) {
                auctionsReadable = false;
                plugin.getLogger().severe("Cannot read auctions.yml. Plot transactions are paused.");
            }
        }
    }

    static void enable(JavaPlugin plugin) {
        LiteMode mode = new LiteMode(plugin);
        plugin.getServer().getPluginManager().registerEvents(mode, plugin);
        plugin.getLogger().info(NOTICE);
    }

    private static void write(Path path, YamlConfiguration yaml) throws IOException {
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "estates-", ".tmp");
        try {
            yaml.save(temp.toFile());
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (event.getPlayer().isOp()) event.getPlayer().sendMessage(NOTICE);
    }

    private static Plot.SignAt position(Block block) {
        return new Plot.SignAt(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void sign(SignChangeEvent event) {
        if (!"[estate]".equalsIgnoreCase(event.getLine(0))) return;
        Player admin = event.getPlayer();
        if (plots.broken() != null) { admin.sendMessage("Repair estates.yml before editing plots."); event.setCancelled(true); return; }
        if (!admin.hasPermission("vystormestates.admin")) { event.setCancelled(true); return; }
        String name = event.getLine(1);
        String mode = event.getLine(2);
        Plot existing = plots.named(name);
        if (existing != null && (mode == null || mode.isBlank())) {
            Plot.SignAt at = position(event.getBlock());
            Plot previous = plots.bySign(at);
            if (previous != null && previous != existing) {
                admin.sendMessage("This sign already belongs to another plot.");
                event.setCancelled(true);
                return;
            }
            if (previous == null) {
                plots.link(existing, at);
                if (!save(admin)) {
                    plots.unlink(at);
                    event.setCancelled(true);
                    return;
                }
            }
            event.setLine(2, "Right-click plot");
            admin.sendMessage("Sign linked to " + existing.name + ".");
            return;
        }
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,32}") ||
                !("rent".equalsIgnoreCase(mode) || "buy".equalsIgnoreCase(mode))) {
            admin.sendMessage("Use three lines: [estate], a new plot name, then rent or buy.");
            event.setCancelled(true);
            return;
        }
        Block block = event.getBlock();
        int x = block.getX() & ~15, z = block.getZ() & ~15;
        Plot plot = new Plot(name, block.getWorld().getName(), x, block.getWorld().getMinHeight(), z,
                x + 15, block.getWorld().getMaxHeight() - 1, z + 15, Plot.Mode.valueOf(mode.toUpperCase(Locale.ROOT)),
                0, 7 * 86400000L, 30 * 86400000L);
        if (plots.nameInUse(name) || plots.bySign(position(block)) != null || plots.all().stream().anyMatch(plot::overlaps)) {
            admin.sendMessage("That plot name, sign or chunk is already in use.");
            event.setCancelled(true);
            return;
        }
        plots.add(plot);
        plots.link(plot, position(block));
        if (!save(admin)) { plots.remove(plot); event.setCancelled(true); return; }
        event.setLine(2, plot.mode == Plot.Mode.BUY ? "Buy for free" : "Rent 7d for free");
        admin.sendMessage("Created " + name + " for this entire chunk.");
    }

    private boolean save(Player player) {
        try { plots.saveConfirmed(); return true; }
        catch (IOException failure) {
            plugin.getLogger().severe("Could not save estates.yml: " + failure);
            player.sendMessage("Plot change could not be saved.");
            return false;
        }
    }

    // Returns a refusal, or null when the caller must persist the change.
    static String take(Plot plot, UUID player, String name, long now) {
        if (plot.pendingRestore) return "Plot restoration is pending.";
        if (plot.price != 0 || plot.forResale() || plot.autoRenew) return "This offer needs Vystorm Core.";
        boolean expired = plot.expired(now);
        if (!expired && plot.owned() && (!player.equals(plot.owner) || plot.mode == Plot.Mode.BUY))
            return "This plot belongs to " + plot.ownerName + ".";
        long end = plot.mode == Plot.Mode.RENT ? plot.extendedUntil(now) : 0;
        if (end < 0) return "This rent cannot be extended any further yet.";
        if (expired) plot.clearOwner();
        plot.owner = player;
        plot.ownerName = name;
        plot.until = end;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void interact(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Plot plot = plots.bySign(position(block));
        Player player = event.getPlayer();
        if (plot == null || !(block.getState() instanceof Sign)) {
            Plot.Role role = Plot.Role.BUILD;
            if (block.getState() instanceof org.bukkit.inventory.InventoryHolder || block.getType() == org.bukkit.Material.ENDER_CHEST)
                role = Plot.Role.CONTAINER;
            else if (block.getBlockData() instanceof org.bukkit.block.data.Openable || block.getBlockData() instanceof org.bukkit.block.data.type.Switch)
                role = Plot.Role.VISITOR;
            if (denied(block, player, role)) event.setCancelled(true);
            else if (role != Plot.Role.BUILD && denied(block, player, Plot.Role.BUILD))
                event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND || !player.hasPermission("vystormestates.use")) return;
        if (!auctionsReadable || auctions.contains("auctions." + plot.name.toLowerCase(Locale.ROOT))) {
            player.sendMessage("Auction plots need Vystorm Core.");
            return;
        }
        YamlConfiguration backup = new YamlConfiguration();
        plot.write(backup);
        String refusal = take(plot, player.getUniqueId(), player.getName(), System.currentTimeMillis());
        if (refusal != null) { player.sendMessage(refusal); return; }
        if (!save(player)) {
            plots.remove(plot);
            plots.add(Plot.read(plot.name, backup));
            return;
        }
        player.sendMessage(plot.mode == Plot.Mode.BUY ? "You own " + plot.name + "." :
                "You rent " + plot.name + " until " + java.time.Instant.ofEpochMilli(plot.until) + ".");
    }

    private boolean denied(Block block, Player player, Plot.Role role) {
        Plot plot = plots.at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (plot == null || player.hasPermission("vystormestates.bypass")) return false;
        long now = System.currentTimeMillis();
        return plot.expired(now) || !plot.may(player.getUniqueId(), role, now);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        if (denied(event.getBlock(), event.getPlayer(), Plot.Role.BUILD)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void destroy(BlockBreakEvent event) {
        if (plots.bySign(position(event.getBlock())) != null) {
            if (!event.getPlayer().hasPermission("vystormestates.admin")) event.setCancelled(true);
            return;
        }
        if (denied(event.getBlock(), event.getPlayer(), Plot.Role.BUILD)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void forgetBrokenSign(BlockBreakEvent event) {
        Plot.SignAt at = position(event.getBlock());
        Plot plot = plots.bySign(at);
        if (plot == null) return;
        plots.unlink(at);
        if (!save(event.getPlayer())) plots.link(plot, at);
    }
}
