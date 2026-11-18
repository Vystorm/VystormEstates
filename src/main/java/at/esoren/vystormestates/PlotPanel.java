package at.esoren.vystormestates;

import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Pure layouts below; server state and the existing command services are bound only while rendering. */
final class PlotPanel {
    static final int PAGE_SIZE = 9;
    record Row(String key, String name, Material icon, String owner) {}
    record Detail(String name, List<Component> lines, boolean manages, boolean rent, boolean renew,
                  boolean resale, boolean offered, boolean teleport, int members, String price, String refund,
                  String resalePrice, String period, boolean renewOn, boolean membersOn, boolean rolesOn, boolean leaveOn, boolean borderOn) {
        /** Every button of a switched-on feature. */
        Detail(String name, List<Component> lines, boolean manages, boolean rent, boolean renew, boolean resale, boolean offered, boolean teleport,
               int members, String price, String refund, String resalePrice, String period) {
            this(name, lines, manages, rent, renew, resale, offered, teleport, members, price, refund, resalePrice, period, true, true, true, true, true);
        }
    }
    record Overview(List<Row> rows, String selected, Detail detail, int count, int page, int pages, boolean market) {
        Overview(List<Row> rows, String selected, Detail detail, int count, int page, int pages) { this(rows, selected, detail, count, page, pages, true); }
    }
    record Member(String key, String name, boolean removable) {}
    record Members(String plot, List<Member> rows, String selected, int page, int pages) {}

    @FunctionalInterface interface Actions { Result run(Player player, String action, Object value); }

    private final EstatesPlugin plugin;
    private final Map<UUID, String> selected = new HashMap<>();
    private final Map<UUID, Plot> targets = new HashMap<>();
    private final Map<UUID, Integer> pages = new HashMap<>();
    private final Map<UUID, Integer> memberPages = new HashMap<>();
    private final Map<UUID, String> selectedMembers = new HashMap<>();

    PlotPanel(EstatesPlugin plugin) { this.plugin = plugin; }
    void target(Player p, Plot plot) {
        if (targets.put(p.getUniqueId(), plot) != plot) {
            memberPages.remove(p.getUniqueId()); selectedMembers.remove(p.getUniqueId());
        }
        selected.put(p.getUniqueId(), plot.name);
    }
    void forget(UUID id) { selected.remove(id); targets.remove(id); pages.remove(id); memberPages.remove(id); selectedMembers.remove(id); }
    void clear() { selected.clear(); targets.clear(); pages.clear(); memberPages.clear(); selectedMembers.clear(); }

    void fallback(Player p, boolean members) {
        Plot plot = targets.get(p.getUniqueId());
        if (!visible(p, plot) || members && !manages(p, plot)) PlotMenu.overviewChest(plugin, p);
        else if (members) PlotMenu.membersChest(plugin, p, plot);
        else PlotMenu.detailChest(plugin, p, plot);
    }

    boolean access(Player p) { return plugin.isEnabled() && plugin.plotMenuEnabled() && p.hasPermission("vystormestates.use"); }
    private boolean manages(Player p, Plot plot) { return PlotMenu.manages(plot, p.getUniqueId(), p.hasPermission("vystormestates.bypass")); }
    private boolean visible(Player p, Plot plot) {
        return plot != null && plugin.plotNamed(plot.name) == plot && plot.owned()
                && (manages(p, plot) || EstatesPlugin.enabled(plugin, Feature.MEMBERS) && plot.members.contains(p.getUniqueId()));
    }

    Panel renderOverview(PanelContext ctx) {
        Player p = ctx.player();
        if (!access(p)) return unavailable(ctx);
        List<Plot> all = PlotMenu.plotsOf(plugin.plotList(), p.getUniqueId(), EstatesPlugin.enabled(plugin, Feature.MEMBERS));
        int count = Market.pages(all.size(), PAGE_SIZE);
        int page = Math.clamp(pages.getOrDefault(p.getUniqueId(), 0), 0, count - 1);
        List<Plot> slice = Market.page(all, page, PAGE_SIZE);
        Plot chosen = slice.stream().filter(it -> it.name.equals(selected.get(p.getUniqueId()))).findFirst().orElse(slice.isEmpty() ? null : slice.getFirst());
        List<Row> rows = slice.stream().map(it -> new Row(key(it.name), it.name,
                p.getUniqueId().equals(it.owner) ? it.mode == Plot.Mode.RENT ? Material.OAK_SIGN : Material.EMERALD : Material.OAK_DOOR,
                it.ownerName == null ? "-" : it.ownerName)).toList();
        Overview data = new Overview(rows, chosen == null ? null : key(chosen.name), chosen == null ? null : detail(p, chosen), all.size(), page, count,
                EstatesPlugin.enabled(plugin, Feature.MARKET));
        Actions bound = actions(chosen);
        return overview(ctx, data, (viewer, action, value) -> {
            if (!access(viewer)) return denied(viewer);
            if (action.equals("select")) {
                Plot next = slice.stream().filter(it -> key(it.name).equals(value)).findFirst().orElse(null);
                if (!visible(viewer, next)) return denied(viewer);
                selected.put(viewer.getUniqueId(), next.name); return Result.ok();
            }
            if (action.equals("page")) { pages.put(viewer.getUniqueId(), Math.clamp((Integer) value, 0, count - 1)); return Result.ok(); }
            return bound.run(viewer, action, value);
        });
    }

