package at.esoren.vystormestates;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Market filters use Market's existing rules. Only nine offers are rendered at a time. */
final class MarketPanel {
    record Option(String key, String label) {}
    record Row(String key, String name, Material icon, String price, String type) {}
    record Offer(String name, List<Component> lines, String price, String area, String owner, String buyKey,
                 boolean canBuy, boolean teleport, String unavailable, boolean border) {
        /** With the border button (border.enabled on). */
        Offer(String name, List<Component> lines, String price, String area, String owner, String buyKey,
              boolean canBuy, boolean teleport, String unavailable) {
            this(name, lines, price, area, owner, buyKey, canBuy, teleport, unavailable, true);
        }
    }
    record Overview(List<Row> rows, String selected, Offer offer, int count, int page, int pages,
                    String kind, String world, String price, String size, String sort,
                    List<Option> worlds, List<Option> prices, boolean myPlots, boolean alerts) {
        Overview(List<Row> rows, String selected, Offer offer, int count, int page, int pages, String kind, String world, String price,
                 String size, String sort, List<Option> worlds, List<Option> prices, boolean myPlots) {
            this(rows, selected, offer, count, page, pages, kind, world, price, size, sort, worlds, prices, myPlots, false);
        }
    }

    private final EstatesPlugin plugin;
    private final Map<UUID, Market.State> states = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, String> selected = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Plot> targets = java.util.Collections.synchronizedMap(new HashMap<>());

    MarketPanel(EstatesPlugin plugin) { this.plugin = plugin; }
    void target(Player p, Plot plot, Market.State state) {
        states.put(p.getUniqueId(), state);
        plugin.rememberMarket(p, state);
        if (plot != null) { targets.put(p.getUniqueId(), plot); selected.put(p.getUniqueId(), plot.name); }
    }
    private Market.State state(Player p) { return states.computeIfAbsent(p.getUniqueId(), id -> plugin.marketState(p)); }
    void forget(UUID id) { states.remove(id); selected.remove(id); targets.remove(id); }
    void clear() { states.clear(); selected.clear(); targets.clear(); }
    void fallback(Player p, boolean detail) {
        Plot plot = targets.get(p.getUniqueId());
        if (detail && plot != null) MarketMenu.detailChest(plugin, p, plot, state(p).copy());
        else MarketMenu.overviewChest(plugin, p, state(p).copy());
    }
    private boolean access(Player p) { return plugin.isEnabled() && EstatesPlugin.enabled(plugin, Feature.MARKET); }
    private boolean offered(Plot plot) {
        return plot != null && plugin.plotNamed(plot.name) == plot && Bukkit.getWorld(plot.world) != null
                && Market.onOffer(plot, plugin.resaleEnabled());
    }
    private Result denied(Player p) { return Result.error(plugin.lang().plain(p, "denied")); }

