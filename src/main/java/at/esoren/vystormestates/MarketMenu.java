package at.esoren.vystormestates;

import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * {@code /estates market} (also the plot menu button, the Core main menu and the chat button when walking into a
 * plot on offer): every free plot and every player offer with tabs (rent / buy / resale / all), world, price and
 * size filters, five sort orders and pages. A plot opens a detail page to rent or buy right there (same checks and
 * money flow as the sign), show its border or go to its sign. Filtering and sorting live in {@link Market}.
 */
final class MarketMenu implements InventoryHolder {
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private Inventory inventory;

    @Override
    public Inventory getInventory() { return inventory; }

    private static ItemStack item(Vystorm.vystorm_core.compat.PlatformCompatInterface platform, Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        platform.editMeta(item, meta -> {
            platform.displayName(meta, name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            if (lore != null && !lore.isEmpty())
                platform.lore(meta, lore.stream().map(line -> line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)).toList());
        });
        return item;
    }

    private void put(int slot, ItemStack item, BiConsumer<Player, ClickType> action) {
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
    }

    private static boolean worldLoaded(String world) { return Bukkit.getWorld(world) != null; }

    private static Market.Origin origin(Player player) {
        Location at = player.getLocation();
        return new Market.Origin(at.getWorld().getName(), at.getX(), at.getZ());
    }

    // ------------------------------------------------------------------ overview

    static void open(EstatesPlugin plugin, Player player) { overview(plugin, player, plugin.marketState(player)); }

    static void overview(EstatesPlugin plugin, Player player, Market.State state) {
        if (!EstatesPlugin.enabled(plugin, Feature.MARKET)) { plugin.lang().send(player, "feature-off"); return; }
        plugin.rememberMarket(player, state);
        if (plugin.openMarketPanel(player, null, state)) return;
        overviewChest(plugin, player, state);
    }