    Panel renderDetail(PanelContext ctx) {
        Plot plot = targets.get(ctx.player().getUniqueId());
        if (!access(ctx.player()) || !visible(ctx.player(), plot)) return unavailable(ctx);
        Detail data = detail(ctx.player(), plot);
        Actions actions = actions(plot);
        return Panel.page(ctx.text("plot-title", "name", plot.name)).subtitle(ctx.text("vmenu-plots-desc"))
                .icon(Ui.item(Material.OAK_DOOR)).size(Panel.Size.MEDIUM)
                .child(detail(ctx, data, actions))
                .footer(button(ctx, "back", "plots-back", Material.ARROW, actions, true));
    }

    Panel renderMembers(PanelContext ctx) {
        Player p = ctx.player(); Plot plot = targets.get(p.getUniqueId());
        if (!access(p) || !visible(p, plot) || !manages(p, plot)) return unavailable(ctx);
        List<UUID> all = plot.members.stream().sorted().toList();
        int count = Market.pages(all.size(), PAGE_SIZE);
        int page = Math.clamp(memberPages.getOrDefault(p.getUniqueId(), 0), 0, count - 1);
        List<Member> rows = Market.page(all, page, PAGE_SIZE).stream().map(id -> {
            String name = Bukkit.getOfflinePlayer(id).getName();
            return new Member(id.toString(), name == null ? id.toString().substring(0, 8) : name, name != null);
        }).toList();
        String chosen = rows.stream().filter(it -> it.key().equals(selectedMembers.get(p.getUniqueId()))).map(Member::key).findFirst()
                .orElse(rows.isEmpty() ? null : rows.getFirst().key());
        return members(ctx, new Members(plot.name, rows, chosen, page, count), (viewer, op, value) -> {
            if (!access(viewer) || !visible(viewer, plot) || !manages(viewer, plot)) return denied(viewer);
            if (op.equals("select-member")) {
                if (rows.stream().noneMatch(it -> it.key().equals(value) && plot.members.contains(UUID.fromString(it.key())))) return denied(viewer);
                selectedMembers.put(viewer.getUniqueId(), (String) value); return Result.ok();
            }
            if (op.equals("member-page")) { memberPages.put(viewer.getUniqueId(), Math.clamp((Integer) value, 0, count - 1)); return Result.ok(); }
            if (op.equals("remove")) {
                Member member = rows.stream().filter(it -> it.key().equals(value) && it.removable()).findFirst().orElse(null);
                if (member == null || !plot.members.contains(UUID.fromString(member.key()))) return denied(viewer);
                // Resolve by UUID again; names can change while a screen is open.
                String name = Bukkit.getOfflinePlayer(UUID.fromString(member.key())).getName();
                if (name == null || !name.equals(member.name())) return denied(viewer);
                plugin.ownerAction(viewer, "remove", name, plot.name); return Result.ok();
            }
            return act(viewer, plot, op, value);
        });
    }

    private Detail detail(Player p, Plot plot) {
        String lore = !manages(p, plot) ? "plots-lore-member" : plot.mode == Plot.Mode.RENT ? "plots-lore-rent" : "plots-lore-buy";
        return new Detail(plot.name, plugin.lang().lines(p, lore, PlotMenu.placeholders(plugin, p, plot)), manages(p, plot),
                plot.mode == Plot.Mode.RENT, plot.autoRenew, plugin.resaleAllowed(p, plot), plot.forResale(),
                p.hasPermission("vystormestates.teleport") && EstatesPlugin.enabled(plugin, Feature.TELEPORT), plot.members.size(), plugin.money(plot.price),
                plugin.money(plugin.leaveRefund(plot)), plugin.money(plot.resalePrice), Durations.format(plot.period),
                EstatesPlugin.enabled(plugin, Feature.AUTO_RENEW), EstatesPlugin.enabled(plugin, Feature.MEMBERS), EstatesPlugin.enabled(plugin, Feature.ROLES),
                EstatesPlugin.enabled(plugin, Feature.LEAVE), EstatesPlugin.enabled(plugin, Feature.BORDER));
    }

