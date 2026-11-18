package at.esoren.vystormestates;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import java.util.Collection;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The values of Vystorm Estates in Core's placeholder registry, namespace {@code estates}. Plots live in plain maps, so
 * every value is answered on the server thread only. While plots.enabled is off every value is empty. Owner names
 * are plain text and never marked as formatted.
 *
 * <pre>
 * %vystorm_estates_plots_owned%   {estates:plots_owned}   plots the player owns
 * %vystorm_estates_plots_limit%   {estates:plots_limit}   plots the player may own (empty while plot-limit is off)
 * %vystorm_estates_plot%          {estates:plot}          plot the player stands in, empty outside
 * %vystorm_estates_plot_owner%, _plot_mode (rent|buy), _plot_price, _plot_until, _plot_remaining, _plot_members,
 * _plot_is_owner (true|false), %vystorm_estates_plots_total%, %vystorm_estates_plots_free%
 * </pre>
 */
final class EstatesPlaceholders {
    static final String NAMESPACE = "estates";

    /** What the values read; the plugin's fields are read at call time. */
    interface Source {
        boolean on(Feature feature);
        Collection<Plot> plots();
        Plot at(Player player);
        long owned(UUID player);
        int limit(Player player);
        String money(double amount);
        String date(long millis);
    }

    private EstatesPlaceholders() {}

    static PlaceholderNamespace register(PlaceholderInterface registry, Plugin owner, Source source, UnaryOperator<String> describe) {
        PlaceholderNamespace ns = registry.register(owner, NAMESPACE);
        ns.value("plots_owned", describe.apply("placeholder.plots_owned"), viewer -> on(source) ? source.owned(viewer.getUniqueId()) : "");
        ns.player("plots_limit", describe.apply("placeholder.plots_limit"), player -> {
            if (!on(source) || !source.on(Feature.LIMIT)) return "";
            return source.limit(player);
        });
        here(ns, source, describe, "plot", plot -> plot.name);
        here(ns, source, describe, "plot_owner", plot -> plot.owned() ? plot.ownerName : "-");
        here(ns, source, describe, "plot_mode", plot -> plot.mode == Plot.Mode.RENT ? "rent" : "buy");
        here(ns, source, describe, "plot_price", plot -> source.money(plot.price));
        here(ns, source, describe, "plot_until", plot -> plot.until > 0 ? source.date(plot.until) : "-");
        here(ns, source, describe, "plot_remaining", plot -> plot.until > 0 ? Durations.format(Math.max(0, plot.until - System.currentTimeMillis())) : "");
        ns.player("plot_members", describe.apply("placeholder.plot_members"), player -> {
            if (!on(source) || !source.on(Feature.MEMBERS)) return "";
            Plot plot = source.at(player);
            return plot == null ? "" : plot.members.size();
        });
        ns.player("plot_is_owner", describe.apply("placeholder.plot_is_owner"), player -> {
            if (!on(source)) return "";
            Plot plot = source.at(player);
            return plot != null && player.getUniqueId().equals(plot.owner);
        });
        ns.global("plots_total", describe.apply("placeholder.plots_total"), () -> on(source) ? source.plots().size() : "");
        ns.global("plots_free", describe.apply("placeholder.plots_free"), () -> on(source) ? source.plots().stream().filter(plot -> !plot.owned()).count() : "");
        return ns;
    }

    private static boolean on(Source source) { return source.on(Feature.PLOTS); }

    /** A value of the plot the player stands in; empty outside plots and while plots are switched off. */
    private static void here(PlaceholderNamespace ns, Source source, UnaryOperator<String> describe, String key, Function<Plot, Object> value) {
        ns.player(key, describe.apply("placeholder." + key), player -> {
            if (!on(source)) return "";
            Plot plot = source.at(player);
            return plot == null ? "" : value.apply(plot);
        });
    }
}
