package at.esoren.vystormestates;

import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The 1.24.0 menus, each a Core screen with a chest fallback: the settings of one plot (admin), the player hub of
 * {@code /estates} (map of the plots around, the nearby plots with their state, teleport), the admin view of all plots
 * ({@code /estates admin}) and the list of detected plot proposals. Layouts are pure functions of small records (see
 * the tests); the actions re-check permissions and the plot every time.
 */
final class SetupMenus {
    static final int ADMIN_PAGE = 10, HUB_ROWS = 12;

    record Stat(String label, String value) {}
    record Settings(String name, List<Stat> stats, boolean owned, boolean rent, boolean renew, boolean greeting, boolean offered,
                    boolean members, boolean border, boolean teleport, boolean renewOn, boolean giveBack) {
        Settings(String name, List<Stat> stats, boolean owned, boolean rent, boolean renew, boolean greeting, boolean offered,
                 boolean members, boolean border, boolean teleport, boolean renewOn) {
            this(name, stats, owned, rent, renew, greeting, offered, members, border, teleport, renewOn, false);
        }
    }
    record HubRow(String key, String name, PlotLooks.State state, String line, boolean offer) {}
    record Hub(List<HubRow> rows, String selected, Object map, boolean teleport, boolean market, boolean mine, int radius) {}
    record AdminRow(String key, String name, PlotLooks.State state, String line) {}
    record Admin(List<AdminRow> rows, String selected, List<Stat> stats, int page, int pages, int count) {}
    record ProposalRow(String key, String title, String line) {}
    record Proposals(List<ProposalRow> rows, String selected) {}

    private final EstatesPlugin plugin;
    private Panels panels;
    private final Map<UUID, Plot> settingsTarget = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, String> hubSelected = java.util.Collections.synchronizedMap(new HashMap<>()), adminSelected = java.util.Collections.synchronizedMap(new HashMap<>()), proposalSelected = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Integer> adminPages = java.util.Collections.synchronizedMap(new HashMap<>());

    SetupMenus(EstatesPlugin plugin) { this.plugin = plugin; }

    void register() {
        try {
            panels = plugin.core().gui().panels().of(plugin.owner());
            var lang = plugin.lang();
            panels.register("estate-settings", PanelSpec.builder(lang.ref("setup.settings-title")).access(this::admin).render(this::renderSettings)
                    .dialogFallback(true).fallback(p -> settingsChest(p, settingsTarget.get(p.getUniqueId()))).build());
            panels.register("estate-hub", PanelSpec.builder(lang.ref("setup.hub-title")).access(this::hubAccess).render(this::renderHub)
                    .dialogFallback(true).fallback(this::hubChest).build());
            panels.register("estate-admin", PanelSpec.builder(lang.ref("setup.admin-title")).access(this::admin).render(this::renderAdmin)
                    .dialogFallback(true).fallback(p -> adminChest(p, adminPages.getOrDefault(p.getUniqueId(), 0))).build());
            panels.register("estate-proposals", PanelSpec.builder(lang.ref("setup.detect-title")).access(this::admin).render(this::renderProposals)
                    .dialogFallback(true).fallback(this::proposalsChest).build());
        } catch (RuntimeException | LinkageError failure) {
            panels = null;
            plugin.getLogger().log(Level.FINE, "Set-up screens unavailable; using chest menus", failure);
        }
    }

    void unregister() {
        if (panels != null) for (String id : List.of("estate-settings", "estate-hub", "estate-admin", "estate-proposals")) {
            try { panels.unregister(id); } catch (RuntimeException ignored) { }
        }
        forgetAll();
    }

    void forget(UUID id) { settingsTarget.remove(id); hubSelected.remove(id); adminSelected.remove(id); proposalSelected.remove(id); adminPages.remove(id); }
    void forgetAll() { settingsTarget.clear(); hubSelected.clear(); adminSelected.clear(); proposalSelected.clear(); adminPages.clear(); }

    private boolean open(Player player, String id, Consumer<Player> chest) {
        if (panels != null) {
            try { if (EstatesPanels.opened(panels.open(player, id))) return true; }
            catch (RuntimeException failure) { plugin.getLogger().log(Level.FINE, "Screen " + id + " unavailable", failure); }
        }
        chest.accept(player);
        return true;
    }

    private boolean admin(Player p) { return plugin.isEnabled() && EstatesPlugin.enabled(plugin, Feature.PLOTS) && p.hasPermission("vystormestates.admin"); }
    private boolean adminMenu(Player p) { return admin(p) && EstatesPlugin.enabled(plugin, Feature.ADMIN_MENU); }
    private boolean hubAccess(Player p) { return plugin.isEnabled() && EstatesPlugin.enabled(plugin, Feature.HUB) && p.hasPermission("vystormestates.use"); }
    private boolean current(Plot plot) { return plot != null && plugin.plotNamed(plot.name) == plot; }
    private String text(Player p, String key, Object... placeholders) { return plugin.lang().plain(p, key, placeholders); }
    private Component component(Player p, String key, Object... placeholders) { return plugin.lang().component(p, key, placeholders); }

    // ------------------------------------------------------------------ part 2: plot settings

