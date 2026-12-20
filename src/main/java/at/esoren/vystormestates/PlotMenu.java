package at.esoren.vystormestates;

import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * {@code /estates menu} (also bare {@code /estates} and the Core main menu): the player's own plots and the plots they
 * are a member of. A plot opens a page with buttons for everything an owner otherwise types: extend, auto-renew,
 * members, border, teleport, resale and leave/sell. Every button runs the same code as the matching command, so
 * permissions, prices and limits are checked there.
 */
final class PlotMenu implements InventoryHolder {
    private final Map<Integer, Consumer<Player>> actions = new HashMap<>();
    private Inventory inventory;

    @Override
    public Inventory getInventory() { return inventory; }

    /** Plots the player owns (first) or is a member of, each group sorted by name. */
    static List<Plot> plotsOf(Collection<Plot> plots, UUID player) { return plotsOf(plots, player, true); }

    /** {@code withMemberships = false} (members.enabled off): only the plots the player owns. */
    static List<Plot> plotsOf(Collection<Plot> plots, UUID player, boolean withMemberships) {
        List<Plot> mine = new ArrayList<>();
        for (Plot plot : plots) if (player.equals(plot.owner) || withMemberships && plot.owned() && plot.members.contains(player)) mine.add(plot);
        mine.sort(Comparator.comparing((Plot plot) -> !player.equals(plot.owner)).thenComparing(plot -> plot.name));
        return mine;
    }

    /** The player may use the owner buttons: owner, or bypass on an owned plot (same rule as the owner commands). */
    static boolean manages(Plot plot, UUID player, boolean bypass) {
        return plot.owned() && (player.equals(plot.owner) || bypass);
    }

    private static PlotMenu open(EstatesPlugin plugin, Player player, int size, String titleKey, Object... placeholders) {
        PlotMenu holder = new PlotMenu();
        holder.inventory = plugin.core().compat().platform().createInventory(holder, size, plugin.lang().component(player, titleKey, placeholders));
        return holder;
    }

    private static ItemStack item(Vystorm.vystorm_core.compat.PlatformCompatInterface platform, Lang lang, Player player, Material material, String nameKey, String loreKey, Object... placeholders) {
        ItemStack item = new ItemStack(material);
        platform.editMeta(item, meta -> {
            platform.displayName(meta, lang.component(player, nameKey, placeholders).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            if (loreKey != null) platform.lore(meta, lang.lines(player, loreKey, placeholders).stream()
                    .map(line -> line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)).toList());
        });
        return item;
    }

    private void put(int slot, ItemStack item, Consumer<Player> action) {
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
    }

    // ------------------------------------------------------------------ pages

    /** All plots of the player; click one to manage it. */
    static void overview(EstatesPlugin plugin, Player player) {
        if (plugin.openPlotPanel(player, null, false)) return;
        overviewChest(plugin, player);
    }

    static void overviewChest(EstatesPlugin plugin, Player player) {
        overview(plugin, player, 0);
    }

