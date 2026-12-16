package at.esoren.vystormestates;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * The automatic modes (1.24.0). Grid ({@code /estates auto SIZE ROAD [road block] [border block]}): over the selected
 * area, plots like PlotSquared with roads between; a particle preview first, {@code apply} lays roads and borders a few
 * columns per tick and creates the plots, {@code undo} puts every block back and deletes the plots that still have no
 * owner. Detection ({@code /estates detect}): reads the surface around the admin (or the selection) from loaded chunks
 * and proposes plots around buildings and on flat ground; the admin accepts or skips each one in a menu.
 */
final class AutoMode {
    /** One changed block, for undo. */
    record Change(int x, int y, int z, BlockData before) {}
    record Area(String world, int x1, int z1, int x2, int z2) {
        long columns() { return ((long) Math.abs(x2 - x1) + 1) * ((long) Math.abs(z2 - z1) + 1); }
    }
    /** Terms of the plots the modes create. */
    record Terms(Plot.Mode mode, double price, long period, long maxAhead, boolean fullHeight) {}
    record Preview(Area area, AutoGrid grid, List<AutoGrid.Rect> plots, Material road, Material border, Terms terms) {}
    record Applied(String world, List<Change> changes, List<Plot> created) {}
    record Detection(String world, List<PlotDetector.Proposal> proposals, Terms terms) {}

    private final EstatesPlugin plugin;
    // players' commands run on their own threads (Folia): concurrent
    private final Map<UUID, Preview> previews = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Applied> applied = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Detection> detections = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> outlines = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile BukkitTask job;

    AutoMode(EstatesPlugin plugin) { this.plugin = plugin; }

    boolean busy() { return job != null; }

    void stop() {
        BukkitTask running = job;
        if (running != null) running.cancel();
        job = null;
        outlines.values().forEach(BukkitTask::cancel);
        outlines.clear();
    }

    /** One step of a long block job; {@code owned} says which blocks this thread may touch. True when the job is done. */
    interface Step { boolean run(java.util.function.Predicate<Location> owned); }

    /**
     * Runs a long block job a step per tick: on Paper on the server thread; on Folia each step on the thread of the
     * region where the job goes on ({@code next}), one step at a time, every step stopping at the first block of
     * another region. {@code done} runs once afterwards (on Folia on the global thread).
     */
    private void start(java.util.function.Supplier<Location> next, Step step, Runnable done) {
        var tasks = plugin.tasks();
        boolean folia = Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded();
        java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean(), finished = new java.util.concurrent.atomic.AtomicBoolean();
        BukkitTask[] handle = new BukkitTask[1];
        Runnable finish = () -> {
            if (!finished.compareAndSet(false, true)) return;
            handle[0].cancel();
            job = null;
            if (folia) tasks.now(done); else done.run();
        };
        handle[0] = tasks.timer(1L, 1L, () -> {
            if (finished.get()) return;
            if (!folia) { if (step.run(at -> true)) finish.run(); return; }
            if (!busy.compareAndSet(false, true)) return;
            Location at = next.get();
            if (at == null) { busy.set(false); finish.run(); return; }
            tasks.region(at, () -> {
                boolean over;
                try { over = step.run(EstatesPlugin::owns); }
                catch (RuntimeException failure) { plugin.getLogger().log(java.util.logging.Level.WARNING, "Estates block job stopped", failure); over = true; }
                busy.set(false);
                if (over) finish.run();
            });
        });
        job = handle[0];
    }

    void forget(UUID player) {
        BukkitTask outline = outlines.remove(player);
        if (outline != null) outline.cancel();
        previews.remove(player);
        detections.remove(player);
    }

    private Terms terms(Player player, String prefix) {
        PlotDraft draft = plugin.setupBar() == null ? null : plugin.setupBar().draft(player);
        if (draft != null) return new Terms(draft.mode(), draft.price(), draft.period(), draft.maxAhead(), draft.fullHeight());
        var config = plugin.getConfig();
        long period, ahead;
        try { period = Durations.parse(config.getString("defaults.period", "7d")); } catch (IllegalArgumentException bad) { period = 7 * 86_400_000L; }
        try { ahead = Durations.parse(config.getString("defaults.max-ahead", "30d")); } catch (IllegalArgumentException bad) { ahead = 30 * 86_400_000L; }
        double price = config.getDouble(prefix + ".price", 0);
        return new Terms("rent".equalsIgnoreCase(config.getString(prefix + ".mode", "buy")) ? Plot.Mode.RENT : Plot.Mode.BUY,
                Double.isFinite(price) ? Math.max(0, price) : 0, period, Math.max(period, ahead), config.getBoolean("defaults.full-height", true));
    }