    void openSettings(Player player, Plot plot) {
        if (!admin(player)) { plugin.lang().send(player, "denied"); return; }
        if (!current(plot)) { plugin.lang().send(player, "unknown-plot", "name", plot == null ? "" : plot.name); return; }
        settingsTarget.put(player.getUniqueId(), plot);
        open(player, "estate-settings", p -> settingsChest(p, plot));
    }

    Settings settings(Player p, Plot plot) {
        List<Stat> stats = new ArrayList<>();
        stats.add(new Stat(text(p, "setup.menu-where"), plot.world + " " + plot.minX + "," + plot.minZ + " – " + plot.maxX + "," + plot.maxZ
                + " (" + (plot.maxX - plot.minX + 1) + "×" + (plot.maxZ - plot.minZ + 1) + ")"));
        stats.add(new Stat(text(p, "setup.menu-owner"), plot.owned() ? plot.ownerName : text(p, "setup.menu-owner-none")));
        stats.add(new Stat(text(p, "setup.menu-mode"), text(p, plot.mode == Plot.Mode.RENT ? "mode-rent" : "mode-buy")));
        stats.add(new Stat(text(p, "panel.price"), plugin.money(plot.price)));
        if (plot.mode == Plot.Mode.RENT) {
            stats.add(new Stat(text(p, "setup.menu-terms"), text(p, "setup.status-terms", "period", Durations.format(plot.period), "renewal", Durations.format(plot.maxAhead)).strip()));
            if (plot.owned() && plot.until > 0) stats.add(new Stat(text(p, "setup.menu-until"), plugin.deadline(p, plot.until)));
        }
        stats.add(new Stat(text(p, "panel.members"), Integer.toString(plot.members.size())));
        stats.add(new Stat(text(p, "setup.menu-signs"), Integer.toString(plot.signs.size())));
        long frees = plugin.freesAt(plot);
        if (frees > 0) stats.add(new Stat(text(p, "setup.menu-frees"), plugin.deadline(p, frees)));
        if (plot.mayGiveBack())
            stats.add(new Stat(text(p, "setup.menu-freed"), text(p, "setup.menu-freed-value", "player", plot.formerOwnerName, "date", plugin.date(plot.freedAt))));
        return new Settings(plot.name, stats, plot.owned(), plot.mode == Plot.Mode.RENT, plot.autoRenew, plot.greeting != null, plot.resalePrice > 0,
                EstatesPlugin.enabled(plugin, Feature.MEMBERS), EstatesPlugin.enabled(plugin, Feature.BORDER),
                EstatesPlugin.enabled(plugin, Feature.TELEPORT) && p.hasPermission("vystormestates.teleport"), EstatesPlugin.enabled(plugin, Feature.AUTO_RENEW),
                plot.mayGiveBack());
    }

    Panel renderSettings(PanelContext ctx) {
        Player p = ctx.player();
        Plot plot = settingsTarget.get(p.getUniqueId());
        if (!admin(p) || !current(plot)) return Panel.page(ctx.text("setup.settings-title")).child(Ui.text(ctx.text("denied")));
        return settingsPanel(ctx, settings(p, plot), (viewer, op, value) -> settingsAction(viewer, plot, op, value));
    }

    static Panel settingsPanel(PanelContext ctx, Settings s, PlotPanel.Actions actions) {
        Ui.Kv kv = Ui.kv().id("settings-stats");
        for (Stat stat : s.stats()) kv.row(stat.label(), stat.value());
        Ui.Section terms = Ui.section(ctx.text("setup.menu-section-terms"));
        terms.child(Ui.row().gap(4).wrap().children(
                PlotPanel.button(ctx, "price", "setup.btn-price", Material.GOLD_INGOT, actions, true),
                PlotPanel.button(ctx, "mode", "setup.btn-mode", Material.CLOCK, actions, false).disabled(s.owned()),
                PlotPanel.button(ctx, "terms", "setup.btn-terms", Material.CLOCK, actions, true).disabled(s.owned() || !s.rent())));
        Ui.Section owner = Ui.section(ctx.text("setup.menu-section-owner"));
        Ui.Box ownerButtons = Ui.row().gap(4).wrap().child(PlotPanel.button(ctx, "owner", "setup.btn-owner", Material.NAME_TAG, actions, true));
        if (s.giveBack()) ownerButtons.child(PlotPanel.button(ctx, "giveback", "setup.btn-give-back", Material.TOTEM_OF_UNDYING, actions, true).primary());
        if (s.owned()) {
            ownerButtons.child(PlotPanel.button(ctx, "free", "setup.btn-free", Material.BARRIER, actions, true).danger());
            if (s.members()) ownerButtons.child(PlotPanel.button(ctx, "members", "setup.btn-members", Material.PLAYER_HEAD, actions, true));
        }
        owner.child(ownerButtons);
        Ui.Section flags = Ui.section(ctx.text("setup.menu-section-flags"));
        if (s.owned() && s.rent() && s.renewOn())
            flags.child(Ui.toggle("renew", ctx.text("setup.btn-renew")).value(s.renew()).onChange((a, on) -> PlotPanel.change(a, actions, "renew", on)));
        Ui.Box flagButtons = Ui.row().gap(4).wrap();
        if (s.greeting()) flagButtons.child(PlotPanel.button(ctx, "greeting", "setup.btn-greeting", Material.PAPER, actions, false));
        if (s.offered()) flagButtons.child(PlotPanel.button(ctx, "withdraw", "setup.btn-resale", Material.GOLD_NUGGET, actions, false));
        if (s.border()) flagButtons.child(PlotPanel.button(ctx, "border", "plot-show", Material.GLOWSTONE_DUST, actions, true));
        if (s.teleport()) flagButtons.child(PlotPanel.button(ctx, "teleport", "plot-teleport", Material.ENDER_PEARL, actions, true));
        flagButtons.child(PlotPanel.button(ctx, "delete", "setup.btn-delete", Material.LAVA_BUCKET, actions, true).danger());
        flags.child(flagButtons);
        return Panel.page(ctx.text("setup.menu-title", "name", s.name())).icon(Ui.item(Material.OAK_SIGN)).size(Panel.Size.LARGE)
                .child(Ui.col().gap(6).scrollY(200).children(kv, terms, owner, flags)); // Core's own Back leads to the admin list
    }

