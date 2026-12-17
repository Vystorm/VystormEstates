package at.esoren.vystormestates;

import Vystorm.vystorm_core.lang.Lang;
import java.util.List;
import java.util.UUID;
import org.bukkit.entity.Player;

/** Start-up registrations of {@link EstatesPlugin}: feature switches, the /estates command, placeholders and rankings. Server thread only. */
final class EstatesStartup {
    private final EstatesPlugin ep;

    EstatesStartup(EstatesPlugin ep) { this.ep = ep; }

    /** Every switch in /vadmin features with its one-line description in the admin's language. */
    static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Lang lang) {
        for (Feature feature : Feature.values()) {
            // a null label would leave the key path in /vadmin features (and drop any earlier label): pass the name (1.19.1)
            config.feature(plugin, feature.path, lang.ref(feature.label()), lang.ref(feature.description()));
            if (feature.needsRestart()) config.activation(plugin, feature.path, Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
        }
    }

    /** Registers /estates once; the subcommands of switched-off features stay out of help and tab completion (asked live). */
    void registerCommands() {
        EstatesPlugin.core(ep).command().register(ep.owner(), EstatesPlugin.lang(ep), EstatesCommands.commandSpec(ep));
    }

    /** The namespace {@code estates} (server thread; empty while plots are switched off). */
    void registerPlaceholders(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface registry) {
        EstatesPlaceholders.register(registry, ep.owner(), new EstatesPlaceholders.Source() {
            @Override public boolean on(Feature feature) { return EstatesPlugin.enabled(ep, feature); }
            @Override public java.util.Collection<Plot> plots() { return EstatesPlugin.plots(ep) == null ? List.of() : EstatesPlugin.plots(ep).all(); }
            @Override public Plot at(Player player) { return EstatesPlugin.plots(ep) == null ? null : EstatesPlugin.here(ep, player); }
            @Override public long owned(UUID player) { return EstatesPlugin.plots(ep) == null ? 0 : EstatesPlugin.plots(ep).ownedBy(player); }
            @Override public int limit(Player player) { return EstatesPlugin.limit(ep, player); }
            @Override public String money(double amount) { return ep.money(amount); }
            @Override public String date(long millis) { return ep.date(millis); }
        }, key -> EstatesPlugin.lang(ep) == null ? key : EstatesPlugin.lang(ep).ref(key));
    }

    /**
     * Declares (or removes) the rankings when Core has rankings. The class naming Core's ranking types is only loaded
     * inside this check. Returns the refusal (logged once by the caller), null when it worked or there was nothing to do.
     */
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean on, java.util.function.Supplier<java.util.Collection<Plot>> plots, java.util.function.UnaryOperator<String> ref) {
        if (!coreHasRankings) return null;
        try {
            EstatesRankings.apply(plugin, registry.get(), on, plots, ref);
            return null;
        } catch (RuntimeException | LinkageError refused) {
            return refused;
        }
    }
}