    // ------------------------------------------------------------------ grid

    void command(Player player, String[] args) {
        if (!player.hasPermission("vystormestates.admin")) { plugin.lang().send(player, "denied"); return; }
        if (!EstatesPlugin.enabled(plugin, Feature.AUTO_GRID)) { plugin.lang().send(player, "feature-off"); return; }
        String first = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (first) {
            case "apply" -> apply(player);
            case "undo" -> undo(player);
            case "cancel" -> {
                boolean had = previews.remove(player.getUniqueId()) != null;
                BukkitTask outline = outlines.remove(player.getUniqueId());
                if (outline != null) outline.cancel();
                plugin.lang().send(player, had ? "setup.auto-cancelled" : "setup.auto-none");
            }
            case "" -> plugin.lang().send(player, "setup.auto-help");
            default -> preview(player, args);
        }
    }

    private void preview(Player player, String[] args) {
        Area area = plugin.selectedArea(player);
        if (area == null) { plugin.lang().send(player, "setup.auto-need-area"); return; }
        long max = plugin.getConfig().getLong("auto-grid.max-columns", 262_144L);
        if (area.columns() > max) { plugin.lang().send(player, "setup.auto-too-large", "area", area.columns(), "max", max); return; }
        int size, road;
        try {
            size = Integer.parseInt(args[1]);
            road = args.length > 2 ? Integer.parseInt(args[2]) : plugin.getConfig().getInt("auto-grid.road-width", 5);
        } catch (NumberFormatException wrong) { plugin.lang().send(player, "setup.auto-bad"); return; }
        Material roadBlock = block(args.length > 3 ? args[3] : plugin.getConfig().getString("auto-grid.road-block", "STONE_BRICKS"), false);
        Material border = block(args.length > 4 ? args[4] : plugin.getConfig().getString("auto-grid.border-block", "SMOOTH_STONE_SLAB"), true);
        if (roadBlock == null) { plugin.lang().send(player, "setup.auto-bad-block", "block", args.length > 3 ? args[3] : "road-block"); return; }
        if (border == null) { plugin.lang().send(player, "setup.auto-bad-block", "block", args.length > 4 ? args[4] : "border-block"); return; }
        AutoGrid grid;
        try { grid = AutoGrid.layout(area.x1(), area.z1(), area.x2(), area.z2(), size, road); }
        catch (IllegalArgumentException wrong) { plugin.lang().send(player, "setup.auto-bad"); return; }
        if (grid.empty()) { plugin.lang().send(player, "setup.auto-nothing"); return; }
        World world = Bukkit.getWorld(area.world());
        if (world == null) { plugin.lang().send(player, "setup.auto-need-area"); return; }
        Terms terms = terms(player, "auto-grid");
        List<AutoGrid.Rect> free = new ArrayList<>();
        int skipped = 0;
        for (AutoGrid.Rect rect : grid.plots()) {
            if (plugin.overlapping(plot("probe", world, rect, terms, null)) != null) skipped++;
            else free.add(rect);
        }
        if (free.isEmpty()) { plugin.lang().send(player, "setup.auto-nothing"); return; }
        previews.put(player.getUniqueId(), new Preview(area, grid, free, roadBlock, border, terms));
        plugin.lang().send(player, "setup.auto-preview", "count", free.size(), "size", size, "roads", grid.roadColumns());
        if (skipped > 0) plugin.lang().send(player, "setup.auto-skipped", "count", skipped);
        outline(player, area.world(), free, 0x3FBF5F, 60);
    }

    /** A placeable block by name; {@code none}/{@code air} is allowed where {@code optional}. */
    static Material block(String name, boolean optional) {
        if (name == null) return null;
        if (optional && (name.equalsIgnoreCase("none") || name.equalsIgnoreCase("air"))) return Material.AIR;
        Material material = Material.matchMaterial(name.trim());
        return material != null && material.isBlock() && !material.isAir() ? material : null;
    }