    Result settingsAction(Player p, Plot plot, String op, Object value) {
        if (!admin(p) || !p.isOnline()) return Result.error(text(p, "denied"));
        if (op.equals("back")) { openAdmin(p); return Result.ok(); }
        if (!current(plot)) return Result.error(text(p, "unknown-plot", "name", plot == null ? "" : plot.name));
        switch (op) {
            case "price" -> priceDialog(p, plot);
            case "mode" -> {
                if (plot.owned()) return Result.error(text(p, "setup.owned-locked"));
                plot.mode = plot.mode == Plot.Mode.RENT ? Plot.Mode.BUY : Plot.Mode.RENT;
                plugin.plotChanged(plot);
            }
            case "terms" -> {
                if (plot.owned() || plot.mode != Plot.Mode.RENT) return Result.error(text(p, "setup.owned-locked"));
                termsDialog(p, plot);
            }
            case "owner" -> ownerDialog(p, plot);
            case "giveback" -> { if (!plugin.giveBack(p, plot)) return Result.error(text(p, "denied")); }
            case "free" -> plugin.adminCommand(p, "reset", new String[] {"reset", plot.name});
            case "members" -> { if (!plot.owned() || !plugin.openPlotPanel(p, plot, true)) PlotMenu.members(plugin, p, plot); }
            case "renew" -> {
                if (!plot.owned() || plot.mode != Plot.Mode.RENT || !(value instanceof Boolean on)) return Result.error(text(p, "denied"));
                plot.autoRenew = on;
                plugin.plotChanged(plot);
            }
            case "greeting" -> { plot.greeting = null; plugin.plotChanged(plot); }
            case "withdraw" -> { plot.resalePrice = 0; plugin.plotChanged(plot); }
            case "border" -> plugin.showBorder(p, plot);
            case "teleport" -> plugin.hubTeleport(p, plot, true);
            case "delete" -> plugin.adminCommand(p, "delete", new String[] {"delete", plot.name});
            default -> { return Result.error(text(p, "denied")); }
        }
        return Result.ok();
    }

    private void reopenSettings(Player p, Plot plot) {
        if (p.isOnline() && current(plot) && admin(p)) openSettings(p, plot);
    }

    private void dialog(Player p, Plot plot, String titleKey, List<DialogInput> inputs, Consumer<Vystorm.vystorm_core.compat.dialog.DialogResponseView> save) {
        plugin.dialogs().open(plugin.owner(), p, new DialogRequest(component(p, titleKey, "name", plot.name), List.of(), inputs,
                List.of(new DialogButton(component(p, "setup.save"), null, (who, response) -> {
                    if (admin(p) && current(plot)) { save.accept(response); reopenSettings(p, plot); }
                })), this::admin, () -> reopenSettings(p, plot), text(p, "setup.cancel"), 2));
    }

    private void priceDialog(Player p, Plot plot) {
        dialog(p, plot, "setup.price-title", List.of(DialogInput.text("price", component(p, "setup.price-label")).initial(Double.toString(plot.price)).maxLength(16).build()),
                response -> {
                    try { plugin.adminCommand(p, "setprice", new String[] {"setprice", plot.name, Double.toString(PlotDraft.parsePrice(response.getText("price")))}); }
                    catch (IllegalArgumentException wrong) { plugin.lang().send(p, "setup.bad-price"); }
                });
    }

    private void termsDialog(Player p, Plot plot) {
        dialog(p, plot, "setup.terms-title", List.of(
                DialogInput.text("period", component(p, "setup.period-label")).initial(Durations.format(plot.period)).maxLength(12).build(),
                DialogInput.text("renewal", component(p, "setup.renewal-label")).initial(Durations.format(plot.maxAhead)).maxLength(12).build()),
                response -> {
                    if (plot.owned()) { plugin.lang().send(p, "setup.owned-locked"); return; }
                    try {
                        long period = Durations.parse(response.getText("period")), renewal = Durations.parse(response.getText("renewal"));
                        if (renewal < period) throw new IllegalArgumentException("renewal");
                        plot.period = period;
                        plot.maxAhead = renewal;
                        plugin.plotChanged(plot);
                        plugin.lang().send(p, "setup.terms-set", "period", Durations.format(period), "renewal", Durations.format(renewal));
                    } catch (IllegalArgumentException wrong) { plugin.lang().send(p, "setup.bad-terms"); }
                });
    }