    static void overviewChest(EstatesPlugin plugin, Player player, Market.State state) {
        if (!EstatesPlugin.enabled(plugin, Feature.MARKET)) { plugin.lang().send(player, "feature-off"); return; }
        var platform = plugin.core().compat().platform();
        Lang lang = plugin.lang();
        Market.Settings settings = plugin.marketSettings();
        List<String> worlds = Market.worlds(plugin.plotList(), settings, MarketMenu::worldLoaded);
        if (state.world != null && !worlds.contains(state.world)) state.world = null;
        if (state.price >= settings.priceRanges()) state.price = 0;
        List<Plot> offers = Market.offers(plugin.plotList(), settings, state, origin(player), MarketMenu::worldLoaded);
        int capacity = settings.pageSize();
        boolean fullChest = capacity > 36;
        int pages = Market.pages(offers.size(), capacity);
        state.page = Math.clamp(state.page, 0, pages - 1);
        int rows = (capacity + 8) / 9;
        int size = rows * 9 + (fullChest ? 9 : 18), bar = rows * 9;
        MarketMenu menu = new MarketMenu();
        menu.inventory = platform.createInventory(menu, size, lang.component(player, "market-title", "count", Integer.toString(offers.size()),
                "page", Integer.toString(state.page + 1), "pages", Integer.toString(pages)));
        int slot = 0;
        for (Plot plot : Market.page(offers, state.page, capacity)) {
            List<Component> lore = describe(plugin, player, plot);
            lore.addAll(lang.lines(player, "market-line-click"));
            menu.put(slot++, item(platform, icon(plot), name(lang, player, plot), lore), (viewer, click) -> detail(plugin, viewer, plot, state.copy()));
        }
        if (offers.isEmpty()) menu.put(Math.min(4, settings.pageSize() - 1), item(platform, Material.PAPER, lang.component(player, "market-empty"), lang.lines(player, "market-empty-lore")), null);

        List<Component> cycleLore = lang.lines(player, "market-filter-lore");
        if (state.page > 0)
            menu.put(bar, item(platform, Material.ARROW, lang.component(player, "market-prev", "page", Integer.toString(state.page), "pages", Integer.toString(pages)), null),
                    (viewer, click) -> { state.page--; overview(plugin, viewer, state); });
        menu.put(bar + 1, item(platform, kindIcon(state.kind), lang.component(player, "market-filter-kind", "value", lang.plain(player, "market-kind-" + Market.key(state.kind))), cycleLore),
                (viewer, click) -> { state.kind = Market.cycle(Market.Kind.values(), state.kind, click.isRightClick()); state.page = 0; overview(plugin, viewer, state); });
        MarketMenu filters = menu;
        int filterStart = bar + 2;
        if (fullChest) {
            MarketMenu filterPage = new MarketMenu();
            filterPage.inventory = platform.createInventory(filterPage, 18, lang.component(player, "qol-filters"));
            filterPage.put(13, item(platform, Material.ARROW, lang.component(player, "plots-back"), null),
                    (viewer, click) -> overview(plugin, viewer, state));
            menu.put(bar + 2, item(platform, Material.HOPPER, lang.component(player, "qol-filters"), null),
                    (viewer, click) -> viewer.openInventory(filterPage.inventory));
            filters = filterPage;
            filterStart = 2;
        }
        filters.put(filterStart, item(platform, Material.COMPASS, lang.component(player, "market-filter-world", "value", state.world == null ? lang.plain(player, "market-world-all") : state.world), cycleLore),
                (viewer, click) -> { state.world = Market.cycleWorld(worlds, state.world, click.isRightClick()); state.page = 0; overview(plugin, viewer, state); });
        filters.put(filterStart + 1, item(platform, Material.GOLD_NUGGET, lang.component(player, "market-filter-price", "value", priceLabel(plugin, player, settings, state.price)), cycleLore),
                (viewer, click) -> { state.price = Math.floorMod(state.price + (click.isRightClick() ? -1 : 1), settings.priceRanges()); state.page = 0; overview(plugin, viewer, state); });
        List<Component> sizeLore = new ArrayList<>(lang.lines(player, "market-filter-size-lore", "small", Long.toString(settings.smallArea()), "large", Long.toString(settings.largeArea())));
        sizeLore.addAll(cycleLore);
        filters.put(filterStart + 2, item(platform, Material.OAK_FENCE, lang.component(player, "market-filter-size", "value", lang.plain(player, "market-size-" + Market.key(state.size))), sizeLore),
                (viewer, click) -> { state.size = Market.cycle(Market.SizeClass.values(), state.size, click.isRightClick()); state.page = 0; overview(plugin, viewer, state); });
        filters.put(filterStart + 3, item(platform, Material.HOPPER, lang.component(player, "market-filter-sort", "value", lang.plain(player, "market-sort-" + Market.key(state.sort))), cycleLore),
                (viewer, click) -> { state.sort = Market.cycle(Market.Sort.values(), state.sort, click.isRightClick()); state.page = 0; overview(plugin, viewer, state); });
        boolean filtered = state.sort != plugin.marketDefaultSort() || state.kind != Market.Kind.ALL || state.world != null || state.price != 0 || state.size != Market.SizeClass.ANY;
        if (filtered)
            menu.put(bar + 6, item(platform, Material.BARRIER, lang.component(player, "market-reset"), null),
                    (viewer, click) -> overview(plugin, viewer, new Market.State(plugin.marketDefaultSort())));
        if (plugin.plotMenuEnabled() && player.hasPermission("vystormestates.use"))
            menu.put(bar + 7, item(platform, Material.OAK_DOOR, lang.component(player, "market-my-plots"), null), (viewer, click) -> PlotMenu.overview(plugin, viewer));
        menu.put(bar + (fullChest ? 3 : 9), item(platform, Material.COMPASS, lang.component(player, "qol-hub"), null), (viewer, click) -> EstatesPlugin.command(plugin, viewer, "vmenu"));
        if (EstatesPlugin.enabled(plugin, Feature.ALERTS) && player.hasPermission("vystormestates.use"))
            menu.put(bar + (fullChest ? 4 : 13), item(platform, Material.BELL, lang.component(player, "qol-alerts"), null), (viewer, click) -> PlotMenu.alerts(plugin, viewer, "", 0));
        if (state.page < pages - 1)
            menu.put(bar + 8, item(platform, Material.ARROW, lang.component(player, "market-next", "page", Integer.toString(state.page + 2), "pages", Integer.toString(pages)), null),
                    (viewer, click) -> { state.page++; overview(plugin, viewer, state); });
        player.openInventory(menu.inventory);
    }

