package at.esoren.vystormestates;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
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
                  String resalePrice, String period, boolean renewOn, boolean membersOn, boolean rolesOn, boolean leaveOn, boolean borderOn,
                  boolean guestsOn, int guests, boolean transferOn, boolean greetingOn) {
        /** Before the greeting button (1.27.0): no greeting button. */
        Detail(String name, List<Component> lines, boolean manages, boolean rent, boolean renew, boolean resale, boolean offered, boolean teleport,
               int members, String price, String refund, String resalePrice, String period, boolean renewOn, boolean membersOn, boolean rolesOn,
               boolean leaveOn, boolean borderOn, boolean guestsOn, int guests, boolean transferOn) {
            this(name, lines, manages, rent, renew, resale, offered, teleport, members, price, refund, resalePrice, period, renewOn, membersOn, rolesOn, leaveOn, borderOn, guestsOn, guests, transferOn, false);
        }
        Detail(String name, List<Component> lines, boolean manages, boolean rent, boolean renew, boolean resale, boolean offered, boolean teleport,
               int members, String price, String refund, String resalePrice, String period, boolean renewOn, boolean membersOn, boolean rolesOn,
               boolean leaveOn, boolean borderOn, boolean guestsOn, int guests) {
            this(name, lines, manages, rent, renew, resale, offered, teleport, members, price, refund, resalePrice, period, renewOn, membersOn, rolesOn, leaveOn, borderOn, guestsOn, guests, true);
        }
        /** Before the guests button (1.21.0): guests off. */
        Detail(String name, List<Component> lines, boolean manages, boolean rent, boolean renew, boolean resale, boolean offered, boolean teleport,
               int members, String price, String refund, String resalePrice, String period, boolean renewOn, boolean membersOn, boolean rolesOn,
               boolean leaveOn, boolean borderOn) {
            this(name, lines, manages, rent, renew, resale, offered, teleport, members, price, refund, resalePrice, period, renewOn, membersOn, rolesOn,
                    leaveOn, borderOn, false, 0);
        }
        /** Every button of a switched-on feature. */
        Detail(String name, List<Component> lines, boolean manages, boolean rent, boolean renew, boolean resale, boolean offered, boolean teleport,
               int members, String price, String refund, String resalePrice, String period) {
            this(name, lines, manages, rent, renew, resale, offered, teleport, members, price, refund, resalePrice, period, true, true, true, true, true, true, 0);
        }
    }
    record Overview(List<Row> rows, String selected, Detail detail, int count, int page, int pages, boolean market) {
        Overview(List<Row> rows, String selected, Detail detail, int count, int page, int pages) { this(rows, selected, detail, count, page, pages, true); }
    }
    record Member(String key, String name, boolean removable) {}
    record Members(String plot, List<Member> rows, String selected, int page, int pages) {}
    /** A guest of the guests menu (1.21.0): {@code key} is the UUID, {@code left} the time left as text. */
    record Guest(String key, String name, String left) {}
    /** {@code duration}: "1h" or "1d", the choice for the next "Add guest". */
    record Guests(String plot, List<Guest> rows, String duration, List<String> options) {
        Guests(String plot, List<Guest> rows, String duration) { this(plot, rows, duration, GUEST_DURATIONS); }
    }
    /** The two durations the guests menu offers; the command takes any duration up to guests.max-duration. */
    static final List<String> GUEST_DURATIONS = List.of("1h", "1d");
    static final String DURATION = "guest-duration";

    static String duration(Object value, List<String> options) {
        return options.contains(value == null ? "" : value) ? value.toString() : options.getFirst();
    }
    static String duration(Object value) { return value instanceof String s && GUEST_DURATIONS.contains(s) ? s : GUEST_DURATIONS.getFirst(); }

    /** What a panel button does for a player; server thread only. */
    @FunctionalInterface interface Actions {
        Result run(Player player, String action, Object value);

        /** Core's platform part that tells a refusal after a deferred action; the default part unless bound with {@link #on}. */
        default PlatformCompatInterface platform() { return PlatformCompatInterface.DEFAULT; }

        /** The same actions, telling refusals through the given platform part (the plugin's hub). */
        static Actions on(PlatformCompatInterface platform, Actions actions) {
            return new Actions() {
                @Override public Result run(Player player, String action, Object value) { return actions.run(player, action, value); }
                @Override public PlatformCompatInterface platform() { return platform; }
            };
        }
    }

    private final EstatesPlugin plugin;
    private final Map<UUID, String> selected = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Plot> targets = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Integer> pages = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, Integer> memberPages = java.util.Collections.synchronizedMap(new HashMap<>());
    private final Map<UUID, String> selectedMembers = java.util.Collections.synchronizedMap(new HashMap<>());

    PlotPanel(EstatesPlugin plugin) { this.plugin = plugin; }
    /** The hub's platform part; the default part when the plugin was built without Core (unit tests). */
    static PlatformCompatInterface platform(EstatesPlugin plugin) {
        var core = plugin.core();
        return core == null ? PlatformCompatInterface.DEFAULT : core.compat().platform();
    }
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

    /** The guests panel's chest: the plot remembered by {@link #target}. */
    void fallbackGuests(Player p) {
        Plot plot = targets.get(p.getUniqueId());
        if (!visible(p, plot) || !manages(p, plot)) PlotMenu.overviewChest(plugin, p);
        else PlotMenu.guestsChest(plugin, p, plot, GUEST_DURATIONS.getFirst());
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
        // 1.27.0: no heading and no subtitle that repeat the page title "Plot NAME"
        return Panel.page(ctx.text("plot-title", "name", plot.name))
                .icon(Ui.item(Material.OAK_DOOR)).size(Panel.Size.MEDIUM)
                .child(detail(ctx, data, actions, false))
                .footer(button(ctx, "back", "plots-back", Material.ARROW, actions, true));
    }

    Panel renderMembers(PanelContext ctx) {
        Player p = ctx.player(); Plot plot = targets.get(p.getUniqueId());
        if (!access(p) || !visible(p, plot) || !manages(p, plot)) return unavailable(ctx);
        List<UUID> all = List.copyOf(plot.members).stream().sorted().toList();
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

    Panel renderGuests(PanelContext ctx) {
        Player p = ctx.player(); Plot plot = targets.get(p.getUniqueId());
        if (!access(p) || !visible(p, plot) || !plugin.mayManageGuests(p, plot)) return unavailable(ctx);
        String duration = duration(ctx.session() == null ? null : ctx.session().get(DURATION), plugin.guestDurations());
        Guests data = new Guests(plot.name, guestRows(plugin, plot, System.currentTimeMillis()), duration, plugin.guestDurations());
        return guests(ctx, data, (viewer, op, value) -> {
            if (!access(viewer) || !visible(viewer, plot) || !plugin.mayManageGuests(viewer, plot)) return denied(viewer);
            if (op.equals("remove-guest")) {
                UUID id;
                try { id = UUID.fromString((String) value); } catch (RuntimeException bad) { return denied(viewer); }
                if (!plot.guests.containsKey(id)) return denied(viewer);
                String name = Bukkit.getOfflinePlayer(id).getName();
                plugin.guestChange(viewer, plot, id, name == null ? id.toString().substring(0, 8) : name, "off");
                return Result.ok();
            }
            return act(viewer, plot, op, value);
        }, a -> addGuest(a, plot));
    }

    /** "Add guest": Core's player picker (Core 0.71.0), else the typed name; both come back to this panel. */
    private Result addGuest(PanelAction a, Plot plot) {
        Player p = a.player();
        if (!access(p) || !visible(p, plot) || !plugin.mayManageGuests(p, plot)) return denied(p);
        String duration = duration(a.session().get(DURATION), plugin.guestDurations());
        if (Vystorm.vystorm_core.CoreApi.has("player-picker")) {
            try { return EstatesPicks.guest(plugin, a, plot, duration); }
            catch (LinkageError olderCore) { plugin.getLogger().fine("Player picker not available: " + olderCore); }
        }
        a.closeAndThen(next -> plugin.promptGuest(next, plot, duration));
        return Result.ok();
    }

    /** Active guests of a plot, by name. */
    static List<Guest> guestRows(EstatesPlugin plugin, Plot plot, long now) {
        List<Guest> rows = new java.util.ArrayList<>();
        plot.guests.forEach((id, end) -> {
            if (end <= now) return;
            String name = Bukkit.getOfflinePlayer(id).getName();
            rows.add(new Guest(id.toString(), name == null ? id.toString().substring(0, 8) : name, Durations.format(Math.max(60_000L, end - now))));
        });
        rows.sort(java.util.Comparator.comparing(g -> g.name().toLowerCase(java.util.Locale.ROOT)));
        return rows;
    }

    private Detail detail(Player p, Plot plot) {
        String lore = !manages(p, plot) ? "plots-lore-member" : plot.mode == Plot.Mode.RENT ? "plots-lore-rent" : "plots-lore-buy";
        return new Detail(plot.name, plugin.lang().lines(p, lore, PlotMenu.placeholders(plugin, p, plot)), manages(p, plot),
                plot.mode == Plot.Mode.RENT, plot.autoRenew, plugin.resaleAllowed(p, plot), plot.forResale(),
                p.hasPermission("vystormestates.teleport") && EstatesPlugin.enabled(plugin, Feature.TELEPORT), plot.members.size(), plugin.money(plot.price),
                plugin.money(plugin.leaveRefund(plot)), plugin.money(plot.resalePrice), Durations.format(plot.period),
                EstatesPlugin.enabled(plugin, Feature.AUTO_RENEW), EstatesPlugin.enabled(plugin, Feature.MEMBERS), EstatesPlugin.enabled(plugin, Feature.ROLES),
                EstatesPlugin.enabled(plugin, Feature.LEAVE), EstatesPlugin.enabled(plugin, Feature.BORDER),
                EstatesPlugin.enabled(plugin, Feature.GUESTS), guestRows(plugin, plot, System.currentTimeMillis()).size(), EstatesPlugin.enabled(plugin, Feature.TRANSFER),
                manages(p, plot) && plugin.greetingButton(p, plot));
    }

    /** Re-check identity, permissions and current ownership even after closeAndThen's deferred callback. */
    Actions actions(Plot plot) {
        double price = plot == null ? 0 : plot.price;
        long period = plot == null ? 0 : plot.period;
        UUID owner = plot == null ? null : plot.owner;
        return Actions.on(platform(plugin), (p, op, value) -> {
            if (op.equals("extend") && (plot == null || plot.price != price || plot.period != period || !java.util.Objects.equals(owner, plot.owner)))
                return Result.error(plugin.lang().plain(p, "market-gone", "name", plot == null ? "" : plot.name));
            return act(p, plot, op, value);
        });
    }

    Result act(Player p, Plot plot, String op, Object value) {
        if (!access(p) || !p.isOnline()) return denied(p);
        if (op.equals("hub")) { EstatesPlugin.command(plugin, p, "vmenu"); return Result.ok(); }
        if (op.equals("market")) { if (!EstatesPlugin.enabled(plugin, Feature.MARKET)) return denied(p); MarketMenu.open(plugin, p); return Result.ok(); }
        if (op.equals("back")) { PlotMenu.overview(plugin, p); return Result.ok(); }
        if (!visible(p, plot)) return denied(p);
        if (op.equals("show")) { if (!EstatesPlugin.enabled(plugin, Feature.BORDER)) return denied(p); plugin.showBorder(p, plot); return Result.ok(); }
        if (op.equals("teleport")) {
            if (!p.hasPermission("vystormestates.teleport") || !EstatesPlugin.enabled(plugin, Feature.TELEPORT)) return denied(p);
            MarketMenu.teleport(plugin, p, plot); return Result.ok();
        }
        if (op.equals("resign") && plot.members.contains(p.getUniqueId())) { plugin.confirmResign(p, plot); return Result.ok(); }
        if (!manages(p, plot)) return denied(p);
        switch (op) {
            case "members" -> PlotMenu.members(plugin, p, plot);
            case "guests" -> PlotMenu.guests(plugin, p, plot, GUEST_DURATIONS.getFirst());
            case "detail" -> PlotMenu.detail(plugin, p, plot);
            case "add" -> plugin.promptMember(p, plot);
            case "transfer" -> plugin.pickManagerTarget(p, plot, true);
            case "roles" -> plugin.roleMenu(p, plot);
            case "greeting" -> plugin.promptGreeting(p, plot);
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
            if (!result.success()) actions.platform().sendMessage(p, Component.text(result.message()));
        });
        return Result.ok();
    }
    static Ui.Button button(PanelContext ctx, String id, String key, Material icon, Actions actions, boolean handoff) {
        return Ui.button(id).label(ctx.text(key)).icon(Ui.item(icon)).onClick(a -> handoff
                ? handoff(a, actions, id, null) : change(a, actions, id, null));
    }
    static Ui.Button page(PanelContext ctx, String id, int next, int pages, String op, Actions actions) {
        return Ui.button(id).label(ctx.text(id.endsWith("prev") ? "market-prev" : "market-next",
                "page", Math.max(1, Math.min(Math.max(1, pages), next + 1)), "pages", Math.max(1, pages))).icon(Ui.item(Material.ARROW)).ghost().disabled(next < 0 || next >= pages)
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
                .icon(Ui.item(Material.OAK_DOOR)).size(Panel.Size.LARGE).child(Ui.tabs("plot-navigation").select("plots").tab("plots", ctx.text("vmenu-plots"), Ui.row().gap(8).children(list, right))
                        .lazyTab("hub", ctx.text("tab-hub")).onTab((a, id) -> id.equals("hub") ? handoff(a, actions, "hub", null) : Result.ok()))
                .footer(page(ctx, "plots-prev", data.page() - 1, data.pages(), "page", actions),
                        page(ctx, "plots-next", data.page() + 1, data.pages(), "page", actions));
        if (data.market()) panel.footer(button(ctx, "market", "plots-market", Material.MAP, actions, true).primary());
        return panel;
    }

    static Ui.Box detail(PanelContext ctx, Detail d, Actions actions) { return detail(ctx, d, actions, true); }

    /**
     * The plot part: lines, price and members, then the buttons, the everyday ones first (1.27.0: extend, teleport,
     * border, members, guests, roles, greeting, resale, transfer, give up last). {@code heading}: false where the page
     * title already names the plot.
     */
    static Ui.Box detail(PanelContext ctx, Detail d, Actions actions, boolean heading) {
        Ui.Box box = Ui.col().gap(6).scrollY(150);
        if (heading) box.child(Ui.heading(ctx.text("plot-title", "name", d.name())).level(2));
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
        }
        if (d.teleport()) buttons.child(button(ctx, "teleport", "plot-teleport", Material.ENDER_PEARL, actions, true));
        if (d.borderOn()) buttons.child(button(ctx, "show", "plot-show", Material.GLOWSTONE_DUST, actions, true));
        if (d.manages()) {
            if (d.membersOn()) buttons.child(button(ctx, "members", "member-prompt-title", Material.PLAYER_HEAD, actions, true)
                    .label(ctx.text("plot-members", "members", d.members())));
            if (d.guestsOn()) buttons.child(button(ctx, "guests", "guests-title-menu", Material.CLOCK, actions, true)
                    .label(ctx.text("plot-guests", "count", d.guests())));
            if (d.rolesOn()) buttons.child(button(ctx, "roles", "roles-title", Material.IRON_DOOR, actions, true));
            if (d.greetingOn()) buttons.child(button(ctx, "greeting", "plot-greeting", Material.PAPER, actions, true));
            if (d.resale()) buttons.child(d.offered()
                    ? button(ctx, "withdraw", "plot-resale", Material.GOLD_INGOT, actions, false)
                        .label(ctx.text("plot-resale-stop", "resale", d.resalePrice()))
                    : button(ctx, "resale", "plot-resale", Material.GOLD_NUGGET, actions, true));
            if (d.transferOn()) buttons.child(button(ctx, "transfer", "qol-transfer", Material.NAME_TAG, actions, true));
            if (d.leaveOn()) buttons.child(button(ctx, "leave", d.rent() ? "plot-leave" : "plot-sell", Material.BARRIER, actions, true).danger());
        } else if (d.membersOn()) buttons.child(button(ctx, "resign", "qol-resign", Material.BARRIER, actions, true));
        return box.child(buttons);
    }

    /**
     * The guests of a plot (1.21.0): the duration for the next guest (1 hour or 1 day), "Add guest", and every active
     * guest with the time left; a click removes (with a confirm). {@code add} starts the player pick.
     */
    static Panel guests(PanelContext ctx, Guests data, Actions actions, Ui.Click add) {
        Ui.Section adding = listLayout(Ui.section(ctx.text("guests-add-section")));
        Ui.Select duration = Ui.select(DURATION, ctx.text("guest-duration-label")).value(data.duration())
                .onChange((a, value) -> {
                    // Core has checked the value against the options it sent
                    a.session().put(DURATION, duration(value, data.options()));
                    a.refresh();
                    return Result.ok();
                });
        for (String option : data.options()) duration.option(option, GUEST_DURATIONS.contains(option) ? ctx.text("guest-duration-" + option) : option);
        adding.child(duration);
        adding.child(Ui.button("add-guest").label(ctx.text("guest-add")).icon(Ui.item(Material.CLOCK)).primary()
                .tooltip(ctx.text("guest-add-hint", "duration", GUEST_DURATIONS.contains(data.duration()) ? ctx.text("guest-duration-" + data.duration()) : data.duration())).onClick(add));
        Ui.Section list = listLayout(Ui.section(ctx.text("guests-list", "count", data.rows().size())));
        if (data.rows().isEmpty()) list.child(Ui.text(ctx.text("guests-none")).style(Ui.TextStyle.MUTED));
        for (Guest guest : data.rows()) {
            list.child(Ui.button("guest-" + guest.key()).label(guest.name()).icon(Ui.item(Material.PLAYER_HEAD)).danger()
                    .tooltip(ctx.text("guest-left", "left", guest.left()))
                    .confirm(ctx.text("guest-remove-title"), ctx.text("guest-remove-confirm", "player", guest.name(), "name", data.plot()))
                    .onClick(a -> change(a, actions, "remove-guest", guest.key())));
        }
        return Panel.page(ctx.text("guests-title-plot", "name", data.plot())).icon(Ui.item(Material.CLOCK)).size(Panel.Size.MEDIUM)
                .child(adding).child(list)
                .footer(button(ctx, "detail", "plots-back", Material.ARROW, actions, true));
    }

    /** The list layout of Vystorm Screens exists since Core 0.66.0; an older Core shows a normal section. */
    static Ui.Section listLayout(Ui.Section section) {
        return Vystorm.vystorm_core.CoreApi.has("panel-list-layout") ? section.list() : section;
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
        return Panel.page(ctx.text("members-title", "name", data.plot()))
                .icon(Ui.item(Material.PLAYER_HEAD)).size(Panel.Size.LARGE).child(Ui.row().gap(8).children(list, detail))
                .footer(button(ctx, "detail", "plots-back", Material.ARROW, actions, true),
                        page(ctx, "members-prev", data.page() - 1, data.pages(), "member-page", actions),
                        button(ctx, "add", "member-add", Material.WRITABLE_BOOK, actions, true).primary(),
                        page(ctx, "members-next", data.page() + 1, data.pages(), "member-page", actions));
    }
}