    private void ownerDialog(Player p, Plot plot) {
        dialog(p, plot, "setup.owner-title", List.of(DialogInput.text("player", component(p, "setup.owner-label")).maxLength(16).build()),
                response -> plugin.adminAssign(p, plot, response.getText("player")));
    }

    void settingsChest(Player p, Plot plot) {
        if (!admin(p) || !current(plot)) { adminChest(p, 0); return; }
        Settings s = settings(p, plot);
        SetupChest chest = SetupChest.of(plugin, p, 4, component(p, "setup.menu-title", "name", plot.name));
        List<Component> info = s.stats().stream().map(stat -> Component.text(stat.label() + ": " + stat.value())).map(c -> (Component) c).toList();
        chest.set(4, Material.OAK_SIGN, Component.text(plot.name), info, null);
        Consumer<String> run = op -> { Result r = settingsAction(p, plot, op, null); if (!r.success()) plugin.core().compat().platform().sendMessage(p, Component.text(r.message())); };
        chest.set(10, Material.GOLD_INGOT, component(p, "setup.btn-price"), List.of(), x -> run.accept("price"));
        if (!s.owned()) chest.set(11, Material.CLOCK, component(p, "setup.btn-mode"), List.of(component(p, s.rent() ? "mode-rent" : "mode-buy")),
                x -> { run.accept("mode"); settingsChest(p, plot); });
        if (!s.owned() && s.rent()) chest.set(12, Material.REPEATER, component(p, "setup.btn-terms"), List.of(), x -> run.accept("terms"));
        chest.set(14, Material.NAME_TAG, component(p, "setup.btn-owner"), List.of(), x -> run.accept("owner"));
        if (s.giveBack()) chest.set(13, Material.TOTEM_OF_UNDYING, component(p, "setup.btn-give-back"), List.of(), x -> { run.accept("giveback"); settingsChest(p, plot); });
        if (s.owned()) chest.set(15, Material.BARRIER, component(p, "setup.btn-free"), List.of(), x -> run.accept("free"));
        if (s.owned() && s.members()) chest.set(16, Material.PLAYER_HEAD, component(p, "setup.btn-members"), List.of(), x -> run.accept("members"));
        if (s.owned() && s.rent() && s.renewOn())
            chest.set(19, s.renew() ? Material.LIME_DYE : Material.GRAY_DYE, component(p, "setup.btn-renew"), List.of(component(p, s.renew() ? "setup.toggle-on" : "setup.toggle-off")),
                    x -> { Result r = settingsAction(p, plot, "renew", !plot.autoRenew); if (r.success()) settingsChest(p, plot); });
        if (s.greeting()) chest.set(20, Material.PAPER, component(p, "setup.btn-greeting"), List.of(), x -> { run.accept("greeting"); settingsChest(p, plot); });
        if (s.offered()) chest.set(21, Material.GOLD_NUGGET, component(p, "setup.btn-resale"), List.of(), x -> { run.accept("withdraw"); settingsChest(p, plot); });
        if (s.border()) chest.set(23, Material.GLOWSTONE_DUST, component(p, "plot-show"), List.of(), x -> { p.closeInventory(); run.accept("border"); });
        if (s.teleport()) chest.set(24, Material.ENDER_PEARL, component(p, "plot-teleport"), List.of(), x -> { p.closeInventory(); run.accept("teleport"); });
        chest.set(25, Material.LAVA_BUCKET, component(p, "setup.btn-delete"), List.of(), x -> { p.closeInventory(); run.accept("delete"); });
        chest.set(31, Material.ARROW, component(p, "plots-back"), List.of(), x -> run.accept("back"));
        chest.open();
    }

    // ------------------------------------------------------------------ part 3: player hub

    void openHub(Player player) {
        if (!hubAccess(player)) { plugin.lang().send(player, EstatesPlugin.enabled(plugin, Feature.HUB) ? "denied" : "feature-off"); return; }
        open(player, "estate-hub", this::hubChest);
    }

    int hubRadius() { return Math.clamp(plugin.getConfig().getInt("hub.radius", 192), 16, 512); }

    /** Plots in the player's world whose ground area is within the radius, nearest first. */
    List<Plot> nearby(Player p, int radius, int limit) {
        Location at = p.getLocation();
        String world = at.getWorld().getName();
        record Near(Plot plot, double distance) {}
        List<Near> found = new ArrayList<>();
        for (Plot plot : plugin.plotList()) {
            if (!plot.world.equals(world)) continue;
            double d = distance(plot, at.getX(), at.getZ());
            if (d <= radius) found.add(new Near(plot, d));
        }
        found.sort(Comparator.comparingDouble(Near::distance).thenComparing(n -> n.plot().name));
        return found.stream().limit(limit).map(Near::plot).toList();
    }

