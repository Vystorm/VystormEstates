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

    private record Corner(String world, int x, int y, int z) {}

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
    private final Map<UUID, Corner[]> selections = java.util.Collections.synchronizedMap(new HashMap<>());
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

    // ------------------------------------------------------------------ threads (Folia: one thread per region)

    /** Work about a player or entity on its thread: inline when already there (always on Paper); inline without tasks (tests). */
    static boolean onThread(EstatesPlugin plugin, Entity entity, Runnable work) {
        var group = plugin == null ? null : plugin.tasks;
        if (group == null) { work.run(); return true; }
        return group.runFor(entity, work);
    }

    /** Work for a player one tick later on his thread (menus open after the click event); inline without tasks (tests). */
    static void nextTick(EstatesPlugin plugin, Player player, Runnable work) {
        var group = plugin == null ? null : plugin.tasks;
        if (group == null) { work.run(); return; }
        group.entity(player, work);
    }

    /** Whether this thread may touch the place: always on Paper, on Folia only the thread of its region. */
    static boolean owns(Location at) { return !Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded() || Vystorm.vystorm_core.schedule.TaskGroup.owns(at); }

    /** Work about a place on the thread that owns it (Folia), else right here. */
    static void atPlace(EstatesPlugin plugin, Location at, Runnable work) {
        var group = plugin == null ? null : plugin.tasks;
        if (group == null || at == null || owns(at)) work.run();
        else group.region(at, work);
    }

    /** Every online player, on Folia each on his own thread (not while disabling: players cannot be touched then). */
    static void eachPlayer(EstatesPlugin plugin, java.util.function.Consumer<Player> work) {
        var group = plugin == null ? null : plugin.tasks;
        if (group != null && Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) {
            if (plugin.isEnabled()) group.eachPlayer(work);
            return;
        }
        for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) work.accept(player);
    }

    /** A player's command from a menu button, through Core (on his own thread on Folia). */
    static void command(EstatesPlugin plugin, Player player, String command) {
        var group = plugin == null ? null : plugin.tasks;
        if (group == null) player.performCommand(command);
        else group.command(player, command);
    }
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
    static final String MIN_CORE = "0.88.0";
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

    /**
     * One-time upgrades of an existing config.yml ({@link EstatesConfigMigration}); only the marker and the touched keys
     * are written, never the jar defaults. Runs once in onEnable before the settings are read; a reload sees the marker.
     */
    private void migrateConfig() {
        try {
            File file = new File(getDataFolder(), "config.yml");
            // A config.yml with a YAML error loads empty: never save over it (readConfig reports the error).
            if (file.exists() && YamlCheck.problem(file) != null) return;
            org.bukkit.configuration.file.FileConfiguration config = getConfig();
            if (file.exists() && config.getKeys(false).isEmpty()) return;
            int from = EstatesConfigMigration.migrator(getLogger()::info).migrate(config);
            if (from < EstatesConfigMigration.CURRENT) owner().saveConfig();
        } catch (RuntimeException failure) {
            getLogger().warning("config.yml could not be migrated: " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    public void onEnable() {
        core = CoreApi.api().orElseThrow();
        supportsAreaFlags = CoreApi.has("area-flags");

        core.admin().updates().spigot(owner(), 140053);
        owner().saveDefaultConfig();
        migrateConfig();
        lang = core.lang().register(owner());
        plots = new Plots(new File(getDataFolder(), "estates.yml"), getLogger(), core.data().files()::write);
        auctions = new Auctions(getDataFolder().toPath().resolve("auctions.yml"), core.data().files(), getLogger());
        plots.backgroundWrites();
        snapshots = new PlotSnapshot(getDataFolder().toPath().resolve("snapshots"), core.data().files());
        loadAlerts(new File(getDataFolder(), "alerts.yml"));
        load();
        getServer().getPluginManager().registerEvents(this, owner());
        handleBlockEvents(core.priority().stages());
        handleSharedEvents(core.priority().stages());
        getServer().getPluginManager().registerEvents(new MarketMenu.Clicks(this), owner());
        getServer().getPluginManager().registerEvents(new PlotMenu.Clicks(this), owner());
        if (!registerPanels()) try {
            core.gui().registerMenu(owner(), "plots", lang.ref("vmenu-plots"), org.bukkit.Material.OAK_DOOR,
                    player -> plotMenuEnabled() && player.hasPermission("vystormestates.use"), player -> PlotMenu.overview(this, player),
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.ECONOMY.group(), lang.ref("vmenu-plots-desc"));
            core.gui().registerMenu(owner(), "market", lang.ref("vmenu-market"), org.bukkit.Material.MAP,
                    player -> enabled(this, Feature.MARKET), player -> MarketMenu.open(this, player),
                    Vystorm.vystorm_core._uiMethods.menu.MenuCategory.ECONOMY.group(), lang.ref("vmenu-market-desc"));
        } catch (RuntimeException failure) {
            getLogger().log(Level.FINE, "No Core main menu entry", failure);
        }
        core.settings().config().register(owner(), "config.yml", this::load);
        declareSwitches(core.settings().config(), owner(), lang);
        core.settings().config().hidden(owner(), "config-version");
        try { registerPlaceholders(core.placeholders()); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Placeholders not registered", failure); }
        rankingsReady = true;
        applyRankings();
        registerCommands();
        core.admin().register(owner(), new AdminModule("estates", "Vystorm Estates", owner().getName(), "estates", "vystormestates.admin", "estates market",
                List.of(new AdminAction("create", lang.ref("qol-create"), "vystormestates.admin", "create", "", "/estates create", false),
                        new AdminAction("list", lang.ref("commands.estates.sub.list.description"), "vystormestates.admin", "list", "", "/estates list", false),
                        new AdminAction("reload", lang.ref("commands.estates.sub.reload.description"), "vystormestates.admin", "reload", "", "/estates reload", true))));
        tasks = core.tasks().of(owner(), "estates");
        tasks.timer(20L * 30, 20L * 60, this::tick);
        tasks.timer(1L, 1L, this::restoreStep);
        startSetup();
        EstatesMenuEntries.register(this, core, lang, this::here, (viewer, sub, name) -> ownerCommand(viewer, sub, new String[] {sub, name}));
    }

    /** Keeps the Core tutorial entry in sync with the current switch. */
    void registerTutorial() {
        if (!getConfig().getBoolean(Feature.TUTORIAL.path, true)) {
            try { core.gui().unregisterMenu(owner(), "tutorial"); }
            catch (LinkageError olderCore) { getLogger().fine("Tutorial removal needs a Core update or restart."); }
            return;
        }
        try { core.registerTutorial(owner()); } catch (RuntimeException noTutorial) { getLogger().fine("Tutorial not registered: " + noTutorial); }
    }

    /** Every switch in /vadmin features with its one-line description in the admin's language. */
    static void declareSwitches(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config, org.bukkit.plugin.Plugin plugin, Lang lang) {
        for (Feature feature : Feature.values()) {
            // a null label would leave the key path in /vadmin features (and drop any earlier label): pass the name (1.19.1)
            config.feature(plugin, feature.path, lang.ref(feature.label()), lang.ref(feature.description()));
            if (feature.needsRestart()) config.activation(plugin, feature.path, Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
        }
    }

    /** Registers /estates once; the subcommands of switched-off features stay out of help and tab completion (asked live). */
    private void registerCommands() {
        core.command().register(owner(), lang, commandSpec(this));
    }

    /** The namespace {@code estates} (server thread; empty while plots are switched off). */
    void registerPlaceholders(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface registry) {
        EstatesPlaceholders.register(registry, owner(), new EstatesPlaceholders.Source() {
            @Override public boolean on(Feature feature) { return enabled(EstatesPlugin.this, feature); }
            @Override public java.util.Collection<Plot> plots() { return plots == null ? List.of() : plots.all(); }
            @Override public Plot at(Player player) { return plots == null ? null : here(player); }
            @Override public long owned(UUID player) { return plots == null ? 0 : plots.ownedBy(player); }
            @Override public int limit(Player player) { return EstatesPlugin.this.limit(player); }
            @Override public String money(double amount) { return EstatesPlugin.this.money(amount); }
            @Override public String date(long millis) { return EstatesPlugin.this.date(millis); }
        }, key -> lang == null ? key : lang.ref(key));
    }

    // ---- rankings estates:plots and estates:area (1.20.0, Core 0.67.0) ----

    /** Set once the placeholders are registered at start; reloads before that do not offer rankings yet. */
    private boolean rankingsReady, rankingsRefused;

    /** Offers or removes the rankings after the switches were read; nothing at all on a Core older than 0.67.0. */
    void applyRankings() {
        if (core == null) return;
        Throwable refused = rankings(CoreApi.has("placeholder-rankings"), owner(), core::placeholders,
                enabled(this, Feature.RANKINGS), () -> plots == null ? List.of() : plots.all(), key -> lang == null ? key : lang.ref(key));
        if (refused != null && !rankingsRefused) {
            rankingsRefused = true;
            java.util.logging.Logger log = getLogger();
            if (log != null) log.warning("Rankings not offered: " + refused);
        }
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

    /** The YAML error of config.yml found by the last load ("line L, column C: ..."), null when it parsed. */
    private String configProblem;
    private boolean configLoaded;

    /**
     * Reads config.yml for start and reload. A file with a YAML error is never saved over (Bukkit would hand back an
     * empty config, and a save would write only the added keys): it stays byte-identical, the error is logged once and
     * false is returned. At start getConfig() then holds the jar defaults; on a reload the last good settings stay.
     */
    boolean readConfig() {
        configProblem = YamlCheck.problem(new File(getDataFolder(), "config.yml"));
        if (configProblem != null) {
            getLogger().severe("config.yml has a YAML error at " + configProblem + ". The file was left unchanged; "
                    + (configLoaded ? "the last working settings stay in use." : "the default settings are used.") + " Fix it and run /estates reload.");
            return false;
        }
        reloadConfig();
        boolean newDefaults = false;
        for (String key : List.of("guests.max-duration", "guests.max-per-plot")) {
            if (!getConfig().contains(key, true)) {
                getConfig().set(key, key.endsWith("duration") ? "7d" : 10);
                newDefaults = true;
            }
        }
        if (newDefaults) saveConfig();
        return true;
    }

    private void load() {
        if (!readConfig() && configLoaded) return;
        configLoaded = true;
        Feature.Switches before = switches;
        switches = Feature.Switches.read(getConfig());
        if (before == null || before.on(Feature.TUTORIAL) != switches.on(Feature.TUTORIAL)) registerTutorial();
        durationProblems = "";
        guestMaxDuration = durationConfig("guests.max-duration", "7d");
        guestLimit = Math.max(0, getConfig().getInt("guests.max-per-plot", 10));
        if (lang != null) lang.reload();
        flags = EstateFlags.load(supportsAreaFlags, core, owner(), lang);
        protectUnowned = enabled(this, Feature.UNOWNED);
        protectExplosions = enabled(this, Feature.EXPLOSIONS);
        protectFluids = enabled(this, Feature.FLUIDS);
        protectHoppers = enabled(this, Feature.HOPPERS);
        protectMobGrief = enabled(this, Feature.MOB_GRIEF);
        refundFraction = Math.clamp(finiteConfig("refund.leave-rent", 0.5), 0, 1);
        sellFraction = Math.clamp(finiteConfig("refund.sell-bought", 0.5), 0, 1);
        defaultLimit = Math.max(0, getConfig().getInt("plots-per-player", 3));
        warnBefore = durationConfig("warn-before", "1d");
        dateFormat = getConfig().getString("date-format", "dd.MM. HH:mm");
        restoreOnFree = enabled(this, Feature.SNAPSHOTS) && enabled(this, Feature.RESTORE_WHEN_FREED);
        maxSnapshotBlocks = Math.max(1000, getConfig().getLong("snapshots.max-blocks", 500_000));
        restoreBlocksPerTick = Math.clamp(getConfig().getInt("snapshots.blocks-per-tick", 8_000), 100, 200_000);
        enterMessages = enabled(this, Feature.ENTER_MESSAGES);
        greetingsOn = enabled(this, Feature.GREETINGS);
        greetingMax = Math.clamp(getConfig().getInt("greetings.max-length", 64), 8, 200);
        plotMenu = enabled(this, Feature.PLOT_MENU);
        resaleEnabled = enabled(this, Feature.RESALE);
        resaleRented = getConfig().getBoolean("resale.rented-plots", true);
        resaleTax = Math.clamp(finiteConfig("resale.tax", 0), 0, 1);
        resaleMaxPrice = Math.max(0, finiteConfig("resale.max-price", 0));
        List<Double> steps = getConfig().isList("market.price-steps") ? getConfig().getDoubleList("market.price-steps") : List.of(100.0, 1000.0, 10000.0);
        marketSettings = new Market.Settings(resaleEnabled, steps, getConfig().getLong("market.size-small", 256),
                getConfig().getLong("market.size-large", 1024), getConfig().getInt("market.page-size", 45));
        marketSort = Market.parseSort(getConfig().getString("market.sort", "price"));
        marketDistance = enabled(this, Feature.MARKET_DISTANCE);
        marketEnterButton = enabled(this, Feature.MARKET) && enabled(this, Feature.ENTER_BUTTON);
        String inactive = getConfig().getString("inactive-owners.free-after", "0");
        try { freeInactiveAfter = inactive == null || inactive.trim().matches("0+[a-zA-Z]?") ? 0 : Durations.parse(inactive); }
        catch (IllegalArgumentException wrong) { freeInactiveAfter = 0; getLogger().warning("inactive-owners.free-after: '" + inactive + "' is not a duration like 60d, so it is off."); }
        restores.clear();
        restoring.clear();
        plots.load();
        storageProblem = plots.broken();
        if (before != null && before.on(Feature.AUCTIONS) && !switches.on(Feature.AUCTIONS) && auctions != null && !auctions.all().isEmpty()) {
            for (Player online : Bukkit.getOnlinePlayers()) if (online.hasPermission("vystormestates.admin")) auctionList(online);
            getLogger().info("Active auction holds: " + auctionNames());
        }
        plots.applyRentedResale(resaleRented);
        for (Plot plot : plots.all()) if (plot.mode == Plot.Mode.RENT && plot.resalePrice > 0) updateSigns(plot);
        syncRegions();
        if (rankingsReady) applyRankings();   // rankings.enabled and plots.enabled apply without a restart
        if (looks != null) looks.reload(getConfig());
        economy = Money.find(owner());
        if (economy == null) getLogger().info("No Vault economy found yet: only free plots (price 0) can be rented or bought until one is installed.");
        // help and tab completion ask the switches live; only send online players their command list again
        if (before != null && !before.equals(switches)) {
            try { core.command().refresh(); }
            catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Command list not sent again", failure); }
        }
    }

    // ---- plot alerts ----

    private final PlotAlerts alerts = new PlotAlerts();
    private File alertsFile;

    boolean alertsEnabled() { return enabled(this, Feature.PLOTS) && getConfig().getBoolean(Feature.ALERTS.path, true); }

    /** The YAML error alerts.yml had when it was read; it is copied aside before the first write. */
    private String alertsProblem;

    /** Reads alerts.yml once at start; a file with a YAML error is left as it is (and copied aside before a later write). */
    void loadAlerts(File file) {
        alertsFile = file;
        alertsProblem = YamlCheck.problem(file);
        if (alertsProblem != null) {
            getLogger().severe("alerts.yml has a YAML error at " + alertsProblem + "; plot alerts are not loaded. The file stays as it is until an alert changes, then it is copied aside first.");
            return;
        }
        if (file.exists()) alerts.load(org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file));
    }

    void saveAlerts() {
        if (alertsFile == null || !alerts.dirty()) return;
        try {
            if (alertsProblem != null && alertsFile.exists()) YamlCheck.backup(alertsFile, getLogger());
            alertsProblem = null;
            core.data().files().write(alertsFile.toPath(), alerts.save());
        } catch (IOException failure) { getLogger().warning("Could not save alerts.yml: " + failure); }
    }

    /** Tells watchers and matching price alerts that a plot is available now (chat when online, else the Core inbox). */
    void announceAvailable(Plot plot, double price, boolean resale, UUID seller) {
        announceAvailable(plot, price, resale, seller, 0);
    }

    private void announceAvailable(Plot plot, double price, boolean resale, UUID seller, double previousPrice) {
        if (!alertsEnabled() || plot == null) return;
        for (UUID id : alerts.matches(plot.name, price, seller)) {
            if (previousPrice > 0 && (alerts.of(id).maxPrice < price || alerts.of(id).maxPrice >= previousPrice)) continue;
            Player online = Bukkit.getPlayer(id);
            String key = resale ? "alert.resale" : "alert.free";
            if (online != null) core.compat().platform().sendMessage(online, lang.component(online, key, "name", plot.name, "price", money(price), "world", plot.world)
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/estates market " + plot.name)));
            else core.message().inbox().send(owner(), id, key + "-inbox", "name", plot.name, "price", money(price), "world", plot.world);
        }
    }

    /** {@code /estates alerts [watch [plot] | price <amount|off>]}. */
    PlotAlerts.Alerts alertSettings(Player p) { return alerts.of(p.getUniqueId()); }

    void alertsCommand(Player player, String action, String value) {
        if (!alertsEnabled()) { lang.send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        if (action == null) {
            PlotAlerts.Alerts mine = alerts.of(player.getUniqueId());
            if (mine.empty()) { lang.send(player, "alert.none"); return; }
            if (!mine.plots.isEmpty()) lang.send(player, "alert.watching", "plots", String.join(", ", mine.plots));
            if (mine.maxPrice > 0) lang.send(player, "alert.price-set", "price", money(mine.maxPrice));
            return;
        }
        if (action.equals("watch")) {
            Plot plot = value == null ? here(player) : plots.named(value);
            if (plot == null) { lang.send(player, "unknown-plot", "name", value == null ? "" : value); return; }
            String result = alerts.toggle(player.getUniqueId(), plot.name);
            lang.send(player, "alert.watch-" + result, "name", plot.name, "max", PlotAlerts.MAX_WATCHED);
        } else if (action.equals("price")) {
            if (value == null || value.equalsIgnoreCase("off")) { alerts.maxPrice(player.getUniqueId(), 0); lang.send(player, "alert.price-off"); }
            else {
                double price;
                try { price = Double.parseDouble(value.replace(',', '.')); } catch (NumberFormatException bad) { price = -1; }
                if (!(price > 0) || Double.isInfinite(price)) { lang.send(player, "alert.usage"); return; }
                alerts.maxPrice(player.getUniqueId(), price);
                lang.send(player, "alert.price-set", "price", money(price));
            }
        } else { lang.send(player, "alert.usage"); return; }
        saveAlerts();
    }

    // ------------------------------------------------------------------ auctions

    boolean auctionsEnabled() { return enabled(this, Feature.PLOTS) && getConfig().getBoolean(Feature.AUCTIONS.path, true); }
    List<String> auctionNames() { return auctions == null ? List.of() : auctions.all().stream().map(Auctions.Auction::plot).toList(); }
    String left(CommandSender viewer, long millis) { return millis <= 0 ? lang.plain(viewer, "auction-awaiting") : Durations.format(millis); }

    /** Chat when online, otherwise a Core inbox note ({@code key}-inbox). */
    private boolean tell(UUID player, String key, Object... placeholders) {
        Player online = Bukkit.getPlayer(player);
        if (online != null) { lang.send(online, key, placeholders); return true; }
        try { return core.message().inbox().send(owner(), player, key + "-inbox", placeholders); }
        catch (RuntimeException noInbox) { getLogger().fine("Inbox unavailable: " + noInbox); return false; }
    }

    /** The auction row of one plot (same text as {@code /estates auction}), or nothing when it is not up for auction. */
    Auctions.Auction marketAuction(Plot plot) {
        return auctions != null && auctionsEnabled() ? auctions.of(plot.name).orElse(null) : null;
    }

    double marketPrice(Plot plot) {
        Auctions.Auction offer = marketAuction(plot);
        return offer == null ? Market.askedPrice(plot) : offer.hasBid() ? offer.bid() : offer.minimum();
    }

    private double minimumBid(Auctions.Auction offer) {
        return Math.max(0.01, offer.next(Math.max(0.01, finiteConfig("auctions.min-increment", 10))));
    }

    private List<String> bidSuggestion(String name) {
        Plot plot = name == null ? null : plotNamed(name);
        Auctions.Auction offer = plot == null ? null : marketAuction(plot);
        return offer == null ? List.of() : List.of(Double.toString(minimumBid(offer)));
    }

    void promptBid(Player player, Plot plot) {
        Auctions.Auction offer = marketAuction(plot);
        if (offer == null || plotNamed(plot.name) != plot || !enabled(this, Feature.MARKET) || !player.hasPermission("vystormestates.use")) return;
        auctionTerms(player, plot);
        double minimum = minimumBid(offer);
        dialogs().prompt(owner(), player, lang.ref("qol-bid"), lang.ref("panel.price"), Double.toString(minimum), text -> {
            double amount;
            try { amount = Double.parseDouble(text.trim().replace(',', '.')); }
            catch (NumberFormatException bad) { lang.send(player, "auction.usage"); return; }
            if (!Double.isFinite(amount) || amount <= 0 || amount < minimum) { lang.send(player, "auction.low", "next", money(minimum)); return; }
            confirm(player, "qol-bid", "qol-bid-confirm", () -> {
                if (enabled(this, Feature.MARKET) && player.hasPermission("vystormestates.use") && plotNamed(plot.name) == plot && offer.equals(marketAuction(plot)))
                    auctionBid(player, plot.name, Double.toString(amount));
                else lang.send(player, "market-gone", "name", plot.name);
            }, "name", plot.name, "price", money(amount));
        }, () -> {}, Player::isOnline);
    }

    void auctionLine(CommandSender sender, String plotName) {
        if (!auctionsEnabled() || auctions == null) return;
        Auctions.Auction a = auctions.of(plotName).orElse(null);
        if (a == null) return;
        double increment = Math.max(0.01, finiteConfig("auctions.min-increment", 10));
        lang.send(sender, a.hasBid() ? "auction.row" : "auction.row-empty", "name", a.plot(), "bid", money(a.bid()), "bidder", a.bidderName(),
                "next", money(a.next(increment)), "time", left(sender, a.end() - System.currentTimeMillis()), "bids", a.bids());
    }

    void auctionList(CommandSender sender) {
        if (!auctionsEnabled() && !sender.hasPermission("vystormestates.admin")) { lang.send(sender, "feature-off"); return; }
        if (!auctions.damagedNames().isEmpty()) lang.send(sender, "auction-repair", "name", String.join(", ", auctions.damagedNames()));
        List<Auctions.Auction> all = auctions.all();
        if (all.isEmpty()) { lang.send(sender, "auction.none"); return; }
        long now = System.currentTimeMillis();
        double increment = Math.max(0.01, finiteConfig("auctions.min-increment", 10));
        for (Auctions.Auction a : all) lang.send(sender, a.hasBid() ? "auction.row" : "auction.row-empty", "name", a.plot(), "bid", money(a.bid()), "bidder", a.bidderName(),
                "next", money(a.next(increment)), "time", left(sender, a.end() - now), "bids", a.bids());
    }

    void auctionTerms(CommandSender viewer, Plot plot) {
        if (plot.mode == Plot.Mode.RENT)
            lang.send(viewer, "bid-rent-terms", "period", Durations.format(plot.period), "price", money(plot.price));
        else lang.send(viewer, "bid-buy-terms");
    }

    void auctionStart(CommandSender sender, String name, String hoursText, String minimumText) {
        if (storageBlocked(sender)) return;
        if (!auctionsEnabled()) { lang.send(sender, "feature-off"); return; }
        Plot plot = name == null ? null : plots.named(name);
        if (plot == null) { lang.send(sender, "unknown-plot", "name", name == null ? "?" : name); return; }
        if (plot.owned()) { lang.send(sender, "auction.owned", "name", plot.name); return; }
        if (auctions.running(plot.name)) { lang.send(sender, "auction.already", "name", plot.name); return; }
        int hours;
        double minimum;
        try { hours = Integer.parseInt(hoursText); minimum = minimumText == null ? plot.price : Double.parseDouble(minimumText.replace(',', '.')); }
        catch (NumberFormatException bad) { lang.send(sender, "auction.usage"); return; }
        if (hours < 1 || hours > 720 || !Double.isFinite(minimum) || minimum < 0) { lang.send(sender, "auction.usage"); return; }
        if (plot.pendingRestore || restoring.containsKey(plot.name.toLowerCase(Locale.ROOT))) { lang.send(sender, "restoring", "name", plot.name); return; }
        if (minimum > 0 && eco() == null) { lang.send(sender, "no-economy"); return; }
        try { auctions.start(plot.name, plot.id, System.currentTimeMillis() + hours * 3_600_000L, minimum); }
        catch (IOException failure) { getLogger().log(Level.WARNING, "Could not save auctions.yml", failure); lang.send(sender, "auction.storage"); return; }
        lang.send(sender, "auction.started", "name", plot.name, "hours", hours, "minimum", money(minimum));
        auctionTerms(sender, plot);
        if (enabled(this, Feature.AUCTION_ANNOUNCE))
            for (Player online : Bukkit.getOnlinePlayers()) if (online.hasPermission("vystormestates.use") && !online.equals(sender) && !muted(online, "auctions")) {
                lang.send(online, "auction.announce", "name", plot.name, "world", plot.world, "minimum", money(minimum), "hours", hours);
                auctionTerms(online, plot);
            }
    }

    void auctionBid(Player player, String name, String amountText) {
        if (storageBlocked(player)) return;
        if (!auctionsEnabled()) { lang.send(player, "feature-off"); return; }
        Plot plot = name == null ? null : plots.named(name);
        if (plot == null || !auctions.running(plot.name)) { lang.send(player, "auction.unknown", "name", name == null ? "?" : name); return; }
        if (reservedAndOwned(player.getUniqueId()) >= limit(player)) { lang.send(player, "limit", "max", Integer.toString(limit(player))); return; }
        double amount;
        try { amount = Double.parseDouble(amountText.replace(',', '.')); } catch (NumberFormatException | NullPointerException bad) { lang.send(player, "auction.usage"); return; }
        double increment = Math.max(0.01, finiteConfig("auctions.min-increment", 10));
        Auctions.Auction current = auctions.of(plot.name).orElse(null);
        if (current == null || !current.matches(plot)) { lang.send(player, "auction-repair", "name", plot.name); return; }
        if (plot.pendingRestore) { lang.send(player, "restoring", "name", plot.name); return; }
        if (current.end() <= System.currentTimeMillis()) { lang.send(player, "auction.closed"); return; }
        if (player.getUniqueId().equals(current.bidder())) { lang.send(player, "auction.own"); return; }
        if (!Double.isFinite(amount) || amount < current.next(increment) || amount <= 0) { lang.send(player, "auction.low", "next", money(current.next(increment))); return; }
        inactivityPolicy(player, plot);
        if (!pay(player, plot, amount)) return;
        long now = System.currentTimeMillis();
        long within = Math.clamp(getConfig().getLong("auctions.extend-minutes", 2), 0, 60) * 60_000L;
        Auctions.BidResult result;
        try { result = auctions.bid(plot.name, player.getUniqueId(), player.getName(), amount, now, increment, within, within); }
        catch (IOException failure) { refund(player, amount); getLogger().log(Level.WARNING, "Could not save auctions.yml", failure); lang.send(player, "auction.storage"); return; }
        if (!result.code().equals("ok")) { refund(player, amount); lang.send(player, "auction." + result.code(), "name", plot.name, "next", money(current.next(increment))); return; }
        lang.send(player, "auction.bid", "name", plot.name, "bid", money(amount), "time", left(player, result.auction().end() - now));
        if (result.outbid() != null) payAuctionRefunds();
    }

    private void payAuctionRefunds() {
        try {
            auctions.payRefunds(r -> refund(Bukkit.getOfflinePlayer(r.player()), r.amount()),
                    r -> tell(r.player(), r.nextBid() > 0 ? "auction.outbid" : "auction.cancelled",
                            "name", r.plot(), "bid", money(r.nextBid()), "refund", money(r.amount())));
        } catch (IOException failure) { getLogger().log(Level.SEVERE, "Could not record auction refund", failure); }
    }

    void auctionCancel(CommandSender sender, String name) {
        if (storageBlocked(sender)) return;
        if (auctions == null) return;
        Auctions.Auction held = name == null ? null : auctions.of(name).orElse(null);
        Plot awarded = held == null ? null : plots.named(held.plot());
        if (held != null && held.matches(awarded) && (held.end() + "/" + held.bidder() + "/" + held.bid()).equals(awarded.lastAuctionAward)) {
            settleAuctions(System.currentTimeMillis());
            return;
        }
        Auctions.Auction a;
        try { a = name == null ? null : auctions.remove(name, true); }
        catch (IOException failure) { lang.send(sender, "auction.storage"); return; }
        if (a == null) { lang.send(sender, "auction.unknown", "name", name == null ? "?" : name); return; }
        if (a.hasBid()) payAuctionRefunds();
        lang.send(sender, "auction.cancel-done", "name", a.plot());
    }

    /** Deadlines: the highest bidder gets the plot; without bids it simply stays free. */
    private void settleAuctions(long now) {
        if (auctions == null) return;
        for (Auctions.Auction a : auctions.due(now)) {
            Plot plot = plots.named(a.plot());
            String award = a.end() + "/" + a.bidder() + "/" + a.bid();
            boolean awarded = a.matches(plot) && award.equals(plot.lastAuctionAward);
            try {
                if (!a.hasBid()) { auctions.remove(a.plot()); continue; }
                if (!awarded && a.matches(plot) && !plot.owned() && plot.pendingRestore) continue;
                if (!awarded && (!a.matches(plot) || plot.owned())) {
                    auctions.remove(a.plot(), true);
                    payAuctionRefunds();
                    continue;
                }
                if (!awarded) {
                    plot.owner = a.bidder();
                    plot.ownerName = a.bidderName();
                    plot.acceptedRent = plot.price;
                    plot.recordPayment(plot.mode == Plot.Mode.RENT ? now + plot.period : 0, a.bid());
                    plot.lastAuctionAward = award;
                    try { plots.saveConfirmed(); }
                    catch (IOException failure) {
                        plot.clearOwner();
                        plot.lastAuctionAward = null;
                        throw failure;
                    }
                }
                auctions.remove(a.plot());
            } catch (IOException failure) {
                getLogger().log(Level.SEVERE, "Could not settle auction " + a.plot(), failure);
                continue;
            }
            syncRegions();
            updateSigns(plot);
            getLogger().info("Auction of plot " + plot.name + " won by " + a.bidderName() + " for " + Money.plain(a.bid()) + ".");
            tell(a.bidder(), plot.mode == Plot.Mode.RENT ? "auction-rented" : "auction.won", "name", plot.name, "bid", money(a.bid()),
                    "until", date(plot.until), "price", money(plot.price), "period", Durations.format(plot.period));
        }
    }

    void save() {
        try { plots.save(); } catch (IOException failure) { getLogger().log(Level.SEVERE, "Could not save estates.yml", failure); }
        syncRegions();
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

    /**
     * Publishes every plot in Core's shared region register (kind {@code estate}), so other Vystorm plugins can ask
     * who owns a spot. Owner = UUID of the tenant/buyer; tags {@code estate} and {@code rent}/{@code buy};
     * attributes price, period, until.
     */
    /** What a plot's region was built from; the region is only built again when this changes. */
    private record RegionKey(String name, UUID world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, double price, long period, long until,
                             String ownerName, UUID owner, boolean rent, double resalePrice) {}

    private record CachedRegion(RegionKey key, Vystorm.vystorm_core.region.Region region) {}

    /** Plot name (lower case) → its last built region; building thousands of regions on every save was slow. */
    private final Map<String, CachedRegion> regionCache = new java.util.concurrent.ConcurrentHashMap<>();

    private void syncRegions() {
        if (!enabled(this, Feature.REGIONS)) {
            // regions.enabled (or plots.enabled) off: withdraw the plots from Core's shared region register
            regionCache.clear();
            try { core.area().regions().sync(owner(), "estate", List.of()); }
            catch (RuntimeException failure) { getLogger().log(Level.FINE, "Core region register not available", failure); }
            return;
        }
        List<Vystorm.vystorm_core.region.Region> regions = new ArrayList<>();
        Map<String, CachedRegion> still = new HashMap<>();
        for (Plot plot : plots.all()) {
            World world = Bukkit.getWorld(plot.world);
            if (world == null) continue;
            RegionKey key = new RegionKey(plot.name, world.getUID(), plot.minX, plot.minY, plot.minZ, plot.maxX, plot.maxY, plot.maxZ, plot.price, plot.period,
                    plot.until, plot.ownerName, plot.owner, plot.mode == Plot.Mode.RENT, resaleEnabled && plot.forResale() ? plot.resalePrice : -1);
            String name = plot.name.toLowerCase(Locale.ROOT);
            CachedRegion cached = regionCache.get(name);
            if (cached == null || !cached.key().equals(key)) cached = new CachedRegion(key, region(world, plot));
            still.put(name, cached);
            regions.add(cached.region());
        }
        regionCache.clear();
        regionCache.putAll(still);
        try { core.area().regions().sync(owner(), "estate", regions); }
        catch (RuntimeException failure) { getLogger().log(Level.FINE, "Core region register not available", failure); }
    }

    private Vystorm.vystorm_core.region.Region region(World world, Plot plot) {
        var shape = new Vystorm.vystorm_core.region.RegionShape.Box(world.getUID(), plot.minX, plot.minY, plot.minZ, plot.maxX, plot.maxY, plot.maxZ);
        Map<String, String> attributes = new HashMap<>();
        attributes.put("price", Double.toString(plot.price));
        attributes.put("period", Durations.format(plot.period));
        if (plot.until > 0) attributes.put("until", Long.toString(plot.until));
        if (plot.ownerName != null) attributes.put("owner-name", plot.ownerName);
        if (resaleEnabled && plot.forResale()) attributes.put("resale-price", Double.toString(plot.resalePrice));
        var region = Vystorm.vystorm_core.region.Region.of("estate", plot.name, shape)
                .withTags(java.util.Set.of("estate", plot.mode == Plot.Mode.RENT ? "rent" : "buy"))
                .withAttributes(attributes);
        return plot.owner == null ? region : region.withOwner(plot.owner.toString());
    }

    // ------------------------------------------------------------------ money

    /** The economy, looked up again lazily in case the economy plugin registered after us. */
    private Money eco() {
        if (economy == null) economy = Money.find(owner());
        return economy;
    }

    String money(double amount) {
        Money eco = eco();
        if (eco != null) try { return eco.format(amount); }
        catch (RuntimeException unavailable) { getLogger().fine("Economy formatter unavailable: " + unavailable); }
        return Money.plain(amount);
    }

    /** Takes {@code amount} from the player; true when paid (or free). */
    private boolean pay(Player player, Plot plot, double amount) {
        if (amount <= 0) return true;
        Money eco = eco();
        if (eco == null) { lang.send(player, "no-economy"); return false; }
        try {
            if (!eco.has(player, amount)) { lang.send(player, "too-poor", "price", money(amount)); return false; }
            if (eco.withdraw(player, amount)) return true;
        } catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Withdrawal failed for " + plot.name, failure); }
        lang.send(player, "charge-failed", "name", plot.name, "price", money(amount));
        return false;
    }

    private boolean refund(OfflinePlayer player, double amount) {
        if (amount <= 0) return true;
        Money eco = eco();
        if (Double.isFinite(amount) && eco != null && eco.deposit(player, amount)) return true;
        getLogger().severe("Could not pay " + Money.plain(amount) + " to " + player.getUniqueId() + ". Check the economy provider.");
        return false;
    }

    // ------------------------------------------------------------------ helpers

    private Plot here(Player player) {
        Location at = player.getLocation();
        return plots.at(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    private Plot target(Player player, String[] args, int index) {
        Plot plot = args.length > index ? plots.named(args[index]) : here(player);
        if (plot == null) lang.send(player, args.length > index ? "unknown-plot" : "not-in-plot", "name", args.length > index ? args[index] : "");
        return plot;
    }

    private long reservedAndOwned(UUID player) {
        return plots.ownedBy(player) + (auctions == null ? 0 : auctions.leading(player));
    }

    private int limit(Player player) {
        if (!enabled(this, Feature.LIMIT)) return Integer.MAX_VALUE; // plot-limit.enabled off: no limit
        int best = -1;
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue() || !info.getPermission().startsWith("vystormestates.limit.")) continue;
            try { best = Math.max(best, Integer.parseInt(info.getPermission().substring("vystormestates.limit.".length()))); } catch (NumberFormatException ignored) { }
        }
        return best >= 0 ? best : defaultLimit;
    }

    String date(long millis) {
        SimpleDateFormat format;
        try { format = new SimpleDateFormat(dateFormat, Locale.ROOT); }
        catch (IllegalArgumentException invalid) {
            getLogger().warning("Invalid date-format; using dd.MM. HH:mm.");
            dateFormat = "dd.MM. HH:mm";
            format = new SimpleDateFormat(dateFormat, Locale.ROOT);
        }
        return format.format(new Date(millis)) + " " + format.getTimeZone().getID();
    }

    String deadline(CommandSender viewer, long millis) {
        long left = Math.max(0, millis - System.currentTimeMillis());
        long seconds = left / 1000;
        String unit = seconds >= 86400 ? "days" : seconds >= 3600 ? "hours" : seconds >= 60 ? "minutes" : "seconds";
        long amount = switch (unit) { case "days" -> seconds / 86400; case "hours" -> seconds / 3600; case "minutes" -> seconds / 60; default -> seconds; };
        return date(millis) + " (" + lang.plain(viewer, "remaining-" + unit, "n", amount) + ")";
    }

    /** Whether {@code player} may change blocks at the location (null player = environment). */
    private boolean allowed(Player player, Block block) {
        return allowed(player, block, Plot.Role.BUILD);
    }

    private boolean allowed(Player player, Block block, Plot.Role role) {
        if (!enabled(this, Feature.PROTECTION)) return true; // protection.enabled (or plots.enabled) off: plots protect nothing
        Plot plot = plots.at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (plot == null) return true;
        if (player != null && player.hasPermission("vystormestates.bypass")) return true;
        if (!plot.owned()) return !protectUnowned;
        return player != null && plot.may(player.getUniqueId(), role, System.currentTimeMillis(),
                enabled(this, Feature.MEMBERS), enabled(this, Feature.GUESTS), enabled(this, Feature.ROLES));
    }

    void deny(Player player, Block block, Plot.Role role) {
        Plot plot = plots.at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (plot == null) { deny(player); return; }
        core.compat().platform().sendActionBar(player, lang.component(player, plot.owned() ? "access-needed" : "vacant-locked",
                "name", plot.name, "right", lang.plain(player, "roles-" + role.name().toLowerCase(Locale.ROOT))));
    }

    void deny(Player player) { core.compat().platform().sendActionBar(player, lang.component(player, "protected")); }

    // ------------------------------------------------------------------ signs

    private static Plot.SignAt signAt(Block block) {
        return new Plot.SignAt(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    private void updateSigns(Plot plot) {
        // each sign on the thread of its place (Folia); on Paper right here
        for (Plot.SignAt at : List.copyOf(plot.signs)) {
            World world = Bukkit.getWorld(at.world());
            if (world == null) continue;
            atPlace(this, new Location(world, at.x(), at.y(), at.z()), () -> updateSign(plot, at));
        }
    }

    private void updateSign(Plot plot, Plot.SignAt at) {
        World world = Bukkit.getWorld(at.world());
        if (world == null || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) return;
        if (!(world.getBlockAt(at.x(), at.y(), at.z()).getState() instanceof Sign sign)) { plots.unlink(at); return; }
        var side = sign.getSide(Side.FRONT);
        boolean resale = resaleEnabled && plot.forResale();
        String state = !plot.owned() ? (plot.mode == Plot.Mode.RENT ? "sign-for-rent" : "sign-for-sale") : resale ? "sign-resale" : (plot.mode == Plot.Mode.RENT ? "sign-rented" : "sign-sold");
        String price = money(resale ? plot.resalePrice : plot.price);
        SignText.line(core.compat().platform(), side, 0, lang.component(org.bukkit.Bukkit.getConsoleSender(), "sign-title"));
        SignText.line(core.compat().platform(), side, 1, lang.component(org.bukkit.Bukkit.getConsoleSender(), "sign-name", "name", plot.name));
        SignText.line(core.compat().platform(), side, 2, lang.component(org.bukkit.Bukkit.getConsoleSender(), state + "-1", "price", price, "period", Durations.format(plot.period), "owner", plot.ownerName == null ? "" : plot.ownerName));
        SignText.line(core.compat().platform(), side, 3, lang.component(org.bukkit.Bukkit.getConsoleSender(), state + "-2", "price", price, "period", Durations.format(plot.period),
                "until", plot.until > 0 ? date(plot.until) : "", "owner", plot.ownerName == null ? "" : plot.ownerName));
        if (plot.pendingRestore) {
            SignText.line(core.compat().platform(), side, 2, lang.component(Bukkit.getConsoleSender(), "restoring", "name", plot.name));
            SignText.line(core.compat().platform(), side, 3, Component.empty());
        }
        sign.setWaxed(true);
        sign.update(true, false);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignWrite(SignChangeEvent event) {
        if (!enabled(this, Feature.SIGNS)) return; // signs.enabled off: [estate] signs stay plain signs
        Component first = SignText.line(event, 0);
        String header = first == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(first).trim();
        if (!header.equalsIgnoreCase("[estate]") && !header.equalsIgnoreCase("[plot]")) return;
        Player player = event.getPlayer();
        if (storageBlocked(player)) { event.setCancelled(true); return; }
        if (!player.hasPermission("vystormestates.admin")) { lang.send(player, "denied"); event.setCancelled(true); return; }
        Component second = SignText.line(event, 1);
        String name = second == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(second).trim();
        Plot plot = name.isEmpty() ? plots.at(event.getBlock().getWorld().getName(), event.getBlock().getX(), event.getBlock().getY() - 1, event.getBlock().getZ()) : plots.named(name);
        if (plot == null) { lang.send(player, "unknown-plot", "name", name); return; }
        Plot.SignAt at = signAt(event.getBlock());
        if (plots.bySign(at) == null && event.getBlock().getState() instanceof Sign sign && sign.isWaxed())
            plots.previouslyWaxed.add(at);
        plots.link(plot, at);
        save();
        nextTick(this, player, () -> updateSigns(plot));
        lang.send(player, "sign-linked", "name", plot.name);
    }

    /**
     * Stage ACT, registered in {@link #handleSharedEvents} for cancelled clicks too: a plot sign is bought, extended or
     * read even where another protection denies using blocks.
     */
    public void onSignClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        if (!enabled(this, Feature.SIGNS)) return; // signs.enabled off: plot signs do not react
        if (setupBar != null && setupBar.ownsInventory(event.getPlayer())) return; // the set-up tools never buy or extend
        if (!isSign(core.compat().platform(), event.getClickedBlock())) return;
        Plot plot = plots.bySign(signAt(event.getClickedBlock()));
        if (plot == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        updateSigns(plot);
        if (player.isSneaking()) { if (!off(player, Feature.INFO)) info(player, plot); return; }
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        if (plot.pendingRestore) { lang.send(player, "restoring", "name", plot.name); return; }
        if (signDialogs.containsKey(player.getUniqueId())) return;
        // same decision as the purchase button in /estates market
        switch (Market.route(plot, player.getUniqueId(), resaleEnabled)) {
            case TAKE -> confirmSign(player, plot, false);
            case RESALE -> offerResale(player, plot, true);
            case NONE -> { if (player.getUniqueId().equals(plot.owner) && plot.mode == Plot.Mode.RENT) confirmSign(player, plot, true); else if (!off(player, Feature.INFO)) info(player, plot); }
        }
    }

    // ------------------------------------------------------------------ market

    private final Map<UUID, Object> signDialogs = java.util.Collections.synchronizedMap(new HashMap<>());

    private void confirmSign(Player player, Plot plot, boolean extending) {
        UUID viewer = player.getUniqueId();
        double price = plot.price;
        long before = plot.until;
        Plot.Mode mode = plot.mode;
        boolean rent = mode == Plot.Mode.RENT;
        long next = rent ? plot.extendedUntil(System.currentTimeMillis()) : 0;
        if (next < 0) { lang.send(player, "prepay-limit", "until", deadline(player, before), "next", deadline(player, before - (plot.maxAhead - plot.period))); return; }
        Object token = new Object();
        if (signDialogs.putIfAbsent(viewer, token) != null) return;
        inactivityPolicy(player, plot);
        Runnable accept = () -> {
            if (!signDialogs.remove(viewer, token)) return;
            if (!player.isOnline() || !player.hasPermission("vystormestates.use") || !enabled(this, Feature.SIGNS)
                    || plotNamed(plot.name) != plot || plot.price != price || plot.mode != mode || plot.until != before
                    || (extending ? !viewer.equals(plot.owner) : plot.owned())) {
                lang.send(player, "market-gone", "name", plot.name);
                return;
            }
            if (extending) extend(player, plot); else take(player, plot);
        };
        dialog(player, rent ? "market-confirm-rent-title" : "market-confirm-buy-title",
                rent ? "sign-rent" : "market-confirm-buy", accept, () -> signDialogs.remove(viewer, token),
                "name", plot.name, "price", money(price), "until", rent ? deadline(player, next) : "-",
                "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxZ - plot.minZ + 1), "world", plot.world);
    }

    Market.Settings marketSettings() { return marketSettings; }

    Market.State marketState(Player player) {
        Market.State state = new Market.State(marketSort);
        var settings = player.getPersistentDataContainer().get(new org.bukkit.NamespacedKey(owner(), "market-filters"),
                org.bukkit.persistence.PersistentDataType.TAG_CONTAINER);
        if (settings != null) {
            var string = org.bukkit.persistence.PersistentDataType.STRING;
            try {
                state.kind = Market.Kind.valueOf(settings.getOrDefault(new org.bukkit.NamespacedKey(owner(), "kind"), string, "ALL"));
                state.size = Market.SizeClass.valueOf(settings.getOrDefault(new org.bukkit.NamespacedKey(owner(), "size"), string, "ANY"));
                state.sort = Market.Sort.valueOf(settings.getOrDefault(new org.bukkit.NamespacedKey(owner(), "sort"), string, marketSort.name()));
                state.price = settings.getOrDefault(new org.bukkit.NamespacedKey(owner(), "price"), org.bukkit.persistence.PersistentDataType.INTEGER, 0);
                state.world = settings.get(new org.bukkit.NamespacedKey(owner(), "world"), string);
            } catch (IllegalArgumentException obsolete) { return new Market.State(marketSort); }
        }
        return state;
    }

    void rememberMarket(Player player, Market.State state) {
        var data = player.getPersistentDataContainer();
        var settings = data.getAdapterContext().newPersistentDataContainer();
        var string = org.bukkit.persistence.PersistentDataType.STRING;
        settings.set(new org.bukkit.NamespacedKey(owner(), "kind"), string, state.kind.name());
        settings.set(new org.bukkit.NamespacedKey(owner(), "size"), string, state.size.name());
        settings.set(new org.bukkit.NamespacedKey(owner(), "sort"), string, state.sort.name());
        settings.set(new org.bukkit.NamespacedKey(owner(), "price"), org.bukkit.persistence.PersistentDataType.INTEGER, state.price);
        if (state.world != null) settings.set(new org.bukkit.NamespacedKey(owner(), "world"), string, state.world);
        data.set(new org.bukkit.NamespacedKey(owner(), "market-filters"), org.bukkit.persistence.PersistentDataType.TAG_CONTAINER, settings);
    }

    Market.Sort marketDefaultSort() { return marketSort; }

    boolean marketShowDistance() { return marketDistance; }

    boolean resaleEnabled() { return resaleEnabled; }

    double resaleTax() { return resaleTax; }

    boolean plotMenuEnabled() { return plotMenu; }

    boolean economyReady() { return eco() != null; }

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

    /** The purchase steps of the sign, for the market's rent/buy button. */
    Market.Purchases<Player> purchases() {
        return new Market.Purchases<>() {
            @Override public void take(Player player, Plot plot) { EstatesPlugin.this.take(player, plot); }

            @Override public void offerResale(Player player, Plot plot) { EstatesPlugin.this.offerResale(player, plot); }

            @Override public void confirmTake(Player player, Plot plot, Runnable yes) {
                // early, friendly refusals; take() checks all of this again after the dialog
                if (reservedAndOwned(player.getUniqueId()) >= limit(player)) { lang.send(player, "limit", "max", Integer.toString(limit(player))); return; }
                if (plot.price > 0 && eco() == null) { lang.send(player, "no-economy"); return; }
                if (plot.price > 0 && !eco().has(player, plot.price)) { lang.send(player, "too-poor", "price", money(plot.price)); return; }
                boolean rent = plot.mode == Plot.Mode.RENT;
                long until = rent ? plot.extendedUntil(System.currentTimeMillis()) : 0;
                if (rent && until < 0) { lang.send(player, "max-ahead"); return; }
                inactivityPolicy(player, plot);
                confirm(player, rent ? "market-confirm-rent-title" : "market-confirm-buy-title", rent ? "market-confirm-rent" : "market-confirm-buy", yes,
                        "name", plot.name, "price", money(plot.price), "period", Durations.format(plot.period), "ahead", Durations.format(plot.maxAhead),
                        "until", rent ? deadline(player, until) : "-", "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxZ - plot.minZ + 1), "world", plot.world);
            }

            @Override public boolean stillOffered(Plot plot, Plot.Mode mode, double price) {
                return plots.named(plot.name) == plot && !plot.owned() && plot.mode == mode && plot.price == price;
            }

            @Override public void gone(Player player, Plot plot) { lang.send(player, "market-gone", "name", plot.name); }
        };
    }

    /** {@code /estates market [plot]}: the overview, or straight the detail page of one plot on offer. */
    void market(Player player, String[] args) {
        if (off(player, Feature.MARKET)) return;
        if (args.length < 2) { MarketMenu.open(this, player); return; }
        Plot plot = plots.named(args[1]);
        if (plot == null) { lang.send(player, "unknown-plot", "name", args[1]); return; }
        MarketMenu.detail(this, player, plot, marketState(player));
    }

    /** Chat line with a button to the market page when walking into a plot on offer (once per plot per 10 minutes). */
    private void enterButton(Player player, Plot plot) {
        if (!marketEnterButton || !player.hasPermission("vystormestates.use") || Market.route(plot, player.getUniqueId(), resaleEnabled) == Market.Route.NONE) return;
        long now = System.currentTimeMillis();
        if (recentEntry(player, plot, "offer", now) || muted(player, "offers")) return;
        core.compat().platform().sendMessage(player, lang.component(player, "market-enter-chat", "name", plot.name, "price", money(Market.askedPrice(plot)))
                .append(Component.space())
                .append(lang.component(player, "market-enter-button")
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/estates market " + plot.name))
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(lang.component(player, "market-enter-hover", "name", plot.name)))));
    }

    // ------------------------------------------------------------------ resale

    /** The player may offer this plot to others (feature on, permission, plot kind allowed). */
    boolean resaleAllowed(Player player, Plot plot) {
        return resaleEnabled && player.hasPermission("vystormestates.resell") && plot.mayResell(resaleRented);
    }

    /** Sign click on a plot another player sells: confirm dialog with price and seller, then {@link #buyResale}. */
    private void offerResale(Player buyer, Plot plot) { offerResale(buyer, plot, false); }

    private void offerResale(Player buyer, Plot plot, boolean sign) {
        if (reservedAndOwned(buyer.getUniqueId()) >= limit(buyer)) { lang.send(buyer, "limit", "max", Integer.toString(limit(buyer))); return; }
        if (eco() == null) { lang.send(buyer, "no-economy"); return; }
        UUID seller = plot.owner;
        double price = plot.resalePrice;
        inactivityPolicy(buyer, plot);
        UUID viewer = buyer.getUniqueId();
        Object token = new Object();
        if (sign && signDialogs.putIfAbsent(viewer, token) != null) return;
        dialog(buyer, "resale-confirm-title", plot.mode == Plot.Mode.RENT ? "resale-confirm-rent" : "resale-confirm-buy",
                () -> { if (!sign || signDialogs.remove(viewer, token)) buyResale(buyer, plot, seller, price); },
                () -> { if (sign) signDialogs.remove(viewer, token); }, "name", plot.name, "owner", plot.ownerName, "price", money(price),
                "until", plot.until > 0 ? deadline(buyer, plot.until) : "-");
    }

    /**
     * Buys a resale plot, but only if it is still offered by the same seller for the same price (the dialog may be
     * answered much later). Both payments must succeed before ownership changes.
     */
    private void buyResale(Player buyer, Plot plot, UUID seller, double price) {
        if (storageBlocked(buyer)) return;
        if (!buyer.isOnline()) return;
        if (!buyer.hasPermission("vystormestates.use")) { lang.send(buyer, "denied"); return; }
        if (plot.pendingRestore || restoring.containsKey(plot.name.toLowerCase(Locale.ROOT))) { lang.send(buyer, "restoring", "name", plot.name); return; }
        long now = System.currentTimeMillis();
        if (!resaleEnabled || plots.named(plot.name) != plot || Bukkit.getWorld(plot.world) == null || !plot.forResale() || !seller.equals(plot.owner) || plot.resalePrice != price || plot.expired(now) || !plot.mayResell(resaleRented)) {
            lang.send(buyer, "resale-gone", "name", plot.name);
            return;
        }
        if (buyer.getUniqueId().equals(seller)) return;
        if (reservedAndOwned(buyer.getUniqueId()) >= limit(buyer)) { lang.send(buyer, "limit", "max", Integer.toString(limit(buyer))); return; }
        if (!pay(buyer, plot, price)) return;
        String sellerName = plot.ownerName;
        double share = Plot.sellerShare(price, resaleTax);
        OfflinePlayer paidTo = Bukkit.getOfflinePlayer(seller);
        if (!refund(paidTo, share)) {
            refund(buyer, price);
            lang.send(buyer, "failed");
            return;
        }
        plot.handOver(buyer.getUniqueId(), buyer.getName());
        if (plot.mode == Plot.Mode.BUY) plot.paidPurchase = price;
        save();
        updateSigns(plot);
        getLogger().info("Plot " + plot.name + " resold by " + sellerName + " to " + buyer.getName() + " for " + Money.plain(price) + " (seller got " + Money.plain(share) + ").");
        lang.send(buyer, "resale-bought", "name", plot.name, "owner", sellerName, "price", money(price));
        tell(seller, "seller-receipt", "name", plot.name, "player", buyer.getName(), "price", money(price), "tax", money(price - share), "share", money(share));
    }

    /** {@code /estates resell PRICE|off [plot]} after the owner check. */
    private void resell(Player player, Plot plot, String value) {
        if (!resaleEnabled) { lang.send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormestates.resell")) { lang.send(player, "denied"); return; }
        if (value.equalsIgnoreCase("off")) {
            if (plot.resalePrice <= 0) { lang.send(player, "resale-not-offered", "name", plot.name); return; }
            plot.resalePrice = 0;
            save();
            updateSigns(plot);
            lang.send(player, "resale-withdrawn", "name", plot.name);
            return;
        }
        if (!plot.mayResell(resaleRented)) { lang.send(player, "resale-no-rented"); return; }
        if (eco() == null) { lang.send(player, "no-economy"); return; }
        double price;
        try { price = Double.parseDouble(value.replace(',', '.')); } catch (NumberFormatException wrong) { lang.send(player, "usage-resell"); return; }
        if (!(price > 0) || Double.isInfinite(price)) { lang.send(player, "usage-resell"); return; }
        if (resaleMaxPrice > 0 && price > resaleMaxPrice) { lang.send(player, "resale-too-expensive", "max", money(resaleMaxPrice)); return; }
        double previousPrice = plot.resalePrice;
        boolean newOffer = !plot.forResale();
        plot.resalePrice = price;
        save();
        updateSigns(plot);
        if (!newOffer && price < previousPrice) announceAvailable(plot, price, true, player.getUniqueId(), previousPrice);
        if (newOffer) announceAvailable(plot, price, true, player.getUniqueId());
        lang.send(player, "resale-offered", "name", plot.name, "price", money(price), "share", money(Plot.sellerShare(price, resaleTax)));
    }

    /** Price prompt (Core dialog) for the resale button in the plot menu. */
    void promptResale(Player player, Plot plot) {
        if (off(player, Feature.RESALE)) return;
        dialogs().prompt(owner(), player, lang.ref("resale-prompt-title"), lang.ref("resale-prompt"), "",
                text -> ownerAction(player, "resell", text.trim(), plot.name), () -> { }, Player::isOnline);
    }

    // ------------------------------------------------------------------ plot menu

    Lang lang() { return lang; }

    private EstatesPanels panelMenus;

    private boolean registerPanels() {
        try {
            panelMenus = new EstatesPanels(this, core.gui().panels());
            panelMenus.register();
            return true;
        } catch (RuntimeException failure) {
            if (panelMenus != null) panelMenus.unregister();
            panelMenus = null;
            getLogger().log(Level.FINE, "Panels unavailable; using chest menus", failure);
            return false;
        }
    }

    boolean openPlotPanel(Player player, Plot plot, boolean members) {
        if (panelMenus == null) return false;
        try { return panelMenus.openPlots(player, plot, members); }
        catch (RuntimeException failure) {
            getLogger().log(Level.FINE, "Plot panel unavailable; using chest menu", failure);
            return false;
        }
    }

    boolean openMarketPanel(Player player, Plot plot, Market.State state) {
        if (panelMenus == null) return false;
        try { return panelMenus.openMarket(player, plot, state); }
        catch (RuntimeException failure) {
            getLogger().log(Level.FINE, "Market panel unavailable; using chest menu", failure);
            return false;
        }
    }

    java.util.Collection<Plot> plotList() { return plots.all(); }

    Plot plotNamed(String name) { return plots.named(name); }

    /** Runs {@code /estates <sub> <rest…>} for the player through the owner command checks. */
    void ownerAction(Player player, String sub, String... rest) {
        String[] args = new String[rest.length + 1];
        args[0] = sub;
        System.arraycopy(rest, 0, args, 1, rest.length);
        ownerCommand(player, sub, args);
    }

    /** Money back for {@code /estates leave|sell} right now. */
    double leaveRefund(Plot plot) {
        return plot.refund(System.currentTimeMillis(), plot.mode == Plot.Mode.RENT ? refundFraction : sellFraction);
    }

    void confirmLeave(Player player, Plot plot) {
        if (!canManage(player, plot, Feature.LEAVE)) return;
        UUID owner = plot.owner;
        long quotedAt = System.currentTimeMillis();
        double fraction = plot.mode == Plot.Mode.RENT ? refundFraction : sellFraction;
        double refund = plot.refund(quotedAt, fraction);
        long until = plot.until;
        double price = plot.price;
        boolean restore = snapshotRestored(plot);
        confirm(player, "leave-confirm-title", "qol-release", () -> {
            if (!canManage(player, plot, Feature.LEAVE) || !owner.equals(plot.owner) || plot.until != until
                    || plot.price != price || restore != snapshotRestored(plot)) { lang.send(player, "denied"); return; }
            if (fraction != (plot.mode == Plot.Mode.RENT ? refundFraction : sellFraction)
                    || plot.mode == Plot.Mode.RENT && System.currentTimeMillis() - quotedAt > 60_000L) {
                confirmLeave(player, plot);
                return;
            }
            if (!refund(Bukkit.getOfflinePlayer(owner), refund)) { lang.send(player, "failed"); return; }
            free(plot);
            save();
            lang.send(player, "left", "name", plot.name, "refund", money(refund));
        }, "name", plot.name, "refund", money(refund), "restore", lang.plain(player, restore ? "plots-yes" : "plots-no"));
    }

    boolean canManage(Player player, Plot plot, Feature feature) {
        return !storageBlocked(player) && enabled(this, feature) && player.hasPermission("vystormestates.use") && plotNamed(plot.name) == plot
                && PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"));
    }

    void confirmResign(Player player, Plot plot) {
        confirm(player, "qol-resign", "qol-resign-confirm", () -> {
            if (plotNamed(plot.name) == plot) resign(player, new String[]{"resign", plot.name});
            PlotMenu.overview(this, player);
        }, "name", plot.name);
    }

    void promptMember(Player player, Plot plot) {
        if (off(player, Feature.MEMBERS)) return;
        dialogs().prompt(owner(), player, lang.ref("member-prompt-title"), lang.ref("member-prompt"), "",
                text -> { if (!text.isBlank()) ownerAction(player, "add", text.trim(), plot.name); }, () -> { }, Player::isOnline);
    }

    /** Yes/cancel dialog through Core; {@code yes} runs on the server thread and must re-check everything. */
    void confirm(Player player, String titleKey, String messageKey, Runnable yes, Object... placeholders) {
        dialog(player, titleKey, messageKey, yes, () -> {}, placeholders);
    }

    void dialog(Player player, String titleKey, String messageKey, Runnable yes, Runnable cancel, Object... placeholders) {
        dialogs().open(owner(), player, new Vystorm.vystorm_core.compat.dialog.DialogRequest(
                lang.component(player, titleKey, placeholders),
                List.of(Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(lang.component(player, messageKey, placeholders))), List.of(),
                List.of(new Vystorm.vystorm_core.compat.dialog.DialogButton(lang.component(player, "confirm-yes"), (who, response) -> yes.run())),
                Player::isOnline, cancel));
    }

    DialogInterface dialogs() { return core.dialogs(); }

    private void take(Player player, Plot plot) {
        if (storageBlocked(player)) return;
        if (!player.isOnline()) return;
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        if (plot.pendingRestore || restoring.containsKey(plot.name.toLowerCase(Locale.ROOT))) { lang.send(player, "restoring", "name", plot.name); return; }
        if (auctions != null && auctions.running(plot.name)) { lang.send(player, "auction.running", "name", plot.name); return; }
        if (plots.named(plot.name) != plot || plot.owned() || Bukkit.getWorld(plot.world) == null) {
            lang.send(player, "market-gone", "name", plot.name); return;
        }
        if (reservedAndOwned(player.getUniqueId()) >= limit(player)) { lang.send(player, "limit", "max", Integer.toString(limit(player))); return; }
        long now = System.currentTimeMillis();
        if (plot.mode == Plot.Mode.RENT && plot.extendedUntil(now) < 0) { lang.send(player, "max-ahead"); return; }
        if (!pay(player, plot, plot.price)) return;
        plot.owner = player.getUniqueId();
        plot.ownerName = player.getName();
        plot.members.clear();
        plot.guests.clear();
        plot.roles.clear();
        plot.acceptedRent = plot.price;
        plot.recordPayment(plot.mode == Plot.Mode.RENT ? now + plot.period : 0, plot.price);
        save();
        updateSigns(plot);
        inactivityPolicy(player, plot);
        if (plot.mode == Plot.Mode.RENT) lang.send(player, "rented", "name", plot.name, "price", money(plot.price), "until", deadline(player, plot.until));
        else lang.send(player, "bought", "name", plot.name, "price", money(plot.price));
    }

    private void inactivityPolicy(CommandSender sender, Plot plot) {
        if (freeInactiveAfter > 0 && enabled(this, Feature.INACTIVE))
            lang.send(sender, "inactive-policy", "name", plot.name, "period", Durations.format(freeInactiveAfter));
    }

    private void extend(Player player, Plot plot) {
        if (storageBlocked(player)) return;
        long next = plot.extendedUntil(System.currentTimeMillis());
        if (next < 0) {
            lang.send(player, "prepay-limit", "until", deadline(player, plot.until), "next", deadline(player, plot.until - (plot.maxAhead - plot.period)));
            return;
        }
        if (!pay(player, plot, plot.price)) return;
        plot.acceptedRent = plot.price;
        plot.recordPayment(next, plot.price);
        save();
        updateSigns(plot);
        lang.send(player, "extended", "name", plot.name, "price", money(plot.price), "until", deadline(player, plot.until));
    }

    private void info(CommandSender to, Plot plot) {
        List<String> names = new ArrayList<>();
        for (UUID member : List.copyOf(plot.members)) {
            String name = Bukkit.getOfflinePlayer(member).getName();
            names.add(name == null ? member.toString().substring(0, 8) : name);
        }
        lang.send(to, plot.mode == Plot.Mode.RENT ? "info" : "purchase-info", "name", plot.name, "mode", plot.mode == Plot.Mode.RENT ? lang.plain(to, "mode-rent") : lang.plain(to, "mode-buy"),
                "price", money(plot.price), "period", Durations.format(plot.period), "owner", plot.owned() ? plot.ownerName : "-",
                "until", plot.until > 0 ? deadline(to, plot.until) : "-", "members", names.isEmpty() ? "-" : String.join(", ", names),
                "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxY - plot.minY + 1) + "×" + (plot.maxZ - plot.minZ + 1));
        inactivityPolicy(to, plot);
        if (resaleEnabled && plot.forResale()) lang.send(to, "info-resale", "name", plot.name, "owner", plot.ownerName, "price", money(plot.resalePrice));
        auctionLine(to, plot.name);
        lang.send(to, "info-bounds", "world", plot.world,
                "min", plot.minX + ", " + plot.minY + ", " + plot.minZ,
                "max", plot.maxX + ", " + plot.maxY + ", " + plot.maxZ);
    }

    // ------------------------------------------------------------------ expiry

    private void tick() {
        if (plots.broken() != null || !enabled(this, Feature.PLOTS)) return; // plots.enabled off: rents, auctions and inactive owners wait
        long now = System.currentTimeMillis();
        if (auctions != null) payAuctionRefunds();
        settleAuctions(now);
        boolean changed = false;
        for (Plot plot : plots.all()) {
            if (plot.owned() && plot.formerOwner != null) { plot.forgetFormer(); changed = true; }
            if (plot.pendingRestore && enabled(this, Feature.SNAPSHOTS) && !restoring.containsKey(plot.name.toLowerCase(Locale.ROOT))) restore(plot, null);
            if (plot.expireGuests(now)) changed = true;
            if (plot.expired(now)) {
                Player owner = Bukkit.getPlayer(plot.owner);
                Renewal renewal = plot.autoRenew && enabled(this, Feature.AUTO_RENEW) ? autoRenew(plot) : null;
                if (renewal == Renewal.PAID) {
                    if (owner != null) lang.send(owner, "auto-renewed", "name", plot.name, "price", money(plot.price), "until", date(plot.until));
                    updateSigns(plot);
                    changed = true;
                    continue;
                }
                if (renewal != null) {
                    String renewalFailure = renewal.name().toLowerCase(Locale.ROOT);
                    // A missing provider or rejected debit can be retried without releasing the land.
                    if (plot.recoveryUntil == 0 || !renewalFailure.equals(plot.recoveryReason)) {
                        plot.recoveryReason = renewalFailure;
                        plot.recoveryUntil = now + 86_400_000L;
                        if (!tell(plot.owner, "renew-" + renewalFailure, "name", plot.name, "until", date(plot.recoveryUntil), "price", money(plot.price))) {
                            plot.recoveryUntil = 0;
                            changed = true;
                            continue;
                        }
                        changed = true;
                    }
                    if (now < plot.recoveryUntil || renewal == Renewal.OUTAGE) continue;
                }
                tell(plot.owner, "expired", "name", plot.name);
                getLogger().info("Rent of plot " + plot.name + " by " + plot.ownerName + " ended.");
                free(plot);
                changed = true;
            } else if (plot.owned() && enabled(this, Feature.INACTIVE) && plot.abandoned(lastSeen(plot), now, freeInactiveAfter)) {
                if (plot.inactivityWarning == 0) {
                    plot.inactivityWarning = now + 86_400_000L;
                    if (!tell(plot.owner, "inactive-warning", "name", plot.name, "until", date(plot.inactivityWarning)))
                        plot.inactivityWarning = 0;
                    changed = true;
                    continue;
                }
                if (now < plot.inactivityWarning) continue;
                tell(plot.owner, "inactive-receipt", "name", plot.name, "until", date(now));
                getLogger().info("Plot " + plot.name + " of " + plot.ownerName + " is free again: nobody of owner and members was online for "
                        + Durations.format(freeInactiveAfter) + ". An admin can give it back in /estates admin.");
                UUID formerOwner = plot.owner;
                String formerName = plot.ownerName;
                List<UUID> formerMembers = new ArrayList<>(plot.members);
                free(plot);
                plot.remember(formerOwner, formerName, formerMembers, now);
                changed = true;
            } else if (plot.inactivityWarning != 0) {
                plot.inactivityWarning = 0;
                changed = true;
            } else if (enabled(this, Feature.RENT_WARNINGS) && plot.endsSoon(now, warnBefore)) {
                if (plot.warningDeadline != plot.until) {
                    boolean delivered = tell(plot.owner, plot.autoRenew && enabled(this, Feature.AUTO_RENEW) && !(plot.price > plot.acceptedRent)
                            ? "scheduled-renewal" : "expires-soon", "name", plot.name, "until", date(plot.until), "price", money(plot.price));
                    if (delivered) { plot.warningDeadline = plot.until; changed = true; }
                }
            }
        }
        if (changed) save();
    }

    /** When an inactive owner's plot is freed, 0 when it is not (off, unknown, online); for the admin menu. */
    long freesAt(Plot plot) {
        if (!plot.owned() || freeInactiveAfter <= 0 || !enabled(this, Feature.INACTIVE)) return 0;
        long seen = lastSeen(plot);
        return seen <= 0 ? 0 : Math.max(seen + freeInactiveAfter, plot.inactivityWarning);
    }

    /** Admin button: the plot freed for inactivity goes back to its former owner and members. */
    boolean giveBack(CommandSender admin, Plot plot) {
        if (!admin.hasPermission("vystormestates.admin") || plots.named(plot.name) != plot || !plot.mayGiveBack()) { lang.send(admin, "denied"); return false; }
        if (plot.pendingRestore || restoring.containsKey(plot.name.toLowerCase(Locale.ROOT)) || auctions != null && auctions.running(plot.name)) {
            lang.send(admin, "restoring", "name", plot.name);
            return false;
        }
        String former = plot.formerOwnerName;
        plot.giveBack(System.currentTimeMillis());
        plotChanged(plot);
        lang.send(admin, "setup.given-back", "player", former, "name", plot.name);
        getLogger().info("Plot " + plot.name + " was given back to " + former + " by " + admin.getName() + ".");
        return true;
    }

    /** Latest time the owner or a member was online (now when one of them is), 0 when unknown. */
    long lastSeen(Plot plot) {
        if (freeInactiveAfter <= 0) return 0;
        long latest = 0;
        List<UUID> people = new ArrayList<>(plot.members);
        people.add(plot.owner);
        for (UUID id : people) {
            OfflinePlayer player = Bukkit.getOfflinePlayer(id);
            if (player.isOnline()) return System.currentTimeMillis();
            long seen = player.getLastPlayed();
            if (seen <= 0) return 0; // Unknown history must not cause reclamation.
            latest = Math.max(latest, seen);
        }
        return latest;
    }

    enum Renewal { PAID, FUNDS, PRICE, OUTAGE }

    private Renewal autoRenew(Plot plot) {
        long next = plot.extendedUntil(System.currentTimeMillis());
        if (next < 0) return Renewal.OUTAGE;
        if (plot.price > plot.acceptedRent) return Renewal.PRICE;
        if (plot.price > 0) {
            Money bank = eco();
            if (bank == null) return Renewal.OUTAGE;
            OfflinePlayer tenant = Bukkit.getOfflinePlayer(plot.owner);
            try {
                if (!bank.has(tenant, plot.price)) return Renewal.FUNDS;
                if (!bank.withdraw(tenant, plot.price)) return Renewal.OUTAGE;
            } catch (RuntimeException unavailable) {
                getLogger().log(Level.WARNING, "Renewal payment unavailable for " + plot.name, unavailable);
                return Renewal.OUTAGE;
            }
        }
        plot.acceptedRent = plot.price;
        plot.recordPayment(next, plot.price);
        getLogger().info("Rent of plot " + plot.name + " by " + plot.ownerName + " renewed automatically.");
        return Renewal.PAID;
    }

    /** Owner gone: clear, update signs and, if a snapshot exists and restoring is on, put the plot back as it was. */
    private void free(Plot plot) {
        UUID previous = plot.owner;
        plot.clearOwner();
        if (restoreOnFree && snapshots.exists(snapshotKey(plot))) {
            plot.announceAfterRestore = true;
            restore(plot, null);
        } else announceAvailable(plot, plot.price, false, previous);
        updateSigns(plot);
    }

    private final Map<String, CommandSender> restoreReports = new java.util.concurrent.ConcurrentHashMap<>();

    private void restore(Plot plot, CommandSender report) {
        if (!plot.pendingRestore) {
            plot.pendingRestore = true;
            try { plots.saveConfirmed(); }
            catch (IOException failure) {
                getLogger().log(Level.SEVERE, "Could not persist pending rebuild " + plot.name, failure);
                if (report != null) lang.send(report, "failed");
                return;
            }
        }
        if (report != null) {
            restoreReports.put(plot.name, report);
            lang.send(report, "restoring", "name", plot.name);
        }
        World world = Bukkit.getWorld(plot.world);
        if (world == null) {
            if (report != null) lang.send(report, "restore-wait", "name", plot.name);
            return;
        }
        try {
            PlotSnapshot.Restore job = new PlotSnapshot.Restore(world, snapshots.load(snapshotKey(plot)), block ->
                    plots.at(plot.world, block.getX(), block.getY(), block.getZ()) == plot);
            PlotSnapshot.Restore previous = restoring.put(plot.name.toLowerCase(Locale.ROOT), job);
            if (previous != null) restores.remove(previous);
            restores.add(job);

        } catch (IOException failure) {
            getLogger().log(Level.WARNING, "Could not load snapshot of plot " + plot.name, failure);
            CommandSender recipient = restoreReports.remove(plot.name);
            if (recipient != null) lang.send(recipient, "failed");
        }
    }

    /** Chunks a snapshot copies per tick on the server thread (1.19.2; a 32x32 plot spans 4 to 9 chunks). */
    static final int SNAPSHOT_CHUNKS_PER_TICK = 16;
    /** Reads copied chunks and writes snapshot files, one job after another; started with the first snapshot. */
    private java.util.concurrent.ExecutorService snapshotWriter;

    /**
     * {@code /estates snapshot}: copies the plot's chunks a few per tick on the server thread; reading the blocks,
     * packing and writing the file happen on the snapshot thread, and the reply comes back on the server thread.
     */
    private void takeSnapshot(String name, String storageKey, PlotSnapshot.Capture capture, CommandSender sender) {
        lang.send(sender, "snapshot-queued", "name", name);
        if (snapshotWriter == null) snapshotWriter = java.util.concurrent.Executors.newSingleThreadExecutor(job -> {
            Thread thread = new Thread(job, "VystormEstates snapshots");
            thread.setDaemon(true);
            return thread;
        });
        java.util.concurrent.ExecutorService writer = snapshotWriter;
        boolean[] failed = {false};
        org.bukkit.scheduler.BukkitTask[] task = new org.bukkit.scheduler.BukkitTask[1];
        // Folia: the global clock hands one chunk at a time to the thread of its region; on Paper several per tick here
        boolean folia = Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded();
        java.util.concurrent.atomic.AtomicLong busySince = new java.util.concurrent.atomic.AtomicLong();
        task[0] = tasks.timer(1L, 1L, () -> {
            if (Bukkit.getWorld(capture.world().getName()) != capture.world()) { task[0].cancel(); lang.send(sender, "failed"); return; }
            if (!folia) { copySnapshotStep(name, storageKey, capture, sender, writer, failed, task[0], SNAPSHOT_CHUNKS_PER_TICK); return; }
            if (busySince.get() != 0) return;
            int[] next = capture.nextChunk();
            if (next == null) return;
            busySince.set(System.currentTimeMillis());
            tasks.region(capture.world(), next[0], next[1], () -> {
                try { copySnapshotStep(name, storageKey, capture, sender, writer, failed, task[0], 1); }
                finally { busySince.set(0); }
            });
        });
    }

    /** Copies the next {@code perStep} chunks of a snapshot (on the thread that owns them) and hands them to the writer. */
    private void copySnapshotStep(String name, String storageKey, PlotSnapshot.Capture capture, CommandSender sender,
                                  java.util.concurrent.ExecutorService writer, boolean[] failed, org.bukkit.scheduler.BukkitTask task, int perStep) {
        {
            List<org.bukkit.ChunkSnapshot> chunks;
            try { chunks = capture.copy(perStep); }
            catch (RuntimeException failure) {
                task.cancel();
                getLogger().log(Level.WARNING, "Could not capture " + name, failure);
                lang.send(sender, "failed");
                return;
            }
            boolean last = capture.copied();
            if (last) task.cancel();
            try {
                writer.execute(() -> {
                    try { if (!failed[0]) for (var chunk : chunks) capture.read(chunk); }
                    catch (RuntimeException failure) {
                        failed[0] = true;
                        getLogger().log(Level.WARNING, "Could not read the blocks of " + name, failure);
                    }
                    if (!last) return;
                    if (failed[0]) { onServerThread(() -> lang.send(sender, "failed")); return; }
                    if (capture.omissions == 0) { writeSnapshot(name, storageKey, capture, sender); return; }
                    onServerThread(() -> {
                        Runnable save = () -> {
                            Plot current = plotNamed(name);
                            if (current != null && current.id.toString().equals(storageKey) && sender.hasPermission("vystormestates.admin")
                                    && enabled(this, Feature.SNAPSHOTS) && !storageBlocked(sender))
                                writer.execute(() -> writeSnapshot(name, storageKey, capture, sender));
                        };
                        if (sender instanceof Player player)
                            nextTick(this, player, () -> confirm(player, "qol-admin", "snapshot-omissions", save, "name", name, "count", capture.omissions));
                        else {
                            lang.send(sender, "snapshot-omissions", "name", name, "count", capture.omissions);
                            save.run();
                        }
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException stopping) { task.cancel(); }
        }
    }

    private void writeSnapshot(String name, String storageKey, PlotSnapshot.Capture capture, CommandSender sender) {
        try {
            PlotSnapshot.Data data = capture.data();
            snapshots.save(storageKey, data);
            onServerThread(() -> lang.send(sender, "snapshot-saved", "name", name, "blocks", Integer.toString(data.blocks().length), "kinds", Integer.toString(data.palette().size())));
        } catch (IOException | RuntimeException failure) {
            getLogger().log(Level.WARNING, "Could not save snapshot of " + name, failure);
            onServerThread(() -> lang.send(sender, "failed"));
        }
    }

    void onServerThread(Runnable action) {
        try { tasks.now(action); } catch (RuntimeException stopping) { getLogger().fine("Reply dropped while stopping: " + stopping); }
    }

    /** Folia: when the region thread took the current rebuild step (0 = none running). */
    private final java.util.concurrent.atomic.AtomicLong restoreBusy = new java.util.concurrent.atomic.AtomicLong();

    private void restoreStep() {
        if (storageProblem != null || restores.isEmpty() || !enabled(this, Feature.SNAPSHOTS)) return; // a running restore pauses while snapshots are off
        PlotSnapshot.Restore job = restores.peekFirst();
        if (job == null) return;
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) {
            // Folia: the global clock hands the next blocks to the thread of their region; one step at a time
            if (restoreBusy.get() != 0) return;
            Location next = job.worldAvailable() ? job.nextLocation() : null;
            if (next == null) { finishRestore(job, !job.worldAvailable()); return; }
            restoreBusy.set(System.currentTimeMillis());
            tasks.region(next, () -> {
                boolean done, failed = false;
                try { done = job.step(restoreBlocksPerTick, EstatesPlugin::owns); }
                catch (RuntimeException failure) {
                    getLogger().log(Level.WARNING, "Rebuild interrupted, will retry", failure);
                    done = failed = true;
                }
                restoreBusy.set(0);
                if (done) { boolean unloaded = failed; onServerThread(() -> finishRestore(job, unloaded)); }
            });
            return;
        }
        boolean unloaded = !job.worldAvailable();
        try {
            if (!unloaded && !job.step(restoreBlocksPerTick)) return;
        } catch (RuntimeException failure) {
            getLogger().log(Level.WARNING, "Rebuild interrupted, will retry", failure);
            unloaded = true;
        }
        finishRestore(job, unloaded);
    }

    /** A rebuild ended (or its world is gone): the plot is told, saved and its signs updated. */
    private void finishRestore(PlotSnapshot.Restore job, boolean unloaded) {
        if (restores.peekFirst() != job) return;
        restores.removeFirst();
        String name = restoring.entrySet().stream().filter(e -> e.getValue() == job).map(Map.Entry::getKey).findFirst().orElse(null);
        if (name == null) return;
        restoring.remove(name);
        Plot plot = plots.named(name);
        if (plot == null) return;
        if (unloaded) {
            CommandSender report = restoreReports.get(name);
            if (report != null) lang.send(report, "restore-wait", "name", name);
            return;
        }
        plot.pendingRestore = false;
        boolean announce = plot.announceAfterRestore;
        plot.announceAfterRestore = false;
        try { plots.saveConfirmed(); }
        catch (IOException failure) {
            plot.pendingRestore = true;
            plot.announceAfterRestore = announce;
            getLogger().log(Level.SEVERE, "Could not persist completed rebuild " + name, failure);
            return;
        }
        CommandSender report = restoreReports.remove(name);
        if (report != null) lang.send(report, "restore-finished", "name", name, "skipped", job.skipped);
        updateSigns(plot);
        if (announce && !plot.owned() && (auctions == null || !auctions.running(plot.name))) announceAvailable(plot, plot.price, false, null);
    }

    /** Border of the plot as particles at the player's height for ten seconds. */
    void show(Player player, String[] args) {
        if (off(player, Feature.BORDER)) return;
        Plot plot = target(player, args, 1);
        if (plot != null) showBorder(player, plot);
    }

    private final Map<UUID, org.bukkit.scheduler.BukkitTask> borders = new java.util.concurrent.ConcurrentHashMap<>();

    void showBorder(Player player, Plot plot) {
        if (off(player, Feature.BORDER)) return;
        if (!plot.world.equals(player.getWorld().getName())) { lang.send(player, "other-world"); return; }
        var previous = borders.remove(player.getUniqueId());
        if (previous != null) previous.cancel();
        double[] heights = fullHeight(plot) ? new double[]{player.getLocation().getY() + 0.2} : new double[]{plot.minY + 0.1, plot.maxY + 0.9};
        double x0 = plot.minX, x1 = plot.maxX + 1, z0 = plot.minZ, z1 = plot.maxZ + 1;
        List<Vystorm.vystorm_core.visual.Point3> points = new ArrayList<>();
        int perEdgeX = (int) Math.clamp((x1 - x0) * 2, 4, 200), perEdgeZ = (int) Math.clamp((z1 - z0) * 2, 4, 200);
        for (double y : heights) {
            var p = (java.util.function.BiFunction<Double, Double, Vystorm.vystorm_core.visual.Point3>) (x, z) -> new Vystorm.vystorm_core.visual.Point3(x, y, z);
            points.addAll(core.particle().paths().line(p.apply(x0, z0), p.apply(x1, z0), perEdgeX));
            points.addAll(core.particle().paths().line(p.apply(x1, z0), p.apply(x1, z1), perEdgeZ));
            points.addAll(core.particle().paths().line(p.apply(x1, z1), p.apply(x0, z1), perEdgeX));
            points.addAll(core.particle().paths().line(p.apply(x0, z1), p.apply(x0, z0), perEdgeZ));
        }
        org.bukkit.Particle.DustOptions dust = new org.bukkit.Particle.DustOptions(plot.owned() ? org.bukkit.Color.fromRGB(0xE3B04B) : org.bukkit.Color.fromRGB(0x3A7D44), 1.4f);
        int[] runs = {0};
        org.bukkit.scheduler.BukkitTask[] handle = new org.bukkit.scheduler.BukkitTask[1];
        handle[0] = tasks.entityTimer(player, 0L, 10L, () -> {
            if (!player.isOnline() || !plot.world.equals(player.getWorld().getName()) || runs[0]++ >= 20) {
                handle[0].cancel();
                borders.remove(player.getUniqueId(), handle[0]);
                return;
            }
            core.particle().visuals().particles(player, org.bukkit.Particle.DUST, points, dust);
        });
        borders.put(player.getUniqueId(), handle[0]);
        lang.send(player, "showing", "name", plot.name);
    }

    /** Entering a plot (Core region events): owner or price in the action bar. */
    @EventHandler
    public void onEnter(Vystorm.vystorm_core.region.RegionEnterEvent event) {
        if (!enterMessages && !marketEnterButton) return;
        if (!"estate".equals(event.region().kind())) return;
        Plot plot = plots.named(event.region().id());
        if (plot == null) return;
        Player player = event.getPlayer();
        Location at = player.getLocation();
        if (flags != EstateFlags.NONE && !inside(plot, at)) {
            // Core can fire the entry from a move or teleport before Bukkit updates the player's location.
            nextTick(this, player, () -> {
                Location arrived = player.getLocation();
                if (player.isOnline() && plots.named(plot.name) == plot && inside(plot, arrived))
                    showEntry(player, plot, arrived);
            });
            return;
        }
        showEntry(player, plot, at);
    }

    private static boolean inside(Plot plot, Location at) {
        return plot.contains(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    private boolean recentEntry(Player player, Plot plot, String kind, long now) {
        Map<String, Long> recent = enterButtons.computeIfAbsent(player.getUniqueId(), unused -> new HashMap<>());
        recent.values().removeIf(time -> now - time >= 600_000L);
        return recent.putIfAbsent(kind + "/" + plot.name, now) != null;
    }

    private boolean muted(Player player, String kind) {
        return player.getPersistentDataContainer().has(new org.bukkit.NamespacedKey(owner(), "mute-" + kind),
                org.bukkit.persistence.PersistentDataType.BYTE);
    }

    void notices(Player player, String kind) {
        if (!List.of("offers", "greetings", "auctions").contains(kind)) { lang.send(player, "notices-usage"); return; }
        var key = new org.bukkit.NamespacedKey(owner(), "mute-" + kind);
        if (muted(player, kind)) player.getPersistentDataContainer().remove(key);
        else player.getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        lang.send(player, muted(player, kind) ? "notices-muted" : "notices-enabled", "kind", kind);
    }

    private void showEntry(Player player, Plot plot, Location at) {
        if (!flags.enterMessages().test(player, at)) return;
        enterButton(player, plot);
        if (!enterMessages || muted(player, "greetings") || recentEntry(player, plot, "greeting", System.currentTimeMillis())) return;
        if (plot.owned() && resaleEnabled && plot.forResale())
            core.compat().platform().sendActionBar(player, lang.component(player, "enter-resale", "name", plot.name, "owner", plot.ownerName, "price", money(plot.resalePrice)));
        else if (plot.owned() && greetingsOn && plot.greeting != null)
            core.compat().platform().sendActionBar(player, lang.component(player, "enter-greeting", "name", plot.name, "owner", plot.ownerName, "greeting", net.kyori.adventure.text.Component.text(plot.greeting)));
        else if (plot.owned()) core.compat().platform().sendActionBar(player, lang.component(player, "enter-owned", "name", plot.name, "owner", plot.ownerName));
        else core.compat().platform().sendActionBar(player, lang.component(player, plot.mode == Plot.Mode.RENT ? "enter-rent" : "enter-buy", "name", plot.name,
                "price", money(plot.price), "period", Durations.format(plot.period)));
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        UUID player = event.getPlayer().getUniqueId();
        if (closingInventories != null) closingInventories.remove(player);
        if (signDialogs != null) signDialogs.remove(player);
        enterButtons.remove(player);
        if (panelMenus != null) panelMenus.forget(player);
        if (setupMenus != null) setupMenus.forget(player);
        if (autoMode != null) autoMode.forget(player);
        if (hubTeleports != null) hubTeleports.remove(player);
        selections.remove(player);
    }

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

    /** The set-up bar, hub, admin menu, automatic modes, edge particles and holograms. */
    private void startSetup() {
        setupMenus = new SetupMenus(this);
        setupMenus.register();
        looks = new PlotWorldLooks(this);
        looks.reload(getConfig());
        autoMode = new AutoMode(this);
        setupBar = new SetupBar(this);
        setupBar.register(core.priority().stages());
        getServer().getPluginManager().registerEvents(new SetupChest.Clicks(this), owner());
        // left-behind holograms: a scan of every world is not allowed on Folia (they are not saved, so only a crash leaves one)
        if (!Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) for (World world : Bukkit.getWorlds()) {
            try { looks.sweep(world); } catch (RuntimeException | LinkageError unsupported) { getLogger().fine("Hologram sweep skipped: " + unsupported); }
        }
        tasks.timer(20L, 20L, setupBar::tick);
        tasks.timer(40L, Math.clamp(getConfig().getLong("edges.interval-ticks", 20L), 5L, 200L), looks::tickEdges);
        tasks.timer(60L, 40L, looks::tickHolograms);
    }

    boolean nameInUse(String name) { return plots.nameInUse(name); }

    Plot plotAt(Location at) { return at == null || at.getWorld() == null ? null : plots.at(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ()); }

    Plot overlapping(Plot candidate) { return plots.overlapping(candidate); }

    /** Area flag {@code plot-create} (Protect) at that spot; sends its own refusal. */
    boolean mayCreateAt(Player player, Location at) { return flags.create().test(player, at); }

    String addPlot(Plot plot) { return addPlot(plot, true); }

    /** Adds a new plot after the same checks as {@code /estates create}; the language key of the refusal, or null. */
    String addPlot(Plot plot, boolean saveNow) {
        if (storageProblem != null) return "failed";
        if (!plot.name.matches("[a-z0-9_-]{1,32}")) return "bad-name";
        if (plots.nameInUse(plot.name)) return "exists";
        if (plots.overlapping(plot) != null) return "setup.overlaps";
        plot.resaleSuspended = plot.mode == Plot.Mode.RENT && !resaleRented;
        plots.add(plot);
        if (saveNow) save();
        return null;
    }

    /** Links a sign block to a plot and writes it, like an admin's {@code [estate]} sign. */
    void linkSign(Plot plot, Block block) {
        Plot.SignAt at = signAt(block);
        if (plots.bySign(at) == null && block.getState() instanceof Sign sign && sign.isWaxed()) plots.previouslyWaxed.add(at);
        plots.link(plot, at);
        save();
        updateSigns(plot);
    }

    /** Saves a plot changed in the settings menu and writes its signs. */
    void plotChanged(Plot plot) {
        save();
        updateSigns(plot);
    }

    /**
     * Deletes a plot nobody owns (undo of the set-up bar and the grid). False when it has an owner, an auction or a
     * pending rebuild; true when it is gone (also when it was already gone). {@code sender} null = no message.
     */
    boolean removeUnowned(CommandSender sender, Plot plot) {
        if (plots.named(plot.name) != plot) return true;
        if (plot.owned() || plot.pendingRestore || restoring.containsKey(plot.name.toLowerCase(Locale.ROOT))
                || auctions != null && auctions.running(plot.name)) return false;
        try {
            if (snapshots != null) java.nio.file.Files.deleteIfExists(snapshots.file(plot.id.toString()));
        } catch (IOException failure) { getLogger().log(Level.WARNING, "Snapshot of " + plot.name + " not deleted", failure); }
        for (Plot.SignAt sign : List.copyOf(plot.signs)) clearSign(sign);
        plots.remove(plot);
        alerts.forget(plot.name);
        saveAlerts();
        save();
        if (sender != null) lang.send(sender, "deleted", "name", plot.name);
        return true;
    }

    /** The settings menu's "Set owner": the typed player owns the plot from now on (rent: one period, no payment). */
    void adminAssign(Player admin, Plot plot, String name) {
        if (!admin.hasPermission("vystormestates.admin") || plots.named(plot.name) != plot) { lang.send(admin, "denied"); return; }
        OfflinePlayer target = SetupMenus.findPlayer(name);
        if (target == null || target.getName() == null) { lang.send(admin, "setup.owner-unknown", "player", name == null ? "" : name.trim()); return; }
        if (plot.pendingRestore || auctions != null && auctions.running(plot.name)) { lang.send(admin, "restoring", "name", plot.name); return; }
        if (plot.owned()) plot.handOver(target.getUniqueId(), target.getName());
        else {
            plot.owner = target.getUniqueId();
            plot.ownerName = target.getName();
            plot.members.clear();
            plot.guests.clear();
            plot.roles.clear();
            plot.acceptedRent = plot.price;
            plot.recordPayment(plot.mode == Plot.Mode.RENT ? System.currentTimeMillis() + plot.period : 0, 0);
        }
        plotChanged(plot);
        lang.send(admin, "setup.owner-set", "player", target.getName(), "name", plot.name);
    }

    /** The area for {@code /estates auto} and {@code detect}: the set-up bar's corners, else pos1 and pos2. */
    AutoMode.Area selectedArea(Player player) {
        PlotDraft draft = setupBar == null ? null : setupBar.selection(player);
        if (draft != null) return new AutoMode.Area(draft.world(), draft.first().x(), draft.first().z(), draft.second().x(), draft.second().z());
        Corner[] corners = selections.get(player.getUniqueId());
        if (corners == null || corners[0] == null || corners[1] == null || !corners[0].world().equals(corners[1].world())) return null;
        return new AutoMode.Area(corners[0].world(), corners[0].x(), corners[0].z(), corners[1].x(), corners[1].z());
    }

    /** {@code /estates tp PLOT}. */
    void tpCommand(Player player, String name) {
        Plot plot = plots.named(name);
        if (plot == null) { lang.send(player, "unknown-plot", "name", name == null ? "" : name); return; }
        hubTeleport(player, plot, false);
    }

    /**
     * Teleport from the hub, {@code /estates tp} or the admin menu: needs {@code teleport.enabled} and
     * {@code vystormestates.teleport}; players wait {@code hub.teleport-cooldown} between teleports (admins and
     * {@code vystormestates.bypass} do not). Lands in front of the plot's sign, else on top of its centre.
     */
    void hubTeleport(Player player, Plot plot, boolean adminView) {
        if (!enabled(this, Feature.TELEPORT)) { lang.send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormestates.teleport") && !(adminView && player.hasPermission("vystormestates.admin"))) { lang.send(player, "denied"); return; }
        long cooldown = adminView || player.hasPermission("vystormestates.bypass") ? 0 : teleportCooldown();
        long now = System.currentTimeMillis();
        Long last = hubTeleports.get(player.getUniqueId());
        if (cooldown > 0 && last != null && now - last < cooldown) {
            lang.send(player, "setup.hub-cooldown", "left", Durations.format(cooldown - (now - last)));
            return;
        }
        hubTeleports.put(player.getUniqueId(), now);
        // the landing is looked up on the thread of the plot's place (Folia), the reply comes on the player's thread
        atPlace(this, MarketMenu.middle(plot), () -> {
            MarketMenu.Landing landing = MarketMenu.landing(plot);
            Location target = landing != null ? landing.location() : centre(plot);
            if (target == null) { hubTeleports.remove(player.getUniqueId(), now); lang.send(player, "no-landing", "name", plot.name); return; }
            core.compat().platform().teleportAsync(player, target).whenComplete((ok, failure) -> {
                if (failure != null || !Boolean.TRUE.equals(ok)) hubTeleports.remove(player.getUniqueId(), now);
                nextTick(this, player, () -> {
                    if (!player.isOnline()) return;
                    if (failure != null || !Boolean.TRUE.equals(ok)) lang.send(player, "failed");
                    else lang.send(player, "plot-teleported", "name", plot.name);
                });
            });
        });
    }

    long teleportCooldown() {
        String raw = getConfig().getString("hub.teleport-cooldown", "30s");
        if (raw == null || raw.isBlank() || raw.trim().matches("0+[a-zA-Z]?") || raw.equalsIgnoreCase("off")) return 0;
        try { return Durations.parse(raw); } catch (IllegalArgumentException wrong) { return 30_000L; }
    }

    /** On top of the plot's centre column, inside its height. */
    private static Location centre(Plot plot) {
        World world = Bukkit.getWorld(plot.world);
        if (world == null) return null;
        int x = (plot.minX + plot.maxX) / 2, z = (plot.minZ + plot.maxZ) / 2;
        // Folia: a column of another region is not read; the top of the plot is the fallback
        int y = owns(new Location(world, x, 0, z)) ? world.getHighestBlockYAt(x, z, org.bukkit.HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1 : plot.maxY;
        if (y < plot.minY || y > plot.maxY) y = Math.clamp(y, plot.minY + 1, Math.max(plot.minY + 1, plot.maxY - 1));
        return new Location(world, x + 0.5, y, z + 0.5, 0, 0);
    }

    // ------------------------------------------------------------------ protection

    /**
     * Block break and place go through Core's stages, so Core decides when they run among all Vystorm plugins: the
     * plot denies first (PROTECT), and a plot sign is only forgotten once its break is final (OBSERVE). None of the
     * handlers sees a cancelled event.
     */
    void handleBlockEvents(EventStages stages) {
        stages.handle(owner(), BlockBreakEvent.class, EventStage.PROTECT, this::onBreak);
        stages.handle(owner(), BlockBreakEvent.class, EventStage.OBSERVE, this::onSignBroken);
        stages.handle(owner(), BlockPlaceEvent.class, EventStage.PROTECT, this::onPlace);
    }

    /**
     * Every other event in which a plot protects something goes through Core's stages as well (PROTECT, skipped while
     * the event is cancelled), so no feature of another Vystorm plugin acts on what the plot denies. The click on a plot
     * sign is the plugin's own feature: ACT, and it also takes clicks that arrive cancelled.
     */
    void handleSharedEvents(EventStages stages) {
        stages.handle(owner(), org.bukkit.event.server.ServiceRegisterEvent.class, EventStage.OBSERVE, event -> economy = null);
        stages.handle(owner(), org.bukkit.event.server.ServiceUnregisterEvent.class, EventStage.OBSERVE, event -> economy = null);
        stages.handle(owner(), org.bukkit.event.world.ChunkLoadEvent.class, EventStage.OBSERVE, event -> {
            if (storageProblem != null) return;
            boolean changed = false;
            for (Plot.SignAt sign : plots.signsIn(event.getWorld().getName(), event.getChunk().getX(), event.getChunk().getZ())) {
                Plot active = plots.bySign(sign);
                if (active != null && enabled(this, Feature.SIGNS)) updateSign(active, sign);
                else if (plots.retiredSigns.remove(sign)) {
                    clearSign(sign);
                    plots.unlink(sign);
                    changed = true;
                }
            }
            if (changed) save();
        });
        stages.handle(owner(), PlayerInteractEvent.class, EventStage.PROTECT, this::onUse);
        stages.handle(owner(), PlayerInteractEvent.class, EventStage.ACT, true, this::onSignClick);
        stages.handle(owner(), PlayerInteractEntityEvent.class, EventStage.PROTECT, this::onEntityUse);
        stages.handle(owner(), PlayerBucketEmptyEvent.class, EventStage.PROTECT, this::onBucketEmpty);
        stages.handle(owner(), PlayerBucketFillEvent.class, EventStage.PROTECT, this::onBucketFill);
        stages.handle(owner(), InventoryOpenEvent.class, EventStage.PROTECT, this::onInventoryOpen);
        stages.handle(owner(), InventoryClickEvent.class, EventStage.PROTECT, this::onInventoryClick);
        stages.handle(owner(), InventoryDragEvent.class, EventStage.PROTECT, this::onInventoryDrag);
        stages.handle(owner(), EntityDamageByEntityEvent.class, EventStage.PROTECT, this::onHit);
        stages.handle(owner(), HangingBreakByEntityEvent.class, EventStage.PROTECT, this::onHangingBreak);
        stages.handle(owner(), VehicleDamageEvent.class, EventStage.PROTECT, this::onVehicleDamage);
        stages.handle(owner(), VehicleDestroyEvent.class, EventStage.PROTECT, this::onVehicleDestroy);
        stages.handle(owner(), EntityExplodeEvent.class, EventStage.PROTECT, this::onEntityExplode);
        stages.handle(owner(), BlockExplodeEvent.class, EventStage.PROTECT, this::onBlockExplode);
        stages.handle(owner(), BlockFromToEvent.class, EventStage.PROTECT, this::onFlow);
        stages.handle(owner(), org.bukkit.event.inventory.InventoryMoveItemEvent.class, EventStage.PROTECT, this::onItemMove);
        stages.handle(owner(), org.bukkit.event.entity.EntityChangeBlockEvent.class, EventStage.PROTECT, this::onEntityChangeBlock);
        stages.handle(owner(), org.bukkit.event.player.PlayerFishEvent.class, EventStage.PROTECT, this::onFish);
        stages.handle(owner(), org.bukkit.event.entity.EntityDamageEvent.class, EventStage.PROTECT, this::onBlastDamage);
        stages.handle(owner(), org.bukkit.event.hanging.HangingBreakEvent.class, EventStage.PROTECT, this::onHangingBlast);
        stages.handle(owner(), BlockPistonExtendEvent.class, EventStage.PROTECT, this::onPistonExtend);
        stages.handle(owner(), BlockPistonRetractEvent.class, EventStage.PROTECT, this::onPistonRetract);
    }

    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void onBreak(BlockBreakEvent event) {
        if (!enabled(this, Feature.PROTECTION)) return;
        Block block = event.getBlock();
        if (isSign(core.compat().platform(), block) && plots.bySign(signAt(block)) != null) {
            // only an admin removes a plot sign; onSignBroken then takes the link away
            if (storageBlocked(event.getPlayer()) || !event.getPlayer().hasPermission("vystormestates.admin")) { event.setCancelled(true); deny(event.getPlayer()); }
            return;
        }
        Plot.Role needed = !allowed(event.getPlayer(), block) ? Plot.Role.BUILD :
                holdsInventory(core.compat().platform(), block) && !allowed(event.getPlayer(), block, Plot.Role.CONTAINER) ? Plot.Role.CONTAINER : null;
        if (needed != null) { event.setCancelled(true); deny(event.getPlayer(), block, needed); }
    }

    /** Stage OBSERVE, registered in {@link #handleBlockEvents}: the plot sign is really gone, the plot loses its link. */
    public void onSignBroken(BlockBreakEvent event) {
        if (storageProblem != null) return;
        Block block = event.getBlock();
        if (!isSign(core.compat().platform(), block) || plots.bySign(signAt(block)) == null) return;
        plots.unlink(signAt(block));
        save();
    }

    /** Stage PROTECT, registered in {@link #handleBlockEvents}. */
    public void onPlace(BlockPlaceEvent event) {
        if (!allowed(event.getPlayer(), event.getBlock())) { event.setCancelled(true); deny(event.getPlayer(), event.getBlock(), Plot.Role.BUILD); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onUse(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null) return;
        boolean relevant = event.getAction() == Action.PHYSICAL || event.getAction() == Action.RIGHT_CLICK_BLOCK && (block.getType().isInteractable() || event.getItem() != null && !event.getItem().getType().isBlock());
        if (!relevant || isSign(core.compat().platform(), block) && plots.bySign(signAt(block)) != null) return;
        Plot.Role right = interactionRole(core.compat().platform(), block);
        if (!allowed(event.getPlayer(), block, right)) {
            event.setCancelled(true);
            if (event.getAction() != Action.PHYSICAL) deny(event.getPlayer(), block, right);
        } else if (right != Plot.Role.BUILD && !allowed(event.getPlayer(), block)) {
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        }
    }

    /** Type checks read only the state class, so the cheap non-snapshot state is enough (falls back to a snapshot on Spigot). */
    static boolean isSign(PlatformCompatInterface platform, Block block) {
        return platform.getState(block, false) instanceof Sign;
    }

    static boolean holdsInventory(PlatformCompatInterface platform, Block block) {
        return platform.getState(block, false) instanceof org.bukkit.inventory.InventoryHolder;
    }

    static Plot.Role interactionRole(PlatformCompatInterface platform, Block block) {
        if (holdsInventory(platform, block) || block.getType() == Material.ENDER_CHEST)
            return Plot.Role.CONTAINER;
        var data = block.getBlockData();
        if (data instanceof org.bukkit.block.data.Openable || data instanceof org.bukkit.block.data.type.Switch
                || org.bukkit.Tag.PRESSURE_PLATES.isTagged(block.getType())) return Plot.Role.VISITOR;
        return Plot.Role.BUILD;
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (!allowed(event.getPlayer(), event.getBlock())) { event.setCancelled(true); deny(event.getPlayer(), event.getBlock(), Plot.Role.BUILD); }
    }

    /** Recheck open containers too: a guest deadline or revocation can happen while the inventory stays open. */
    private boolean inventoryAllowed(Player player, org.bukkit.inventory.InventoryHolder holder) {
        if (holder instanceof org.bukkit.block.DoubleChest chest)
            return inventoryAllowed(player, chest.getLeftSide()) && inventoryAllowed(player, chest.getRightSide());
        if (holder instanceof org.bukkit.block.BlockState block) return allowed(player, block.getBlock(), Plot.Role.CONTAINER);
        if (holder instanceof Entity entity && !(entity instanceof org.bukkit.entity.HumanEntity))
            return allowed(player, entity.getLocation().getBlock(), Plot.Role.CONTAINER);
        return true;
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && !inventoryAllowed(player, event.getInventory().getHolder())) {
            event.setCancelled(true);
            deny(player);
        }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && !inventoryAllowed(player, event.getInventory().getHolder())) {
            event.setCancelled(true);
            closeDenied(player, event.getInventory());
        }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && !inventoryAllowed(player, event.getInventory().getHolder())) {
            event.setCancelled(true);
            closeDenied(player, event.getInventory());
        }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    private final java.util.Set<UUID> closingInventories = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private void closeDenied(Player player, org.bukkit.inventory.Inventory inventory) {
        if (!closingInventories.add(player.getUniqueId())) return;
        lang.send(player, "container-revoked");
        nextTick(this, player, () -> {
            closingInventories.remove(player.getUniqueId());
            if (player.isOnline() && inventory.getViewers().contains(player)) player.closeInventory();
        });
    }

    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!allowed(event.getPlayer(), event.getBlock())) { event.setCancelled(true); deny(event.getPlayer(), event.getBlock(), Plot.Role.BUILD); }
    }

    private static Player playerBehind(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) return shooter;
        return null;
    }

    private static boolean decoration(Entity entity) {
        return entity instanceof org.bukkit.entity.Hanging || entity instanceof org.bukkit.entity.ArmorStand || entity instanceof org.bukkit.entity.Animals
                || entity instanceof org.bukkit.entity.Villager || entity instanceof org.bukkit.entity.Vehicle;
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onHit(EntityDamageByEntityEvent event) {
        Player player = playerBehind(event.getDamager());
        if (player == null || !decoration(event.getEntity())) return;
        Block block = event.getEntity().getLocation().getBlock();
        if (!allowed(player, block) || event.getEntity() instanceof org.bukkit.inventory.InventoryHolder
                && !allowed(player, block, Plot.Role.CONTAINER)) { event.setCancelled(true); deny(player); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        Player player = event.getRemover() == null ? null : playerBehind(event.getRemover());
        if (!allowed(player, event.getEntity().getLocation().getBlock())) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onEntityUse(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (!(entity instanceof org.bukkit.entity.ItemFrame || entity instanceof org.bukkit.entity.ArmorStand || entity instanceof org.bukkit.entity.Villager
                || entity instanceof org.bukkit.entity.Vehicle || entity instanceof org.bukkit.entity.Animals)) return;
        Plot.Role right = entity instanceof org.bukkit.inventory.InventoryHolder ? Plot.Role.CONTAINER : Plot.Role.BUILD;
        if (!allowed(event.getPlayer(), entity.getLocation().getBlock(), right)) { event.setCancelled(true); deny(event.getPlayer()); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onVehicleDamage(VehicleDamageEvent event) {
        Player player = event.getAttacker() == null ? null : playerBehind(event.getAttacker());
        if (player != null && !vehicleAllowed(player, event.getVehicle())) { event.setCancelled(true); deny(player); }
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        Player player = event.getAttacker() == null ? null : playerBehind(event.getAttacker());
        if (player != null && !vehicleAllowed(player, event.getVehicle())) { event.setCancelled(true); deny(player); }
    }

    private boolean vehicleAllowed(Player player, org.bukkit.entity.Vehicle vehicle) {
        Block block = vehicle.getLocation().getBlock();
        return allowed(player, block) && (!(vehicle instanceof org.bukkit.inventory.InventoryHolder)
                || allowed(player, block, Plot.Role.CONTAINER));
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onEntityExplode(EntityExplodeEvent event) {
        if (protectExplosions) event.blockList().removeIf(block -> plots.at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()) != null);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onBlockExplode(BlockExplodeEvent event) {
        if (protectExplosions) event.blockList().removeIf(block -> plots.at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()) != null);
    }

    /** A plot that protects its blocks: owned, or unowned while unowned plots are protected. */
    private boolean guarded(Plot plot) {
        return plot != null && (plot.owned() || protectUnowned) && enabled(this, Feature.PROTECTION);
    }

    /**
     * Stage PROTECT, registered in {@link #handleSharedEvents}: a hopper or hopper minecart outside a plot (or in
     * another plot) cannot pull items out of a container inside it; a hopper inside may still push items out. Reads only the inventories' locations (no block
     * state copies), so busy hopper lines stay cheap; pushing items into a plot stays allowed.
     */
    public void onItemMove(org.bukkit.event.inventory.InventoryMoveItemEvent event) {
        if (!protectHoppers || event.getInitiator() != event.getDestination()) return; // pushing out of a plot is the owner's own hopper
        Plot source = plotAt(event.getSource().getLocation());
        if (source == null || !guarded(source)) return;
        if (plotAt(event.getDestination().getLocation()) != source) event.setCancelled(true);
    }

    private static boolean griefer(Entity entity) {
        return entity instanceof org.bukkit.entity.Enderman || entity instanceof org.bukkit.entity.Wither || entity instanceof org.bukkit.entity.Ravager
                || entity instanceof org.bukkit.entity.EnderDragon || entity instanceof org.bukkit.entity.Zombie;
    }

    /**
     * Stage PROTECT, registered in {@link #handleSharedEvents}: endermen, withers, ravagers, the dragon and zombies
     * breaking doors change no blocks inside plots; a player's projectile (decorated pots, chorus flowers, candles)
     * needs the build right there. Sheep, rabbits and falling sand keep their vanilla behaviour.
     */
    public void onEntityChangeBlock(org.bukkit.event.entity.EntityChangeBlockEvent event) {
        Entity entity = event.getEntity();
        Block block = event.getBlock();
        if (entity instanceof Projectile && playerBehind(entity) instanceof Player shooter) {
            if (!allowed(shooter, block)) event.setCancelled(true);
            return;
        }
        if (protectMobGrief && griefer(entity) && guarded(plots.at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ())))
            event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}: a fishing rod cannot pull animals, stands or vehicles out of a plot. */
    public void onFish(org.bukkit.event.player.PlayerFishEvent event) {
        Entity caught = event.getCaught();
        if (event.getState() != org.bukkit.event.player.PlayerFishEvent.State.CAUGHT_ENTITY || caught == null || caught instanceof Player || !decoration(caught)) return;
        if (!allowed(event.getPlayer(), caught.getLocation().getBlock())) { event.setCancelled(true); deny(event.getPlayer()); }
    }

    private static boolean blast(org.bukkit.event.entity.EntityDamageEvent.DamageCause cause) {
        return cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_EXPLOSION || cause == org.bukkit.event.entity.EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}: blasts (creepers, TNT, beds, anchors) leave armour stands and item frames in plots alone. */
    public void onBlastDamage(org.bukkit.event.entity.EntityDamageEvent event) {
        Entity entity = event.getEntity();
        if (!protectExplosions || !blast(event.getCause()) || !(entity instanceof org.bukkit.entity.ArmorStand || entity instanceof org.bukkit.entity.Hanging)) return;
        if (guarded(plotAt(entity.getLocation()))) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}: also blasts without an entity behind them (beds, respawn anchors). */
    public void onHangingBlast(org.bukkit.event.hanging.HangingBreakEvent event) {
        if (protectExplosions && event.getCause() == org.bukkit.event.hanging.HangingBreakEvent.RemoveCause.EXPLOSION && guarded(plotAt(event.getEntity().getLocation())))
            event.setCancelled(true);
    }

    /** Different plot (or plot vs. outside) on both sides → blocked. */
    private boolean crosses(Block from, Block to) {
        Plot a = plots.at(from.getWorld().getName(), from.getX(), from.getY(), from.getZ());
        Plot b = plots.at(to.getWorld().getName(), to.getX(), to.getY(), to.getZ());
        return a != b;
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onFlow(BlockFromToEvent event) {
        if (protectFluids && crosses(event.getBlock(), event.getToBlock())) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!protectFluids) return;
        for (Block block : event.getBlocks()) {
            if (crosses(event.getBlock(), block.getRelative(event.getDirection())) || crosses(event.getBlock(), block)) { event.setCancelled(true); return; }
        }
        if (crosses(event.getBlock(), event.getBlock().getRelative(event.getDirection()))) event.setCancelled(true);
    }

    /** Stage PROTECT, registered in {@link #handleSharedEvents}. */
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!protectFluids) return;
        for (Block block : event.getBlocks()) if (crosses(event.getBlock(), block)) { event.setCancelled(true); return; }
    }

    // ------------------------------------------------------------------ commands

    /**
     * {@code /estates} as a Vystorm Core command tree: names, aliases, usage and help come from {@code commands.estates.*}
     * in the language files (e.g. {@code /grundstuecke markt}, {@code /地产 市场}); English always works. The handlers get
     * the old argument array (subcommand first, keywords as English keys), so menus that call {@link #ownerAction} and
     * the command behave alike. {@code p} may be {@code null} in tests that only inspect names and help.
     */
    static CommandSpec commandSpec(EstatesPlugin p) {
        String admin = "vystormestates.admin", use = "vystormestates.use";
        return CommandSpec.command("estates")
                .aliases("estate")
                .executes(ctx -> {
                    if (!enabled(p, Feature.PLOTS)) p.lang().send(ctx.sender(), "feature-off");
                    else if (ctx.sender() instanceof Player player && p.hubOnBareCommand(player)) p.setupMenus().openHub(player);
                    else if (ctx.sender() instanceof Player player && p.menuOnBareCommand()) p.menu(player);
                    else ctx.registration().help(ctx.sender(), ctx.label(), 1);
                })
                .sub("menu", s -> gate(s, p, Feature.PLOT_MENU).permission(use).playerOnly().executes(ctx -> p.menu(ctx.player())))
                .sub("hub", s -> gate(s, p, Feature.HUB).permission(use).playerOnly().executes(ctx -> p.setupMenus().openHub(ctx.player())))
                .sub("tp", s -> gate(s, p, Feature.TELEPORT).permission("vystormestates.teleport").playerOnly()
                        .arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames())).executes(ctx -> p.tpCommand(ctx.player(), ctx.get("plot"))))
                .sub("createbar", s -> gate(s, p, Feature.SETUP_BAR).permission(admin).playerOnly()
                        .arg(Arg.word("action").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("exit"))))
                        .executes(ctx -> p.setupBar().command(ctx.player(), ctx.get("action") != null)))
                .sub("admin", s -> gate(s, p, Feature.ADMIN_MENU).permission(admin).playerOnly().executes(ctx -> p.setupMenus().openAdmin(ctx.player())))
                .sub("auto", s -> gate(s, p, Feature.AUTO_GRID).permission(admin).playerOnly()
                        .arg(Arg.word("size").suggests((ctx, prefix) -> List.of("16", "32", ctx.valueName("apply"), ctx.valueName("undo"), ctx.valueName("cancel"))))
                        .arg(Arg.word("road").optional().suggests(List.of("3", "5", "7")))
                        .arg(Arg.word("road-block").optional().suggests(List.of("STONE_BRICKS", "DIRT_PATH", "GRAVEL")))
                        .arg(Arg.word("border-block").optional().suggests(List.of("SMOOTH_STONE_SLAB", "OAK_FENCE", "none")))
                        .executes(ctx -> p.autoMode().command(ctx.player(), keyword(ctx, legacy(ctx, "auto"), 1, "apply", "undo", "cancel"))))
                .sub("detect", s -> gate(s, p, Feature.DETECTION).permission(admin).playerOnly()
                        .arg(Arg.word("action").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("list"), ctx.valueName("accept"), ctx.valueName("skip"), ctx.valueName("all"), ctx.valueName("cancel"))))
                        .arg(Arg.word("number").optional().suggests(List.of("1", "2")))
                        .executes(ctx -> p.autoMode().detectCommand(ctx.player(), keyword(ctx, legacy(ctx, "detect"), 1, "list", "accept", "skip", "all", "cancel"))))
                .sub("info", s -> gate(s, p, Feature.INFO).arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.plotNames()))
                        .executes(ctx -> p.infoCommand(ctx.sender(), legacy(ctx, "info"))))
                .sub("list", s -> gate(s, p, Feature.INFO).arg(Arg.word("filter").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("all"), ctx.valueName("free"), ctx.valueName("mine"))))
                        .executes(ctx -> p.list(ctx.sender(), keyword(ctx, legacy(ctx, "list"), 1, "all", "free", "mine"))))
                .sub("market", s -> gate(s, p, Feature.MARKET).playerOnly().arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.marketNames()))
                        .executes(ctx -> p.market(ctx.player(), legacy(ctx, "market"))))
                .sub("notices", s -> gate(s, p, Feature.PLOTS).permission(use).playerOnly().arg(Arg.word("kind").suggests(List.of("offers", "greetings", "auctions")))
                        .executes(ctx -> p.notices(ctx.player(), ctx.<String>get("kind"))))
                .sub("alerts", s -> gate(s, p, Feature.ALERTS).permission(use).playerOnly().executes(ctx -> p.alertsCommand(ctx.player(), null, null))
                        .sub("watch", w -> w.arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.plotNames()))
                                .executes(ctx -> p.alertsCommand(ctx.player(), "watch", ctx.get("plot"))))
                        .sub("price", w -> w.arg(Arg.word("amount").suggests((ctx, prefix) -> List.of(ctx.valueName("off"))))
                                .executes(ctx -> p.alertsCommand(ctx.player(), "price", ctx.keyword(ctx.get("amount"), "off") != null ? "off" : ctx.get("amount")))))
                .sub("auction", s -> (p == null ? s : s.visibleWhen(() -> enabled(p, Feature.PLOTS) && (enabled(p, Feature.AUCTIONS) || !p.auctionNames().isEmpty()))).permission(use).executes(ctx -> p.auctionList(ctx.sender()))
                        .sub("bid", w -> w.playerOnly().arg(Arg.word("plot").suggests((ctx, prefix) -> p.auctionNames())).arg(Arg.word("amount").suggests((ctx, prefix) -> p.bidSuggestion(ctx.get("plot"))))
                                .executes(ctx -> p.auctionBid(ctx.player(), ctx.get("plot"), ctx.get("amount"))))
                        .sub("start", w -> w.permission(admin).arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames())).arg(Arg.word("hours").suggests(List.of("6", "24", "72")))
                                .arg(Arg.word("minimum").optional().suggests(List.of("0", "100"))).executes(ctx -> p.auctionStart(ctx.sender(), ctx.get("plot"), ctx.get("hours"), ctx.get("minimum"))))
                        .sub("cancel", w -> w.permission(admin).arg(Arg.word("plot").suggests((ctx, prefix) -> p.auctionNames()))
                                .executes(ctx -> p.auctionCancel(ctx.sender(), ctx.get("plot")))))
                .sub("show", s -> gate(s, p, Feature.BORDER).playerOnly().arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.plotNames()))
                        .executes(ctx -> p.show(ctx.player(), legacy(ctx, "show"))))
                .sub("add", s -> owner(gate(s, p, Feature.MEMBERS), p, "add").arg(Arg.playerName("player")).arg(plotArg(p)))
                .sub("remove", s -> owner(gate(s, p, Feature.MEMBERS), p, "remove").arg(Arg.playerName("player")).arg(plotArg(p)))
                .sub("transfer", s -> owner(gate(s, p, Feature.TRANSFER), p, "transfer").arg(Arg.playerName("player")).arg(plotArg(p)))
                .sub("extend", s -> owner(gate(s, p, Feature.PLOTS), p, "extend").arg(plotArg(p, true)))
                .sub("autorenew", s -> owner(gate(s, p, Feature.AUTO_RENEW), p, "autorenew").arg(plotArg(p, true)))
                .sub("resell", s -> gate(s, p, Feature.RESALE).permission(use).playerOnly()
                        .arg(Arg.word("price").suggests((ctx, prefix) -> List.of(ctx.valueName("off"))))
                        .arg(plotArg(p))
                        .executes(ctx -> p.ownerCommand(ctx.player(), "resell", keyword(ctx, legacy(ctx, "resell"), 1, "off"))))
                .sub("greeting", s -> gate(s, p, Feature.GREETINGS).permission(use).playerOnly()
                        .arg(Arg.greedy("text").suggests((ctx, prefix) -> List.of(ctx.valueName("off"))))
                        .executes(ctx -> p.greeting(ctx.player(), ctx.get("text"), ctx.keyword(ctx.get("text"), "off") != null)))
                .sub("leave", s -> owner(gate(s, p, Feature.LEAVE), p, "leave").arg(plotArg(p)))
                .sub("sell", s -> owner(gate(s, p, Feature.LEAVE), p, "sell").arg(plotArg(p)))
                .sub("resign", s -> gate(s, p, Feature.MEMBERS).permission(use).playerOnly()
                        .arg(Arg.word("plot").optional().suggests((ctx, prefix) -> p.membershipNames(ctx.player())))
                        .executes(ctx -> p.resign(ctx.player(), legacy(ctx, "resign"))))
                .sub("guest", s -> gate(s, p, Feature.GUESTS).permission(use).playerOnly()
                        .arg(Arg.playerName("player"))
                        .arg(Arg.word("duration").suggests((ctx, prefix) -> List.of("1h", "1d", ctx.valueName("off"))))
                        .arg(plotArg(p))
                        .executes(ctx -> p.guest(ctx.player(), keyword(ctx, legacy(ctx, "guest"), 2, "off"))))
                .sub("guests", s -> gate(s, p, Feature.GUESTS).permission(use).playerOnly().arg(plotArg(p))
                        .executes(ctx -> p.guestList(ctx.player(), legacy(ctx, "guests"))))
                .sub("role", s -> gate(s, p, Feature.ROLES).permission(use).playerOnly().arg(Arg.playerName("player"))
                        .arg(Arg.word("right").suggests(List.of("visitor", "container", "build")))
                        .arg(Arg.word("state").suggests(List.of("on", "off"))).arg(plotArg(p))
                        .executes(ctx -> p.role(ctx.player(), legacy(ctx, "role"))))
                .sub("roles", s -> gate(s, p, Feature.ROLES).permission(use).playerOnly().arg(plotArg(p))
                        .executes(ctx -> p.roles(ctx.player(), legacy(ctx, "roles"))))
                .sub("pos1", s -> gate(s, p, Feature.PLOTS).permission(admin).playerOnly().executes(ctx -> p.adminCommand(ctx.sender(), "pos1", legacy(ctx, "pos1"))))
                .sub("pos2", s -> gate(s, p, Feature.PLOTS).permission(admin).playerOnly().executes(ctx -> p.adminCommand(ctx.sender(), "pos2", legacy(ctx, "pos2"))))
                .sub("create", s -> gate(s, p, Feature.PLOTS).permission(admin).playerOnly()
                        .arg(Arg.word("name").optional().suggests(List.of("plot-1")))
                        .arg(Arg.word("mode").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("rent"), ctx.valueName("buy"))))
                        .arg(Arg.word("price").optional().suggests(List.of("0", "100")))
                        .arg(Arg.word("period").optional().suggests(List.of("1d", "7d", "30d")))
                        .arg(Arg.word("max-ahead").optional().suggests(List.of("30d", "90d")))
                        .arg(Arg.word("full-height").optional().suggests((ctx, prefix) -> List.of(ctx.valueName("true"), ctx.valueName("false"))))
                        .executes(ctx -> p.adminCommand(ctx.sender(), "create",
                                keyword(ctx, keyword(ctx, legacy(ctx, "create"), 2, "rent", "buy"), 6, "true", "false", "full"))))
                .sub("delete", s -> destructiveAdmin(gate(s, p, Feature.PLOTS), p, "delete"))
                .sub("setprice", s -> admin(gate(s, p, Feature.PLOTS), p, "setprice").arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames())).arg(Arg.word("price").suggests(List.of("0", "100"))))
                .sub("reset", s -> destructiveAdmin(gate(s, p, Feature.PLOTS), p, "reset"))
                .sub("snapshot", s -> admin(gate(s, p, Feature.SNAPSHOTS), p, "snapshot").arg(Arg.word("plot").suggests((ctx, prefix) -> p.plotNames()))
                        .arg(Arg.word("min-y").optional()).arg(Arg.word("max-y").optional()))
                .sub("restore", s -> destructiveAdmin(gate(s, p, Feature.SNAPSHOTS), p, "restore"))
                .sub("reload", s -> s.permission(admin).executes(ctx -> p.reload(ctx.sender())))
                .build();
    }

    /**
     * Keeps a subcommand out of help and tab completion while its switch (or plots.enabled) is off, asked at every
     * completion so a switch applies at once; it still answers the off message.
     */
    static CommandSpec.Builder gate(CommandSpec.Builder sub, EstatesPlugin p, Feature feature) {
        return p == null ? sub : sub.visibleWhen(() -> enabled(p, feature));
    }

    private static Arg<String> plotArg(EstatesPlugin p) { return plotArg(p, false); }

    private static Arg<String> plotArg(EstatesPlugin p, boolean rentals) {
        return Arg.word("plot").optional().suggests((ctx, prefix) -> p.manageableNames(ctx.player(), rentals));
    }

    List<String> manageableNames(Player player, boolean rentals) {
        return plotList().stream().filter(plot -> (!rentals || plot.mode == Plot.Mode.RENT)
                && PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass")))
                .map(plot -> plot.name).sorted().toList();
    }

    /** Owner command node: in game, {@code vystormestates.use}, then the old owner checks. */
    private static CommandSpec.Builder owner(CommandSpec.Builder s, EstatesPlugin p, String sub) {
        return s.permission("vystormestates.use").playerOnly().executes(ctx -> p.ownerCommand(ctx.player(), sub, legacy(ctx, sub)));
    }

    /** Admin command node, also from the console. */
    private static CommandSpec.Builder admin(CommandSpec.Builder s, EstatesPlugin p, String sub) {
        return s.permission("vystormestates.admin").executes(ctx -> p.adminCommand(ctx.sender(), sub, legacy(ctx, sub)));
    }

    private static CommandSpec.Builder destructiveAdmin(CommandSpec.Builder node, EstatesPlugin plugin, String operation) {
        return admin(node, plugin, operation)
                .arg(Arg.word("plot").suggests((ctx, prefix) -> plugin.plotNames()))
                .arg(Arg.word("confirm").optional().suggests((ctx, prefix) ->
                        ctx.isPlayer() ? List.of() : List.of(ctx.<String>get("plot"))));
    }

    /** The old argument array: the subcommand's English id, then the typed arguments. */
    static String[] legacy(CommandContext ctx, String sub) {
        List<String> out = new ArrayList<>();
        out.add(sub);
        for (Arg<?> arg : ctx.node().args()) {
            Object value = ctx.get(arg.id());
            if (value == null) break;
            out.add(value.toString());
        }
        return out.toArray(String[]::new);
    }

    /** Replaces {@code args[index]} by its English keyword when it names one of {@code keys} in any language. */
    static String[] keyword(CommandContext ctx, String[] args, int index, String... keys) {
        if (index < args.length) {
            String key = ctx.keyword(args[index], keys);
            if (key != null) args[index] = key;
        }
        return args;
    }

    /** Bare {@code /estates} opens the plot menu for players when it is switched on. */
    boolean menuOnBareCommand() { return plotMenu; }

    /** Bare {@code /estates} opens the hub (1.24.0) when it is on and the player may use plots. */
    boolean hubOnBareCommand(Player player) { return enabled(this, Feature.HUB) && setupMenus != null && player.hasPermission("vystormestates.use"); }

    void menu(Player player) {
        if (!plotMenuEnabled()) lang.send(player, "feature-off");
        else if (!player.hasPermission("vystormestates.use")) lang.send(player, "denied");
        else PlotMenu.overview(this, player);
    }

    void reload(CommandSender sender) {
        load();
        if (configProblem != null) { lang.send(sender, "config-broken", "file", "config.yml", "problem", configProblem); return; }
        if (storageBlocked(sender)) return;
        if (!durationProblems.isEmpty()) lang.send(sender, "duration-fallback", "keys", durationProblems.trim());
        auctions = new Auctions(getDataFolder().toPath().resolve("auctions.yml"), core.data().files(), getLogger());
        if (!auctions.damagedNames().isEmpty()) lang.send(sender, "auction-repair", "name", String.join(", ", auctions.damagedNames()));
        lang.send(sender, "reloaded", "count", Integer.toString(plots.all().size()));
    }

    void infoCommand(CommandSender sender, String[] args) {
        if (off(sender, Feature.INFO)) return;
        if (args.length > 1) { Plot plot = plots.named(args[1]); if (plot == null) lang.send(sender, "unknown-plot", "name", args[1]); else info(sender, plot); }
        else if (sender instanceof Player player) { Plot plot = target(player, args, 1); if (plot != null) info(player, plot); }
        else lang.send(sender, "player-only");
    }

    /** Leave someone else's plot without changing its owner, rent or other members. */
    void resign(Player player, String[] args) {
        if (off(player, Feature.MEMBERS)) return;
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        Plot plot = target(player, args, 1);
        if (plot == null) return;
        if (player.getUniqueId().equals(plot.owner)) { lang.send(player, "resign-owner"); return; }
        if (!plot.resign(player.getUniqueId())) { lang.send(player, "resign-not-member", "name", plot.name); return; }
        try { plots.save(); }
        catch (IOException failure) { getLogger().log(Level.SEVERE, "Could not save estates.yml", failure); }
        lang.send(player, "resigned", "name", plot.name);
    }

    /** Temporary builders use member protection checks, but never gain management rights. */
    void guest(Player player, String[] args) {
        if (off(player, Feature.GUESTS)) return;
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        Plot plot = target(player, args, 3);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) {
            lang.send(player, "not-owner"); return;
        }
        OfflinePlayer other = core.compat().platform().getOfflinePlayerIfCached(args[1]);
        if (other == null) { lang.send(player, "unknown-player", "player", args[1]); return; }
        guestChange(player, plot, other.getUniqueId(), args[1], args[2]);
    }

    /**
     * The guest change itself, shared by {@code /estates guest}, the guests menu and its player picker (1.21.0):
     * {@code duration} is "off" or a duration such as 1h or 1d. The caller has checked the switch and the plot owner.
     */
    List<String> guestDurations() {
        if (guestMaxDuration >= 86_400_000L) return PlotPanel.GUEST_DURATIONS;
        if (guestMaxDuration > 3_600_000L) return List.of("1h", Durations.format(guestMaxDuration));
        return List.of(Durations.format(guestMaxDuration));
    }

    void guestChange(Player player, Plot plot, UUID guest, String guestName, String duration) {
        if (duration.equalsIgnoreCase("off")) {
            boolean removed = plot.guests.remove(guest) != null;
            persistGuests();
            if (removed) tell(guest, "access-removed", "name", plot.name);
            lang.send(player, "guest-removed", "name", plot.name, "player", guestName);
            return;
        }
        long millis;
        try { millis = Durations.parse(duration); }
        catch (IllegalArgumentException wrong) { lang.send(player, "guest-duration", "max", Durations.format(guestMaxDuration)); return; }
        if (millis > guestMaxDuration) { lang.send(player, "guest-duration", "max", Durations.format(guestMaxDuration)); return; }
        long now = System.currentTimeMillis();
        Long old = plot.guests.get(guest);
        if (old != null && now + millis < old) {
            long proposed = now + millis;
            nextTick(this, player, () -> confirm(player, "guest-duration-label", "guest-shorten", () -> {
                long remaining = proposed - System.currentTimeMillis();
                if (mayManageGuests(player, plot) && plotNamed(plot.name) == plot && old.equals(plot.guests.get(guest)) && remaining > 0)
                    applyGuest(player, plot, guest, guestName, System.currentTimeMillis(), remaining);
            }, "player", guestName, "name", plot.name, "old", deadline(player, old), "next", deadline(player, proposed)));
            return;
        }
        applyGuest(player, plot, guest, guestName, now, millis);
    }

    private void applyGuest(Player player, Plot plot, UUID guest, String guestName, long now, long millis) {
        if (!plot.grantGuest(guest, now, millis, guestMaxDuration, guestLimit)) {
            lang.send(player, "guest-refused", "max", Integer.toString(guestLimit)); return;
        }
        persistGuests();
        tell(guest, "guest-rights", "name", plot.name, "until", date(plot.guests.get(guest)));
        lang.send(player, "guest-added", "name", plot.name, "player", guestName, "until", deadline(player, plot.guests.get(guest)));
    }

    /** The guests menu may change this plot's guests: switch on, permission, owner or bypass (same as the command). */
    boolean mayManageGuests(Player player, Plot plot) {
        return !storageBlocked(player) && enabled(this, Feature.GUESTS) && player.hasPermission("vystormestates.use") && plot != null && plots.named(plot.name) == plot
                && PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"));
    }

    /** "Add guest" without the player picker: the name in a Core text prompt, then the guests menu again. */
    void promptGuest(Player player, Plot plot, String duration) {
        promptGuest(player, plot, duration, () -> PlotMenu.guests(this, player, plot, duration));
    }

    void promptGuest(Player player, Plot plot, String duration, Runnable back) {
        if (off(player, Feature.GUESTS)) return;
        dialogs().prompt(owner(), player, lang.ref("guest-prompt-title"), lang.ref("guest-prompt"), "",
                text -> {
                    if (!text.isBlank() && mayManageGuests(player, plot)) guest(player, new String[]{"guest", text.trim(), duration, plot.name});
                    if (player.isOnline()) back.run();
                }, () -> { if (player.isOnline()) back.run(); }, Player::isOnline);
    }

    boolean openGuestsPanel(Player player, Plot plot) {
        if (panelMenus == null) return false;
        try { return panelMenus.openGuests(player, plot); }
        catch (RuntimeException failure) {
            getLogger().log(Level.FINE, "Guests panel unavailable; using chest menu", failure);
            return false;
        }
    }

    void guestList(Player player, String[] args) {
        if (off(player, Feature.GUESTS)) return;
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        Plot plot = target(player, args, 1);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) {
            lang.send(player, "not-owner"); return;
        }
        long now = System.currentTimeMillis();
        lang.send(player, "guests-header", "name", plot.name,
                "count", Long.toString(List.copyOf(plot.guests.values()).stream().filter(end -> end > now).count()));
        plot.guests.forEach((id, end) -> {
            if (end <= now) return;
            String name = Bukkit.getOfflinePlayer(id).getName();
            lang.send(player, "guests-entry", "player", name == null ? id.toString() : name, "until", deadline(player, end));
        });
    }

    private void persistGuests() {
        try { plots.save(); }
        catch (IOException failure) { getLogger().log(Level.SEVERE, "Could not save estates.yml", failure); }
    }

    void role(Player player, String[] args) {
        if (off(player, Feature.ROLES)) return;
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        if (args.length < 4) { lang.send(player, "roles-usage"); return; }
        Plot plot = target(player, args, 4);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) { lang.send(player, "not-owner"); return; }
        OfflinePlayer other = core.compat().platform().getOfflinePlayerIfCached(args[1]);
        if (other == null) { lang.send(player, "unknown-player", "player", args[1]); return; }
        Plot.Role right;
        try { right = Plot.Role.valueOf(args[2].toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException invalid) { lang.send(player, "roles-usage"); return; }
        if (!args[3].equalsIgnoreCase("on") && !args[3].equalsIgnoreCase("off")) { lang.send(player, "roles-usage"); return; }
        Map<UUID, java.util.Set<Plot.Role>> before = new java.util.LinkedHashMap<>(plot.roles);
        if (!plot.grantRole(other.getUniqueId(), right, args[3].equalsIgnoreCase("on"))) { lang.send(player, "roles-refused"); return; }
        try { plots.saveConfirmed(); }
        catch (IOException failure) {
            plot.roles.clear(); plot.roles.putAll(before); lang.send(player, "roles-storage");
            getLogger().log(Level.SEVERE, "Could not save plot roles", failure); return;
        }
        tell(other.getUniqueId(), "access-role", "name", plot.name, "role", right.name().toLowerCase(Locale.ROOT), "state", args[3]);
        lang.send(player, "roles-saved", "player", args[1], "name", plot.name);
    }

    void roles(Player player, String[] args) {
        if (off(player, Feature.ROLES)) return;
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        Plot plot = target(player, args, 1);
        if (plot == null) return;
        if (!PlotMenu.manages(plot, player.getUniqueId(), player.hasPermission("vystormestates.bypass"))) { lang.send(player, "not-owner"); return; }
        lang.send(player, "roles-header", "name", plot.name);
        plot.roles.forEach((id, rights) -> {
            String name = Bukkit.getOfflinePlayer(id).getName();
            lang.send(player, "roles-entry", "player", name == null ? id.toString() : name,
                    "rights", String.join(", ", rights.stream().sorted().map(r -> lang.plain(player, "roles-" + r.name().toLowerCase(Locale.ROOT))).toList()));
        });
    }

    void roleMenu(Player player, Plot plot) {
        pickManagerTarget(player, plot, false);
    }

    void pickManagerTarget(Player player, Plot plot, boolean transfer) {
        Feature feature = transfer ? Feature.TRANSFER : Feature.ROLES;
        if (!canManage(player, plot, feature)) { lang.send(player, "denied"); return; }
        String title = transfer ? "qol-transfer" : "roles-title";
        java.util.function.Consumer<String> selected = name -> {
            if (!canManage(player, plot, feature)) return;
            if (transfer) ownerAction(player, "transfer", name, plot.name);
            else PlotMenu.roles(this, player, plot, name);
        };
        if (CoreApi.has("player-picker")) EstatesPicks.manager(this, player, plot, title, selected);
        else dialogs().prompt(owner(), player, lang.ref(title), lang.ref("qol-player"), "", selected,
                () -> PlotMenu.detail(this, player, plot), Player::isOnline);
    }

    List<String> membershipNames(Player player) {
        return plots.all().stream().filter(plot -> plot.owned() && !player.getUniqueId().equals(plot.owner)
                && plot.members.contains(player.getUniqueId())).map(plot -> plot.name).sorted().toList();
    }

    List<String> plotNames() { return plots.all().stream().map(plot -> plot.name).toList(); }

    List<String> marketNames() { return plots.all().stream().filter(plot -> Market.onOffer(plot, resaleEnabled)
            && Bukkit.getWorld(plot.world) != null).map(plot -> plot.name).toList(); }

    void list(CommandSender sender, String[] args) {
        if (off(sender, Feature.INFO)) return;
        String filter = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "all";
        List<Plot> shown = new ArrayList<>();
        for (Plot plot : plots.all()) {
            if (filter.equals("free") && plot.owned()) continue;
            if (filter.equals("mine") && !(sender instanceof Player player && (player.getUniqueId().equals(plot.owner) || plot.members.contains(player.getUniqueId())))) continue;
            shown.add(plot);
        }
        lang.send(sender, "list-header", "count", Integer.toString(shown.size()));
        for (Plot plot : shown)
            lang.send(sender, "list-entry", "name", plot.name, "price", money(plot.price), "mode", lang.plain(sender, plot.mode == Plot.Mode.RENT ? "mode-rent" : "mode-buy"),
                    "owner", plot.owned() ? plot.ownerName : lang.plain(sender, "free"));
    }

    void adminCommand(CommandSender sender, String sub, String[] args) {
        if (off(sender, Feature.PLOTS)) return;
        if ((sub.equals("snapshot") || sub.equals("restore")) && off(sender, Feature.SNAPSHOTS)) return;
        if (List.of("delete", "reset", "restore").contains(sub)) {
            Plot plot = args.length > 1 ? plots.named(args[1]) : null;
            if (plot == null) { lang.send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
            if (sub.equals("restore") && !snapshots.exists(snapshotKey(plot))) { lang.send(sender, "no-snapshot", "name", plot.name); return; }
            AdminPreview preview = new AdminPreview(sub, plot, plot.owner);
            Object[] values = {"action", lang.plain(sender, "commands.estates.sub." + sub + ".description"), "operation", sub,
                    "name", plot.name, "world", plot.world, "owner", plot.ownerName == null ? lang.plain(sender, "free") : plot.ownerName};
            if (sender instanceof Player player) {
                confirm(player, "qol-admin", "qol-admin-preview", () -> {
                    if (preview.current(this, sender)) applyAdmin(sender, sub, args);
                    else lang.send(sender, "denied");
                }, values);
            } else if (preview.current(this, sender)) applyAdmin(sender, sub, args);
            return;
        }
        applyAdmin(sender, sub, args);
    }

    private record AdminPreview(String operation, Plot plot, UUID owner) {
        boolean current(EstatesPlugin plugin, CommandSender sender) {
            return sender.hasPermission("vystormestates.admin") && plugin.plotNamed(plot.name) == plot
                    && java.util.Objects.equals(plot.owner, owner) && enabled(plugin, Feature.PLOTS)
                    && (!operation.equals("restore") || enabled(plugin, Feature.SNAPSHOTS));
        }
    }

    private void applyAdmin(CommandSender sender, String sub, String[] args) {
        if (storageBlocked(sender)) return;
        switch (sub) {
            case "pos1", "pos2" -> {
                if (!(sender instanceof Player player)) { lang.send(sender, "player-only"); return; }
                Block block = player.getTargetBlockExact(6);
                Location at = block != null ? block.getLocation() : player.getLocation();
                Corner[] corners = selections.computeIfAbsent(player.getUniqueId(), ignored -> new Corner[2]);
                corners[sub.equals("pos1") ? 0 : 1] = new Corner(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
                lang.send(player, "corner-set", "corner", sub.substring(3), "x", Integer.toString(at.getBlockX()), "y", Integer.toString(at.getBlockY()), "z", Integer.toString(at.getBlockZ()));
            }
            case "create" -> create(sender, args);
            case "delete" -> {
                Plot plot = args.length > 1 ? plots.named(args[1]) : null;
                if (plot == null) { lang.send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                if (auctions != null && auctions.running(plot.name)) {
                    if (auctions.damagedNames().contains(plot.name)) { lang.send(sender, "auction-repair", "name", plot.name); return; }
                    auctionCancel(sender, plot.name);
                    if (auctions.running(plot.name)) return;
                }
                try {
                    if (snapshots != null) {
                        java.nio.file.Files.deleteIfExists(snapshots.file(plot.id.toString()));
                        if (plot.legacySnapshot) java.nio.file.Files.deleteIfExists(snapshots.file(plot.name));
                    }
                }
                catch (IOException ex) { lang.send(sender, "failed"); return; }
                for (Plot.SignAt sign : List.copyOf(plot.signs)) clearSign(sign);
                plots.remove(plot);
                alerts.forget(plot.name);
                saveAlerts();
                PlotSnapshot.Restore job = restoring.remove(plot.name.toLowerCase(Locale.ROOT));
                if (job != null) restores.remove(job);
                save();
                lang.send(sender, "deleted", "name", plot.name);
            }
            case "setprice" -> {
                Plot plot = args.length > 2 ? plots.named(args[1]) : null;
                if (plot == null) { lang.send(sender, "usage-setprice"); return; }
                try {
                    double price = Double.parseDouble(args[2]);
                    if (!Double.isFinite(price) || price < 0) throw new NumberFormatException("non-finite price");
                    plot.price = price;
                } catch (NumberFormatException wrong) { lang.send(sender, "usage-setprice"); return; }
                save();
                updateSigns(plot);
                lang.send(sender, "price-set", "name", plot.name, "price", money(plot.price));
            }
            case "snapshot" -> {
                Plot plot = args.length > 1 ? plots.named(args[1]) : null;
                World world = plot == null ? null : Bukkit.getWorld(plot.world);
                if (plot == null || world == null) { lang.send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                PlotSnapshot.Capture capture;
                Plot bounds = plot;
                if (args.length > 2) {
                    try {
                        if (args.length != 4) throw new IllegalArgumentException();
                        int lo = Integer.parseInt(args[2]), hi = Integer.parseInt(args[3]);
                        if (lo < plot.minY || hi > plot.maxY || hi < lo) throw new IllegalArgumentException();
                        bounds = new Plot(plot.name, plot.world, plot.minX, lo, plot.minZ, plot.maxX, hi, plot.maxZ, plot.mode, plot.price, plot.period, plot.maxAhead);
                    } catch (IllegalArgumentException bad) {
                        lang.send(sender, "baseline-needed", "name", plot.name, "min", plot.minY, "max", plot.maxY);
                        return;
                    }
                }
                try { capture = PlotSnapshot.Capture.of(world, bounds, maxSnapshotBlocks); }
                catch (IllegalArgumentException tooBig) { lang.send(sender, "snapshot-too-big", "max", Long.toString(maxSnapshotBlocks)); return; }
                takeSnapshot(plot.name, plot.id.toString(), capture, sender);
            }
            case "restore" -> {
                Plot plot = args.length > 1 ? plots.named(args[1]) : null;
                if (plot == null) { lang.send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                if (!snapshots.exists(snapshotKey(plot))) { lang.send(sender, "no-snapshot", "name", plot.name); return; }
                restore(plot, sender);
            }
            case "reset" -> {
                Plot plot = args.length > 1 ? plots.named(args[1]) : null;
                if (plot == null) { lang.send(sender, "unknown-plot", "name", args.length > 1 ? args[1] : ""); return; }
                free(plot);
                save();
                lang.send(sender, "reset", "name", plot.name);
            }
            default -> { }
        }
    }

    private void clearSign(Plot.SignAt at) {
        World world = Bukkit.getWorld(at.world());
        if (world == null || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) {
            plots.retiredSigns.add(at);
            return;
        }
        atPlace(this, new Location(world, at.x(), at.y(), at.z()), () -> { // on the thread of its place (Folia)
            if (world.getBlockAt(at.x(), at.y(), at.z()).getState() instanceof Sign sign) {
                sign.setWaxed(plots.previouslyWaxed.contains(at));
                for (int i = 0; i < 4; i++) SignText.line(core.compat().platform(), sign.getSide(Side.FRONT), i, Component.empty());
                sign.update(true, false);
            }
        });
    }

    private boolean mayCreate(Player player) { return player.hasPermission("vystormestates.admin") && enabled(this, Feature.PLOTS); }

    void createForm(Player player) {
        if (!mayCreate(player)) return;
        var buttons = new ArrayList<DialogButton>();
        for (String corner : List.of("pos1", "pos2"))
            buttons.add(new DialogButton(lang.component(player, "commands.estates.sub." + corner + ".description"), (who, response) -> {
                if (mayCreate(player)) adminCommand(player, corner, new String[]{corner});
                createForm(player);
            }));
        for (String mode : List.of("rent", "buy"))
            buttons.add(new DialogButton(lang.component(player, "mode-" + mode), (who, response) -> createTerms(player, mode)));
        dialogs().open(owner(), player, new DialogRequest(lang.component(player, "qol-create"), List.of(), List.of(), buttons, this::mayCreate, () -> {}));
    }

    private void createTerms(Player player, String mode) {
        if (!mayCreate(player)) return;
        List<DialogInput> fields = new ArrayList<>();
        fields.add(DialogInput.text("name", lang.component(player, "commands.estates.sub.create.args.name")).maxLength(32).build());
        fields.add(DialogInput.text("price", lang.component(player, "panel.price")).initial("0").build());
        String period = getConfig().getString("defaults.period", "7d"), ahead = getConfig().getString("defaults.max-ahead", "30d");
        if (mode.equals("rent")) {
            fields.add(DialogInput.text("period", lang.component(player, "commands.estates.sub.create.args.period")).initial(period).build());
            fields.add(DialogInput.text("ahead", lang.component(player, "commands.estates.sub.create.args.max-ahead")).initial(ahead).build());
        }
        fields.add(DialogInput.bool("height", lang.component(player, "commands.estates.sub.create.args.full-height"))
                .initial(getConfig().getBoolean("defaults.full-height", true)).build());
        dialogs().open(owner(), player, new DialogRequest(lang.component(player, "qol-create"), List.of(), fields,
                List.of(new DialogButton(lang.component(player, "qol-preview"), (who, response) -> {
                    if (mayCreate(player)) create(player, new String[]{"create", java.util.Objects.toString(response.getText("name"), "").trim(), mode,
                            java.util.Objects.toString(response.getText("price"), "").trim(),
                            mode.equals("rent") ? response.getText("period") : period, mode.equals("rent") ? response.getText("ahead") : ahead,
                            String.valueOf(response.getBoolean("height"))}, true);
                })), this::mayCreate, () -> {}));
    }

    /** create <name> <rent|buy> <price> [period] [max-ahead] [full-height] */
    private void create(CommandSender sender, String[] args) {
        create(sender, args, false);
    }

    private void create(CommandSender sender, String[] args, boolean preview) {
        if (storageBlocked(sender)) return;
        if (!(sender instanceof Player player)) { lang.send(sender, "player-only"); return; }
        if (args.length == 1) { createForm(player); return; }
        if (!flags.create().test(player, player.getLocation())) return;
        Corner[] corners = selections.get(player.getUniqueId());
        if (corners == null || corners[0] == null || corners[1] == null || !corners[0].world().equals(corners[1].world())) { lang.send(player, "select-first"); return; }
        if (args.length < 4) { lang.send(player, "usage-create"); return; }
        String name = args[1].toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_-]{1,32}")) { lang.send(player, "bad-name"); return; }
        if (plots.nameInUse(name)) { lang.send(player, "exists", "name", name); return; }
        Plot.Mode mode = args[2].equalsIgnoreCase("buy") ? Plot.Mode.BUY : Plot.Mode.RENT;
        double price;
        long period, maxAhead;
        try {
            price = Double.parseDouble(args[3]);
            if (!Double.isFinite(price) || price < 0) throw new IllegalArgumentException("Invalid price");
            period = args.length > 4 ? Durations.parse(args[4]) : Durations.parse(getConfig().getString("defaults.period", "7d"));
            maxAhead = args.length > 5 ? Durations.parse(args[5]) : Durations.parse(getConfig().getString("defaults.max-ahead", "30d"));
        } catch (IllegalArgumentException wrong) { lang.send(player, "usage-create"); return; }
        boolean fullHeight = args.length > 6 ? Boolean.parseBoolean(args[6]) || args[6].equalsIgnoreCase("full") : getConfig().getBoolean("defaults.full-height", true);
        World world = Bukkit.getWorld(corners[0].world());
        int y1 = fullHeight && world != null ? world.getMinHeight() : corners[0].y(), y2 = fullHeight && world != null ? world.getMaxHeight() - 1 : corners[1].y();
        Plot plot = new Plot(name, corners[0].world(), corners[0].x(), y1, corners[0].z(), corners[1].x(), y2, corners[1].z(), mode, price, period, Math.max(period, maxAhead));
        Plot overlap = plots.overlapping(plot);
        if (overlap != null) { lang.send(player, "overlap", "name", overlap.name); return; }
        if (preview) {
            Corner[] selected = corners.clone();
            confirm(player, "qol-create", "qol-create-preview", () -> {
                if (mayCreate(player) && java.util.Arrays.equals(selected, selections.get(player.getUniqueId()))) create(player, args);
                else lang.send(player, "select-first");
            }, "name", name, "world", plot.world, "bounds", plot.minX + "," + plot.minY + "," + plot.minZ + " — " + plot.maxX + "," + plot.maxY + "," + plot.maxZ,
                    "mode", lang.plain(player, mode == Plot.Mode.BUY ? "mode-buy" : "mode-rent"), "price", money(price));
            return;
        }
        plot.resaleSuspended = plot.mode == Plot.Mode.RENT && !resaleRented;
        plots.add(plot);
        save();
        if (restoreOnFree) lang.send(player, "baseline-needed", "name", name, "min", plot.minY, "max", plot.maxY);
        lang.send(player, "created", "name", name, "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxY - plot.minY + 1) + "×" + (plot.maxZ - plot.minZ + 1));
    }

    /** {@code /estates greeting TEXT|off}: the welcome line of the plot the owner stands in. */
    void greeting(Player player, String text, boolean off) {
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        if (!greetingsOn) { lang.send(player, "feature-off"); return; }
        // a greeting is shown with the enter message, which needs Core's region register
        for (Feature needed : List.of(Feature.ENTER_MESSAGES, Feature.REGIONS))
            if (!enabled(this, needed)) { lang.send(player, "feature-needs", "switch", needed.path, "name", lang.plain(player, needed.label())); return; }
        Plot plot = target(player, new String[] {"greeting"}, 1);
        if (plot == null) return;
        boolean owner = player.getUniqueId().equals(plot.owner) || player.hasPermission("vystormestates.bypass") && plot.owned();
        if (!owner) { lang.send(player, "not-owner"); return; }
        String cleaned = off ? null : Plot.cleanGreeting(text, greetingMax);
        plot.greeting = cleaned;
        save();
        if (cleaned == null) lang.send(player, "greeting-cleared", "name", plot.name);
        else lang.send(player, "greeting-set", "name", plot.name, "greeting", net.kyori.adventure.text.Component.text(cleaned));
    }

    void ownerCommand(Player player, String sub, String[] args) {
        Feature needed = switch (sub) {
            case "add", "remove" -> Feature.MEMBERS;
            case "autorenew" -> Feature.AUTO_RENEW;
            case "transfer" -> Feature.TRANSFER;
            case "leave", "sell" -> Feature.LEAVE;
            case "resell" -> Feature.RESALE;
            default -> Feature.PLOTS;
        };
        if (off(player, needed)) return;
        if (!player.hasPermission("vystormestates.use")) { lang.send(player, "denied"); return; }
        boolean memberCommand = sub.equals("add") || sub.equals("remove") || sub.equals("transfer") || sub.equals("resell");
        if (memberCommand && args.length < 2) {
            lang.send(player, sub.equals("resell") ? "usage-resell" : sub.equals("transfer") ? "qol-transfer-usage" : "usage-members");
            return;
        }
        Plot plot = target(player, args, memberCommand ? 2 : 1);
        if (plot == null) return;
        boolean owner = player.getUniqueId().equals(plot.owner) || player.hasPermission("vystormestates.bypass") && plot.owned();
        if (!owner) { lang.send(player, "not-owner"); return; }
        switch (sub) {
            case "add", "remove" -> {
                OfflinePlayer other = core.compat().platform().getOfflinePlayerIfCached(args[1]);
                if (other == null) { lang.send(player, "unknown-player", "player", args[1]); return; }
                UUID otherId = other.getUniqueId();
                String shown = other.getName() == null ? args[1] : other.getName();
                // the owner is no member of their own plot; removing someone without access must not message them
                if (sub.equals("add") && otherId.equals(plot.owner)) { lang.send(player, "member-owner", "player", shown, "name", plot.name); return; }
                if (sub.equals("remove") && !plot.members.contains(otherId) && !plot.guests.containsKey(otherId) && !plot.roles.containsKey(otherId)) {
                    lang.send(player, "member-none", "player", shown, "name", plot.name);
                    return;
                }
                if (sub.equals("add")) plot.members.add(other.getUniqueId());
                else plot.members.remove(other.getUniqueId());
                plot.guests.remove(other.getUniqueId());
                plot.roles.remove(other.getUniqueId());
                save();
                tell(other.getUniqueId(), sub.equals("add") ? "member-rights" : "access-removed", "name", plot.name);
                lang.send(player, sub.equals("add") ? "member-added" : "member-removed", "player", other.getName() == null ? args[1] : other.getName(), "name", plot.name);
            }
            case "extend" -> {
                if (plot.mode != Plot.Mode.RENT) { lang.send(player, "not-rent"); return; }
                extend(player, plot);
            }
            case "autorenew" -> {
                if (plot.mode != Plot.Mode.RENT) { lang.send(player, "not-rent"); return; }
                plot.autoRenew = !plot.autoRenew;
                if (plot.autoRenew) plot.acceptedRent = plot.price;
                save();
                lang.send(player, plot.autoRenew ? "auto-renew-on" : "auto-renew-off", "name", plot.name, "price", money(plot.price));
            }
            case "resell" -> resell(player, plot, args[1]);
            case "transfer" -> {
                OfflinePlayer other = core.compat().platform().getOfflinePlayerIfCached(args[1]);
                if (other == null) { lang.send(player, "unknown-player", "player", args[1]); return; }
                UUID previousOwner = plot.owner;
                if (previousOwner.equals(other.getUniqueId()) || player.getUniqueId().equals(other.getUniqueId())) { lang.send(player, "qol-self"); return; }
                confirm(player, "qol-transfer", "qol-transfer-confirm", () -> {
                    if (!canManage(player, plot, Feature.TRANSFER) || !previousOwner.equals(plot.owner)) { lang.send(player, "denied"); return; }
                    Player online = other.getPlayer();
                    if (online != null && reservedAndOwned(online.getUniqueId()) >= limit(online)) { lang.send(player, "limit-other", "player", online.getName()); return; }
                    plot.warningDeadline = plot.inactivityWarning = plot.recoveryUntil = 0;
                    plot.owner = other.getUniqueId();
                    plot.ownerName = other.getName() == null ? args[1] : other.getName();
                    plot.members.clear();
                    plot.guests.clear();
                    plot.roles.clear();
                    plot.autoRenew = false;
                    plot.resalePrice = 0;
                    plot.greeting = null;
                    save();
                    updateSigns(plot);
                    lang.send(player, "transferred", "name", plot.name, "player", plot.ownerName);
                    if (online != null) lang.send(online, "received", "name", plot.name, "player", player.getName());
                }, "name", plot.name, "player", args[1]);
            }
            case "leave", "sell" -> confirmLeave(player, plot);
            default -> { }
        }
    }

}
