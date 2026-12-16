package at.esoren.vystormestates;

import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Plot alerts ({@code alerts.yml}): players watch single plots ("tell me when it is free or for sale") and keep one
 * price alert ("any plot up to this price"). {@link #matches} decides who hears about a plot that just became
 * available. Pure data, server thread.
 */
final class PlotAlerts {
    static final int MAX_WATCHED = 10;

    /** A player's alerts: watched plot names (lower case) and a price limit (0 = none). */
    static final class Alerts {
        final Set<String> plots = new TreeSet<>();
        double maxPrice;
        boolean empty() { return plots.isEmpty() && maxPrice <= 0; }
    }

    private final Map<UUID, Alerts> players = new HashMap<>();
    private boolean dirty;

    synchronized Alerts of(UUID player) { return players.getOrDefault(player, new Alerts()); }

    /** Toggles watching a plot; returns {@code on}, {@code off} or {@code full}. */
    synchronized String toggle(UUID player, String plot) {
        String key = plot.toLowerCase(Locale.ROOT);
        Alerts a = players.computeIfAbsent(player, p -> new Alerts());
        String result;
        if (a.plots.remove(key)) result = "off";
        else if (a.plots.size() >= MAX_WATCHED) result = "full";
        else { a.plots.add(key); result = "on"; }
        if (a.empty()) players.remove(player);
        dirty |= !result.equals("full");
        return result;
    }

    /** Sets the price alert (0 or less removes it). */
    synchronized void maxPrice(UUID player, double price) {
        Alerts a = players.computeIfAbsent(player, p -> new Alerts());
        a.maxPrice = Math.max(0, price);
        if (a.empty()) players.remove(player);
        dirty = true;
    }

    /** Forgets a deleted or renamed plot everywhere. */
    synchronized void forget(String plot) {
        String key = plot.toLowerCase(Locale.ROOT);
        for (Iterator<Map.Entry<UUID, Alerts>> it = players.entrySet().iterator(); it.hasNext(); ) {
            Alerts a = it.next().getValue();
            if (a.plots.remove(key)) dirty = true;
            if (a.empty()) it.remove();
        }
    }

    /**
     * Players to tell that {@code plot} is available for {@code price} (in {@code world}); never {@code exclude}
     * (e.g. the seller). Watchers of the plot always; price alerts when the price is within their limit.
     */
    synchronized List<UUID> matches(String plot, double price, UUID exclude) {
        String key = plot.toLowerCase(Locale.ROOT);
        List<UUID> out = new ArrayList<>();
        players.forEach((player, a) -> {
            if (player.equals(exclude)) return;
            if (a.plots.contains(key) || (a.maxPrice > 0 && price > 0 && price <= a.maxPrice)) out.add(player);
        });
        return out;
    }

    synchronized boolean dirty() { return dirty; }

    synchronized void load(YamlConfiguration yaml) {
        players.clear();
        ConfigurationSection all = yaml.getConfigurationSection("players");
        if (all != null) for (String id : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(id);
            try {
                Alerts a = new Alerts();
                for (String p : s.getStringList("plots")) if (a.plots.size() < MAX_WATCHED) a.plots.add(p.toLowerCase(Locale.ROOT));
                a.maxPrice = Math.max(0, s.getDouble("max-price", 0));
                if (!a.empty()) players.put(UUID.fromString(id), a);
            } catch (RuntimeException skipped) { /* broken entry */ }
        }
        dirty = false;
    }

    synchronized YamlConfiguration save() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Plot alerts (/estates alerts). Written by VystormEstates."));
        players.forEach((player, a) -> {
            yaml.set("players." + player + ".plots", List.copyOf(a.plots));
            if (a.maxPrice > 0) yaml.set("players." + player + ".max-price", a.maxPrice);
        });
        dirty = false;
        return yaml;
    }
}
