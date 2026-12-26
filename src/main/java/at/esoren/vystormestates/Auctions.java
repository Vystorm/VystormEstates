package at.esoren.vystormestates;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.config.YamlFilesInterface;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Plot auctions: an admin puts a free plot up for auction with a deadline and a minimum bid. Players bid; the highest
 * bid is held back from the bidder's balance and returned when someone outbids them. A bid in the last minutes pushes
 * the deadline back a little (no sniping). When time is up the highest bidder gets the plot. Stored in
 * {@code auctions.yml} after every change. Pure data, server thread.
 */
final class Auctions {
    record Auction(String plot, long end, double minimum, UUID bidder, String bidderName, double bid, int bids, UUID plotId) {
        Auction(String plot, long end, double minimum, UUID bidder, String bidderName, double bid, int bids) {
            this(plot, end, minimum, bidder, bidderName, bid, bids, null);
        }
        boolean matches(Plot candidate) { return candidate != null && (plotId == null || plotId.equals(candidate.id)); }
        boolean hasBid() { return bidder != null; }
        /** Lowest acceptable next bid. */
        double next(double increment) { return hasBid() ? bid + Math.max(0.01, increment) : minimum; }
    }

    /** {@code code}: ok, unknown, closed, own, low; {@code outbid} the previous highest bid (to refund) when ok. */
    record BidResult(String code, Auction auction, Auction outbid) {}

    private final Map<String, Object> damaged = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    record Refund(UUID player, String plot, double amount, double nextBid, boolean processing) {}
    private final Map<String, Object> damagedRefunds = new HashMap<>();
    private final Map<UUID, Refund> refunds = new LinkedHashMap<>();

    private final Path file;
    private final AtomicFilesInterface files;
    private final YamlFilesInterface yamlFiles;
    private final Map<String, Auction> auctions = new TreeMap<>();

    private final java.util.logging.Logger logger;
    /** The YAML error the file had when it was read; the file is copied aside before the first write (1.19.1). */
    private String problem;

    Auctions(Path file, AtomicFilesInterface files, YamlFilesInterface yamlFiles) { this(file, files, yamlFiles, null); }

