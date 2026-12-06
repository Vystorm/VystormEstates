package at.esoren.vystormestates;

import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.PanelsInterface;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Optional Core integration. Fallbacks call chest implementations directly, never the panel openers. */
final class EstatesPanels {
    private final EstatesPlugin plugin;
    private final Panels panels;
    private final PlotPanel plots;
    private final MarketPanel market;

    /** @param panelsPart {@code api.gui().panels()} */
    EstatesPanels(EstatesPlugin plugin, PanelsInterface panelsPart) {
        this.plugin = plugin;
        panels = panelsPart.of(plugin.owner());
        plots = new PlotPanel(plugin);
        market = new MarketPanel(plugin);
    }

    void register() {
        var lang = plugin.lang();
        panels.register("plots", PanelSpec.builder(lang.ref("vmenu-plots"))
                .access(this::plotAccess).render(plots::renderOverview)
                .menu(MenuCategory.ECONOMY, Material.OAK_DOOR, lang.ref("vmenu-plots-desc"))
                .dialogFallback(true).fallback(p -> PlotMenu.overviewChest(plugin, p)).build());
        panels.register("plot", PanelSpec.builder(lang.ref("vmenu-plots"))
                .access(this::plotAccess).render(plots::renderDetail)
                .dialogFallback(true).fallback(p -> plots.fallback(p, false)).build());
        panels.register("members", PanelSpec.builder(lang.ref("member-prompt-title"))
                .access(this::plotAccess).render(plots::renderMembers)
                .dialogFallback(true).fallback(p -> plots.fallback(p, true)).build());
        panels.register("guests", PanelSpec.builder(lang.ref("guests-title-menu"))
                .access(this::plotAccess).render(plots::renderGuests)
                .dialogFallback(true).fallback(plots::fallbackGuests).build());
        panels.register("market", PanelSpec.builder(lang.ref("vmenu-market"))
                .access(this::access).render(market::renderOverview)
                .menu(MenuCategory.ECONOMY, Material.MAP, lang.ref("vmenu-market-desc"))
                .dialogFallback(true).fallback(p -> market.fallback(p, false)).build());
        panels.register("market-detail", PanelSpec.builder(lang.ref("vmenu-market"))
                .access(this::access).render(market::renderDetail)
                .dialogFallback(true).fallback(p -> market.fallback(p, true)).build());
    }

    private boolean access(Player p) { return plugin.isEnabled() && EstatesPlugin.enabled(plugin, Feature.MARKET); }
    private boolean plotsOn(Player p) { return plugin.isEnabled() && EstatesPlugin.enabled(plugin, Feature.PLOTS) && p.hasPermission("vystormestates.use"); }
    private boolean plotAccess(Player p) { return plotsOn(p) && plugin.plotMenuEnabled(); }

    boolean openPlots(Player player, Plot plot, boolean members) {
        if (!plotAccess(player)) { plugin.lang().send(player, plugin.plotMenuEnabled() ? "denied" : "feature-off"); return true; }
        if (plot != null) plots.target(player, plot);
        return opened(panels.open(player, plot == null ? "plots" : members ? "members" : "plot"));
    }

    /** The guests of one plot (1.21.0). */
    boolean openGuests(Player player, Plot plot) {
        if (!plotAccess(player)) { plugin.lang().send(player, plugin.plotMenuEnabled() ? "denied" : "feature-off"); return true; }
        plots.target(player, plot);
        return opened(panels.open(player, "guests"));
    }

    boolean openMarket(Player player, Plot plot, Market.State state) {
        if (!access(player)) { plugin.lang().send(player, EstatesPlugin.enabled(plugin, Feature.MARKET) ? "denied" : "feature-off"); return true; }
        market.target(player, plot, state);
        return opened(panels.open(player, plot == null ? "market" : "market-detail"));
    }

    static boolean opened(PanelOpenResult result) { return result != null && result != PanelOpenResult.NONE; }

    void forget(UUID player) { plots.forget(player); market.forget(player); }
    void clear() { plots.clear(); market.clear(); }

    void unregister() {
        for (String name : List.of("plots", "plot", "members", "guests", "market", "market-detail")) {
            try { panels.unregister(name); } catch (RuntimeException ignored) { }
        }
        clear();
    }
}