    static double distance(Plot plot, double x, double z) {
        double dx = Math.max(0, Math.max(plot.minX - x, x - (plot.maxX + 1))), dz = Math.max(0, Math.max(plot.minZ - z, z - (plot.maxZ + 1)));
        return Math.sqrt(dx * dx + dz * dz);
    }

    static String stateKey(PlotLooks.State state) { return "setup.state-" + state.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'); }

    Hub hub(Player p) {
        int radius = hubRadius();
        List<Plot> near = nearby(p, radius, HUB_ROWS);
        Location at = p.getLocation();
        List<HubRow> rows = new ArrayList<>();
        for (Plot plot : near) {
            PlotLooks.State state = PlotLooks.state(plot, p.getUniqueId(), plugin.resaleEnabled());
            String price = plot.owned() ? (plot.forResale() && plugin.resaleEnabled() ? plugin.money(plot.resalePrice) : plot.ownerName) : plugin.money(plot.price);
            rows.add(new HubRow(PlotPanel.key(plot.name), plot.name, state,
                    text(p, "setup.hub-row", "state", text(p, stateKey(state)), "distance", (int) Math.round(distance(plot, at.getX(), at.getZ())), "info", price == null ? "-" : price),
                    Market.onOffer(plot, plugin.resaleEnabled())));
        }
        String selected = rows.stream().map(HubRow::key).filter(k -> k.equals(hubSelected.get(p.getUniqueId()))).findFirst()
                .orElse(rows.isEmpty() ? null : rows.getFirst().key());
        Object map = null;
        if (Vystorm.vystorm_core.CoreApi.has("panel-map")) {
            try {
                map = HubMap.build(p, radius, limit -> nearby(p, radius, limit), plot -> plot.name + " · " + text(p, stateKey(PlotLooks.state(plot, p.getUniqueId(), plugin.resaleEnabled()))),
                        plot -> plugin.looks().color(PlotLooks.state(plot, p.getUniqueId(), plugin.resaleEnabled())));
            } catch (RuntimeException | LinkageError olderCore) { map = null; }
        }
        return new Hub(rows, selected, map, EstatesPlugin.enabled(plugin, Feature.TELEPORT) && p.hasPermission("vystormestates.teleport"),
                EstatesPlugin.enabled(plugin, Feature.MARKET), plugin.plotMenuEnabled(), radius);
    }

    Panel renderHub(PanelContext ctx) {
        Player p = ctx.player();
        if (!hubAccess(p)) return Panel.page(ctx.text("setup.hub-title")).child(Ui.text(ctx.text("denied")));
        Hub data = hub(p);
        return hubPanel(ctx, data, (viewer, op, value) -> hubAction(viewer, op, value == null ? hubSelected.getOrDefault(viewer.getUniqueId(), data.selected()) : value));
    }

    static Material icon(PlotLooks.State state) {
        return switch (state) {
            case FREE -> Material.EMERALD;
            case FOR_SALE -> Material.GOLD_INGOT;
            case RENTED -> Material.CLOCK;
            case SOLD -> Material.IRON_DOOR;
            case OWNED -> Material.OAK_DOOR;
        };
    }

    static Panel hubPanel(PanelContext ctx, Hub data, PlotPanel.Actions actions) {
        Ui.ListView list = Ui.list("hub-list").empty(ctx.text("setup.hub-none", "radius", data.radius())).selected(data.selected())
                .items(data.rows(), r -> Ui.listItem(r.key(), r.name()).icon(Ui.item(icon(r.state()))).subtitle(r.line()))
                .onSelect((a, id) -> PlotPanel.change(a, actions, "select", id));
        list.grow(3);
        Ui.Box body = Ui.row().gap(8);
        if (data.map() != null) HubMap.attach(body, data.map());
        body.child(list);
        HubRow chosen = data.rows().stream().filter(r -> r.key().equals(data.selected())).findFirst().orElse(null);
        Panel panel = Panel.page(ctx.text("setup.hub-title")).subtitle(ctx.text("setup.hub-sub", "radius", data.radius()))
                .icon(Ui.item(Material.FILLED_MAP)).size(Panel.Size.LARGE).child(body);
        if (data.teleport()) panel.footer(PlotPanel.button(ctx, "teleport", "setup.hub-teleport", Material.ENDER_PEARL, actions, true).primary().disabled(chosen == null));
        if (data.market()) panel.footer(PlotPanel.button(ctx, "offer", "setup.hub-offer", Material.EMERALD, actions, true).disabled(chosen == null || !chosen.offer()));
        if (data.mine()) panel.footer(PlotPanel.button(ctx, "mine", "setup.hub-my", Material.OAK_DOOR, actions, true));
        if (data.market()) panel.footer(PlotPanel.button(ctx, "market", "plots-market", Material.MAP, actions, true));
        return panel;
    }

    private Plot hubPlot(Player p, Object key) {
        for (Plot plot : nearby(p, hubRadius(), HUB_ROWS)) if (PlotPanel.key(plot.name).equals(key)) return plot;
        return null;
    }

    Result hubAction(Player p, String op, Object value) {
        if (!hubAccess(p) || !p.isOnline()) return Result.error(text(p, "denied"));
        switch (op) {
            case "select" -> { if (hubPlot(p, value) == null) return Result.error(text(p, "denied")); hubSelected.put(p.getUniqueId(), (String) value); }
            case "mine" -> plugin.menu(p);
            case "market" -> { if (!EstatesPlugin.enabled(plugin, Feature.MARKET)) return Result.error(text(p, "feature-off")); MarketMenu.open(plugin, p); }
            case "teleport" -> {
                Plot plot = hubPlot(p, value);
                if (plot == null) return Result.error(text(p, "setup.hub-none", "radius", hubRadius()));
                plugin.hubTeleport(p, plot, false);
            }
            case "offer" -> {
                Plot plot = hubPlot(p, value);
                if (plot == null || !Market.onOffer(plot, plugin.resaleEnabled()) || !EstatesPlugin.enabled(plugin, Feature.MARKET)) return Result.error(text(p, "denied"));
                plugin.market(p, new String[] {"market", plot.name});
            }
            default -> { return Result.error(text(p, "denied")); }
        }
        return Result.ok();
    }

    void hubChest(Player p) {
        if (!hubAccess(p)) return;
        Hub data = hub(p);
        List<Plot> near = nearby(p, data.radius(), HUB_ROWS);
        SetupChest chest = SetupChest.of(plugin, p, 3, component(p, "setup.hub-title"));
        int slot = 0;
        for (int i = 0; i < data.rows().size() && slot < 18; i++, slot++) {
            HubRow row = data.rows().get(i);
            Plot plot = near.get(i);
            List<Component> lore = new ArrayList<>(List.of(Component.text(row.line())));
            if (data.teleport()) lore.add(component(p, "setup.hub-click-teleport"));
            if (row.offer() && data.market()) lore.add(component(p, "setup.hub-click-offer"));
            chest.set(slot, icon(row.state()), Component.text(row.name()), lore,
                    data.teleport() ? x -> { p.closeInventory(); plugin.hubTeleport(p, plot, false); } : null,
                    row.offer() && data.market() ? x -> plugin.market(p, new String[] {"market", plot.name}) : null);
        }
        if (data.rows().isEmpty()) chest.set(4, Material.BARRIER, component(p, "setup.hub-none", "radius", data.radius()), List.of(), null);
        if (data.mine()) chest.set(21, Material.OAK_DOOR, component(p, "setup.hub-my"), List.of(), plugin::menu);
        if (data.market()) chest.set(23, Material.MAP, component(p, "plots-market"), List.of(), x -> MarketMenu.open(plugin, p));
        chest.open();
    }

    // ------------------------------------------------------------------ part 4: admin

    void openAdmin(Player player) {
        if (!adminMenu(player)) { plugin.lang().send(player, admin(player) ? "feature-off" : "denied"); return; }
        open(player, "estate-admin", p -> adminChest(p, adminPages.getOrDefault(p.getUniqueId(), 0)));
    }

    private List<Plot> sortedPlots() { return plugin.plotList().stream().sorted(Comparator.comparing(plot -> plot.name)).toList(); }

    Admin adminData(Player p) {
        List<Plot> all = sortedPlots();
        int pages = Market.pages(all.size(), ADMIN_PAGE), page = Math.clamp(adminPages.getOrDefault(p.getUniqueId(), 0), 0, pages - 1);
        List<AdminRow> rows = Market.page(all, page, ADMIN_PAGE).stream().map(plot -> {
            PlotLooks.State state = PlotLooks.state(plot, null, plugin.resaleEnabled());
            return new AdminRow(PlotPanel.key(plot.name), plot.name, state, text(p, stateKey(state)) + " · " + plot.world
                    + " · " + (plot.owned() ? plot.ownerName : plugin.money(plot.price)));
        }).toList();
        String selected = rows.stream().map(AdminRow::key).filter(k -> k.equals(adminSelected.get(p.getUniqueId()))).findFirst()
                .orElse(rows.isEmpty() ? null : rows.getFirst().key());
        Plot chosen = all.stream().filter(plot -> PlotPanel.key(plot.name).equals(selected)).findFirst().orElse(null);
        List<Stat> stats = chosen == null ? List.of() : settings(p, chosen).stats();
        return new Admin(rows, selected, stats, page, pages, all.size());
    }

    Panel renderAdmin(PanelContext ctx) {
        Player p = ctx.player();
        if (!adminMenu(p)) return Panel.page(ctx.text("setup.admin-title")).child(Ui.text(ctx.text("denied")));
        Admin data = adminData(p);
        return adminPanel(ctx, data, (viewer, op, value) -> adminAction(viewer, op, value == null ? adminSelected.getOrDefault(viewer.getUniqueId(), data.selected()) : value));
    }

    static Panel adminPanel(PanelContext ctx, Admin data, PlotPanel.Actions actions) {
        Ui.ListView list = Ui.list("admin-list").empty(ctx.text("setup.admin-none")).selected(data.selected())
                .items(data.rows(), r -> Ui.listItem(r.key(), r.name()).icon(Ui.item(icon(r.state()))).subtitle(r.line()))
                .onSelect((a, id) -> PlotPanel.change(a, actions, "select", id));
        list.grow(2);
        Ui.Box right = Ui.col().gap(6);
        right.grow(3);
        if (data.stats().isEmpty()) right.child(Ui.text(ctx.text("setup.admin-none")));
        else {
            Ui.Kv kv = Ui.kv().id("admin-stats");
            for (Stat stat : data.stats()) kv.row(stat.label(), stat.value());
            right.child(kv).child(Ui.row().gap(4).wrap().children(
                    PlotPanel.button(ctx, "settings", "setup.admin-settings", Material.COMPARATOR, actions, true).primary(),
                    PlotPanel.button(ctx, "teleport", "plot-teleport", Material.ENDER_PEARL, actions, true),
                    PlotPanel.button(ctx, "border", "plot-show", Material.GLOWSTONE_DUST, actions, true)));
        }
        return Panel.page(ctx.text("setup.admin-title")).subtitle(ctx.text("setup.admin-sub", "count", data.count()))
                .icon(Ui.item(Material.COMMAND_BLOCK)).size(Panel.Size.LARGE).child(Ui.row().gap(8).children(list, right))
                .footer(PlotPanel.page(ctx, "admin-prev", data.page() - 1, data.pages(), "page", actions),
                        PlotPanel.page(ctx, "admin-next", data.page() + 1, data.pages(), "page", actions),
                        PlotPanel.button(ctx, "createbar", "setup.admin-createbar", Material.LIME_DYE, actions, true),
                        PlotPanel.button(ctx, "auto", "setup.admin-auto", Material.GRASS_BLOCK, actions, true),
                        PlotPanel.button(ctx, "detect", "setup.admin-detect", Material.SPYGLASS, actions, true));
    }

    private Plot keyed(Object key) {
        for (Plot plot : plugin.plotList()) if (PlotPanel.key(plot.name).equals(key)) return plot;
        return null;
    }

    Result adminAction(Player p, String op, Object value) {
        if (!adminMenu(p) || !p.isOnline()) return Result.error(text(p, "denied"));
        switch (op) {
            case "select" -> { if (keyed(value) == null) return Result.error(text(p, "denied")); adminSelected.put(p.getUniqueId(), (String) value); }
            case "page" -> adminPages.put(p.getUniqueId(), Math.max(0, (Integer) value));
            case "settings" -> { Plot plot = keyed(value); if (plot == null) return Result.error(text(p, "denied")); openSettings(p, plot); }
            case "teleport" -> { Plot plot = keyed(value); if (plot == null) return Result.error(text(p, "denied")); plugin.hubTeleport(p, plot, true); }
            case "border" -> { Plot plot = keyed(value); if (plot == null) return Result.error(text(p, "denied")); plugin.showBorder(p, plot); }
            case "createbar" -> plugin.setupBar().command(p, false);
            case "auto" -> plugin.lang().send(p, "setup.auto-help");
            case "detect" -> plugin.autoMode().detect(p);
            default -> { return Result.error(text(p, "denied")); }
        }
        return Result.ok();
    }

    void adminChest(Player p, int requested) {
        if (!adminMenu(p)) return;
        List<Plot> all = sortedPlots();
        int pages = Market.pages(all.size(), 45), page = Math.clamp(requested, 0, pages - 1);
        SetupChest chest = SetupChest.of(plugin, p, 6, component(p, "setup.admin-title"));
        int slot = 0;
        for (Plot plot : Market.page(all, page, 45)) {
            PlotLooks.State state = PlotLooks.state(plot, null, plugin.resaleEnabled());
            chest.set(slot++, icon(state), Component.text(plot.name), List.of(Component.text(text(p, stateKey(state)) + " · " + plot.world),
                    component(p, "setup.admin-click")), x -> openSettings(p, plot), x -> { p.closeInventory(); plugin.hubTeleport(p, plot, true); });
        }
        if (page > 0) chest.set(45, Material.ARROW, component(p, "market-prev", "page", page, "pages", pages), List.of(), x -> adminChest(p, page - 1));
        chest.set(47, Material.LIME_DYE, component(p, "setup.admin-createbar"), List.of(), x -> { p.closeInventory(); plugin.setupBar().command(p, false); });
        chest.set(48, Material.GRASS_BLOCK, component(p, "setup.admin-auto"), List.of(), x -> { p.closeInventory(); plugin.lang().send(p, "setup.auto-help"); });
        chest.set(50, Material.SPYGLASS, component(p, "setup.admin-detect"), List.of(), x -> { p.closeInventory(); plugin.autoMode().detect(p); });
        if (page + 1 < pages) chest.set(53, Material.ARROW, component(p, "market-next", "page", page + 2, "pages", pages), List.of(), x -> adminChest(p, page + 1));
        chest.open();
    }

    // ------------------------------------------------------------------ part 6: proposals

    void openProposals(Player player) {
        if (!admin(player)) { plugin.lang().send(player, "denied"); return; }
        open(player, "estate-proposals", this::proposalsChest);
    }

    Proposals proposals(Player p) {
        List<PlotDetector.Proposal> found = plugin.autoMode().proposals(p);
        List<ProposalRow> rows = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            PlotDetector.Proposal proposal = found.get(i);
            rows.add(new ProposalRow(Integer.toString(i), text(p, "setup.detect-row-title", "number", i + 1,
                    "kind", text(p, proposal.kind() == PlotDetector.Kind.BUILDING ? "setup.detect-kind-building" : "setup.detect-kind-empty")),
                    text(p, "setup.detect-row", "size", proposal.rect().width() + "×" + proposal.rect().length(), "score", Math.round(proposal.score() * 100),
                            "x", proposal.rect().minX(), "z", proposal.rect().minZ())));
        }
        String selected = rows.stream().map(ProposalRow::key).filter(k -> k.equals(proposalSelected.get(p.getUniqueId()))).findFirst()
                .orElse(rows.isEmpty() ? null : rows.getFirst().key());
        return new Proposals(rows, selected);
    }