    /** {@code grounds}: ground heights read earlier by column key (null: read here when this thread may, else 64). */
    private Plot plot(String name, World world, AutoGrid.Rect rect, Terms terms, Map<Long, Integer> grounds) {
        int y1 = terms.fullHeight() ? world.getMinHeight() : 0, y2 = terms.fullHeight() ? world.getMaxHeight() - 1 : 0;
        if (!terms.fullHeight()) {
            Integer known = grounds == null ? null : grounds.get(column(rect.minX(), rect.minZ()));
            int ground = known != null ? known
                    : world.isChunkLoaded(rect.minX() >> 4, rect.minZ() >> 4) && EstatesPlugin.owns(new Location(world, rect.minX(), 0, rect.minZ()))
                    ? world.getHighestBlockYAt(rect.minX(), rect.minZ()) : 64;
            y1 = Math.max(world.getMinHeight(), ground - 16);
            y2 = Math.min(world.getMaxHeight() - 1, ground + 48);
        }
        return new Plot(name, world.getName(), rect.minX(), y1, rect.minZ(), rect.maxX(), y2, rect.maxZ(), terms.mode(), terms.price(), terms.period(), terms.maxAhead());
    }

    private static long column(int x, int z) { return ((long) x << 32) ^ (z & 0xFFFFFFFFL); }

    private void apply(Player player) {
        Preview preview = previews.get(player.getUniqueId());
        if (preview == null) { plugin.lang().send(player, "setup.auto-none"); return; }
        if (busy()) { plugin.lang().send(player, "setup.auto-busy"); return; }
        World world = Bukkit.getWorld(preview.area().world());
        if (world == null) { plugin.lang().send(player, "setup.auto-none"); return; }
        previews.remove(player.getUniqueId());
        AutoGrid.Rect span = preview.grid().span();
        List<long[]> columns = new ArrayList<>();
        for (int x = span.minX(); x <= span.maxX(); x++)
            for (int z = span.minZ(); z <= span.maxZ(); z++) {
                AutoGrid.Kind kind = preview.grid().kind(x, z);
                if (kind == AutoGrid.Kind.ROAD || kind == AutoGrid.Kind.BORDER) columns.add(new long[] {x, z, kind == AutoGrid.Kind.BORDER ? 1 : 0});
            }
        // a plot cell skipped because of an existing plot keeps its ground, but its road is still laid
        List<Change> changes = new ArrayList<>();
        int perTick = Math.clamp(plugin.getConfig().getInt("auto-grid.columns-per-tick", 1024), 16, 16_384);
        BlockData road = preview.road().createBlockData();
        BlockData border = preview.border().isAir() ? null : preview.border().createBlockData();
        int[] next = {0};
        plugin.lang().send(player, "setup.auto-running", "total", columns.size());
        // the ground of each new plot is read on the way (kind 2), on the thread that owns it
        Map<Long, Integer> grounds = new java.util.concurrent.ConcurrentHashMap<>();
        if (!preview.terms().fullHeight()) for (AutoGrid.Rect rect : preview.plots()) columns.add(new long[] {rect.minX(), rect.minZ(), 2});
        start(() -> next[0] < columns.size() ? new Location(world, columns.get(next[0])[0], 0, columns.get(next[0])[1]) : null, owned -> {
            int end = Math.min(columns.size(), next[0] + perTick);
            for (; next[0] < end; next[0]++) {
                long[] column = columns.get(next[0]);
                if (!owned.test(new Location(world, column[0], 0, column[1]))) return false;
                if (column[2] == 2) {
                    int x = (int) column[0], z = (int) column[1];
                    if (world.isChunkLoaded(x >> 4, z >> 4)) grounds.put(column(x, z), world.getHighestBlockYAt(x, z));
                    continue;
                }
                Block top = world.getHighestBlockAt((int) column[0], (int) column[1], HeightMap.MOTION_BLOCKING_NO_LEAVES);
                if (!top.getType().isAir()) set(changes, top, road);
                if (column[2] == 1 && border != null) {
                    Block above = top.getRelative(0, 1, 0);
                    if (above.getType().isAir() || above.isPassable()) set(changes, above, border);
                }
            }
            return next[0] >= columns.size();
        }, () -> {
            List<Plot> created = new ArrayList<>();
            String prefix = plugin.getConfig().getString("auto-grid.name-prefix", "lot");
            for (AutoGrid.Rect rect : preview.plots()) {
                Plot plot = plot(PlotDraft.nextName(prefix, plugin::nameInUse), world, rect, preview.terms(), grounds);
                if (plugin.overlapping(plot) != null) continue;
                if (plugin.addPlot(plot, false) == null) created.add(plot);
            }
            plugin.save();
            applied.put(player.getUniqueId(), new Applied(world.getName(), changes, created));
            if (player.isOnline()) plugin.lang().send(player, "setup.auto-done", "count", created.size(), "blocks", changes.size());
        });
    }

