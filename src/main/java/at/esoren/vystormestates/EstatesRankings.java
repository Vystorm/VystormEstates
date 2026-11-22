package at.esoren.vystormestates;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingInfo;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;
import org.bukkit.plugin.Plugin;

/**
 * The rankings of Vystorm Estates in Core's placeholders (Core 0.67.0, capability {@code placeholder-rankings}):
 * {@code estates:plots} (plots a player owns, bought or rented) and {@code estates:area} (their ground area in blocks).
 * Both are counted from the plots in {@code estates.yml} (owner and last known owner name), so offline players are
 * listed from the first start. No plot name or position is shown.
 *
 * <p>This is the only class that names Core's ranking types. An older Core lacks them, so it is only touched after
 * {@code CoreApi.has("placeholder-rankings")} ({@link EstatesPlugin#rankings}).
 */
final class EstatesRankings {
    static final String PLOTS = "plots", AREA = "area";

    private EstatesRankings() {}

    /** Declares both rankings when {@code on}, otherwise removes them (switch turned off by a reload). */
    static void apply(Plugin plugin, PlaceholderInterface registry, boolean on, Supplier<Collection<Plot>> plots, UnaryOperator<String> ref) {
        if (!on) {
            registry.namespace(EstatesPlaceholders.NAMESPACE).ifPresent(ns -> { ns.removeRanking(PLOTS); ns.removeRanking(AREA); });
            return;
        }
        PlaceholderNamespace ns = registry.register(plugin, EstatesPlaceholders.NAMESPACE);
        ns.ranking(PLOTS, RankingInfo.of(ref.apply("rankings.plots.label"), ref.apply("rankings.plots.description")),
                n -> top(plots.get(), plot -> 1, n));
        ns.ranking(AREA, RankingInfo.of(ref.apply("rankings.area.label"), ref.apply("rankings.area.description")),
                n -> top(plots.get(), EstatesRankings::area, n));
    }

    /** Ground area of a plot in blocks (width times length; the height does not count). */
    static long area(Plot plot) { return (long) (plot.maxX - plot.minX + 1) * (plot.maxZ - plot.minZ + 1); }

    /** The best {@code n} owners by the summed {@code value} of their plots, ties by name; from memory. */
    static List<RankingSource.Row> top(Collection<Plot> plots, ToLongFunction<Plot> value, int n) {
        if (plots == null) return List.of();
        record Sum(String name, long value) {}
        Map<UUID, Sum> sums = new LinkedHashMap<>();
        for (Plot plot : plots) {
            if (plot.owner == null) continue;
            String name = plot.ownerName == null ? "" : plot.ownerName;
            sums.merge(plot.owner, new Sum(name, value.applyAsLong(plot)),
                    (a, b) -> new Sum(a.name().isBlank() ? b.name() : a.name(), a.value() + b.value()));
        }
        List<RankingSource.Row> rows = new ArrayList<>(sums.size());
        sums.forEach((owner, sum) -> rows.add(new RankingSource.Row(owner, sum.name(), sum.value())));
        rows.sort(Comparator.comparingDouble(RankingSource.Row::value).reversed().thenComparing(row -> row.name().toLowerCase(Locale.ROOT)));
        return rows.size() > n ? List.copyOf(rows.subList(0, n)) : rows;
    }
}
