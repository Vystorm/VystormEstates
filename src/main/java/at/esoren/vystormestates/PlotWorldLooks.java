package at.esoren.vystormestates;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;

/**
 * Plots seen in the world (1.24.0). Edge particles ({@code edges.enabled}): around plots near a player, particles
 * three blocks high along the border in the colour of the plot's state (free, for sale, rented, sold, own), drawn only
 * for that player, only within {@code edges.radius} and at most {@code edges.max-particles} per player and round.
 * Holograms ({@code holograms.enabled}): a text display at one corner of every plot near a player, with the owner's
 * name when occupied, else "Free" and the price. The displays are never saved with the world and are removed when
 * nobody is near, on reload and on disable.
 */
final class PlotWorldLooks {
    private final EstatesPlugin plugin;
    private final NamespacedKey marker;
    private final Map<PlotLooks.State, Integer> colors = new EnumMap<>(PlotLooks.DEFAULT_COLORS);
    private int edgeRadius = 24, edgeBudget = 450, hologramRadius = 32;
    private double edgeMinDistance = 2.0;
    private float edgeSize = 0.7f;
    private double edgeHeight = 3;
    /** Plot name (lower case) → its display. */
    // holograms are put up on the thread of their place (Folia): concurrent
    private final Map<String, TextDisplay> displays = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String> shownText = new java.util.concurrent.ConcurrentHashMap<>();
    /** Ground height per column, refreshed after a minute: "world;x;z" → y and time. */
    private final Map<String, long[]> ground = new java.util.concurrent.ConcurrentHashMap<>();

    PlotWorldLooks(EstatesPlugin plugin) {
        this.plugin = plugin;
        marker = new NamespacedKey(plugin.owner(), "plot_hologram");
    }

    void reload(ConfigurationSection config) {
        colors.clear();
        colors.putAll(PlotLooks.DEFAULT_COLORS);
        for (PlotLooks.State state : PlotLooks.State.values())
            colors.put(state, PlotLooks.color(config.getString("edges.colors." + state.name().toLowerCase(Locale.ROOT).replace('_', '-')), PlotLooks.DEFAULT_COLORS.get(state)));
        edgeRadius = Math.clamp(config.getInt("edges.radius", 24), 4, 96);
        edgeMinDistance = Math.clamp(config.getDouble("edges.min-distance", 2.0), 0, 24);
        edgeSize = (float) Math.clamp(config.getDouble("edges.particle-size", 0.7), 0.3, 3);
        edgeBudget = Math.clamp(config.getInt("edges.max-particles", 450), 30, 4000);
        edgeHeight = Math.clamp(config.getDouble("edges.height", 3), 1, 8);
        hologramRadius = Math.clamp(config.getInt("holograms.radius", 32), 8, 128);
        ground.clear();
        shownText.clear(); // texts are rebuilt in the current language and colours
    }

    int color(PlotLooks.State state) { return colors.getOrDefault(state, 0xFFFFFF); }

    // ------------------------------------------------------------------ edges

    void tickEdges() {
        if (!EstatesPlugin.enabled(plugin, Feature.EDGES)) return;
        if (ground.size() > 50_000) ground.clear();
        long now = System.currentTimeMillis();
        EstatesPlugin.eachPlayer(plugin, player -> edges(player, now)); // each player on his own thread (Folia)
    }

    private void edges(Player player, long now) {
        {
            if (player.getGameMode() == GameMode.SPECTATOR) return;
            Location at = player.getLocation();
            World world = at.getWorld();
            int left = edgeBudget;
            for (Plot plot : plugin.setupMenus().nearby(player, edgeRadius, 12)) {
                if (left <= 0) break;
                List<double[]> points = PlotLooks.edgePoints(plot, at.getX(), at.getZ(), edgeRadius, edgeMinDistance, 1, Math.max(1, left / (int) Math.ceil(edgeHeight)));
                if (points.isEmpty()) continue;
                List<Vystorm.vystorm_core.visual.Point3> drawn = new ArrayList<>();
                for (double[] p : points) {
                    int base = groundY(world, (int) Math.floor(p[0] - (p[0] == plot.maxX + 1 ? 1 : 0)), (int) Math.floor(p[1] - (p[1] == plot.maxZ + 1 ? 1 : 0)), now);
                    if (base == Integer.MIN_VALUE) continue;
                    double bottom = Math.clamp(base + 1, plot.minY, plot.maxY + 1);
                    for (double dy = 0.3; dy < edgeHeight; dy += 1) drawn.add(new Vystorm.vystorm_core.visual.Point3(p[0], bottom + dy, p[1]));
                }
                if (drawn.isEmpty()) continue;
                left -= drawn.size();
                var dust = new org.bukkit.Particle.DustOptions(org.bukkit.Color.fromRGB(color(PlotLooks.state(plot, player.getUniqueId(), plugin.resaleEnabled()))), edgeSize);
                try { plugin.core().particle().visuals().particles(player, org.bukkit.Particle.DUST, drawn, dust); }
                catch (RuntimeException | LinkageError unsupported) { plugin.getLogger().fine("Edge particles not drawn: " + unsupported); return; }
            }
        }
    }