    private static void set(List<Change> changes, Block block, BlockData data) {
        changes.add(new Change(block.getX(), block.getY(), block.getZ(), block.getBlockData()));
        block.setBlockData(data, false);
    }

    private void undo(Player player) {
        Applied last = applied.get(player.getUniqueId());
        if (last == null) { plugin.lang().send(player, "setup.auto-none"); return; }
        if (busy()) { plugin.lang().send(player, "setup.auto-busy"); return; }
        World world = Bukkit.getWorld(last.world());
        if (world == null) { plugin.lang().send(player, "setup.auto-none"); return; }
        applied.remove(player.getUniqueId());
        int deleted = 0, kept = 0;
        for (Plot plot : last.created()) { if (plugin.removeUnowned(null, plot)) deleted++; else kept++; }
        plugin.save();
        int perTick = Math.clamp(plugin.getConfig().getInt("auto-grid.columns-per-tick", 1024), 16, 16_384);
        List<Change> changes = last.changes();
        int[] next = {changes.size() - 1};
        int deletedPlots = deleted, keptPlots = kept;
        start(() -> next[0] >= 0 ? new Location(world, changes.get(next[0]).x(), changes.get(next[0]).y(), changes.get(next[0]).z()) : null, owned -> {
            int stop = Math.max(-1, next[0] - perTick);
            for (; next[0] > stop; next[0]--) {
                Change change = changes.get(next[0]);
                if (!owned.test(new Location(world, change.x(), change.y(), change.z()))) return false;
                world.getBlockAt(change.x(), change.y(), change.z()).setBlockData(change.before(), false);
            }
            return next[0] < 0;
        }, () -> {
            if (player.isOnline()) plugin.lang().send(player, "setup.auto-undone", "blocks", changes.size(), "count", deletedPlots, "kept", keptPlots);
        });
    }

    // ------------------------------------------------------------------ detection

    void detectCommand(Player player, String[] args) {
        if (!player.hasPermission("vystormestates.admin")) { plugin.lang().send(player, "denied"); return; }
        if (!EstatesPlugin.enabled(plugin, Feature.DETECTION)) { plugin.lang().send(player, "feature-off"); return; }
        String first = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        int number = -1;
        if (args.length > 2) try { number = Integer.parseInt(args[2]) - 1; } catch (NumberFormatException ignored) { }
        switch (first) {
            case "list" -> plugin.setupMenus().openProposals(player);
            case "accept" -> accept(player, number);
            case "skip" -> skip(player, number);
            case "all" -> acceptAll(player);
            case "cancel" -> { forget(player.getUniqueId()); plugin.lang().send(player, "setup.auto-cancelled"); }
            default -> detect(player);
        }
    }