    private static Material kindIcon(Market.Kind kind) {
        return switch (kind) {
            case ALL -> Material.CHEST;
            case RENT -> Material.OAK_SIGN;
            case BUY -> Material.EMERALD;
            case RESALE -> Material.GOLD_INGOT;
        };
    }

    private static Material icon(Plot plot) { return plot.owned() ? Material.GOLD_INGOT : plot.mode == Plot.Mode.RENT ? Material.OAK_SIGN : Material.EMERALD; }

    private static String typeKey(Plot plot) { return plot.owned() ? "market-type-resale" : plot.mode == Plot.Mode.RENT ? "market-type-rent" : "market-type-buy"; }

    private static Component name(Lang lang, Player player, Plot plot) {
        return lang.component(player, "market-name", "name", plot.name, "type", lang.plain(player, typeKey(plot)));
    }

    static String priceLabel(EstatesPlugin plugin, Player player, Market.Settings settings, int range) {
        List<Double> steps = settings.priceSteps();
        Lang lang = plugin.lang();
        if (range <= 0 || range > steps.size() + 1) return lang.plain(player, "market-price-any");
        if (range == 1) return lang.plain(player, "market-price-up", "max", plugin.money(steps.getFirst()));
        if (range == steps.size() + 1) return lang.plain(player, "market-price-above", "min", plugin.money(steps.getLast()));
        return lang.plain(player, "market-price-between", "min", plugin.money(steps.get(range - 2)), "max", plugin.money(steps.get(range - 1)));
    }

    /** Lore of a plot on offer: price and terms, size, place and distance, members, snapshot, availability. */
    static List<Component> describe(EstatesPlugin plugin, Player player, Plot plot) { return describe(plugin, player, plot, false); }