    Panel renderOverview(PanelContext ctx) {
        Player p = ctx.player();
        if (!access(p)) return unavailable(ctx);
        Market.State state = state(p);
        Market.Settings settings = plugin.marketSettings();
        List<String> worlds = Market.worlds(plugin.plotList(), settings, w -> Bukkit.getWorld(w) != null);
        if (state.world != null && !worlds.contains(state.world)) state.world = null;
        if (state.price < 0 || state.price >= settings.priceRanges()) state.price = 0;
        var at = p.getLocation();
        List<Plot> all = Market.offers(plugin.plotList(), settings, state,
                new Market.Origin(at.getWorld().getName(), at.getX(), at.getZ()), w -> Bukkit.getWorld(w) != null);
        int count = Market.pages(all.size(), PlotPanel.PAGE_SIZE);
        state.page = Math.clamp(state.page, 0, count - 1);
        List<Plot> slice = Market.page(all, state.page, PlotPanel.PAGE_SIZE);
        Plot chosen = slice.stream().filter(it -> it.name.equals(selected.get(p.getUniqueId()))).findFirst().orElse(slice.isEmpty() ? null : slice.getFirst());
        List<Row> rows = slice.stream().map(it -> new Row(PlotPanel.key(it.name), it.name,
                it.owned() ? Material.GOLD_INGOT : it.mode == Plot.Mode.RENT ? Material.OAK_SIGN : Material.EMERALD,
                plugin.money(plugin.marketPrice(it)), ctx.text(plugin.marketAuction(it) != null ? "qol-bid" : it.owned() ? "market-type-resale" : it.mode == Plot.Mode.RENT ? "market-type-rent" : "market-type-buy"))).toList();
        List<Option> worldOptions = new java.util.ArrayList<>();
        worldOptions.add(new Option("all", ctx.text("market-world-all")));
        for (String world : worlds) worldOptions.add(new Option(PlotPanel.key(world), world));
        List<Option> priceOptions = new java.util.ArrayList<>();
        for (int i = 0; i < settings.priceRanges(); i++) priceOptions.add(new Option("p" + i, MarketMenu.priceLabel(plugin, p, settings, i)));
        Overview data = new Overview(rows, chosen == null ? null : PlotPanel.key(chosen.name), chosen == null ? null : offer(p, chosen),
                all.size(), state.page, count, Market.key(state.kind), state.world == null ? "all" : PlotPanel.key(state.world),
                "p" + state.price, Market.key(state.size), Market.key(state.sort), worldOptions, priceOptions, plugin.plotMenuEnabled() && p.hasPermission("vystormestates.use"),
                EstatesPlugin.enabled(plugin, Feature.ALERTS) && p.hasPermission("vystormestates.use"));
        double price = chosen == null ? 0 : Market.askedPrice(chosen);
        UUID owner = chosen == null ? null : chosen.owner;
        return overview(ctx, data, (viewer, op, value) -> {
            if (!access(viewer)) return denied(viewer);
            switch (op) {
                case "select" -> {
                    Plot next = slice.stream().filter(it -> PlotPanel.key(it.name).equals(value)).findFirst().orElse(null);
                    if (!offered(next)) return denied(viewer);
                    selected.put(viewer.getUniqueId(), next.name); return Result.ok();
                }
                case "page" -> { state.page = Math.clamp((Integer) value, 0, count - 1); return Result.ok(); }
                case "kind" -> {
                    Market.Kind kind = java.util.Arrays.stream(Market.Kind.values()).filter(it -> Market.key(it).equals(value)).findFirst().orElse(null);
                    if (kind == null) return denied(viewer);
                    state.kind = kind;
                }
                case "world" -> {
                    if (worldOptions.stream().noneMatch(it -> it.key().equals(value))) return denied(viewer);
                    state.world = worlds.stream().filter(it -> PlotPanel.key(it).equals(value)).findFirst().orElse(null);
                }
                case "price" -> {
                    int index = -1;
                    for (int i = 0; i < priceOptions.size(); i++) if (priceOptions.get(i).key().equals(value)) index = i;
                    if (index < 0) return denied(viewer);
                    state.price = index;
                }
                case "size" -> {
                    Market.SizeClass size = java.util.Arrays.stream(Market.SizeClass.values()).filter(it -> Market.key(it).equals(value)).findFirst().orElse(null);
                    if (size == null) return denied(viewer);
                    state.size = size;
                }
                case "sort" -> {
                    Market.Sort sort = java.util.Arrays.stream(Market.Sort.values()).filter(it -> Market.key(it).equals(value)).findFirst().orElse(null);
                    if (sort == null) return denied(viewer);
                    state.sort = sort;
                }
                case "reset" -> { state.sort = plugin.marketDefaultSort(); state.kind = Market.Kind.ALL; state.world = null; state.price = 0; state.size = Market.SizeClass.ANY; }
                default -> { return act(viewer, chosen, price, owner, op); }
            }
            plugin.rememberMarket(viewer, state);
            state.page = 0; selected.remove(viewer.getUniqueId()); return Result.ok();
        });
    }

    Panel renderDetail(PanelContext ctx) {
        Player p = ctx.player(); Plot plot = targets.get(p.getUniqueId());
        if (!access(p) || !offered(plot)) return unavailable(ctx);
        double price = Market.askedPrice(plot); UUID owner = plot.owner;
        PlotPanel.Actions actions = PlotPanel.Actions.on(PlotPanel.platform(plugin), (viewer, op, value) -> act(viewer, plot, price, owner, op));
        // 1.27.0: no heading and no subtitle that repeat the page title "Plot NAME"
        return Panel.page(ctx.text("market-detail-title", "name", plot.name))
                .icon(Ui.item(Material.MAP)).size(Panel.Size.MEDIUM).child(detail(ctx, offer(p, plot), actions, false))
                .footer(PlotPanel.button(ctx, "back", "plots-back", Material.ARROW, actions, true));
    }