    Panel renderProposals(PanelContext ctx) {
        Player p = ctx.player();
        if (!admin(p)) return Panel.page(ctx.text("setup.detect-title")).child(Ui.text(ctx.text("denied")));
        Proposals data = proposals(p);
        return proposalsPanel(ctx, data, (viewer, op, value) -> proposalAction(viewer, op, value == null ? proposalSelected.getOrDefault(viewer.getUniqueId(), data.selected()) : value));
    }

    static Panel proposalsPanel(PanelContext ctx, Proposals data, PlotPanel.Actions actions) {
        Ui.ListView list = Ui.list("proposal-list").empty(ctx.text("setup.detect-none")).selected(data.selected())
                .items(data.rows(), r -> Ui.listItem(r.key(), r.title()).icon(Ui.item(Material.GRASS_BLOCK)).subtitle(r.line()))
                .onSelect((a, id) -> PlotPanel.change(a, actions, "select", id));
        Panel page = Panel.page(ctx.text("setup.detect-title")).subtitle(ctx.text("setup.detect-sub", "count", data.rows().size()))
                .icon(Ui.item(Material.SPYGLASS)).size(Panel.Size.LARGE);
        if (data.selected() == null || data.rows().isEmpty()) // nothing to accept: a clear line instead of dead buttons
            return page.child(Ui.col().gap(4).children(Ui.text(ctx.text("setup.detect-none")), Ui.text(ctx.text("setup.detect-empty"))));
        return page.child(list)
                .footer(PlotPanel.button(ctx, "accept", "setup.detect-accept", Material.LIME_CONCRETE, actions, false).primary(),
                        PlotPanel.button(ctx, "skip", "setup.detect-skip", Material.GRAY_CONCRETE, actions, false),
                        PlotPanel.button(ctx, "show", "plot-show", Material.GLOWSTONE_DUST, actions, false),
                        PlotPanel.button(ctx, "all", "setup.detect-all", Material.EMERALD_BLOCK, actions, false)
                                .confirm(ctx.text("setup.detect-all"), ctx.text("setup.detect-all-confirm", "count", data.rows().size())));
    }