    /** Re-check identity, permissions and current ownership even after closeAndThen's deferred callback. */
    Actions actions(Plot plot) {
        double price = plot == null ? 0 : plot.price;
        long period = plot == null ? 0 : plot.period;
        UUID owner = plot == null ? null : plot.owner;
        return (p, op, value) -> {
            if (op.equals("extend") && (plot == null || plot.price != price || plot.period != period || !java.util.Objects.equals(owner, plot.owner)))
                return Result.error(plugin.lang().plain(p, "market-gone", "name", plot == null ? "" : plot.name));
            return act(p, plot, op, value);
        };
    }

    Result act(Player p, Plot plot, String op, Object value) {
        if (!access(p) || !p.isOnline()) return denied(p);
        if (op.equals("market")) { if (!EstatesPlugin.enabled(plugin, Feature.MARKET)) return denied(p); MarketMenu.open(plugin, p); return Result.ok(); }
        if (op.equals("back")) { PlotMenu.overview(plugin, p); return Result.ok(); }
        if (!visible(p, plot)) return denied(p);
        if (op.equals("show")) { if (!EstatesPlugin.enabled(plugin, Feature.BORDER)) return denied(p); plugin.showBorder(p, plot); return Result.ok(); }
        if (op.equals("teleport")) {
            if (!p.hasPermission("vystormestates.teleport") || !EstatesPlugin.enabled(plugin, Feature.TELEPORT)) return denied(p);
            MarketMenu.teleport(plugin, p, plot); return Result.ok();
        }
        if (!manages(p, plot)) return denied(p);
        switch (op) {
            case "members" -> PlotMenu.members(plugin, p, plot);
            case "detail" -> PlotMenu.detail(plugin, p, plot);
            case "add" -> plugin.promptMember(p, plot);
            case "roles" -> plugin.roleMenu(p, plot);
            case "extend" -> {
                if (plot.mode != Plot.Mode.RENT) return denied(p);
                plugin.ownerAction(p, "extend", plot.name);
            }
            case "renew" -> {
                if (plot.mode != Plot.Mode.RENT || !(value instanceof Boolean on) || !EstatesPlugin.enabled(plugin, Feature.AUTO_RENEW)) return denied(p);
                if (plot.autoRenew != on) plugin.ownerAction(p, "autorenew", plot.name);
            }
            case "resale" -> {
                if (!plugin.resaleAllowed(p, plot) || plot.forResale()) return denied(p);
                plugin.promptResale(p, plot);
            }
            case "withdraw" -> {
                if (!plugin.resaleAllowed(p, plot) || !plot.forResale()) return denied(p);
                plugin.ownerAction(p, "resell", "off", plot.name);
            }
            case "leave" -> plugin.confirmLeave(p, plot);
            default -> { return denied(p); }
        }
        return Result.ok();
    }

    private Result denied(Player p) { return Result.error(plugin.lang().plain(p, "denied")); }
    private Panel unavailable(PanelContext ctx) {
        return Panel.page(ctx.text("vmenu-plots")).child(Ui.text(ctx.text("denied")))
                .footer(button(ctx, "back", "plots-back", Material.ARROW, (p, op, value) -> act(p, null, op, value), true));
    }

    static String key(String name) { return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString(); }
    static Result change(PanelAction a, Actions actions, String op, Object value) {
        Result result = actions.run(a.player(), op, value);
        if (result.success()) a.refresh();
        return result;
    }
    static Result handoff(PanelAction a, Actions actions, String op, Object value) {
        a.closeAndThen(p -> {
            Result result = actions.run(p, op, value);
            if (!result.success()) PlatformCompat.sendMessage(p, Component.text(result.message()));
        });
        return Result.ok();
    }
    static Ui.Button button(PanelContext ctx, String id, String key, Material icon, Actions actions, boolean handoff) {
        return Ui.button(id).label(ctx.text(key)).icon(Ui.item(icon)).onClick(a -> handoff
                ? handoff(a, actions, id, null) : change(a, actions, id, null));
    }
    static Ui.Button page(PanelContext ctx, String id, int next, int pages, String op, Actions actions) {
        return Ui.button(id).label(ctx.text(id.endsWith("prev") ? "market-prev" : "market-next",
                "page", next + 1, "pages", pages)).icon(Ui.item(Material.ARROW)).ghost().disabled(next < 0 || next >= pages)
                .onClick(a -> change(a, actions, op, next));
    }

