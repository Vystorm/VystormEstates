package at.esoren.vystormestates;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.compat.dialog.DialogInterface;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandContext;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.permissions.PermissionAttachmentInfo;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core._uiMethods.admin.AdminAction;
import Vystorm.vystorm_core._uiMethods.admin.AdminModule;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Estates: rent and sell plots through signs, without WorldGuard. Admins mark a cuboid and create a plot;
 * a sign with {@code [estate]} and the plot name sells it. Tenants pay per period (Vault), extend by clicking the
 * sign again, add members and leave with a refund. Plots are protected for owner and members only.
 */
public final class EstatesPlugin implements Listener {
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesQuotes quotesPart;
    private EstatesQuotes quotes() { EstatesQuotes h = quotesPart; if (h == null) quotesPart = h = new EstatesQuotes(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesRegions regionActionsPart;
    private EstatesStartup startupPart;
    private EstatesStartup startup() { EstatesStartup h = startupPart; if (h == null) startupPart = h = new EstatesStartup(this); return h; }
    private EstatesRegions regionActions() { EstatesRegions h = regionActionsPart; if (h == null) regionActionsPart = h = new EstatesRegions(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesAdminActions adminActionsPart;
    private EstatesAdminActions adminActions() { EstatesAdminActions h = adminActionsPart; if (h == null) adminActionsPart = h = new EstatesAdminActions(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesPlayerEvents playerEventsPart;
    private EstatesPlayerEvents playerEvents() { EstatesPlayerEvents h = playerEventsPart; if (h == null) playerEventsPart = h = new EstatesPlayerEvents(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesCommandActions commandActionsPart;
    private EstatesCommandActions commandActions() { EstatesCommandActions h = commandActionsPart; if (h == null) commandActionsPart = h = new EstatesCommandActions(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesStages stageActionsPart;
    private EstatesStages stageActions() { EstatesStages h = stageActionsPart; if (h == null) stageActionsPart = h = new EstatesStages(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesLoading loadingPart;
    private EstatesLoading loading() { EstatesLoading h = loadingPart; if (h == null) loadingPart = h = new EstatesLoading(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private EstatesRules rulesPart;
    private EstatesRules rules() { EstatesRules h = rulesPart; if (h == null) rulesPart = h = new EstatesRules(this); return h; }
    private EstatesMoneyActions moneyActionsPart;
    private EstatesMoneyActions moneyActions() { EstatesMoneyActions h = moneyActionsPart; if (h == null) moneyActionsPart = h = new EstatesMoneyActions(this); return h; }
    private EstatesAlerts alertActionsPart;
    private EstatesAlerts alertActions() { EstatesAlerts h = alertActionsPart; if (h == null) alertActionsPart = h = new EstatesAlerts(this); return h; }
    private EstatesOwnerActions ownerActionsPart;
    private EstatesOwnerActions ownerActions() { EstatesOwnerActions h = ownerActionsPart; if (h == null) ownerActionsPart = h = new EstatesOwnerActions(this); return h; }
    private EstatesGuests guestActionsPart;
    private EstatesGuests guestActions() { EstatesGuests h = guestActionsPart; if (h == null) guestActionsPart = h = new EstatesGuests(this); return h; }
    private EstatesGuard guardActionsPart;
    private EstatesGuard guardActions() { EstatesGuard h = guardActionsPart; if (h == null) guardActionsPart = h = new EstatesGuard(this); return h; }
    private EstatesSetupActions setupActionsPart;
    private EstatesSetupActions setupActions() { EstatesSetupActions h = setupActionsPart; if (h == null) setupActionsPart = h = new EstatesSetupActions(this); return h; }
    private EstatesVisits visitActionsPart;
    private EstatesVisits visitActions() { EstatesVisits h = visitActionsPart; if (h == null) visitActionsPart = h = new EstatesVisits(this); return h; }
    private EstatesSnapshots snapshotActionsPart;
    private EstatesSnapshots snapshotActions() { EstatesSnapshots h = snapshotActionsPart; if (h == null) snapshotActionsPart = h = new EstatesSnapshots(this); return h; }
    private EstatesExpiry expiryActionsPart;
    private EstatesExpiry expiryActions() { EstatesExpiry h = expiryActionsPart; if (h == null) expiryActionsPart = h = new EstatesExpiry(this); return h; }
    private EstatesPlotActions plotActionsPart;
    private EstatesPlotActions plotActions() { EstatesPlotActions h = plotActionsPart; if (h == null) plotActionsPart = h = new EstatesPlotActions(this); return h; }
    private EstatesMarketActions marketActionsPart;
    private EstatesMarketActions marketActions() { EstatesMarketActions h = marketActionsPart; if (h == null) marketActionsPart = h = new EstatesMarketActions(this); return h; }
    private EstatesAuctionActions auctionActionsPart;
    private EstatesAuctionActions auctionActions() { EstatesAuctionActions h = auctionActionsPart; if (h == null) auctionActionsPart = h = new EstatesAuctionActions(this); return h; }
    private final JavaPlugin owner;
    EstatesPlugin(JavaPlugin owner) { this.owner = owner; }
    JavaPlugin owner() { return owner; }
    File getDataFolder() { return owner().getDataFolder(); }
    java.util.logging.Logger getLogger() { return owner().getLogger(); }
    org.bukkit.Server getServer() { return owner().getServer(); }
    org.bukkit.configuration.file.FileConfiguration getConfig() { return owner().getConfig(); }
    boolean isEnabled() { return owner().isEnabled(); }
    void saveConfig() { owner().saveConfig(); }
    void reloadConfig() { owner().reloadConfig(); }

    /** The Core hub; set first thing in onEnable. */
    private API core;

    /** The hub for this plugin's static menu builders, which all receive the plugin. */
    API core() { return core; }
    private Lang lang;
    private EstateFlags flags = EstateFlags.NONE;
    private boolean supportsAreaFlags;
    private Plots plots;
    private Auctions auctions;
    private Money economy;
    private final Map<UUID, EstatesAdminActions.Corner[]> selections = java.util.Collections.synchronizedMap(new HashMap<>());
    private long freeInactiveAfter;
    private boolean protectUnowned = true, protectExplosions = true, protectFluids = true, protectHoppers = true, protectMobGrief = true;
    private double refundFraction = 0.5, sellFraction = 0.5;
    private int defaultLimit = 3;
    private long warnBefore = 86_400_000L;
    private String dateFormat = "dd.MM. HH:mm";
    private PlotSnapshot snapshots;
    // started from commands on any thread, stepped by the global clock (Folia): concurrent
    private final java.util.concurrent.ConcurrentLinkedDeque<PlotSnapshot.Restore> restores = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private final Map<String, PlotSnapshot.Restore> restoring = new java.util.concurrent.ConcurrentHashMap<>();
    private Vystorm.vystorm_core.schedule.TaskGroup tasks;

    Vystorm.vystorm_core.schedule.TaskGroup tasks() { return tasks; }

    // ---- threads (Folia: one thread per region): see EstatesThreads
    static boolean onThread(EstatesPlugin plugin, Entity entity, Runnable work) { return EstatesThreads.onThread(plugin, entity, work); }
    static void nextTick(EstatesPlugin plugin, Player player, Runnable work) { EstatesThreads.nextTick(plugin, player, work); }
    static boolean owns(Location at) { return EstatesThreads.owns(at); }
    static void atPlace(EstatesPlugin plugin, Location at, Runnable work) { EstatesThreads.atPlace(plugin, at, work); }
    static void eachPlayer(EstatesPlugin plugin, java.util.function.Consumer<Player> work) { EstatesThreads.eachPlayer(plugin, work); }
    static void command(EstatesPlugin plugin, Player player, String command) { EstatesThreads.command(plugin, player, command); }

    private boolean restoreOnFree = true, enterMessages = true, greetingsOn = true;
    private int greetingMax = 64;
    private long guestMaxDuration = 604_800_000L;
    private int guestLimit = 10;
    private long maxSnapshotBlocks = 500_000;
    private int restoreBlocksPerTick = 8_000;
    private boolean plotMenu = true, resaleEnabled = true, resaleRented = true;
    private double resaleTax, resaleMaxPrice;
    private Market.Settings marketSettings = new Market.Settings(true, List.of(100.0, 1000.0, 10000.0), 256, 1024, 45);
    private Market.Sort marketSort = Market.Sort.PRICE;
    private boolean marketDistance = true, marketEnterButton = false;
    /** Player → plot they last got the market chat button for, and when (no repeat for 10 minutes). */
    private final Map<UUID, Map<String, Long>> enterButtons = new java.util.concurrent.ConcurrentHashMap<>();

    public void onDisable() {
        if (setupBar != null) setupBar.restoreAll(); // every builder gets the real inventory back first
        if (autoMode != null) autoMode.stop();
        if (looks != null) looks.removeAll();
        if (setupMenus != null) setupMenus.forgetAll();
        if (panelMenus != null) panelMenus.clear();
        if (plots != null) plots.close(); // the last queued save reaches the disk before the server stops
        if (snapshotWriter != null) { // a snapshot whose blocks were all copied is still written
            snapshotWriter.shutdown();
            try { snapshotWriter.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }

    /** Minimum Vystorm Core: placeholders through api.placeholders(). */
    static final String MIN_CORE = "0.91.0";
    /** Every feature switch as read in load(); null (= all on) until the first load and in tests that build the plugin by hand. */
    private Feature.Switches switches;

    /** Whether a feature is switched on; static so that menus and mocked plugins in tests read the real field. */
    static boolean enabled(EstatesPlugin plugin, Feature feature) {
        Feature.Switches current = plugin == null ? null : plugin.switches;
        return current == null || current.on(feature) && (feature == Feature.PLOTS || current.on(Feature.PLOTS));
    }

    /** True (and the shared off message sent) when one of the features is switched off. */
    private boolean off(CommandSender sender, Feature... features) {
        if (storageBlocked(sender)) return true;
        for (Feature feature : features) {
            if (enabled(this, feature)) continue;
            lang.send(sender, "feature-off");
            return true;
        }
        return false;
    }

    private String storageProblem;
    private boolean storageBlocked(CommandSender sender) {
        if (storageProblem == null) return false;
        lang.send(sender, "storage-paused", "file", storageProblem);
        return true;
    }

    static EstatesPlugin start(JavaPlugin plugin) {
        EstatesPlugin mode = new EstatesPlugin(plugin);
        try {
            mode.onEnable();
            return mode;
        } catch (RuntimeException | LinkageError failure) {
            mode.onDisable();
            throw failure;
        }
    }

    public void onEnable() {
        core = CoreApi.api().orElseThrow();
        supportsAreaFlags = CoreApi.has("area-flags");

        core.admin().updates().spigot(owner(), 140053);
        owner().saveDefaultConfig();
        loading().migrateConfig();
        lang = core.lang().register(owner());
        plots = new Plots(new File(getDataFolder(), "estates.yml"), getLogger(), core.data().files()::write);
        auctions = new Auctions(getDataFolder().toPath().resolve("auctions.yml"), core.data().files(), core.data().yaml(), getLogger());
        plots.backgroundWrites();
        snapshots = new PlotSnapshot(getDataFolder().toPath().resolve("snapshots"), core.data().files());
        loadAlerts(new File(getDataFolder(), "alerts.yml"));
        loading().load();
        getServer().getPluginManager().registerEvents(this, owner());
        handleBlockEvents(core.priority().stages());
        handleSharedEvents(core.priority().stages());
        getServer().getPluginManager().registerEvents(new MarketMenu.Clicks(this), owner());
        getServer().getPluginManager().registerEvents(new PlotMenu.Clicks(this), owner());
        if (!plotActions().registerPanels()) try {
            core.gui().registerMenu(owner(), "plots", lang.ref("vmenu-plots"), org.bukkit.Material.OAK_DOOR,
                    player -> plotMenuEnabled() && player.hasPermission("vystormestates.use"), player -> PlotMenu.overview(this, player),
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.ECONOMY.group(), lang.ref("vmenu-plots-desc"));
            core.gui().registerMenu(owner(), "market", lang.ref("vmenu-market"), org.bukkit.Material.MAP,
                    player -> enabled(this, Feature.MARKET), player -> MarketMenu.open(this, player),
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.ECONOMY.group(), lang.ref("vmenu-market-desc"));
        } catch (RuntimeException failure) {
            getLogger().log(Level.FINE, "No Core main menu entry", failure);
        }
        core.settings().config().register(owner(), "config.yml", loading()::load);
        declareSwitches(core.settings().config(), owner(), lang);
        core.settings().config().hidden(owner(), "config-version");
        try { registerPlaceholders(core.placeholders()); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Placeholders not registered", failure); }
        rankingsReady = true;
        applyRankings();
        if (Vystorm.vystorm_core.CoreApi.has("region-members")) try {
            PlotMembers.offer(owner(), core, at -> plots == null ? null : plots.at(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ()),
                    () -> enabled(this, Feature.PLOTS), () -> enabled(this, Feature.MEMBERS));
        } catch (RuntimeException | LinkageError failure) { getLogger().log(Level.WARNING, "Plot members not offered to other plugins", failure); }
        registerCommands();
        core.admin().register(owner(), new AdminModule("estates", "Vystorm Estates", owner().getName(), "estates", "vystormestates.admin", "estates market",
                List.of(new AdminAction("create", lang.ref("qol-create"), "vystormestates.admin", "create", "", "/estates create", false),
                        new AdminAction("list", lang.ref("commands.estates.sub.list.description"), "vystormestates.admin", "list", "", "/estates list", false),
                        new AdminAction("reload", lang.ref("commands.estates.sub.reload.description"), "vystormestates.admin", "reload", "", "/estates reload", true))));
        tasks = core.tasks().of(owner(), "estates");
        tasks.timer(20L * 30, 20L * 60, expiryActions()::tick);
        tasks.timer(1L, 1L, snapshotActions()::restoreStep);
        setupActions().startSetup();
        EstatesMenuEntries.register(this, core, lang, rules()::here, (viewer, sub, name) -> ownerCommand(viewer, sub, new String[] {sub, name}));
    }

    void registerTutorial() { loading().registerTutorial(); }
    static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Lang lang) { EstatesStartup.declareSwitches(config, plugin, lang); }
    private void registerCommands() { startup().registerCommands(); }
    void registerPlaceholders(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface registry) { startup().registerPlaceholders(registry); }

    // ---- rankings estates:plots and estates:area (1.20.0, Core 0.67.0) ----

    /** Set once the placeholders are registered at start; reloads before that do not offer rankings yet. */
    private boolean rankingsReady, rankingsRefused;

    void applyRankings() { loading().applyRankings(); }
    static Throwable rankings(boolean coreHasRankings, org.bukkit.plugin.Plugin plugin,
                              java.util.function.Supplier<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> registry,
                              boolean on, java.util.function.Supplier<java.util.Collection<Plot>> plots, java.util.function.UnaryOperator<String> ref) {
        return EstatesStartup.rankings(coreHasRankings, plugin, registry, on, plots, ref);
    }

    /** The YAML error of config.yml found by the last load ("line L, column C: ..."), null when it parsed. */
    private String configProblem;
    private boolean configLoaded;

    boolean readConfig() { return loading().readConfig(); }

    // ---- plot alerts ----

    private final PlotAlerts alerts = new PlotAlerts();
    private File alertsFile;

    boolean alertsEnabled() { return enabled(this, Feature.PLOTS) && getConfig().getBoolean(Feature.ALERTS.path, true); }

    /** The YAML error alerts.yml had when it was read; it is copied aside before the first write. */
    private String alertsProblem;

    void loadAlerts(File file) { alertActions().loadAlerts(file); }
    void saveAlerts() { alertActions().saveAlerts(); }
    void announceAvailable(Plot plot, double price, boolean resale, UUID seller) { alertActions().announceAvailable(plot, price, resale, seller); }

    /** {@code /estates alerts [watch [plot] | price <amount|off>]}. */
    PlotAlerts.Alerts alertSettings(Player p) { return alerts.of(p.getUniqueId()); }

    void alertsCommand(Player player, String action, String value) { alertActions().alertsCommand(player, action, value); }

    // ------------------------------------------------------------------ auctions

    boolean auctionsEnabled() { return enabled(this, Feature.PLOTS) && getConfig().getBoolean(Feature.AUCTIONS.path, true); }
    List<String> auctionNames() { return quotes().auctionNames(); }
    String left(CommandSender viewer, long millis) { return quotes().left(viewer, millis); }

    /** Chat when online, otherwise a Core inbox note ({@code key}-inbox). */
    private boolean tell(UUID player, String key, Object... placeholders) {
        Player online = Bukkit.getPlayer(player);
        if (online != null) { lang.send(online, key, placeholders); return true; }
        try { return core.message().inbox().send(owner(), player, key + "-inbox", placeholders); }
        catch (RuntimeException noInbox) { getLogger().fine("Inbox unavailable: " + noInbox); return false; }
    }

    Auctions.Auction marketAuction(Plot plot) { return quotes().marketAuction(plot); }
    double marketPrice(Plot plot) { return quotes().marketPrice(plot); }

    /** {@link #bidSuggestion} for {@link EstatesCommands}: static, so a mocked plugin in tests keeps the real answer. */
    static List<String> bidSuggestion(EstatesPlugin plugin, String name) { return plugin.bidSuggestion(name); }
    private List<String> bidSuggestion(String name) {
        Plot plot = name == null ? null : plotNamed(name);
        Auctions.Auction offer = plot == null ? null : marketAuction(plot);
        return offer == null ? List.of() : List.of(Double.toString(quotes().minimumBid(offer)));
    }

    void promptBid(Player player, Plot plot) { auctionActions().promptBid(player, plot); }
    void auctionLine(CommandSender sender, String plotName) { auctionActions().auctionLine(sender, plotName); }
    void auctionList(CommandSender sender) { auctionActions().auctionList(sender); }
    void auctionTerms(CommandSender viewer, Plot plot) { auctionActions().auctionTerms(viewer, plot); }
    void auctionStart(CommandSender sender, String name, String hoursText, String minimumText) { auctionActions().auctionStart(sender, name, hoursText, minimumText); }
    void auctionBid(Player player, String name, String amountText) { auctionActions().auctionBid(player, name, amountText); }
    void auctionCancel(CommandSender sender, String name) { auctionActions().auctionCancel(sender, name); }

    void save() {
        try { plots.save(); } catch (IOException failure) { getLogger().log(Level.SEVERE, "Could not save estates.yml", failure); }
        regionActions().syncRegions();
    }

    private String durationProblems = "";

    private long durationConfig(String key, String fallback) {
        String raw = getConfig().getString(key, fallback);
        try { return Durations.parse(raw); }
        catch (IllegalArgumentException bad) {
            durationProblems += key + " = " + raw + " → " + fallback + "  ";
            getLogger().warning(key + " has invalid duration '" + raw + "'. Using " + fallback + ".");
            return Durations.parse(fallback);
        }
    }

    private double finiteConfig(String key, double fallback) {
        double value = getConfig().getDouble(key, fallback);
        return Double.isFinite(value) ? value : fallback;
    }

    /** Plot name (lower case) → its last built region; building thousands of regions on every save was slow. */
    private final Map<String, EstatesRegions.CachedRegion> regionCache = new java.util.concurrent.ConcurrentHashMap<>();

    // ------------------------------------------------------------------ money

    String money(double amount) { return moneyActions().money(amount); }

    // ------------------------------------------------------------------ helpers

    String date(long millis) { return rules().date(millis); }
    String deadline(CommandSender viewer, long millis) { return rules().deadline(viewer, millis); }
    void deny(Player player, Block block, Plot.Role role) { rules().deny(player, block, role); }
    void deny(Player player) { rules().deny(player); }

    // ------------------------------------------------------------------ signs

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignWrite(SignChangeEvent event) { playerEvents().signWritten(event); }
    public void onSignClick(PlayerInteractEvent event) { marketActions().onSignClick(event); }

    // ------------------------------------------------------------------ market

    private final Map<UUID, Object> signDialogs = java.util.Collections.synchronizedMap(new HashMap<>());

    Market.Settings marketSettings() { return marketSettings; }

    Market.State marketState(Player player) { return marketActions().marketState(player); }
    void rememberMarket(Player player, Market.State state) { marketActions().rememberMarket(player, state); }

    Market.Sort marketDefaultSort() { return marketSort; }

    boolean marketShowDistance() { return marketDistance; }

    boolean resaleEnabled() { return resaleEnabled; }

    double resaleTax() { return resaleTax; }

    boolean plotMenuEnabled() { return plotMenu; }

    boolean economyReady() { return moneyActions().eco() != null; }

    /** A snapshot exists and is put back when the plot becomes free. */
    private String snapshotKey(Plot plot) {
        String id = plot.id.toString();
        return plot.legacySnapshot && !snapshots.exists(id) ? plot.name : id;
    }

    boolean snapshotRestored(Plot plot) { return restoreOnFree && snapshots.exists(snapshotKey(plot)); }

    /** The plot reaches from the bottom to the top of its world. */
    boolean fullHeight(Plot plot) {
        World world = Bukkit.getWorld(plot.world);
        return world != null && plot.minY <= world.getMinHeight() && plot.maxY >= world.getMaxHeight() - 1;
    }

    Market.Purchases<Player> purchases() { return marketActions().purchases(); }
    void market(Player player, String[] args) { marketActions().market(player, args); }

    // ------------------------------------------------------------------ resale

    boolean resaleAllowed(Player player, Plot plot) { return marketActions().resaleAllowed(player, plot); }
    void promptResale(Player player, Plot plot) { marketActions().promptResale(player, plot); }

    // ------------------------------------------------------------------ plot menu

    Lang lang() { return lang; }

    private EstatesPanels panelMenus;

    boolean openPlotPanel(Player player, Plot plot, boolean members) { return plotActions().openPlotPanel(player, plot, members); }
    boolean openMarketPanel(Player player, Plot plot, Market.State state) { return plotActions().openMarketPanel(player, plot, state); }

    java.util.Collection<Plot> plotList() { return plots.all(); }

    Plot plotNamed(String name) { return plots.named(name); }

    void ownerAction(Player player, String sub, String... rest) { plotActions().ownerAction(player, sub, rest); }
    double leaveRefund(Plot plot) { return plotActions().leaveRefund(plot); }
    void confirmLeave(Player player, Plot plot) { plotActions().confirmLeave(player, plot); }
    boolean canManage(Player player, Plot plot, Feature feature) { return plotActions().canManage(player, plot, feature); }
    void confirmResign(Player player, Plot plot) { plotActions().confirmResign(player, plot); }
    void promptMember(Player player, Plot plot) { plotActions().promptMember(player, plot); }
    void confirm(Player player, String titleKey, String messageKey, Runnable yes, Object... placeholders) { plotActions().confirm(player, titleKey, messageKey, yes, placeholders); }
    void dialog(Player player, String titleKey, String messageKey, Runnable yes, Runnable cancel, Object... placeholders) { plotActions().dialog(player, titleKey, messageKey, yes, cancel, placeholders); }

    DialogInterface dialogs() { return core.dialogs(); }

    private void inactivityPolicy(CommandSender sender, Plot plot) {
        if (freeInactiveAfter > 0 && enabled(this, Feature.INACTIVE))
            lang.send(sender, "inactive-policy", "name", plot.name, "period", Durations.format(freeInactiveAfter));
    }

    // ------------------------------------------------------------------ expiry

    long freesAt(Plot plot) { return expiryActions().freesAt(plot); }
    boolean giveBack(CommandSender admin, Plot plot) { return expiryActions().giveBack(admin, plot); }
    long lastSeen(Plot plot) { return expiryActions().lastSeen(plot); }

    enum Renewal { PAID, FUNDS, PRICE, OUTAGE }

    private final Map<String, CommandSender> restoreReports = new java.util.concurrent.ConcurrentHashMap<>();

    /** Chunks a snapshot copies per tick on the server thread (1.19.2; a 32x32 plot spans 4 to 9 chunks). */
    static final int SNAPSHOT_CHUNKS_PER_TICK = 16;
    /** Reads copied chunks and writes snapshot files, one job after another; started with the first snapshot. */
    private java.util.concurrent.ExecutorService snapshotWriter;

    void onServerThread(Runnable action) {
        try { tasks.now(action); } catch (RuntimeException stopping) { getLogger().fine("Reply dropped while stopping: " + stopping); }
    }

    /** Folia: when the region thread took the current rebuild step (0 = none running). */
    private final java.util.concurrent.atomic.AtomicLong restoreBusy = new java.util.concurrent.atomic.AtomicLong();

    void show(Player player, String[] args) { visitActions().show(player, args); }

    private final Map<UUID, org.bukkit.scheduler.BukkitTask> borders = new java.util.concurrent.ConcurrentHashMap<>();

    void showBorder(Player player, Plot plot) { visitActions().showBorder(player, plot); }

    /** Entering a plot (Core region events): owner or price in the action bar. */
    @EventHandler
    public void onEnter(Vystorm.vystorm_core.region.RegionEnterEvent event) { playerEvents().entered(event); }

    private boolean muted(Player player, String kind) {
        return player.getPersistentDataContainer().has(new org.bukkit.NamespacedKey(owner(), "mute-" + kind),
                org.bukkit.persistence.PersistentDataType.BYTE);
    }

    void notices(Player player, String kind) { visitActions().notices(player, kind); }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) { playerEvents().quit(event); }

    // ------------------------------------------------------------------ set-up (1.24.0)

    private SetupBar setupBar;
    private SetupMenus setupMenus;
    private AutoMode autoMode;
    private PlotWorldLooks looks;
    /** Player → last teleport through the hub, for {@code hub.teleport-cooldown}. */
    private final Map<UUID, Long> hubTeleports = java.util.Collections.synchronizedMap(new HashMap<>());

    SetupBar setupBar() { return setupBar; }
    SetupMenus setupMenus() { return setupMenus; }
    AutoMode autoMode() { return autoMode; }
    PlotWorldLooks looks() { return looks; }

    boolean nameInUse(String name) { return plots.nameInUse(name); }

    Plot plotAt(Location at) { return at == null || at.getWorld() == null ? null : plots.at(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ()); }

    Plot overlapping(Plot candidate) { return plots.overlapping(candidate); }

    /** Area flag {@code plot-create} (Protect) at that spot; sends its own refusal. */
    boolean mayCreateAt(Player player, Location at) { return flags.create().test(player, at); }

    String addPlot(Plot plot) { return setupActions().addPlot(plot); }
    String addPlot(Plot plot, boolean saveNow) { return setupActions().addPlot(plot, saveNow); }
    void linkSign(Plot plot, Block block) { setupActions().linkSign(plot, block); }
    void plotChanged(Plot plot) { setupActions().plotChanged(plot); }
    boolean removeUnowned(CommandSender sender, Plot plot) { return setupActions().removeUnowned(sender, plot); }
    void adminAssign(Player admin, Plot plot, String name) { setupActions().adminAssign(admin, plot, name); }
    AutoMode.Area selectedArea(Player player) { return adminActions().selectedArea(player); }
    void tpCommand(Player player, String name) { visitActions().tpCommand(player, name); }
    void hubTeleport(Player player, Plot plot, boolean adminView) { visitActions().hubTeleport(player, plot, adminView); }
    long teleportCooldown() { return visitActions().teleportCooldown(); }

    // ------------------------------------------------------------------ protection

    void handleBlockEvents(EventStages stages) { stageActions().handleBlockEvents(stages); }
    void handleSharedEvents(EventStages stages) { stageActions().handleSharedEvents(stages); }
    public void onBreak(BlockBreakEvent event) { guardActions().onBreak(event); }
    public void onSignBroken(BlockBreakEvent event) { guardActions().onSignBroken(event); }
    public void onPlace(BlockPlaceEvent event) { guardActions().onPlace(event); }
    public void onUse(PlayerInteractEvent event) { guardActions().onUse(event); }

    /** Type checks read only the state class, so the cheap non-snapshot state is enough (falls back to a snapshot on Spigot). */
    static boolean isSign(PlatformCompatInterface platform, Block block) { return EstatesBlocks.isSign(platform, block); }

    static boolean holdsInventory(PlatformCompatInterface platform, Block block) { return EstatesBlocks.holdsInventory(platform, block); }

    static Plot.Role interactionRole(PlatformCompatInterface platform, Block block) { return EstatesBlocks.interactionRole(platform, block); }

    public void onBucketEmpty(PlayerBucketEmptyEvent event) { guardActions().onBucketEmpty(event); }
    public void onInventoryOpen(InventoryOpenEvent event) { guardActions().onInventoryOpen(event); }
    public void onInventoryClick(InventoryClickEvent event) { guardActions().onInventoryClick(event); }
    public void onInventoryDrag(InventoryDragEvent event) { guardActions().onInventoryDrag(event); }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    private final java.util.Set<UUID> closingInventories = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    public void onBucketFill(PlayerBucketFillEvent event) { guardActions().onBucketFill(event); }
    public void onHit(EntityDamageByEntityEvent event) { guardActions().onHit(event); }
    public void onHangingBreak(HangingBreakByEntityEvent event) { guardActions().onHangingBreak(event); }
    public void onEntityUse(PlayerInteractEntityEvent event) { guardActions().onEntityUse(event); }
    public void onVehicleDamage(VehicleDamageEvent event) { guardActions().onVehicleDamage(event); }
    public void onVehicleDestroy(VehicleDestroyEvent event) { guardActions().onVehicleDestroy(event); }
    public void onEntityExplode(EntityExplodeEvent event) { guardActions().onEntityExplode(event); }
    public void onBlockExplode(BlockExplodeEvent event) { guardActions().onBlockExplode(event); }
    public void onItemMove(org.bukkit.event.inventory.InventoryMoveItemEvent event) { guardActions().onItemMove(event); }
    public void onEntityChangeBlock(org.bukkit.event.entity.EntityChangeBlockEvent event) { guardActions().onEntityChangeBlock(event); }
    public void onFish(org.bukkit.event.player.PlayerFishEvent event) { guardActions().onFish(event); }
    public void onBlastDamage(org.bukkit.event.entity.EntityDamageEvent event) { guardActions().onBlastDamage(event); }
    public void onHangingBlast(org.bukkit.event.hanging.HangingBreakEvent event) { guardActions().onHangingBlast(event); }
    public void onFlow(BlockFromToEvent event) { guardActions().onFlow(event); }
    public void onPistonExtend(BlockPistonExtendEvent event) { guardActions().onPistonExtend(event); }
    public void onPistonRetract(BlockPistonRetractEvent event) { guardActions().onPistonRetract(event); }
    List<String> manageableNames(Player player, boolean rentals) { return commandActions().manageableNames(player, rentals); }

    /** Bare {@code /estates} opens the plot menu for players when it is switched on. */
    boolean menuOnBareCommand() { return plotMenu; }

    /** Bare {@code /estates} opens the hub (1.24.0) when it is on and the player may use plots. */
    boolean hubOnBareCommand(Player player) { return enabled(this, Feature.HUB) && setupMenus != null && player.hasPermission("vystormestates.use"); }

    void menu(Player player) { commandActions().menu(player); }
    void reload(CommandSender sender) { commandActions().reload(sender); }
    void infoCommand(CommandSender sender, String[] args) { commandActions().infoCommand(sender, args); }
    void resign(Player player, String[] args) { commandActions().resign(player, args); }
    void guest(Player player, String[] args) { guestActions().guest(player, args); }
    List<String> guestDurations() { return guestActions().guestDurations(); }
    void guestChange(Player player, Plot plot, UUID guest, String guestName, String duration) { guestActions().guestChange(player, plot, guest, guestName, duration); }
    boolean mayManageGuests(Player player, Plot plot) { return guestActions().mayManageGuests(player, plot); }
    void promptGuest(Player player, Plot plot, String duration) { guestActions().promptGuest(player, plot, duration); }
    void promptGuest(Player player, Plot plot, String duration, Runnable back) { guestActions().promptGuest(player, plot, duration, back); }
    boolean openGuestsPanel(Player player, Plot plot) { return guestActions().openGuestsPanel(player, plot); }
    void guestList(Player player, String[] args) { guestActions().guestList(player, args); }
    void role(Player player, String[] args) { guestActions().role(player, args); }
    void roles(Player player, String[] args) { guestActions().roles(player, args); }
    void roleMenu(Player player, Plot plot) { guestActions().roleMenu(player, plot); }
    void pickManagerTarget(Player player, Plot plot, boolean transfer) { guestActions().pickManagerTarget(player, plot, transfer); }
    List<String> membershipNames(Player player) { return quotes().membershipNames(player); }
    List<String> plotNames() { return quotes().plotNames(); }
    List<String> marketNames() { return quotes().marketNames(); }
    void list(CommandSender sender, String[] args) { ownerActions().list(sender, args); }
    void adminCommand(CommandSender sender, String sub, String[] args) { adminActions().adminCommand(sender, sub, args); }

    private boolean mayCreate(Player player) { return player.hasPermission("vystormestates.admin") && enabled(this, Feature.PLOTS); }

    void createForm(Player player) { adminActions().createForm(player); }
    void greeting(Player player, String text, boolean off) { ownerActions().greeting(player, text, off); }
    void promptGreeting(Player player, Plot plot) { ownerActions().promptGreeting(player, plot); }
    boolean greetingButton(Player player, Plot plot) { return ownerActions().greetingButton(player, plot); }
    void ownerCommand(Player player, String sub, String[] args) { ownerActions().ownerCommand(player, sub, args); }

    // Same entries as before the split, kept so callers that look them up by name still find them.
    private void restore(Plot plot, CommandSender report) { snapshotActions().restore(plot, report); }
    private void load() { loading().load(); }
    private void syncRegions() { regionActions().syncRegions(); }
    private int limit(Player player) { return rules().limit(player); }
    private boolean allowed(Player player, Block block, Plot.Role role) { return rules().allowed(player, block, role); }
    private void announceAvailable(Plot plot, double price, boolean resale, UUID seller, double previousPrice) { alertActions().announceAvailable(plot, price, resale, seller, previousPrice); }
    private void tick() { expiryActions().tick(); }
    private void buyResale(Player buyer, Plot plot, UUID seller, double price) { marketActions().buyResale(buyer, plot, seller, price); }
    private EstatesPlugin.Renewal autoRenew(Plot plot) { return expiryActions().autoRenew(plot); }
    private void confirmSign(Player player, Plot plot, boolean extending) { marketActions().confirmSign(player, plot, extending); }
    private void restoreStep() { snapshotActions().restoreStep(); }
    private void extend(Player player, Plot plot) { plotActions().extend(player, plot); }
    private boolean pay(Player player, Plot plot, double amount) { return moneyActions().pay(player, plot, amount); }
    private boolean recentEntry(Player player, Plot plot, String kind, long now) { return visitActions().recentEntry(player, plot, kind, now); }

    // ---- bridges for the parts in this package: static, so the members stay private and mocks of this class still
    // run the real member (a private member is never stubbed); "// in X" marks a member that now lives in the part X
    static Auctions auctions(EstatesPlugin o) { return o.auctions; }
    static double finiteConfig(EstatesPlugin o, String key, double fallback) { return o.finiteConfig(key, fallback); }
    static void inactivityPolicy(EstatesPlugin o, CommandSender sender, Plot plot) { o.inactivityPolicy(sender, plot); }
    static Lang lang(EstatesPlugin o) { return o.lang; }
    static boolean muted(EstatesPlugin o, Player player, String kind) { return o.muted(player, kind); }
    static Plots plots(EstatesPlugin o) { return o.plots; }
    static boolean storageBlocked(EstatesPlugin o, CommandSender sender) { return o.storageBlocked(sender); }
    static boolean tell(EstatesPlugin o, UUID player, String key, Object... placeholders) { return o.tell(player, key, placeholders); }
    static Map<String, PlotSnapshot.Restore> restoring(EstatesPlugin o) { return o.restoring; }
    static API core(EstatesPlugin o) { return o.core; }
    static Market.Sort marketSort(EstatesPlugin o) { return o.marketSort; }
    static boolean off(EstatesPlugin o, CommandSender sender, Feature... features) { return o.off(sender, features); }
    static SetupBar setupBar(EstatesPlugin o) { return o.setupBar; }
    static double resaleMaxPrice(EstatesPlugin o) { return o.resaleMaxPrice; }
    static Map<UUID, Object> signDialogs(EstatesPlugin o) { return o.signDialogs; }
    static void updateSigns(EstatesPlugin o, Plot plot) { o.marketActions().updateSigns(plot); } // in EstatesMarketActions
    static boolean marketEnterButton(EstatesPlugin o) { return o.marketEnterButton; }
    static boolean resaleEnabled(EstatesPlugin o) { return o.resaleEnabled; }
    static boolean resaleRented(EstatesPlugin o) { return o.resaleRented; }
    static double resaleTax(EstatesPlugin o) { return o.resaleTax; }
    static void extend(EstatesPlugin o, Player player, Plot plot) { o.plotActions().extend(player, plot); } // in EstatesPlotActions
    static void info(EstatesPlugin o, CommandSender to, Plot plot) { o.plotActions().info(to, plot); } // in EstatesPlotActions
    static void take(EstatesPlugin o, Player player, Plot plot) { o.plotActions().take(player, plot); } // in EstatesPlotActions
    static EstatesPanels panelMenus(EstatesPlugin o) { return o.panelMenus; }
    static void panelMenus(EstatesPlugin o, EstatesPanels value) { o.panelMenus = value; }
    static double refundFraction(EstatesPlugin o) { return o.refundFraction; }
    static double sellFraction(EstatesPlugin o) { return o.sellFraction; }
    static long freeInactiveAfter(EstatesPlugin o) { return o.freeInactiveAfter; }
    static long warnBefore(EstatesPlugin o) { return o.warnBefore; }
    static void free(EstatesPlugin o, Plot plot) { o.snapshotActions().free(plot); } // in EstatesSnapshots
    static void restore(EstatesPlugin o, Plot plot, CommandSender report) { o.snapshotActions().restore(plot, report); } // in EstatesSnapshots
    static int restoreBlocksPerTick(EstatesPlugin o) { return o.restoreBlocksPerTick; }
    static java.util.concurrent.atomic.AtomicLong restoreBusy(EstatesPlugin o) { return o.restoreBusy; }
    static boolean restoreOnFree(EstatesPlugin o) { return o.restoreOnFree; }
    static java.util.concurrent.ConcurrentLinkedDeque<PlotSnapshot.Restore> restores(EstatesPlugin o) { return o.restores; }
    static String snapshotKey(EstatesPlugin o, Plot plot) { return o.snapshotKey(plot); }
    static java.util.concurrent.ExecutorService snapshotWriter(EstatesPlugin o) { return o.snapshotWriter; }
    static void snapshotWriter(EstatesPlugin o, java.util.concurrent.ExecutorService value) { o.snapshotWriter = value; }
    static PlotSnapshot snapshots(EstatesPlugin o) { return o.snapshots; }
    static String storageProblem(EstatesPlugin o) { return o.storageProblem; }
    static Vystorm.vystorm_core.schedule.TaskGroup tasks(EstatesPlugin o) { return o.tasks; }
    static Map<String, CommandSender> restoreReports(EstatesPlugin o) { return o.restoreReports; }
    static boolean recentEntry(EstatesPlugin o, Player player, Plot plot, String kind, long now) { return o.visitActions().recentEntry(player, plot, kind, now); } // in EstatesVisits
    static EstateFlags flags(EstatesPlugin o) { return o.flags; }
    static Map<UUID, org.bukkit.scheduler.BukkitTask> borders(EstatesPlugin o) { return o.borders; }
    static Map<UUID, Map<String, Long>> enterButtons(EstatesPlugin o) { return o.enterButtons; }
    static boolean enterMessages(EstatesPlugin o) { return o.enterMessages; }
    static boolean greetingsOn(EstatesPlugin o) { return o.greetingsOn; }
    static Map<UUID, Long> hubTeleports(EstatesPlugin o) { return o.hubTeleports; }
    static PlotAlerts alerts(EstatesPlugin o) { return o.alerts; }
    static void autoMode(EstatesPlugin o, AutoMode value) { o.autoMode = value; }
    static PlotWorldLooks looks(EstatesPlugin o) { return o.looks; }
    static void looks(EstatesPlugin o, PlotWorldLooks value) { o.looks = value; }
    static void setupBar(EstatesPlugin o, SetupBar value) { o.setupBar = value; }
    static SetupMenus setupMenus(EstatesPlugin o) { return o.setupMenus; }
    static void setupMenus(EstatesPlugin o, SetupMenus value) { o.setupMenus = value; }
    static java.util.Set<UUID> closingInventories(EstatesPlugin o) { return o.closingInventories; }
    static boolean protectUnowned(EstatesPlugin o) { return o.protectUnowned; }
    static boolean protectExplosions(EstatesPlugin o) { return o.protectExplosions; }
    static boolean protectFluids(EstatesPlugin o) { return o.protectFluids; }
    static boolean protectHoppers(EstatesPlugin o) { return o.protectHoppers; }
    static boolean protectMobGrief(EstatesPlugin o) { return o.protectMobGrief; }
    static int guestLimit(EstatesPlugin o) { return o.guestLimit; }
    static long guestMaxDuration(EstatesPlugin o) { return o.guestMaxDuration; }
    static void clearSign(EstatesPlugin o, Plot.SignAt at) { o.ownerActions().clearSign(at); } // in EstatesOwnerActions
    static int greetingMax(EstatesPlugin o) { return o.greetingMax; }
    static boolean mayCreate(EstatesPlugin o, Player player) { return o.mayCreate(player); }
    static void announceAvailable(EstatesPlugin o, Plot plot, double price, boolean resale, UUID seller, double previousPrice) { o.alertActions().announceAvailable(plot, price, resale, seller, previousPrice); } // in EstatesAlerts
    static File alertsFile(EstatesPlugin o) { return o.alertsFile; }
    static void alertsFile(EstatesPlugin o, File value) { o.alertsFile = value; }
    static String alertsProblem(EstatesPlugin o) { return o.alertsProblem; }
    static void alertsProblem(EstatesPlugin o, String value) { o.alertsProblem = value; }
    static Money eco(EstatesPlugin o) { return o.moneyActions().eco(); } // in EstatesMoneyActions
    static boolean pay(EstatesPlugin o, Player player, Plot plot, double amount) { return o.moneyActions().pay(player, plot, amount); } // in EstatesMoneyActions
    static boolean refund(EstatesPlugin o, OfflinePlayer player, double amount) { return o.moneyActions().refund(player, amount); } // in EstatesMoneyActions
    static Money economy(EstatesPlugin o) { return o.economy; }
    static void economy(EstatesPlugin o, Money value) { o.economy = value; }
    static int limit(EstatesPlugin o, Player player) { return o.rules().limit(player); } // in EstatesRules
    static long reservedAndOwned(EstatesPlugin o, UUID player) { return o.rules().reservedAndOwned(player); } // in EstatesRules
    static Plot target(EstatesPlugin o, Player player, String[] args, int index) { return o.rules().target(player, args, index); } // in EstatesRules
    static boolean allowed(EstatesPlugin o, Player player, Block block) { return o.rules().allowed(player, block); } // in EstatesRules
    static boolean allowed(EstatesPlugin o, Player player, Block block, Plot.Role role) { return o.rules().allowed(player, block, role); } // in EstatesRules
    static Plot here(EstatesPlugin o, Player player) { return o.rules().here(player); } // in EstatesRules
    static String dateFormat(EstatesPlugin o) { return o.dateFormat; }
    static void dateFormat(EstatesPlugin o, String value) { o.dateFormat = value; }
    static int defaultLimit(EstatesPlugin o) { return o.defaultLimit; }
    static void payAuctionRefunds(EstatesPlugin o) { o.auctionActions().payAuctionRefunds(); } // in EstatesAuctionActions
    static void settleAuctions(EstatesPlugin o, long now) { o.auctionActions().settleAuctions(now); } // in EstatesAuctionActions
    static void resell(EstatesPlugin o, Player player, Plot plot, String value) { o.marketActions().resell(player, plot, value); } // in EstatesMarketActions
    static void enterButton(EstatesPlugin o, Player player, Plot plot) { o.marketActions().enterButton(player, plot); } // in EstatesMarketActions
    static boolean configLoaded(EstatesPlugin o) { return o.configLoaded; }
    static void configLoaded(EstatesPlugin o, boolean value) { o.configLoaded = value; }
    static String configProblem(EstatesPlugin o) { return o.configProblem; }
    static void configProblem(EstatesPlugin o, String value) { o.configProblem = value; }
    static void defaultLimit(EstatesPlugin o, int value) { o.defaultLimit = value; }
    static long durationConfig(EstatesPlugin o, String key, String fallback) { return o.durationConfig(key, fallback); }
    static void durationProblems(EstatesPlugin o, String value) { o.durationProblems = value; }
    static void flags(EstatesPlugin o, EstateFlags value) { o.flags = value; }
    static void freeInactiveAfter(EstatesPlugin o, long value) { o.freeInactiveAfter = value; }
    static void greetingMax(EstatesPlugin o, int value) { o.greetingMax = value; }
    static void guestLimit(EstatesPlugin o, int value) { o.guestLimit = value; }
    static void guestMaxDuration(EstatesPlugin o, long value) { o.guestMaxDuration = value; }
    static void marketDistance(EstatesPlugin o, boolean value) { o.marketDistance = value; }
    static Market.Settings marketSettings(EstatesPlugin o) { return o.marketSettings; }
    static void marketSettings(EstatesPlugin o, Market.Settings value) { o.marketSettings = value; }
    static void marketSort(EstatesPlugin o, Market.Sort value) { o.marketSort = value; }
    static void maxSnapshotBlocks(EstatesPlugin o, long value) { o.maxSnapshotBlocks = value; }
    static void plotMenu(EstatesPlugin o, boolean value) { o.plotMenu = value; }
    static void protectUnowned(EstatesPlugin o, boolean value) { o.protectUnowned = value; }
    static boolean rankingsReady(EstatesPlugin o) { return o.rankingsReady; }
    static boolean rankingsRefused(EstatesPlugin o) { return o.rankingsRefused; }
    static void rankingsRefused(EstatesPlugin o, boolean value) { o.rankingsRefused = value; }
    static void refundFraction(EstatesPlugin o, double value) { o.refundFraction = value; }
    static void resaleMaxPrice(EstatesPlugin o, double value) { o.resaleMaxPrice = value; }
    static void resaleTax(EstatesPlugin o, double value) { o.resaleTax = value; }
    static void restoreBlocksPerTick(EstatesPlugin o, int value) { o.restoreBlocksPerTick = value; }
    static void restoreOnFree(EstatesPlugin o, boolean value) { o.restoreOnFree = value; }
    static void storageProblem(EstatesPlugin o, String value) { o.storageProblem = value; }
    static boolean supportsAreaFlags(EstatesPlugin o) { return o.supportsAreaFlags; }
    static Feature.Switches switches(EstatesPlugin o) { return o.switches; }
    static void switches(EstatesPlugin o, Feature.Switches value) { o.switches = value; }
    static void warnBefore(EstatesPlugin o, long value) { o.warnBefore = value; }
    static void enterMessages(EstatesPlugin o, boolean value) { o.enterMessages = value; }
    static void greetingsOn(EstatesPlugin o, boolean value) { o.greetingsOn = value; }
    static void marketEnterButton(EstatesPlugin o, boolean value) { o.marketEnterButton = value; }
    static void protectExplosions(EstatesPlugin o, boolean value) { o.protectExplosions = value; }
    static void protectFluids(EstatesPlugin o, boolean value) { o.protectFluids = value; }
    static void protectHoppers(EstatesPlugin o, boolean value) { o.protectHoppers = value; }
    static void protectMobGrief(EstatesPlugin o, boolean value) { o.protectMobGrief = value; }
    static void resaleEnabled(EstatesPlugin o, boolean value) { o.resaleEnabled = value; }
    static void resaleRented(EstatesPlugin o, boolean value) { o.resaleRented = value; }
    static void sellFraction(EstatesPlugin o, double value) { o.sellFraction = value; }
    static void updateSign(EstatesPlugin o, Plot plot, Plot.SignAt at) { o.marketActions().updateSign(plot, at); } // in EstatesMarketActions
    static void load(EstatesPlugin o) { o.loading().load(); } // in EstatesLoading
    static void auctions(EstatesPlugin o, Auctions value) { o.auctions = value; }
    static String durationProblems(EstatesPlugin o) { return o.durationProblems; }
    static void showEntry(EstatesPlugin o, Player player, Plot plot, Location at) { o.visitActions().showEntry(player, plot, at); } // in EstatesVisits
    static AutoMode autoMode(EstatesPlugin o) { return o.autoMode; }
    static Map<UUID, EstatesAdminActions.Corner[]> selections(EstatesPlugin o) { return o.selections; }
    static void create(EstatesPlugin o, CommandSender sender, String[] args) { o.adminActions().create(sender, args); }
    static void create(EstatesPlugin o, CommandSender sender, String[] args, boolean preview) { o.adminActions().create(sender, args, preview); }
    static void takeSnapshot(EstatesPlugin o, String name, String storageKey, PlotSnapshot.Capture capture, CommandSender sender) { o.snapshotActions().takeSnapshot(name, storageKey, capture, sender); } // in EstatesSnapshots
    static void createTerms(EstatesPlugin o, Player player, String mode) { o.ownerActions().createTerms(player, mode); } // in EstatesOwnerActions
    static long maxSnapshotBlocks(EstatesPlugin o) { return o.maxSnapshotBlocks; }
    static void syncRegions(EstatesPlugin o) { o.regionActions().syncRegions(); }
    static Map<String, EstatesRegions.CachedRegion> regionCache(EstatesPlugin o) { return o.regionCache; }
    static double minimumBid(EstatesPlugin o, Auctions.Auction offer) { return o.quotes().minimumBid(offer); }
}