    /** The top block's y of a loaded column (cached a minute), or MIN_VALUE when its chunk is not loaded. */
    private int groundY(World world, int x, int z, long now) {
        String key = world.getName() + ";" + x + ";" + z;
        long[] cached = ground.get(key);
        if (cached != null && now - cached[1] < 60_000L) return (int) cached[0];
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return Integer.MIN_VALUE;
        if (!EstatesPlugin.owns(new Location(world, x, 0, z))) return Integer.MIN_VALUE; // Folia: another region's column
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        ground.put(key, new long[] {y, now});
        return y;
    }

    // ------------------------------------------------------------------ holograms

    void tickHolograms() {
        if (!EstatesPlugin.enabled(plugin, Feature.HOLOGRAMS)) { removeAll(); return; }
        Set<String> wanted = new HashSet<>();
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers())
            for (Plot plot : plugin.setupMenus().nearby(player, hologramRadius, 24)) {
                String key = plot.name.toLowerCase(Locale.ROOT);
                if (!wanted.add(key)) continue;
                World world = Bukkit.getWorld(plot.world);
                if (world == null) continue;
                int[] corner = PlotLooks.corner(plot);
                // put up on the thread of the corner's place (Folia); on Paper right here
                EstatesPlugin.atPlace(plugin, new Location(world, corner[0], 0, corner[1]), () -> {
                    try { show(plot, key, now); }
                    catch (RuntimeException | LinkageError unsupported) {
                        plugin.getLogger().fine("Hologram not shown: " + unsupported);
                        remove(key);
                    }
                });
            }
        for (String key : List.copyOf(displays.keySet())) if (!wanted.contains(key)) remove(key);
    }

    private void show(Plot plot, String key, long now) {
        World world = Bukkit.getWorld(plot.world);
        if (world == null) return;
        int[] corner = PlotLooks.corner(plot);
        if (!world.isChunkLoaded(corner[0] >> 4, corner[1] >> 4)) { remove(key); return; }
        int y = groundY(world, corner[0], corner[1], now);
        if (y == Integer.MIN_VALUE) return;
        Location at = new Location(world, corner[0] + 0.5, Math.clamp(y + 2.4, plot.minY + 1.0, plot.maxY + 1.4), corner[1] + 0.5);
        TextDisplay display = displays.get(key);
        if (display != null && (!display.isValid() || !display.getWorld().equals(world) || display.getLocation().distanceSquared(at) > 0.25)) {
            display.remove();
            display = null;
            shownText.remove(key);
        }
        if (display == null) {
            display = world.spawn(at, TextDisplay.class);
            display.setPersistent(false);
            display.setBillboard(Display.Billboard.CENTER);
            display.setShadowed(true);
            display.getPersistentDataContainer().set(marker, PersistentDataType.STRING, plot.name);
            displays.put(key, display);
        }
        Component text = text(plot);
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(text);
        if (!plain.equals(shownText.get(key))) {
            plugin.core().compat().platform().text(display, text);
            shownText.put(key, plain);
        }
    }

    /** Owner when occupied (and "for sale" with the price when offered), else "Free" and the price. Server language. */
    Component text(Plot plot) {
        var lang = plugin.lang();
        var console = Bukkit.getConsoleSender();
        if (plot.owned()) {
            Component owner = lang.component(console, "setup.hologram-owner", "owner", plot.ownerName == null ? "?" : plot.ownerName, "name", plot.name);
            if (plugin.resaleEnabled() && plot.forResale())
                return owner.append(Component.newline()).append(lang.component(console, "setup.hologram-resale", "price", plugin.money(plot.resalePrice)));
            return owner;
        }
        String terms = plot.mode == Plot.Mode.RENT ? lang.plain(console, "setup.hologram-rent", "price", plugin.money(plot.price), "period", Durations.format(plot.period))
                : lang.plain(console, "setup.hologram-buy", "price", plugin.money(plot.price));
        return lang.component(console, "setup.hologram-free", "name", plot.name).append(Component.newline()).append(Component.text(terms));
    }

    private void remove(String key) {
        TextDisplay display = displays.remove(key);
        shownText.remove(key);
        if (display == null) return;
        // the display is removed by the thread of its place (Folia); while stopping, one elsewhere just stays (not saved)
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded() && !Vystorm.vystorm_core.schedule.TaskGroup.owns(display)) {
            if (plugin.isEnabled()) EstatesPlugin.onThread(plugin, display, () -> { if (display.isValid()) display.remove(); });
            return;
        }
        if (display.isValid()) display.remove();
    }

    void removeAll() {
        for (String key : List.copyOf(displays.keySet())) remove(key);
    }

    /** Displays left behind by an earlier run (they are not saved, but a crash in the same tick can leave one). */
    void sweep(World world) {
        for (Entity entity : world.getEntitiesByClass(TextDisplay.class))
            if (entity.getPersistentDataContainer().has(marker, PersistentDataType.STRING) && !displays.containsValue(entity)) entity.remove();
    }
}