    void detect(Player player) {
        if (!player.hasPermission("vystormestates.admin")) { plugin.lang().send(player, "denied"); return; }
        if (!EstatesPlugin.enabled(plugin, Feature.DETECTION)) { plugin.lang().send(player, "feature-off"); return; }
        if (busy()) { plugin.lang().send(player, "setup.auto-busy"); return; }
        var config = plugin.getConfig();
        Area area = plugin.selectedArea(player);
        if (area == null || !area.world().equals(player.getWorld().getName())) {
            int radius = Math.clamp(config.getInt("auto-detect.radius", 64), 8, 256);
            int x = player.getLocation().getBlockX(), z = player.getLocation().getBlockZ();
            area = new Area(player.getWorld().getName(), x - radius, z - radius, x + radius, z + radius);
        }
        long max = config.getLong("auto-detect.max-columns", 65_536L);
        if (area.columns() > max) { plugin.lang().send(player, "setup.auto-too-large", "area", area.columns(), "max", max); return; }
        World world = Bukkit.getWorld(area.world());
        if (world == null) return;
        Set<String> roads = new LinkedHashSet<>();
        for (String name : config.getStringList("auto-detect.road-blocks")) roads.add(name.trim().toUpperCase(Locale.ROOT));
        if (roads.isEmpty()) roads.addAll(List.of("DIRT_PATH", "GRAVEL", "COBBLESTONE", "STONE_BRICKS", "SMOOTH_STONE", "ANDESITE", "POLISHED_ANDESITE"));
        int minX = Math.min(area.x1(), area.x2()), minZ = Math.min(area.z1(), area.z2());
        int width = Math.abs(area.x2() - area.x1()) + 1, length = Math.abs(area.z2() - area.z1()) + 1;
        int[] heights = new int[width * length];
        PlotDetector.Surface[] surfaces = new PlotDetector.Surface[width * length];
        int perTick = Math.clamp(config.getInt("auto-detect.columns-per-tick", 4096), 64, 32_768);
        PlotDetector.Settings settings = new PlotDetector.Settings(Math.clamp(config.getInt("auto-detect.plot-size", 16), 4, 128),
                Math.clamp(config.getInt("auto-detect.max-slope", 3), 0, 64), Math.clamp(config.getInt("auto-detect.margin", 3), 0, 16),
                Math.clamp(config.getInt("auto-detect.building-min", 3), 1, 64), Math.clamp(config.getInt("auto-detect.building-max", 48), 4, 256),
                Math.clamp(config.getInt("auto-detect.limit", 40), 1, 200));
        Terms terms = terms(player, "auto-detect");
        int[] next = {0}, unloaded = {0};
        String worldName = area.world();
        plugin.lang().send(player, "setup.detect-scanning", "width", width, "length", length);
        start(() -> next[0] < heights.length ? new Location(world, minX + next[0] % width, 0, minZ + next[0] / width) : null, owned -> {
            int end = Math.min(heights.length, next[0] + perTick);
            for (; next[0] < end; next[0]++) {
                int x = minX + next[0] % width, z = minZ + next[0] / width;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) { surfaces[next[0]] = PlotDetector.Surface.UNKNOWN; unloaded[0]++; continue; }
                if (!owned.test(new Location(world, x, 0, z))) return false;
                Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
                heights[next[0]] = top.getY();
                surfaces[next[0]] = PlotDetector.surface(top.getType().name(), roads);
            }
            return next[0] >= heights.length;
        }, () -> {
            if (!player.isOnline()) return;
            Map<Long, Integer> grounds = new HashMap<>();
            for (int i = 0; i < heights.length; i++)
                if (surfaces[i] != PlotDetector.Surface.UNKNOWN) grounds.put(column(minX + i % width, minZ + i / width), heights[i]);
            PlotDetector.Terrain terrain = new PlotDetector.Terrain(minX, minZ, width, length, heights, surfaces);
            PlotDetector.liftRaisedRoads(terrain);
            List<PlotDetector.Proposal> found = new ArrayList<>();
            for (PlotDetector.Proposal proposal : PlotDetector.detect(terrain, settings))
                if (plugin.overlapping(plot("probe", world, proposal.rect(), terms, grounds)) == null) found.add(proposal);
            if (unloaded[0] > 0) plugin.lang().send(player, "setup.detect-unloaded", "count", unloaded[0]);
            if (found.isEmpty()) { detections.remove(player.getUniqueId()); plugin.lang().send(player, "setup.detect-none"); return; }
            detections.put(player.getUniqueId(), new Detection(worldName, found, terms));
            long buildings = found.stream().filter(p -> p.kind() == PlotDetector.Kind.BUILDING).count();
            plugin.lang().send(player, "setup.detect-found", "count", found.size(), "buildings", buildings);
            showAll(player);
            EstatesPlugin.nextTick(plugin, player, () -> { if (player.isOnline()) plugin.setupMenus().openProposals(player); });
        });
    }

    List<PlotDetector.Proposal> proposals(Player player) {
        Detection d = detections.get(player.getUniqueId());
        return d == null ? List.of() : List.copyOf(d.proposals());
    }

    void accept(Player player, int index) {
        Detection d = detections.get(player.getUniqueId());
        if (d == null || index < 0 || index >= d.proposals().size()) { plugin.lang().send(player, "setup.detect-none"); return; }
        World world = Bukkit.getWorld(d.world());
        if (world == null) return;
        PlotDetector.Proposal proposal = d.proposals().get(index);
        Plot plot = plot(PlotDraft.nextName(plugin.getConfig().getString("auto-detect.name-prefix", "lot"), plugin::nameInUse), world, proposal.rect(), d.terms(), null);
        Plot overlap = plugin.overlapping(plot);
        if (overlap != null) { plugin.lang().send(player, "overlap", "name", overlap.name); return; }
        String error = plugin.addPlot(plot, true);
        if (error != null) { plugin.lang().send(player, error, "name", plot.name); return; }
        d.proposals().remove(index);
        plugin.lang().send(player, "setup.detect-accepted", "name", plot.name, "number", index + 1);
    }

    void skip(Player player, int index) {
        Detection d = detections.get(player.getUniqueId());
        if (d == null || index < 0 || index >= d.proposals().size()) { plugin.lang().send(player, "setup.detect-none"); return; }
        d.proposals().remove(index);
        plugin.lang().send(player, "setup.detect-skipped", "number", index + 1);
    }

    void acceptAll(Player player) {
        Detection d = detections.get(player.getUniqueId());
        if (d == null || d.proposals().isEmpty()) { plugin.lang().send(player, "setup.detect-none"); return; }
        while (!d.proposals().isEmpty()) {
            int before = d.proposals().size();
            accept(player, 0);
            if (d.proposals().size() == before) d.proposals().remove(0); // refused (overlap): skip it
        }
    }

    void show(Player player, int index) {
        Detection d = detections.get(player.getUniqueId());
        if (d == null || index < 0 || index >= d.proposals().size()) return;
        PlotDetector.Proposal proposal = d.proposals().get(index);
        outline(player, d.world(), List.of(proposal.rect()), 0xFFFFFF, 20);
    }

    private void showAll(Player player) {
        Detection d = detections.get(player.getUniqueId());
        if (d == null) return;
        outline(player, d.world(), d.proposals().stream().map(PlotDetector.Proposal::rect).toList(), 0xE3B04B, 30);
    }

    /** Particle outlines of rectangles for {@code seconds}, nearest edges first within a budget. */
    void outline(Player player, String worldName, List<AutoGrid.Rect> rects, int rgb, int seconds) {
        BukkitTask previous = outlines.remove(player.getUniqueId());
        if (previous != null) previous.cancel();
        org.bukkit.Particle.DustOptions dust = new org.bukkit.Particle.DustOptions(org.bukkit.Color.fromRGB(rgb), 1.2f);
        int[] runs = {0};
        BukkitTask[] handle = new BukkitTask[1];
        handle[0] = plugin.tasks().entityTimer(player, 0L, 10L, () -> {
            if (!player.isOnline() || runs[0]++ >= seconds * 2 || !player.getWorld().getName().equals(worldName)) {
                handle[0].cancel();
                outlines.remove(player.getUniqueId(), handle[0]);
                return;
            }
            double px = player.getLocation().getX(), pz = player.getLocation().getZ(), y = player.getLocation().getY() + 0.3;
            List<Vystorm.vystorm_core.visual.Point3> points = new ArrayList<>();
            int budget = 600;
            for (AutoGrid.Rect r : rects) {
                if (points.size() >= budget) break;
                Plot box = new Plot("outline", worldName, r.minX(), 0, r.minZ(), r.maxX(), 0, r.maxZ(), Plot.Mode.BUY, 0, 1, 1);
                for (double[] p : PlotLooks.edgePoints(box, px, pz, 64, 1, budget - points.size()))
                    points.add(new Vystorm.vystorm_core.visual.Point3(p[0], y, p[1]));
            }
            if (points.isEmpty()) return;
            try { plugin.core().particle().visuals().particles(player, org.bukkit.Particle.DUST, points, dust); }
            catch (RuntimeException | LinkageError unsupported) { handle[0].cancel(); }
        });
        outlines.put(player.getUniqueId(), handle[0]);
    }
}