    Result proposalAction(Player p, String op, Object value) {
        if (!admin(p) || !p.isOnline()) return Result.error(text(p, "denied"));
        int index;
        try { index = value == null ? -1 : Integer.parseInt(value.toString()); } catch (NumberFormatException bad) { index = -1; }
        List<PlotDetector.Proposal> found = plugin.autoMode().proposals(p);
        if (!op.equals("all") && (index < 0 || index >= found.size())) return Result.error(text(p, "setup.detect-none"));
        switch (op) {
            case "select" -> proposalSelected.put(p.getUniqueId(), value.toString());
            case "accept" -> plugin.autoMode().accept(p, index);
            case "skip" -> plugin.autoMode().skip(p, index);
            case "show" -> plugin.autoMode().show(p, index);
            case "all" -> plugin.autoMode().acceptAll(p);
            default -> { return Result.error(text(p, "denied")); }
        }
        return Result.ok();
    }

    void proposalsChest(Player p) {
        if (!admin(p)) return;
        Proposals data = proposals(p);
        SetupChest chest = SetupChest.of(plugin, p, 6, component(p, "setup.detect-title"));
        for (int i = 0; i < Math.min(45, data.rows().size()); i++) {
            int index = i;
            ProposalRow row = data.rows().get(i);
            chest.set(i, Material.GRASS_BLOCK, Component.text(row.title()), List.of(Component.text(row.line()), component(p, "setup.detect-click")),
                    x -> { plugin.autoMode().accept(p, index); proposalsChest(p); }, x -> { plugin.autoMode().skip(p, index); proposalsChest(p); });
        }
        if (!data.rows().isEmpty()) chest.set(49, Material.EMERALD_BLOCK, component(p, "setup.detect-all"), List.of(), x -> { p.closeInventory(); plugin.autoMode().acceptAll(p); });
        chest.open();
    }

    /** The name of a player the admin typed: online first, then everybody who has played here. */
    static OfflinePlayer findPlayer(String name) {
        if (name == null || name.isBlank()) return null;
        Player online = Bukkit.getPlayerExact(name.trim());
        if (online != null) return online;
        for (OfflinePlayer known : Bukkit.getOfflinePlayers()) if (name.trim().equalsIgnoreCase(known.getName())) return known;
        return null;
    }

    static World world(Plot plot) { return Bukkit.getWorld(plot.world); }
}