    private static void overview(EstatesPlugin plugin, Player player, int requestedPage) {
        var platform = plugin.core().compat().platform();
        Lang lang = plugin.lang();
        List<Plot> mine = plotsOf(plugin.plotList(), player.getUniqueId(), EstatesPlugin.enabled(plugin, Feature.MEMBERS));
        int pages = Market.pages(mine.size(), 45), page = Math.clamp(requestedPage, 0, pages - 1);
        int size = Math.clamp((Math.min(45, mine.size()) + 8) / 9 * 9 + 9, 18, 54);
        PlotMenu menu = open(plugin, player, size, "plots-title", "count", Integer.toString(mine.size()));
        int slot = 0;
        for (Plot plot : Market.page(mine, page, 45)) {
            boolean own = player.getUniqueId().equals(plot.owner);
            Material icon = !own ? Material.OAK_DOOR : plot.mode == Plot.Mode.RENT ? Material.OAK_SIGN : Material.EMERALD;
            String lore = !own ? "plots-lore-member" : plot.mode == Plot.Mode.RENT ? "plots-lore-rent" : "plots-lore-buy";
            ItemStack item = item(platform, lang, player, icon, "plots-name", lore, placeholders(plugin, player, plot));
            platform.editMeta(item, meta -> {
                List<net.kyori.adventure.text.Component> lines = new ArrayList<>(platform.lore(meta) == null ? List.of() : platform.lore(meta));
                lang.lines(player, "plots-click").forEach(line -> lines.add(line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)));
                platform.lore(meta, lines);
            });
            menu.put(slot++, item, viewer -> detail(plugin, viewer, plot));
        }
        menu.put(size - 4, item(platform, lang, player, Material.COMPASS, "qol-hub", null), viewer -> EstatesPlugin.command(plugin, viewer, "vmenu"));
        if (mine.isEmpty()) menu.put(4, item(platform, lang, player, Material.PAPER, "plots-none", "plots-none-lore"), null);
        if (EstatesPlugin.enabled(plugin, Feature.MARKET))
            menu.put(size - 5, item(platform, lang, player, Material.MAP, "plots-market", "plots-market-lore"), viewer -> EstatesPlugin.command(plugin, viewer, "estates market"));
        if (page > 0) menu.put(size - 9, item(platform, lang, player, Material.ARROW, "market-prev", null,
                "page", Integer.toString(page), "pages", Integer.toString(pages)), viewer -> overview(plugin, viewer, page - 1));
        if (page + 1 < pages) menu.put(size - 1, item(platform, lang, player, Material.ARROW, "market-next", null,
                "page", Integer.toString(page + 2), "pages", Integer.toString(pages)), viewer -> overview(plugin, viewer, page + 1));
        player.openInventory(menu.inventory);
    }

    /** Buttons for one plot. Members only get the info, border and teleport. */
    static void detail(EstatesPlugin plugin, Player player, Plot plot) {
        if (plugin.openPlotPanel(player, plot, false)) return;
        detailChest(plugin, player, plot);
    }

    static void detailChest(EstatesPlugin plugin, Player player, Plot plot) {
        var platform = plugin.core().compat().platform();
        boolean manages = manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"));
        if (plugin.plotNamed(plot.name) != plot || !manages && !(EstatesPlugin.enabled(plugin, Feature.MEMBERS) && plot.members.contains(player.getUniqueId()))) { overview(plugin, player); return; }
        Lang lang = plugin.lang();
        Object[] values = placeholders(plugin, player, plot);
        PlotMenu menu = open(plugin, player, 27, "plot-title", "name", plot.name);
        String name = plot.name;
        menu.put(4, item(platform, lang, player, plot.mode == Plot.Mode.RENT ? Material.OAK_SIGN : Material.EMERALD, "plots-name",
                plot.mode == Plot.Mode.RENT ? "plots-lore-rent" : "plots-lore-buy", values), null);
        if (manages && plot.mode == Plot.Mode.RENT) {
            menu.put(10, item(platform, lang, player, Material.CLOCK, "plot-extend", "plot-extend-lore", values),
                    viewer -> { plugin.ownerAction(viewer, "extend", name); detail(plugin, viewer, plot); });
            if (EstatesPlugin.enabled(plugin, Feature.AUTO_RENEW))
                menu.put(11, item(platform, lang, player, plot.autoRenew ? Material.LIME_DYE : Material.GRAY_DYE, plot.autoRenew ? "plot-renew-on" : "plot-renew-off", "plot-renew-lore", values),
                        viewer -> { plugin.ownerAction(viewer, "autorenew", name); detail(plugin, viewer, plot); });
        }
        if (manages && EstatesPlugin.enabled(plugin, Feature.MEMBERS))
            menu.put(12, item(platform, lang, player, Material.PLAYER_HEAD, "plot-members", "plot-members-lore", values), viewer -> members(plugin, viewer, plot));
        if (manages && EstatesPlugin.enabled(plugin, Feature.GUESTS))
            menu.put(20, item(platform, lang, player, Material.CLOCK, "plot-guests", "plot-guests-lore",
                    "count", Integer.toString(PlotPanel.guestRows(plugin, plot, System.currentTimeMillis()).size())),
                    viewer -> guests(plugin, viewer, plot, PlotPanel.GUEST_DURATIONS.getFirst()));
        if (manages && EstatesPlugin.enabled(plugin, Feature.ROLES)) menu.put(21, item(platform, lang, player, Material.IRON_DOOR, "roles-title", "qol-player"),
                viewer -> { viewer.closeInventory(); plugin.roleMenu(viewer, plot); });
        if (EstatesPlugin.enabled(plugin, Feature.BORDER))
            menu.put(13, item(platform, lang, player, Material.GLOWSTONE_DUST, "plot-show", "plot-show-lore", values), viewer -> { viewer.closeInventory(); plugin.showBorder(viewer, plot); });
        if (player.hasPermission("vystormestates.teleport") && EstatesPlugin.enabled(plugin, Feature.TELEPORT))
            menu.put(14, item(platform, lang, player, Material.ENDER_PEARL, "plot-teleport", "plot-teleport-lore", values), viewer -> {
                viewer.closeInventory();
                if (!viewer.hasPermission("vystormestates.teleport")) { lang.send(viewer, "denied"); return; }
                MarketMenu.teleport(plugin, viewer, plot);
            });
        if (!manages) menu.put(16, item(platform, lang, player, Material.BARRIER, "qol-resign", null),
                viewer -> plugin.confirmResign(viewer, plot));
        if (manages && plugin.greetingButton(player, plot)) menu.put(24, item(platform, lang, player, Material.PAPER, "plot-greeting", "plot-greeting-lore", values),
                viewer -> { viewer.closeInventory(); plugin.promptGreeting(viewer, plot); });
        if (manages && EstatesPlugin.enabled(plugin, Feature.TRANSFER)) menu.put(23, item(platform, lang, player, Material.NAME_TAG, "qol-transfer", null),
                viewer -> plugin.pickManagerTarget(viewer, plot, true));
        if (manages && plugin.resaleAllowed(player, plot)) {
            if (plot.forResale())
                menu.put(15, item(platform, lang, player, Material.GOLD_INGOT, "plot-resale-stop", "plot-resale-stop-lore", values),
                        viewer -> { plugin.ownerAction(viewer, "resell", "off", name); detail(plugin, viewer, plot); });
            else
                menu.put(15, item(platform, lang, player, Material.GOLD_NUGGET, "plot-resale", "plot-resale-lore", values),
                        viewer -> { viewer.closeInventory(); plugin.promptResale(viewer, plot); });
        }
        if (manages && EstatesPlugin.enabled(plugin, Feature.LEAVE))
            menu.put(16, item(platform, lang, player, Material.BARRIER, plot.mode == Plot.Mode.RENT ? "plot-leave" : "plot-sell", "plot-leave-lore", values),
                    viewer -> { viewer.closeInventory(); plugin.confirmLeave(viewer, plot); });
        menu.put(22, item(platform, lang, player, Material.ARROW, "plots-back", null), viewer -> overview(plugin, viewer));
        player.openInventory(menu.inventory);
    }

    static void alerts(EstatesPlugin plugin, Player player, String query, int requestedPage) {
        if (!player.hasPermission("vystormestates.use") || !EstatesPlugin.enabled(plugin, Feature.ALERTS)) return;
        var platform = plugin.core().compat().platform();
        Lang lang = plugin.lang();
        var preferences = plugin.alertSettings(player);
        List<String> matches = plugin.plotNames().stream()
                .filter(name -> name.toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT))).sorted().toList();
        int pages = Market.pages(matches.size(), 45), page = Math.clamp(requestedPage, 0, pages - 1);
        PlotMenu menu = open(plugin, player, 54, "qol-alerts");
        int slot = 0;
        for (String name : Market.page(matches, page, 45)) {
            boolean on = preferences.plots.contains(name.toLowerCase(java.util.Locale.ROOT));
            menu.put(slot++, item(platform, lang, player, on ? Material.LIME_DYE : Material.GRAY_DYE, "qol-toggle", null,
                    "label", name, "state", lang.plain(player, on ? "plots-yes" : "plots-no")), viewer -> {
                plugin.alertsCommand(viewer, "watch", name);
                alerts(plugin, viewer, query, page);
            });
        }
        menu.put(45, item(platform, lang, player, Material.ARROW, "plots-back", null), viewer -> MarketMenu.open(plugin, viewer));
        if (page > 0) menu.put(46, item(platform, lang, player, Material.ARROW, "market-prev", null, "page", page, "pages", pages),
                viewer -> alerts(plugin, viewer, query, page - 1));
        menu.put(48, item(platform, lang, player, Material.COMPASS, "qol-search", null), viewer ->
                plugin.dialogs().prompt(plugin.owner(), viewer, lang.ref("qol-alerts"), lang.ref("qol-search"), query,
                        text -> alerts(plugin, viewer, text.trim(), 0), () -> alerts(plugin, viewer, query, page), Player::isOnline));
        menu.put(49, item(platform, lang, player, Material.GOLD_INGOT, "qol-ceiling", null,
                "price", preferences.maxPrice > 0 ? plugin.money(preferences.maxPrice) : lang.plain(player, "plots-no")), viewer ->
                plugin.dialogs().prompt(plugin.owner(), viewer, lang.ref("qol-alerts"), lang.ref("panel.price"), "", text -> {
                    plugin.alertsCommand(viewer, "price", text.trim());
                    alerts(plugin, viewer, query, page);
                }, () -> alerts(plugin, viewer, query, page), Player::isOnline));
        menu.put(50, item(platform, lang, player, Material.BARRIER, "qol-clear", null), viewer -> {
            plugin.alertsCommand(viewer, "price", "off");
            alerts(plugin, viewer, query, page);
        });
        if (page + 1 < pages) menu.put(53, item(platform, lang, player, Material.ARROW, "market-next", null, "page", page + 2, "pages", pages),
                viewer -> alerts(plugin, viewer, query, page + 1));
        player.openInventory(menu.inventory);
    }

    static void roles(EstatesPlugin plugin, Player player, Plot plot, String name) {
        if (!plugin.canManage(player, plot, Feature.ROLES)) return;
        OfflinePlayer target = plugin.core().compat().platform().getOfflinePlayerIfCached(name);
        Lang lang = plugin.lang();
        if (target == null) { lang.send(player, "unknown-player", "player", name); return; }
        var platform = plugin.core().compat().platform();
        PlotMenu menu = open(plugin, player, 18, "qol-rights", "player", name, "name", plot.name);
        int slot = 2;
        for (Plot.Role role : Plot.Role.values()) {
            String id = role.name().toLowerCase(java.util.Locale.ROOT);
            boolean on = plot.roles.getOrDefault(target.getUniqueId(), java.util.Set.of()).contains(role);
            menu.put(slot++, item(platform, lang, player, on ? Material.LIME_DYE : Material.GRAY_DYE, "qol-toggle", null,
                    "label", lang.plain(player, "roles-" + id), "state", lang.plain(player, on ? "plots-yes" : "plots-no")), viewer -> {
                if (!plugin.canManage(viewer, plot, Feature.ROLES)) return;
                plugin.role(viewer, new String[]{"role", name, id, on ? "off" : "on", plot.name});
                roles(plugin, viewer, plot, name);
            });
        }
        menu.put(13, item(platform, lang, player, Material.ARROW, "plots-back", null), viewer -> detail(plugin, viewer, plot));
        player.openInventory(menu.inventory);
    }

    /** Members of a plot as heads; click removes, the book adds one by name. */
    static void members(EstatesPlugin plugin, Player player, Plot plot) {
        if (!EstatesPlugin.enabled(plugin, Feature.MEMBERS)) { plugin.lang().send(player, "feature-off"); return; }
        if (plugin.openPlotPanel(player, plot, true)) return;
        membersChest(plugin, player, plot);
    }

    static void membersChest(EstatesPlugin plugin, Player player, Plot plot) {
        members(plugin, player, plot, 0);
    }

    private static void members(EstatesPlugin plugin, Player player, Plot plot, int requestedPage) {
        if (!EstatesPlugin.enabled(plugin, Feature.MEMBERS)) { plugin.lang().send(player, "feature-off"); return; }
        var platform = plugin.core().compat().platform();
        if (plugin.plotNamed(plot.name) != plot || !manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) { overview(plugin, player); return; }
        Lang lang = plugin.lang();
        PlotMenu menu = open(plugin, player, 54, "members-title", "name", plot.name);
        List<UUID> members = List.copyOf(plot.members);
        int pages = Market.pages(members.size(), 45), page = Math.clamp(requestedPage, 0, pages - 1);
        int slot = 0;
        for (UUID id : Market.page(members, page, 45)) {
            OfflinePlayer member = Bukkit.getOfflinePlayer(id);
            String memberName = member.getName() == null ? id.toString().substring(0, 8) : member.getName();
            ItemStack head = item(platform, lang, player, Material.PLAYER_HEAD, "member-name", "member-lore", "player", memberName, "name", plot.name);
            platform.editMeta(head, SkullMeta.class, meta -> meta.setOwningPlayer(member));
            menu.put(slot++, head, member.getName() == null ? null : viewer -> { plugin.ownerAction(viewer, "remove", memberName, plot.name); members(plugin, viewer, plot, page); });
        }
        menu.put(49, item(platform, lang, player, Material.WRITABLE_BOOK, "member-add", "member-add-lore", "name", plot.name),
                viewer -> { viewer.closeInventory(); plugin.promptMember(viewer, plot); });
        menu.put(45, item(platform, lang, player, Material.ARROW, "plots-back", null), viewer -> detail(plugin, viewer, plot));
        if (page > 0) menu.put(46, item(platform, lang, player, Material.ARROW, "market-prev", null,
                "page", Integer.toString(page), "pages", Integer.toString(pages)), viewer -> members(plugin, viewer, plot, page - 1));
        if (page + 1 < pages) menu.put(53, item(platform, lang, player, Material.ARROW, "market-next", null,
                "page", Integer.toString(page + 2), "pages", Integer.toString(pages)), viewer -> members(plugin, viewer, plot, page + 1));
        player.openInventory(menu.inventory);
    }

    /** Guests of a plot (1.21.0): the screen when it can open, else the chest. */
    static void guests(EstatesPlugin plugin, Player player, Plot plot, String duration) {
        if (!EstatesPlugin.enabled(plugin, Feature.GUESTS)) { plugin.lang().send(player, "feature-off"); return; }
        if (plugin.openGuestsPanel(player, plot)) return;
        guestsChest(plugin, player, plot, duration);
    }

    /**
     * Guests as heads with the time left; a click removes one. The clock switches the duration for the next guest
     * between 1 hour and 1 day, the book adds one (player picker on Core 0.71.0, else a typed name).
     */
    static void guestsChest(EstatesPlugin plugin, Player player, Plot plot, String duration) {
        guestsChest(plugin, player, plot, duration, 0);
    }

    static void guestsChest(EstatesPlugin plugin, Player player, Plot plot, String duration, int requestedPage) {
        if (!EstatesPlugin.enabled(plugin, Feature.GUESTS)) { plugin.lang().send(player, "feature-off"); return; }
        if (!plugin.mayManageGuests(player, plot)) { overview(plugin, player); return; }
        var platform = plugin.core().compat().platform();
        Lang lang = plugin.lang();
        List<String> options = plugin.guestDurations();
        String chosen = PlotPanel.duration(duration, options);
        String label = PlotPanel.GUEST_DURATIONS.contains(chosen) ? lang.plain(player, "guest-duration-" + chosen) : chosen;
        PlotMenu menu = open(plugin, player, 54, "guests-title-plot", "name", plot.name);
        int slot = 0;
        var rows = PlotPanel.guestRows(plugin, plot, System.currentTimeMillis());
        int pages = Market.pages(rows.size(), 45), page = Math.clamp(requestedPage, 0, pages - 1);
        for (PlotPanel.Guest guest : Market.page(rows, page, 45)) {
            UUID id = UUID.fromString(guest.key());
            Long deadline = plot.guests.get(id);
            ItemStack head = item(platform, lang, player, Material.PLAYER_HEAD, "member-name", "guest-chest-lore", "player", guest.name(), "left", guest.left());
            platform.editMeta(head, SkullMeta.class, meta -> meta.setOwningPlayer(Bukkit.getOfflinePlayer(id)));
            menu.put(slot++, head, viewer -> plugin.confirm(viewer, "guest-remove-title", "guest-remove-confirm", () -> {
                if (plugin.mayManageGuests(viewer, plot) && deadline != null && deadline.equals(plot.guests.get(id))) plugin.guestChange(viewer, plot, id, guest.name(), "off");
                guestsChest(plugin, viewer, plot, chosen, page);
            }, "player", guest.name(), "name", plot.name));
        }
        if (page > 0) menu.put(46, item(platform, lang, player, Material.ARROW, "market-prev", null, "page", page, "pages", pages),
                viewer -> guestsChest(plugin, viewer, plot, chosen, page - 1));
        if (page + 1 < pages) menu.put(53, item(platform, lang, player, Material.ARROW, "market-next", null, "page", page + 2, "pages", pages),
                viewer -> guestsChest(plugin, viewer, plot, chosen, page + 1));
        if (slot == 0) menu.put(22, item(platform, lang, player, Material.PAPER, "guests-none", null), null);
        String other = options.get((options.indexOf(chosen) + 1) % options.size());
        menu.put(47, item(platform, lang, player, Material.CLOCK, "guest-duration-chest", "guest-duration-chest-lore",
                "duration", label), viewer -> guestsChest(plugin, viewer, plot, other, page));
        menu.put(49, item(platform, lang, player, Material.WRITABLE_BOOK, "guest-add", "guest-add-lore",
                "duration", label), viewer -> {
            viewer.closeInventory();
            if (!plugin.mayManageGuests(viewer, plot)) { lang.send(viewer, "denied"); return; }
            if (Vystorm.vystorm_core.CoreApi.has("player-picker")) {
                try { EstatesPicks.guest(plugin, viewer, plot, chosen, page); return; }
                catch (LinkageError olderCore) { plugin.getLogger().fine("Player picker not available: " + olderCore); }
            }
            plugin.promptGuest(viewer, plot, chosen, () -> guestsChest(plugin, viewer, plot, chosen, page));
        });
        menu.put(45, item(platform, lang, player, Material.ARROW, "plots-back", null), viewer -> detail(plugin, viewer, plot));
        player.openInventory(menu.inventory);
    }

    static Object[] placeholders(EstatesPlugin plugin, Player player, Plot plot) {
        Lang lang = plugin.lang();
        return new Object[] {"name", plot.name, "owner", plot.ownerName == null ? "-" : plot.ownerName, "price", plugin.money(plot.price),
                "period", Durations.format(plot.period), "until", plot.until > 0 ? plugin.deadline(player, plot.until) : "-",
                "renew", lang.plain(player, plot.autoRenew ? "plots-yes" : "plots-no"), "members", Integer.toString(plot.members.size()),
                "resale", plot.forResale() ? plugin.money(plot.resalePrice) : lang.plain(player, "plots-no"),
                "refund", plugin.money(plugin.leaveRefund(plot)), "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxZ - plot.minZ + 1),
                "world", plot.world, "where", (plot.minX + plot.maxX) / 2 + " " + (plot.minZ + plot.maxZ) / 2};
    }

    static final class Clicks implements Listener {
        private final EstatesPlugin plugin;

        Clicks(EstatesPlugin plugin) { this.plugin = plugin; }

        @EventHandler
        public void onClick(InventoryClickEvent event) {
            if (!(event.getInventory().getHolder() instanceof PlotMenu menu)) return;
            event.setCancelled(true);
            if (event.getClickedInventory() != event.getInventory() || !(event.getWhoClicked() instanceof Player player)) return;
            Consumer<Player> action = menu.actions.get(event.getSlot());
            // after the click event: actions open other inventories or dialogs
            if (action != null) EstatesPlugin.nextTick(plugin, player, () -> { if (player.isOnline()) action.accept(player); });
        }

        @EventHandler
        public void onDrag(InventoryDragEvent event) {
            if (event.getInventory().getHolder() instanceof PlotMenu) event.setCancelled(true);
        }
    }
}