    Auctions(Path file, AtomicFilesInterface files, YamlFilesInterface yamlFiles, java.util.logging.Logger logger) {
        this.file = file;
        this.files = files;
        this.yamlFiles = yamlFiles;
        this.logger = logger;
        if (!Files.exists(file)) return;
        problem = yamlFiles.problem(file.toFile());
        if (problem != null) {
            if (logger != null) logger.severe(file.getFileName() + " has a YAML error at " + problem
                    + "; its auctions are not loaded. The file stays as it is until an auction changes, then it is copied aside first.");
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
        ConfigurationSection pending = yaml.getConfigurationSection("refunds");
        if (pending != null) for (String id : pending.getKeys(false)) try {
            ConfigurationSection r = pending.getConfigurationSection(id);
            if (r == null || !Double.isFinite(r.getDouble("amount")) || r.getDouble("amount") <= 0
                    || !r.isString("player") || !r.isString("plot")) throw new IllegalArgumentException("Invalid refund");
            refunds.put(UUID.fromString(id), new Refund(UUID.fromString(r.getString("player")), r.getString("plot"),
                    r.getDouble("amount"), r.getDouble("next-bid"), r.getBoolean("processing")));
            if (r.getBoolean("processing") && logger != null)
                logger.warning("Check the economy ledger for interrupted refund " + id + " before retrying it.");
        } catch (IllegalArgumentException invalid) {
            damagedRefunds.put(id, pending.get(id));
            if (logger != null) logger.severe("Repair invalid refund " + id + " in auctions.yml and reload.");
        }
        ConfigurationSection all = yaml.getConfigurationSection("auctions");
        if (all != null) for (String key : all.getKeys(false)) try {
            ConfigurationSection s = all.getConfigurationSection(key);
            if (s == null) throw new IllegalArgumentException("Expected an auction record");
            String bidder = s.getString("bidder", "");
            auctions.put(key(key), new Auction(s.getString("plot", key), s.getLong("end"), s.getDouble("minimum"),
                    bidder.isEmpty() ? null : UUID.fromString(bidder), s.getString("bidder-name", ""), s.getDouble("bid"), s.getInt("bids"),
                    s.contains("plot-id") ? UUID.fromString(s.getString("plot-id")) : null));
        } catch (IllegalArgumentException invalid) {
            damaged.put(key, all.get(key));
            if (logger != null) logger.severe("Auction " + key + " is suspended: " + invalid
                    + ". Repair auctions.yml and reload Estates.");
        }
    }

    static String key(String plot) { return plot.toLowerCase(Locale.ROOT); }

    synchronized Optional<Auction> of(String plot) { return Optional.ofNullable(auctions.get(key(plot))); }
    synchronized boolean running(String plot) { return damaged.containsKey(plot) || auctions.containsKey(key(plot)); }
    synchronized List<Auction> all() { return auctions.values().stream().sorted(Comparator.comparingLong(Auction::end)).toList(); }
    synchronized List<Auction> due(long now) { return auctions.values().stream().filter(a -> a.end() <= now).toList(); }

    synchronized boolean start(String plot, long end, double minimum) throws IOException {
        return start(plot, null, end, minimum);
    }

    synchronized boolean start(String plot, UUID plotId, long end, double minimum) throws IOException {
        if (running(plot)) return false;
        auctions.put(key(plot), new Auction(plot, end, Math.max(0, minimum), null, "", 0, 0, plotId));
        try { save(); } catch (IOException failure) { auctions.remove(key(plot)); throw failure; }
        return true;
    }

    synchronized BidResult bid(String plot, UUID bidder, String name, double amount, long now, double increment, long extendWithin, long extendBy) throws IOException {
        Auction a = auctions.get(key(plot));
        if (a == null) return new BidResult("unknown", null, null);
        if (a.end() <= now) return new BidResult("closed", a, null);
        if (bidder.equals(a.bidder())) return new BidResult("own", a, null);
        if (!Double.isFinite(amount) || amount < a.next(increment) || amount <= 0) return new BidResult("low", a, null);
        long end = a.end() - now < extendWithin ? now + extendBy : a.end();
        Auction next = new Auction(a.plot(), end, a.minimum(), bidder, name, amount, a.bids() + 1, a.plotId());
        auctions.put(key(plot), next);
        UUID receipt = queueRefund(a, amount);
        try { save(); } catch (IOException failure) {
            refunds.remove(receipt);
            auctions.put(key(plot), a);
            throw failure;
        }
        return new BidResult("ok", next, a.hasBid() ? a : null);
    }

    synchronized Auction remove(String plot) throws IOException {
        return remove(plot, false);
    }

    synchronized Auction remove(String plot, boolean refundBid) throws IOException {
        Auction a = auctions.remove(key(plot));
        if (a == null) return null;
        UUID receipt = refundBid ? queueRefund(a, 0) : null;
        try { save(); } catch (IOException failure) {
            refunds.remove(receipt);
            auctions.put(key(plot), a);
            throw failure;
        }
        return a;
    }

    private UUID queueRefund(Auction a, double nextBid) {
        if (!a.hasBid()) return null;
        UUID id = UUID.randomUUID();
        refunds.put(id, new Refund(a.bidder(), a.plot(), a.bid(), nextBid, false));
        return id;
    }

    // Vault has no transaction identifiers. Persist the in-flight marker before contacting it.
    synchronized void payRefunds(java.util.function.Predicate<Refund> deposit, java.util.function.Consumer<Refund> receipt) throws IOException {
        for (var entry : Map.copyOf(refunds).entrySet()) {
            UUID id = entry.getKey();
            Refund r = entry.getValue();
            if (r.processing()) continue;
            Refund busy = new Refund(r.player(), r.plot(), r.amount(), r.nextBid(), true);
            refunds.put(id, busy);
            try { save(); } catch (IOException failure) { refunds.put(id, r); throw failure; }
            boolean paid;
            try { paid = deposit.test(r); }
            catch (RuntimeException uncertain) {
                if (logger != null) logger.log(java.util.logging.Level.SEVERE, "Check the economy ledger for refund " + id, uncertain);
                continue;
            }
            if (paid) refunds.remove(id); else refunds.put(id, r);
            try { save(); } catch (IOException failure) { refunds.put(id, busy); throw failure; }
            if (paid) receipt.accept(r);
        }
    }

    synchronized Collection<String> damagedNames() { return List.copyOf(damaged.keySet()); }

    synchronized long leading(UUID player) { return auctions.values().stream().filter(a -> player.equals(a.bidder())).count(); }

    private void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.createSection("auctions");
        damaged.forEach((key, raw) -> y.set("auctions." + key, raw));
        damagedRefunds.forEach((id, raw) -> y.set("refunds." + id, raw));
        refunds.forEach((id, r) -> {
            ConfigurationSection row = y.createSection("refunds." + id);
            row.set("player", r.player().toString());
            row.set("plot", r.plot());
            row.set("amount", r.amount());
            row.set("next-bid", r.nextBid());
            row.set("processing", r.processing());
        });
        auctions.forEach((key, a) -> {
            String p = "auctions." + key + ".";
            y.set(p + "plot-id", a.plotId() == null ? null : a.plotId().toString());
            y.set(p + "plot", a.plot()); y.set(p + "end", a.end()); y.set(p + "minimum", a.minimum());
            y.set(p + "bidder", a.bidder() == null ? "" : a.bidder().toString()); y.set(p + "bidder-name", a.bidderName());
            y.set(p + "bid", a.bid()); y.set(p + "bids", a.bids());
        });
        Files.createDirectories(file.getParent());
        if (problem != null && Files.exists(file) && yamlFiles.backupBroken(file.toFile(), logger) == null && yamlFiles.problem(file.toFile()) != null)
            throw new IOException(file.getFileName() + " has a YAML error and could not be copied aside; it is not written");
        problem = null;
        files.write(file, y.saveToString().getBytes(StandardCharsets.UTF_8));
    }
}