    static Panel overview(PanelContext ctx, Overview data, Actions actions) {
        Ui.ListView list = Ui.list("plots-list").empty(ctx.text("plots-none")).selected(data.selected())
                .items(data.rows(), r -> Ui.listItem(r.key(), r.name()).icon(Ui.item(r.icon())).subtitle(r.owner()))
                .onSelect((a, id) -> change(a, actions, "select", id));
        list.grow(2);
        Ui.Box right = data.detail() == null ? Ui.col().child(Ui.text(ctx.text("plots-none"))) : detail(ctx, data.detail(), actions);
        right.grow(3);
        Panel panel = Panel.page(ctx.text("plots-title", "count", data.count())).subtitle(ctx.text("vmenu-plots-desc"))
                .icon(Ui.item(Material.OAK_DOOR)).size(Panel.Size.LARGE).child(Ui.row().gap(8).children(list, right))
                .footer(page(ctx, "plots-prev", data.page() - 1, data.pages(), "page", actions),
                        page(ctx, "plots-next", data.page() + 1, data.pages(), "page", actions));
        if (data.market()) panel.footer(button(ctx, "market", "plots-market", Material.MAP, actions, true).primary());
        return panel;
    }

    static Ui.Box detail(PanelContext ctx, Detail d, Actions actions) {
        Ui.Box box = Ui.col().gap(6).child(Ui.heading(ctx.text("plot-title", "name", d.name())).level(2));
        for (Component line : d.lines()) box.child(Ui.text(line));
        box.child(Ui.kv().id("plot-stats").row(ctx.text("panel.price"), d.price()).row(ctx.text("panel.members"), d.members()));
        Ui.Box buttons = Ui.row().gap(6).wrap();
        if (d.manages()) {
            if (d.rent()) {
                buttons.child(button(ctx, "extend", "plot-extend", Material.CLOCK, actions, false).primary()
                        .confirm(ctx.text("plot-extend"), ctx.text("panel.extend-confirm", "price", d.price(), "period", d.period())));
                if (d.renewOn()) box.child(Ui.toggle("renew", ctx.text(d.renew() ? "plot-renew-on" : "plot-renew-off")).value(d.renew())
                        .onChange((a, on) -> change(a, actions, "renew", on)));
            }
            if (d.membersOn()) buttons.child(button(ctx, "members", "member-prompt-title", Material.PLAYER_HEAD, actions, true)
                    .label(ctx.text("plot-members", "members", d.members())));
            if (d.rolesOn()) buttons.child(button(ctx, "roles", "roles-title", Material.IRON_DOOR, actions, true));
            if (d.resale()) buttons.child(d.offered()
                    ? button(ctx, "withdraw", "plot-resale", Material.GOLD_INGOT, actions, false)
                        .label(ctx.text("plot-resale-stop", "resale", d.resalePrice()))
                    : button(ctx, "resale", "plot-resale", Material.GOLD_NUGGET, actions, true));
            if (d.leaveOn()) buttons.child(button(ctx, "leave", d.rent() ? "plot-leave" : "plot-sell", Material.BARRIER, actions, true).danger()
                    .confirm(ctx.text("leave-confirm-title", "name", d.name()), ctx.text("leave-confirm", "name", d.name(), "refund", d.refund())));
        }
        if (d.borderOn()) buttons.child(button(ctx, "show", "plot-show", Material.GLOWSTONE_DUST, actions, true));
        if (d.teleport()) buttons.child(button(ctx, "teleport", "plot-teleport", Material.ENDER_PEARL, actions, true));
        return box.child(buttons);
    }

    static Panel members(PanelContext ctx, Members data, Actions actions) {
        Ui.ListView list = Ui.list("members-list").empty(ctx.text("panel.no-members")).selected(data.selected())
                .items(data.rows(), m -> Ui.listItem(m.key(), m.name()).icon(Ui.item(Material.PLAYER_HEAD)))
                .onSelect((a, id) -> change(a, actions, "select-member", id));
        list.grow(2);
        Ui.Box detail = Ui.col(); detail.grow(3);
        Member chosen = data.rows().stream().filter(m -> m.key().equals(data.selected())).findFirst().orElse(null);
        if (chosen != null) {
            detail.child(Ui.heading(chosen.name()));
            detail.child(Ui.button("remove").label(ctx.text("panel.remove-member")).icon(Ui.item(Material.BARRIER)).danger()
                    .disabled(!chosen.removable()).confirm(ctx.text("panel.remove-member"),
                            ctx.text("panel.remove-confirm", "player", chosen.name(), "name", data.plot()))
                    .onClick(a -> change(a, actions, "remove", chosen.key())));
        }
        return Panel.page(ctx.text("members-title", "name", data.plot())).subtitle(ctx.text("panel.members"))
                .icon(Ui.item(Material.PLAYER_HEAD)).size(Panel.Size.LARGE).child(Ui.row().gap(8).children(list, detail))
                .footer(button(ctx, "detail", "plots-back", Material.ARROW, actions, true),
                        page(ctx, "members-prev", data.page() - 1, data.pages(), "member-page", actions),
                        button(ctx, "add", "member-add", Material.WRITABLE_BOOK, actions, true).primary(),
                        page(ctx, "members-next", data.page() + 1, data.pages(), "member-page", actions));
    }
}