    private Panel unavailable(PanelContext ctx) {
        return Panel.page(ctx.text("vmenu-market")).child(Ui.text(ctx.text("market-empty")))
                .footer(PlotPanel.button(ctx, "back", "plots-back", Material.ARROW,
                        (p, op, value) -> act(p, null, 0, null, op), true));
    }

    private Offer offer(Player p, Plot plot) {
        Market.Route route = Market.route(plot, p.getUniqueId(), plugin.resaleEnabled());
        boolean economy = Market.askedPrice(plot) <= 0 || plugin.economyReady();
        String buyKey = route == Market.Route.RESALE ? "market-buy-resale" : plot.mode == Plot.Mode.RENT ? "market-rent" : "market-buy";
        boolean use = p.hasPermission("vystormestates.use");
        if (plugin.marketAuction(plot) != null) buyKey = "qol-bid";
        return new Offer(plot.name, MarketMenu.describe(plugin, p, plot, true), plugin.money(plugin.marketPrice(plot)), Long.toString(Market.area(plot)),
                plot.ownerName == null ? "-" : plot.ownerName, buyKey, use && route != Market.Route.NONE && (economy || buyKey.equals("qol-bid")),
                p.hasPermission("vystormestates.teleport") && EstatesPlugin.enabled(plugin, Feature.TELEPORT),
                !use ? "market-no-permission" : economy ? "market-own" : "market-unavailable", EstatesPlugin.enabled(plugin, Feature.BORDER));
    }

    Result act(Player p, Plot plot, double price, UUID owner, String op) {
        if (!access(p) || !p.isOnline()) return denied(p);
        if (op.equals("hub")) { EstatesPlugin.command(plugin, p, "vmenu"); return Result.ok(); }
        if (op.equals("alerts")) { PlotMenu.alerts(plugin, p, "", 0); return Result.ok(); }
        if (op.equals("back")) { MarketMenu.overview(plugin, p, state(p).copy()); return Result.ok(); }
        if (op.equals("plots")) {
            if (!p.hasPermission("vystormestates.use") || !plugin.plotMenuEnabled()) return denied(p);
            PlotMenu.overview(plugin, p); return Result.ok();
        }
        if ((op.equals("buy") || op.equals("bid")) && !p.hasPermission("vystormestates.use")) return denied(p);
        if (!offered(plot)) return Result.error(plugin.lang().plain(p, "market-gone", "name", plot == null ? "" : plot.name));
        switch (op) {
            case "bid" -> plugin.promptBid(p, plot);
            case "buy" -> {
                if (plugin.marketAuction(plot) != null) return denied(p);
                if (Market.askedPrice(plot) != price || !Objects.equals(plot.owner, owner)
                        || Market.route(plot, p.getUniqueId(), plugin.resaleEnabled()) == Market.Route.NONE)
                    return Result.error(plugin.lang().plain(p, "market-gone", "name", plot.name));
                Market.purchase(plugin.purchases(), p, p.getUniqueId(), plot, plugin.resaleEnabled());
            }
            case "show" -> { if (!EstatesPlugin.enabled(plugin, Feature.BORDER)) return denied(p); plugin.showBorder(p, plot); }
            case "teleport" -> {
                if (!p.hasPermission("vystormestates.teleport") || !EstatesPlugin.enabled(plugin, Feature.TELEPORT)) return denied(p);
                MarketMenu.teleport(plugin, p, plot);
            }
            default -> { return denied(p); }
        }
        return Result.ok();
    }