    /** {@code detail}: for the offer detail screen, whose key-value rows already show price and blocks (1.27.0): the
     *  lines here then leave both out instead of saying them a second time. */
    static List<Component> describe(EstatesPlugin plugin, Player player, Plot plot, boolean detail) {
        Lang lang = plugin.lang();
        List<Component> lore = new ArrayList<>();
        String price = plugin.money(Market.askedPrice(plot)), period = Durations.format(plot.period);
        Auctions.Auction auction = plugin.marketAuction(plot);
        String k = detail ? "market-detail-" : "market-line-";
        if (auction != null && detail) {
            lore.addAll(lang.lines(player, "market-detail-auction", "time", plugin.left(player, auction.end() - System.currentTimeMillis())));
        } else if (auction != null) {
            lore.add(lang.component(player, "qol-auction", "bid", plugin.money(auction.hasBid() ? auction.bid() : auction.minimum()),
                    "time", plugin.left(player, auction.end() - System.currentTimeMillis())));
        } else if (plot.owned()) {
            String owner = plot.ownerName == null ? "?" : plot.ownerName;
            if (plot.mode == Plot.Mode.RENT) {
                lore.addAll(lang.lines(player, k + "resale-rent", "owner", owner, "price", price));
                lore.addAll(lang.lines(player, "market-line-resale-until", "until", plot.until > 0 ? plugin.deadline(player, plot.until) : "-",
                        "rent", plugin.money(plot.price), "period", period, "ahead", Durations.format(plot.maxAhead)));
            } else lore.addAll(lang.lines(player, k + "resale-buy", "owner", owner, "price", price));
            double tax = plugin.resaleTax();
            if (tax > 0) lore.addAll(lang.lines(player, "market-line-tax", "share", plugin.money(Plot.sellerShare(plot.resalePrice, tax)),
                    "tax", Money.plain(tax * 100).replaceAll("\\.?0+$", "")));
        } else if (plot.mode == Plot.Mode.RENT) {
            lore.addAll(lang.lines(player, k + "rent", "price", price, "period", period));
            lore.addAll(lang.lines(player, "market-line-ahead", "ahead", Durations.format(plot.maxAhead)));
        } else lore.addAll(lang.lines(player, k + "buy", "price", price));

        String width = Integer.toString(plot.maxX - plot.minX + 1), length = Integer.toString(plot.maxZ - plot.minZ + 1), area = Long.toString(Market.area(plot));
        if (plugin.fullHeight(plot)) lore.addAll(lang.lines(player, k + "size-full", "width", width, "length", length, "area", area));
        else lore.addAll(lang.lines(player, k + "size", "width", width, "length", length, "area", area,
                "height", Integer.toString(plot.maxY - plot.minY + 1), "low", Integer.toString(plot.minY), "high", Integer.toString(plot.maxY)));
        lore.addAll(lang.lines(player, "market-line-where", "world", plot.world, "x", Integer.toString((plot.minX + plot.maxX) / 2),
                "z", Integer.toString((plot.minZ + plot.maxZ) / 2)));
        if (plugin.marketShowDistance()) {
            Market.Origin origin = origin(player);
            if (plot.world.equals(origin.world()))
                lore.addAll(lang.lines(player, "market-line-distance", "distance", Long.toString(Math.round(Market.distance(plot, origin))),
                        "direction", lang.plain(player, "direction-" + Market.direction(plot, origin))));
            else lore.addAll(lang.lines(player, "market-line-other-world"));
        }
        if (plot.owned()) lore.addAll(lang.lines(player, "market-line-members-resale", "members", Integer.toString(plot.members.size())));
        else lore.addAll(lang.lines(player, "market-line-members-free"));
        if (plugin.snapshotRestored(plot)) lore.addAll(lang.lines(player, "market-line-snapshot"));
        if (Market.askedPrice(plot) > 0 && !plugin.economyReady()) lore.addAll(lang.lines(player, "market-line-no-economy"));
        else if (Market.route(plot, player.getUniqueId(), plugin.resaleEnabled()) == Market.Route.NONE) lore.addAll(lang.lines(player, "market-line-own"));
        return lore;
    }

    // ------------------------------------------------------------------ detail page

    /** One plot: info, rent/buy button, border, teleport, back to the list it came from. */
    static void detail(EstatesPlugin plugin, Player player, Plot plot, Market.State back) {
        if (!EstatesPlugin.enabled(plugin, Feature.MARKET)) { plugin.lang().send(player, "feature-off"); return; }
        if (plugin.openMarketPanel(player, plot, back)) return;
        detailChest(plugin, player, plot, back);
    }

