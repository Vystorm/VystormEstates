package at.esoren.vystormestates;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** All plots with a chunk index for fast "which plot is this block in" lookups, persisted to estates.yml. */
public final class Plots {
    private final File file;
    private final Logger logger;
    // Read by protection on every region thread and changed by commands on any of them (Folia): writes are
    // synchronized on this object, lookups use thread-safe maps, lists handed out are copies.
    private final Map<String, Plot> byName = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
    /** Invalid records must survive saves of unrelated, valid plots. */
    private final Map<String, Object> unreadable = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<String, List<Plot>> byChunk = new java.util.concurrent.ConcurrentHashMap<>();
    final java.util.Set<Plot.SignAt> previouslyWaxed = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    final java.util.Set<Plot.SignAt> retiredSigns = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
    private final Map<String, java.util.Set<Plot.SignAt>> signsByChunk = new java.util.concurrent.ConcurrentHashMap<>();

    Collection<Plot.SignAt> signsIn(String world, int x, int z) {
        return List.copyOf(signsByChunk.getOrDefault(chunk(world, x, z), java.util.Set.of()));
    }

    private void indexSign(Plot.SignAt sign) {
        signsByChunk.computeIfAbsent(chunk(sign.world(), sign.x() >> 4, sign.z() >> 4), unused -> java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>())).add(sign);
    }

    private final Map<String, Plot> bySign = new java.util.concurrent.ConcurrentHashMap<>();

    /** A copy of every plot, in their order (safe to walk while another thread changes the plots). */
    private List<Plot> values() { synchronized (byName) { return List.copyOf(byName.values()); } }
    /** Name the unreadable estates.yml was moved to; while set nothing is saved (until the next restart). */
    private String broken;
    /** Background saving: guards writer, pending and writing. */
    private final Object writes = new Object();
    private ExecutorService writer;
    private YamlConfiguration pending;
    private boolean writing;

    interface Writer { void write(java.nio.file.Path path, YamlConfiguration yaml) throws IOException; }
    private final Writer files;

    /** @param files {@code api.data().files()} */
    public Plots(File file, Logger logger, Writer files) {
        this.file = file;
        this.logger = logger;
        this.files = files;
    }

    private static String chunk(String world, int cx, int cz) { return world + ";" + cx + ";" + cz; }

    public synchronized void load() {
        awaitWrites();
        if (!file.exists()) {
            String[] backups = file.getAbsoluteFile().getParentFile().list((dir, name) -> name.startsWith(file.getName() + ".broken-"));
            if (backups != null && backups.length > 0) broken = java.util.Arrays.stream(backups).max(String::compareTo).orElseThrow();
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try { yaml.load(file); }
        catch (IOException | org.bukkit.configuration.InvalidConfigurationException failure) {
            // Never start empty and overwrite the plots on the next save: move the file aside and stay read-only.
            String aside = file.getName() + ".broken-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            broken = file.renameTo(new File(file.getParentFile(), aside)) ? aside : file.getName();
            logger.severe("estates.yml could not be read (" + failure.getMessage() + "). It was kept as " + broken
                    + ". Repair that file as estates.yml and use /estates reload to enable changes.");
            return;
        }
        ConfigurationSection section = yaml.getConfigurationSection("plots");
        if (section == null && yaml.contains("plots")) {
            broken = file.getName();
            logger.severe("estates.yml: plots must be a section. Repair it and use /estates reload.");
            return;
        }
        if (broken != null) {
            if (section == null) return;
            try {
                var names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                for (String name : section.getKeys(false)) {
                    if (!names.add(name)) throw new IllegalArgumentException("Duplicate plot name " + name);
                    Plot.read(name, section.getConfigurationSection(name));
                }
            } catch (RuntimeException invalid) {
                logger.warning("Repaired estates.yml still contains an invalid plot: " + invalid.getMessage());
                return;
            }
        }
        broken = null;
        byName.clear();
        unreadable.clear();
        byChunk.clear();
        bySign.clear();
        signsByChunk.clear();
        retiredSigns.clear();
        previouslyWaxed.clear();
        for (String value : yaml.getStringList("previously-waxed")) {
            Plot.SignAt at = Plot.SignAt.parse(value);
            if (at != null) previouslyWaxed.add(at);
        }
        for (String value : yaml.getStringList("retired-signs")) {
            Plot.SignAt at = Plot.SignAt.parse(value);
            if (at != null) { retiredSigns.add(at); indexSign(at); }
        }
        if (section == null) return;
        for (String name : section.getKeys(false)) {
            try { add(Plot.read(name, section.getConfigurationSection(name))); }
            catch (RuntimeException broken) {
                Object raw = section.get(name);
                unreadable.put(name, raw instanceof ConfigurationSection nested ? snapshot(nested) : raw);
                logger.warning("Plot '" + name + "' in estates.yml is invalid and inactive; its original data will be preserved: " + broken.getMessage());
            }
        }
    }

    private static Map<String, Object> snapshot(ConfigurationSection section) {
        Map<String, Object> values = new LinkedHashMap<>();
        section.getValues(false).forEach((key, value) -> values.put(key,
                value instanceof ConfigurationSection nested ? snapshot(nested) : value));
        return values;
    }

    /**
     * Saves all plots. The plot data is copied right away (on the calling thread); with background writes on, turning
     * it into YAML and writing the file happen on the writer thread, and saves that pile up while it is busy are
     * merged into one write of the newest state. Without background writes the file is written before this returns.
     */
    public void save() throws IOException {
        if (broken != null) return;
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Vystorm Estates – plots. Managed by the plugin; edit only while the server is stopped."));
        if (!previouslyWaxed.isEmpty()) yaml.set("previously-waxed", List.copyOf(previouslyWaxed).stream().map(Plot.SignAt::key).toList());
        if (!retiredSigns.isEmpty()) yaml.set("retired-signs", List.copyOf(retiredSigns).stream().map(Plot.SignAt::key).toList());
        unreadable.forEach((name, value) -> yaml.set("plots." + name, value));
        for (Plot plot : values()) plot.write(yaml.createSection("plots." + plot.name));
        ExecutorService target;
        synchronized (writes) {
            target = writer;
            if (target != null) {
                pending = yaml;
                if (writing) return; // the running write picks up the newest state next
                writing = true;
            }
        }
        if (target == null) { write(yaml); return; }
        try { target.execute(this::drainWrites); }
        catch (RejectedExecutionException closed) { synchronized (writes) { writing = false; pending = null; } write(yaml); }
    }

    /** Server-thread security changes wait for older snapshots and persist before acknowledging success. */
    void saveConfirmed() throws IOException {
        if (broken != null) throw new IOException("Plot storage is read-only after a load failure");
        awaitWrites();
        YamlConfiguration yaml = new YamlConfiguration();
        if (!previouslyWaxed.isEmpty()) yaml.set("previously-waxed", List.copyOf(previouslyWaxed).stream().map(Plot.SignAt::key).toList());
        if (!retiredSigns.isEmpty()) yaml.set("retired-signs", List.copyOf(retiredSigns).stream().map(Plot.SignAt::key).toList());
        unreadable.forEach((name, value) -> yaml.set("plots." + name, value));
        for (Plot plot : values()) plot.write(yaml.createSection("plots." + plot.name));
        write(yaml);
    }

    /** Writes estates.yml on a background thread from now on (the plugin; tests keep writing directly). */
    public void backgroundWrites() {
        synchronized (writes) {
            if (writer != null) return;
            writer = Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "VystormEstates-save");
                thread.setDaemon(true);
                return thread;
            });
        }
    }

    /** Finishes every queued write and writes directly again (plugin disable). */
    public void close() {
        ExecutorService old;
        synchronized (writes) { old = writer; writer = null; }
        if (old == null) return;
        old.shutdown();
        awaitWrites();
        try {
            if (!old.awaitTermination(60, TimeUnit.SECONDS)) logger.severe("estates.yml: the last save did not finish within 60 seconds.");
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }

    /** Blocks until no write is queued or running, so the file on disk is the newest state. */
    void awaitWrites() {
        synchronized (writes) {
            boolean interrupted = false;
            while (writing) {
                try { writes.wait(); } catch (InterruptedException stop) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private void drainWrites() {
        while (true) {
            YamlConfiguration next;
            synchronized (writes) {
                next = pending;
                pending = null;
                if (next == null) { writing = false; writes.notifyAll(); return; }
            }
            try { write(next); }
            catch (IOException | RuntimeException failure) { logger.log(java.util.logging.Level.SEVERE, "Could not save estates.yml", failure); }
        }
    }

    private void write(YamlConfiguration yaml) throws IOException {
        files.write(file.toPath(), yaml);
    }

    /** The file name the unreadable estates.yml was moved to, or null when it loaded fine. */
    public String broken() { return broken; }

    public synchronized void add(Plot plot) {
        if (named(plot.name) != null) throw new IllegalArgumentException("Duplicate plot name: " + plot.name);
        if (List.copyOf(unreadable.keySet()).stream().anyMatch(name -> name.equalsIgnoreCase(plot.name)))
            throw new IllegalArgumentException("Plot name belongs to an unreadable record: " + plot.name);
        byName.put(plot.name.toLowerCase(Locale.ROOT), plot);
        for (int cx = plot.minX >> 4; cx <= plot.maxX >> 4; cx++)
            for (int cz = plot.minZ >> 4; cz <= plot.maxZ >> 4; cz++)
                byChunk.computeIfAbsent(chunk(plot.world, cx, cz), ignored -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(plot);
        for (Plot.SignAt sign : plot.signs) { bySign.put(sign.key(), plot); indexSign(sign); }
    }

    public synchronized void remove(Plot plot) {
        byName.remove(plot.name.toLowerCase(Locale.ROOT));
        byChunk.values().forEach(list -> list.remove(plot));
        for (Plot.SignAt sign : List.copyOf(plot.signs)) unlink(sign);
    }

    /** Explicit withdrawal retained for callers of the released storage API. */
    public List<Plot> withdrawResale(boolean rentedToo) {
        List<Plot> removed = new ArrayList<>();
        for (Plot plot : values()) if (plot.owned() && plot.resalePrice > 0 && !plot.mayResell(rentedToo)) {
            plot.resalePrice = 0;
            removed.add(plot);
        }
        return removed;
    }

    /** The switch controls visibility. A saved price remains available when the switch is enabled again. */
    void applyRentedResale(boolean enabled) {
        for (Plot plot : values()) plot.resaleSuspended = plot.mode == Plot.Mode.RENT && !enabled;
    }

    public Plot named(String name) { return name == null ? null : byName.get(name.toLowerCase(Locale.ROOT)); }

    boolean nameInUse(String name) {
        return named(name) != null || List.copyOf(unreadable.keySet()).stream().anyMatch(saved -> saved.equalsIgnoreCase(name));
    }

    public Collection<Plot> all() { return values(); }

    /** The plot containing the block, smallest first when plots are nested. */
    public Plot at(String world, int x, int y, int z) {
        List<Plot> candidates = byChunk.get(chunk(world, x >> 4, z >> 4));
        if (candidates == null) return null;
        Plot best = null;
        for (Plot plot : candidates) if (plot.contains(world, x, y, z) && (best == null || plot.volume() < best.volume())) best = plot;
        return best;
    }

    public Plot overlapping(Plot candidate) {
        for (Plot plot : values()) if (plot != candidate && plot.overlaps(candidate)) {
            boolean contains = plot.contains(candidate.world, candidate.minX, candidate.minY, candidate.minZ)
                    && plot.contains(candidate.world, candidate.maxX, candidate.maxY, candidate.maxZ);
            boolean contained = candidate.contains(plot.world, plot.minX, plot.minY, plot.minZ)
                    && candidate.contains(plot.world, plot.maxX, plot.maxY, plot.maxZ);
            if (contains == contained) return plot; // partial overlap or identical bounds
        }
        return null;
    }

    public Plot bySign(Plot.SignAt sign) { return bySign.get(sign.key()); }

    public synchronized void link(Plot plot, Plot.SignAt sign) {
        Plot previous = bySign.get(sign.key());
        if (previous != null) previous.signs.remove(sign);
        if (!plot.signs.contains(sign)) plot.signs.add(sign);
        bySign.put(sign.key(), plot);
        retiredSigns.remove(sign);
        indexSign(sign);
    }

    public synchronized void unlink(Plot.SignAt sign) {
        Plot plot = bySign.remove(sign.key());
        if (plot != null) plot.signs.remove(sign);
        if (!retiredSigns.contains(sign)) {
            previouslyWaxed.remove(sign);
            String key = chunk(sign.world(), sign.x() >> 4, sign.z() >> 4);
            var positions = signsByChunk.get(key);
            if (positions != null && positions.remove(sign) && positions.isEmpty()) signsByChunk.remove(key);
        }
    }

    public long ownedBy(UUID player) { return values().stream().filter(plot -> player.equals(plot.owner)).count(); }
}