    static Panel overview(PanelContext ctx, Overview d, PlotPanel.Actions actions) {
        Ui.Select worlds = Ui.select("world", ctx.text("panel.world")).value(d.world());
        d.worlds().forEach(it -> worlds.option(it.key(), it.label()));
        worlds.onChange((a, value) -> PlotPanel.change(a, actions, "world", value));
        Ui.Select prices = Ui.select("price", ctx.text("panel.price")).value(d.price());
        d.prices().forEach(it -> prices.option(it.key(), it.label()));
        prices.onChange((a, value) -> PlotPanel.change(a, actions, "price", value));
        Ui.Select sizes = Ui.select("size", ctx.text("panel.size")).value(d.size());
        for (Market.SizeClass size : Market.SizeClass.values()) sizes.option(Market.key(size), ctx.text("market-size-" + Market.key(size)));
        sizes.onChange((a, value) -> PlotPanel.change(a, actions, "size", value));
        Ui.Select sorts = Ui.select("sort", ctx.text("panel.sort")).value(d.sort());
        for (Market.Sort sort : Market.Sort.values()) sorts.option(Market.key(sort), ctx.text("market-sort-" + Market.key(sort)));
        sorts.onChange((a, value) -> PlotPanel.change(a, actions, "sort", value));
        Ui.ListView list = Ui.list("offers").empty(ctx.text("market-empty")).selected(d.selected())
                .items(d.rows(), r -> Ui.listItem(r.key(), r.name()).subtitle(r.type()).right(r.price()).icon(Ui.item(r.icon())))
                .onSelect((a, value) -> PlotPanel.change(a, actions, "select", value));
        list.grow(2);
        Ui.Box detail = d.offer() == null ? Ui.col().child(Ui.text(ctx.text("market-empty"))) : detail(ctx, d.offer(), actions);
        detail.grow(3);
        Ui.Tabs tabs = Ui.tabs("kinds").select(d.kind()).onTab((a, value) -> value.equals("hub") || value.equals("alerts") ? PlotPanel.handoff(a, actions, value, null) : PlotPanel.change(a, actions, "kind", value));
        for (Market.Kind kind : Market.Kind.values()) {
            String key = Market.key(kind);
            if (key.equals(d.kind())) tabs.tab(key, ctx.text("market-kind-" + key), Ui.row().gap(8).children(list, detail));
            else tabs.lazyTab(key, ctx.text("market-kind-" + key));
        }
        tabs.lazyTab("hub", ctx.text("tab-hub"));
        if (d.alerts()) tabs.lazyTab("alerts", ctx.text("qol-alerts"));
        Panel panel = Panel.page(ctx.text("market-title", "count", d.count(), "page", d.page() + 1, "pages", d.pages()))
                .subtitle(ctx.text("vmenu-market-desc")).icon(Ui.item(Material.MAP)).size(Panel.Size.LARGE)
                .children(Ui.row().gap(6).wrap().children(worlds, prices, sizes, sorts), tabs)
                .footer(PlotPanel.page(ctx, "market-prev", d.page() - 1, d.pages(), "page", actions),
                        PlotPanel.button(ctx, "reset", "market-reset", Material.BARRIER, actions, false).ghost(),
                        PlotPanel.page(ctx, "market-next", d.page() + 1, d.pages(), "page", actions));
        if (d.myPlots()) panel.footer(PlotPanel.button(ctx, "plots", "market-my-plots", Material.OAK_DOOR, actions, true));
        return panel;
    }

    static Ui.Box detail(PanelContext ctx, Offer d, PlotPanel.Actions actions) { return detail(ctx, d, actions, true); }

    /** The offer part; {@code heading}: false where the page title already names the plot. */
    static Ui.Box detail(PanelContext ctx, Offer d, PlotPanel.Actions actions, boolean heading) {
        Ui.Box box = Ui.col().gap(6).scrollY(150);
        if (heading) box.child(Ui.heading(ctx.text("market-detail-title", "name", d.name())).level(2));
        box.child(Ui.kv().id("offer-stats").row(ctx.text("panel.price"), d.price()).row(ctx.text("panel.area"), d.area()));
        for (Component line : d.lines()) box.child(Ui.text(line));
        if (d.canBuy() && d.buyKey().equals("qol-bid")) box.child(PlotPanel.button(ctx, "bid", "qol-bid", Material.GOLD_INGOT, actions, true));
        else if (d.canBuy()) box.child(PlotPanel.button(ctx, "buy", d.buyKey(), Material.EMERALD, actions, true).primary()
                .label(ctx.text(d.buyKey(), "price", d.price(), "owner", d.owner()))
                .confirm(ctx.text("market-detail-title", "name", d.name()), ctx.text("panel.buy-confirm", "name", d.name(), "price", d.price())));
        else box.child(Ui.badge(ctx.text(d.unavailable())).id("unavailable"));
        Ui.Box buttons = Ui.row().gap(6).wrap();
        if (d.border()) buttons.child(PlotPanel.button(ctx, "show", "plot-show", Material.GLOWSTONE_DUST, actions, true));
        if (d.teleport()) buttons.child(PlotPanel.button(ctx, "teleport", "plot-teleport", Material.ENDER_PEARL, actions, true));
        return box.child(buttons);
    }
}