    static void detailChest(EstatesPlugin plugin, Player player, Plot plot, Market.State back) {
        if (!EstatesPlugin.enabled(plugin, Feature.MARKET)) { plugin.lang().send(player, "feature-off"); return; }
        var platform = plugin.core().compat().platform();
        if (plugin.plotNamed(plot.name) != plot || !Market.onOffer(plot, plugin.resaleEnabled()) || !worldLoaded(plot.world)) {
            plugin.lang().send(player, "market-gone", "name", plot.name);
            overview(plugin, player, back);
            return;
        }
        Lang lang = plugin.lang();
        MarketMenu menu = new MarketMenu();
        menu.inventory = platform.createInventory(menu, 36, lang.component(player, "market-detail-title", "name", plot.name));
        menu.put(4, item(platform, icon(plot), name(lang, player, plot), describe(plugin, player, plot)), null);

        String price = plugin.money(Market.askedPrice(plot)), period = Durations.format(plot.period), ahead = Durations.format(plot.maxAhead);
        Market.Route route = Market.route(plot, player.getUniqueId(), plugin.resaleEnabled());
        if (!player.hasPermission("vystormestates.use")) {
            menu.put(20, item(platform, Material.BARRIER, lang.component(player, "market-no-permission"), null), null);
        } else if (plugin.marketAuction(plot) != null) {
            menu.put(20, item(platform, Material.GOLD_INGOT, lang.component(player, "qol-bid"), null),
                    (viewer, click) -> plugin.promptBid(viewer, plot));
        } else if (Market.askedPrice(plot) > 0 && !plugin.economyReady()) {
            menu.put(20, item(platform, Material.BARRIER, lang.component(player, "market-unavailable"), lang.lines(player, "market-unavailable-lore")), null);
        } else if (route == Market.Route.NONE) {
            menu.put(20, item(platform, Material.BOOK, lang.component(player, "market-own"), lang.lines(player, "market-own-lore")),
                    plugin.plotMenuEnabled() ? (viewer, click) -> PlotMenu.overview(plugin, viewer) : null);
        } else {
            String key = route == Market.Route.RESALE ? "market-buy-resale" : plot.mode == Plot.Mode.RENT ? "market-rent" : "market-buy";
            Object[] values = {"name", plot.name, "price", price, "period", period, "ahead", ahead, "owner", plot.ownerName == null ? "" : plot.ownerName};
            menu.put(20, item(platform, route == Market.Route.RESALE ? Material.GOLD_INGOT : Material.EMERALD, lang.component(player, key, values), lang.lines(player, key + "-lore", values)),
                    (viewer, click) -> {
                        viewer.closeInventory();
                        if (plugin.plotNamed(plot.name) != plot || !viewer.hasPermission("vystormestates.use")) return;
                        Market.purchase(plugin.purchases(), viewer, viewer.getUniqueId(), plot, plugin.resaleEnabled());
                    });
        }
        if (EstatesPlugin.enabled(plugin, Feature.BORDER)) menu.put(22, item(platform, Material.GLOWSTONE_DUST, lang.component(player, "plot-show"), lang.lines(player, "plot-show-lore")),
                (viewer, click) -> { viewer.closeInventory(); plugin.showBorder(viewer, plot); });
        if (player.hasPermission("vystormestates.teleport") && EstatesPlugin.enabled(plugin, Feature.TELEPORT))
            menu.put(24, item(platform, Material.ENDER_PEARL, lang.component(player, "plot-teleport"), lang.lines(player, "plot-teleport-lore")),
                    (viewer, click) -> { viewer.closeInventory(); teleport(plugin, viewer, plot); });
        menu.put(31, item(platform, Material.ARROW, lang.component(player, "plots-back"), null), (viewer, click) -> overview(plugin, viewer, back));
        player.openInventory(menu.inventory);
    }

