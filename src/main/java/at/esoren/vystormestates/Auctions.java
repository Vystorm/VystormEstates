package at.esoren.vystormestates;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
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
    record Auction(String plot, long end, double minimum, UUID bidder, String bidderName, double bid, int bids) {
        boolean hasBid() { return bidder != null; }
        /** Lowest acceptable next bid. */
        double next(double increment) { return hasBid() ? bid + Math.max(0.01, increment) : minimum; }
    }

    /** {@code code}: ok, unknown, closed, own, low; {@code outbid} the previous highest bid (to refund) when ok. */
    record BidResult(String code, Auction auction, Auction outbid) {}

    private final Path file;
    private final AtomicFilesInterface files;
    private final Map<String, Auction> auctions = new TreeMap<>();

    private final java.util.logging.Logger logger;
    /** The YAML error the file had when it was read; the file is copied aside before the first write (1.19.1). */
    private String problem;

    Auctions(Path file, AtomicFilesInterface files) { this(file, files, null); }

    Auctions(Path file, AtomicFilesInterface files, java.util.logging.Logger logger) {
        this.file = file;
        this.files = files;
        this.logger = logger;
        if (!Files.exists(file)) return;
        problem = YamlCheck.problem(file.toFile());
        if (problem != null) {
            if (logger != null) logger.severe(file.getFileName() + " has a YAML error at " + problem
                    + "; its auctions are not loaded. The file stays as it is until an auction changes, then it is copied aside first.");
            return;
        }
        ConfigurationSection all = YamlConfiguration.loadConfiguration(file.toFile()).getConfigurationSection("auctions");
        if (all != null) for (String key : all.getKeys(false)) try {
            ConfigurationSection s = all.getConfigurationSection(key);
            if (s == null) continue;
            String bidder = s.getString("bidder", "");
            auctions.put(key, new Auction(s.getString("plot", key), s.getLong("end"), s.getDouble("minimum"),
                    bidder.isEmpty() ? null : UUID.fromString(bidder), s.getString("bidder-name", ""), s.getDouble("bid"), s.getInt("bids")));
        } catch (IllegalArgumentException ignored) { /* damaged row */ }
    }

    static String key(String plot) { return plot.toLowerCase(Locale.ROOT); }

    Optional<Auction> of(String plot) { return Optional.ofNullable(auctions.get(key(plot))); }
    boolean running(String plot) { return auctions.containsKey(key(plot)); }
    List<Auction> all() { return auctions.values().stream().sorted(Comparator.comparingLong(Auction::end)).toList(); }
    List<Auction> due(long now) { return auctions.values().stream().filter(a -> a.end() <= now).toList(); }

    boolean start(String plot, long end, double minimum) throws IOException {
        if (running(plot)) return false;
        auctions.put(key(plot), new Auction(plot, end, Math.max(0, minimum), null, "", 0, 0));
        save();
        return true;
    }

    BidResult bid(String plot, UUID bidder, String name, double amount, long now, double increment, long extendWithin, long extendBy) throws IOException {
        Auction a = auctions.get(key(plot));
        if (a == null) return new BidResult("unknown", null, null);
        if (a.end() <= now) return new BidResult("closed", a, null);
        if (bidder.equals(a.bidder())) return new BidResult("own", a, null);
        if (!Double.isFinite(amount) || amount < a.next(increment) || amount <= 0) return new BidResult("low", a, null);
        long end = a.end() - now < extendWithin ? now + extendBy : a.end();
        Auction next = new Auction(a.plot(), end, a.minimum(), bidder, name, amount, a.bids() + 1);
        auctions.put(key(plot), next);
        try { save(); } catch (IOException failure) { auctions.put(key(plot), a); throw failure; }
        return new BidResult("ok", next, a.hasBid() ? a : null);
    }

    Auction remove(String plot) throws IOException {
        Auction a = auctions.remove(key(plot));
        if (a != null) save();
        return a;
    }

    private void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.createSection("auctions");
        auctions.forEach((key, a) -> {
            String p = "auctions." + key + ".";
            y.set(p + "plot", a.plot()); y.set(p + "end", a.end()); y.set(p + "minimum", a.minimum());
            y.set(p + "bidder", a.bidder() == null ? "" : a.bidder().toString()); y.set(p + "bidder-name", a.bidderName());
            y.set(p + "bid", a.bid()); y.set(p + "bids", a.bids());
        });
        Files.createDirectories(file.getParent());
        if (problem != null && Files.exists(file)) YamlCheck.backup(file.toFile(), logger);
        problem = null;
        files.write(file, y.saveToString().getBytes(StandardCharsets.UTF_8));
    }
}