    static void teleport(EstatesPlugin plugin, Player player, Plot plot) {
        if (!EstatesPlugin.enabled(plugin, Feature.TELEPORT)) { plugin.lang().send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormestates.teleport")) { plugin.lang().send(player, "denied"); return; }
        // the landing is looked up on the thread of the plot's place (Folia), the reply comes on the player's thread
        EstatesPlugin.atPlace(plugin, middle(plot), () -> {
            Landing landing = landing(plot);
            if (landing == null) { plugin.lang().send(player, "no-landing", "name", plot.name); return; }
            plugin.core().compat().platform().teleportAsync(player, landing.location()).whenComplete((ok, failure) ->
                    EstatesPlugin.nextTick(plugin, player, () -> {
                        if (!player.isOnline()) return;
                        plugin.lang().send(player, failure != null || !Boolean.TRUE.equals(ok) ? "failed"
                                : landing.sign() && !plot.owned() ? "market-teleport" : "plot-teleported", "name", plot.name);
                    }));
        });
    }

    /** The middle of a plot's ground (null when its world is not loaded): the place whose thread finds the landing. */
    static Location middle(Plot plot) {
        World world = Bukkit.getWorld(plot.world);
        if (world == null) return null;
        return new Location(world, ((long) plot.minX + plot.maxX) >> 1, plot.minY, ((long) plot.minZ + plot.maxZ) >> 1);
    }

    record Landing(Location location, boolean sign) {}

    static Landing landing(Plot plot) {
        World world = Bukkit.getWorld(plot.world);
        if (world == null) return null;
        for (Plot.SignAt sign : plot.signs) {
            World sw = Bukkit.getWorld(sign.world());
            if (sw == null || !EstatesPlugin.owns(new Location(sw, sign.x(), sign.y(), sign.z()))) continue; // Folia: a sign in another region is not read
            if (!(sw.getBlockAt(sign.x(), sign.y(), sign.z()).getState() instanceof org.bukkit.block.Sign)) continue;
            for (var face : List.of(org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.SOUTH,
                    org.bukkit.block.BlockFace.WEST, org.bukkit.block.BlockFace.EAST)) {
                for (int dy : new int[]{0, -1, 1}) {
                    if (!EstatesPlugin.owns(new Location(sw, sign.x() + face.getModX(), sign.y(), sign.z() + face.getModZ()))) continue;
                    Location at = safe(sw, sign.x() + face.getModX(), sign.y() + dy, sign.z() + face.getModZ());
                    if (at != null) {
                        at.setDirection(new org.bukkit.util.Vector(-face.getModX(), 0, -face.getModZ()));
                        return new Landing(at, true);
                    }
                }
            }
        }
        int cx = (int) (((long) plot.minX + plot.maxX) >> 1), cz = (int) (((long) plot.minZ + plot.maxZ) >> 1);
        int bottom = Math.max(plot.minY, world.getMinHeight() + 1);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            int x = cx + dx, z = cz + dz;
            if (x < plot.minX || x > plot.maxX || z < plot.minZ || z > plot.maxZ) continue;
            if (!EstatesPlugin.owns(new Location(world, x, bottom, z))) continue;
            int top = Math.min(Math.min(plot.maxY - 1, world.getMaxHeight() - 2), world.getHighestBlockYAt(x, z) + 1);
            for (int y = top; y >= bottom; y--) {
                Location at = safe(world, x, y, z);
                if (at != null) return new Landing(at, false);
            }
        }
        return null;
    }

    private static Location safe(World world, int x, int y, int z) {
        if (y <= world.getMinHeight() || y + 1 >= world.getMaxHeight()) return null;
        var floor = world.getBlockAt(x, y - 1, z);
        if (!floor.getBlockData().isFaceSturdy(org.bukkit.block.BlockFace.UP, org.bukkit.block.BlockSupport.FULL) || floor.getType() == Material.MAGMA_BLOCK
                || !world.getBlockAt(x, y, z).isEmpty() || !world.getBlockAt(x, y + 1, z).isEmpty()) return null;
        return new Location(world, x + 0.5, y, z + 0.5);
    }

    static final class Clicks implements Listener {
        private final EstatesPlugin plugin;

        Clicks(EstatesPlugin plugin) { this.plugin = plugin; }

        @EventHandler
        public void onClick(InventoryClickEvent event) {
            if (!(event.getInventory().getHolder() instanceof MarketMenu menu)) return;
            event.setCancelled(true);
            if (event.getClickedInventory() != event.getInventory() || !(event.getWhoClicked() instanceof Player player)) return;
            BiConsumer<Player, ClickType> action = menu.actions.get(event.getSlot());
            ClickType click = event.getClick();
            // after the click event: actions open other inventories or dialogs
            if (action != null) EstatesPlugin.nextTick(plugin, player, () -> { if (player.isOnline()) action.accept(player, click); });
        }

        @EventHandler
        public void onDrag(InventoryDragEvent event) {
            if (event.getInventory().getHolder() instanceof MarketMenu) event.setCancelled(true);
        }
    }
}
