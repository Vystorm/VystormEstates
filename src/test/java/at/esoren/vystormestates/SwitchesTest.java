package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import Vystorm.vystorm_core._uiMethods.settings.ConfigEditor;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.RegionService;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every feature has a switch (1.19.0): off stops the feature and answers the one shared message, on behaves as before,
 * an old config.yml gains the new keys, and the placeholders resolve and are empty while plots are switched off.
 */
class SwitchesTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    private static final List<String> PLACEHOLDERS = List.of("plots_owned", "plots_limit", "plot", "plot_owner", "plot_mode", "plot_price",
            "plot_until", "plot_remaining", "plot_members", "plot_is_owner", "plots_total", "plots_free");
    @TempDir Path dir;

    // ------------------------------------------------------------------ config, descriptions, old configs

    @Test void givenPackagedConfig_whenRead_thenEverySwitchHasItsDefaultAndIsExplained() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        for (Feature feature : Feature.values()) {
            assertTrue(config.isBoolean(feature.path), feature.path);
            assertEquals(feature.defaultOn, config.getBoolean(feature.path), feature.path);
            String parent = feature.path.contains(".") ? feature.path.substring(0, feature.path.lastIndexOf('.')) : feature.path;
            assertFalse(config.getComments(feature.path).isEmpty() && config.getComments(parent).isEmpty(), "comment for " + feature.path);
        }
    }

    @Test void givenEveryLanguage_whenRead_thenEverySwitchAndPlaceholderHasADescription() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            assertFalse(lang.getString("feature-off", "").isBlank(), code);
            for (Feature feature : Feature.values()) assertFalse(lang.getString(feature.description(), "").isBlank(), code + " " + feature.description());
            for (String key : PLACEHOLDERS) assertFalse(lang.getString("placeholder." + key, "").isBlank(), code + " placeholder." + key);
        }
        assertEquals("<red>This feature is switched off on this server.", YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/en.yml")).getString("feature-off"));
    }

    @Test void givenAConfigFrom1_18_whenRead_thenEveryFeatureStaysOn() {
        YamlConfiguration old = YamlConfiguration.loadConfiguration(new File("src/test/resources/config-1.18.yml"));
        assertFalse(old.contains("plots.enabled"));
        assertEquals(Set.of(), Feature.Switches.read(old).off());
    }

    @Test void givenAConfigFrom1_18_whenCoreMergesDefaults_thenEveryNewSwitchIsAddedAndOldValuesStay() throws Exception {
        Path data = Files.createDirectories(dir.resolve("VystormEstates"));
        Files.writeString(data.resolve("config.yml"), Files.readString(Path.of("src/test/resources/config-1.18.yml")).replace("explosions: true", "explosions: false"));
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("VystormEstates");
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        when(plugin.getResource("config.yml")).thenAnswer(call -> Files.newInputStream(Path.of("src/main/resources/config.yml")));
        when(plugin.getConfig()).thenReturn(YamlConfiguration.loadConfiguration(data.resolve("config.yml").toFile()));

        assertTrue(ConfigEditor.mergeDefaults(plugin) >= 18);

        YamlConfiguration merged = YamlConfiguration.loadConfiguration(data.resolve("config.yml").toFile());
        for (Feature feature : Feature.values()) assertTrue(merged.isBoolean(feature.path), feature.path);
        assertEquals(Set.of(Feature.EXPLOSIONS), Feature.Switches.read(merged).off(), "an existing value is never changed");
        assertTrue(Files.readString(data.resolve("config.yml")).contains("The whole plugin"), "comments come along");
    }

    @Test void givenEnterMessagesOrRegionsOff_whenAnOwnerSetsAGreeting_thenTheAnswerNamesTheSwitchAndNothingIsSaved() throws Exception {
        for (Feature needed : List.of(Feature.ENTER_MESSAGES, Feature.REGIONS)) {
            UUID owner = UUID.randomUUID();
            Plot plot = plot();
            plot.owner = owner;
            plot.ownerName = "Alex";
            EstatesPlugin plugin = plugin(store(plot), needed);
            field(plugin, "greetingsOn", true);
            Player player = player(owner);
            when(lang(plugin).plain(player, needed.label())).thenReturn("Name of " + needed.path);
            plugin.greeting(player, "Fresh bread daily", false);
            verify(lang(plugin)).send(player, "feature-needs", "switch", needed.path, "name", "Name of " + needed.path);
            assertNull(plot.greeting, needed.path);
        }
    }

    @Test void givenEveryLanguage_whenRead_thenTheNeedsMessageNamesTheSwitch() {
        for (String code : LANGUAGES)
            assertTrue(YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml")).getString("feature-needs", "").matches(".*\\{name}.*\\{switch}.*"), code);
    }

    // ------------------------------------------------------------------ helpers

    private static void field(Object target, String name, Object value) throws Exception {
        Field field = EstatesPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object call(EstatesPlugin plugin, String name, Class<?>[] types, Object... args) throws Exception {
        var method = EstatesPlugin.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        try { return method.invoke(plugin, args); }
        catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        }
    }

    private Plot plot() { return new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000); }

    private Plots store(Plot... plots) {
        Plots store = new Plots(dir.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        for (Plot plot : plots) store.add(plot);
        return store;
    }

    private EstatesPlugin plugin(Plots plots, Feature... off) throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        field(plugin, "plots", plots);
        field(plugin, "lang", mock(Lang.class));
        field(plugin, "core", TestCore.api());
        field(plugin, "economy", mock(Money.class));
        field(plugin, "regionCache", new HashMap<>());
        field(plugin, "restores", new java.util.concurrent.ConcurrentLinkedDeque<>());
        field(plugin, "restoring", new HashMap<>());
        field(plugin, "selections", new HashMap<>());
        field(plugin, "alerts", new PlotAlerts());
        field(plugin, "defaultLimit", 3);
        field(plugin, "dateFormat", "yyyy-MM-dd");
        field(plugin, "switches", Feature.Switches.without(off));
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        doReturn(new YamlConfiguration()).when(plugin).getConfig();
        TestCore.bindOwner(plugin);
        doReturn(true).when(plugin).isEnabled();
        return plugin;
    }

    private static Lang lang(EstatesPlugin plugin) throws Exception {
        Field field = EstatesPlugin.class.getDeclaredField("lang");
        field.setAccessible(true);
        return (Lang) field.get(plugin);
    }

    private static Player player(UUID id) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("Alex");
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission(anyString())).thenReturn(false);
        when(player.hasPermission("vystormestates.use")).thenReturn(true);
        return player;
    }

    private static Block blockIn(World world, int x) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(1);
        when(block.getZ()).thenReturn(1);
        when(block.getState(false)).thenReturn(mock(BlockState.class));
        return block;
    }

    private static World world() {
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        return world;
    }

    // ------------------------------------------------------------------ master switch and commands

    @Test void givenPlotsOff_whenCommandsRun_thenEachAnswersTheOffMessage() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()), Feature.PLOTS);
        Player player = player(UUID.randomUUID());
        plugin.infoCommand(player, new String[]{"info", "shop"});
        plugin.list(player, new String[]{"list"});
        plugin.ownerCommand(player, "extend", new String[]{"extend", "shop"});
        plugin.adminCommand(player, "delete", new String[]{"delete", "shop"});
        plugin.market(player, new String[]{"market"});
        plugin.guest(player, new String[]{"guest", "Bob", "1d", "shop"});
        plugin.role(player, new String[]{"role", "Bob", "build", "on", "shop"});
        plugin.resign(player, new String[]{"resign", "shop"});
        plugin.alertsCommand(player, null, null);
        plugin.auctionList(player);
        plugin.show(player, new String[]{"show", "shop"});
        verify(lang(plugin), times(11)).send(player, "feature-off");
        verifyNoMoreInteractions(lang(plugin));
        assertNotNull(((Plots) EstatesPluginAccess.get(plugin, "plots")).named("shop"), "nothing was deleted");
    }

    @Test void givenPlotsOn_whenListing_thenThePlotsAreListed() throws Exception {
        EstatesPlugin plugin = plugin(store(plot()));
        Player player = player(UUID.randomUUID());
        plugin.list(player, new String[]{"list"});
        verify(lang(plugin)).send(player, "list-header", "count", "1");
    }

    @Test void givenSwitchesOff_whenTheCommandTreeIsBuilt_thenTheirSubcommandsAreHiddenAndReloadStays() throws Exception {
        EstatesPlugin p = plugin(store());
        CommandSpec tree = EstatesCommands.commandSpec(p);
        assertTrue(tree.children().values().stream().noneMatch(CommandSpec::hidden));
        assertTrue(tree.children().values().stream().allMatch(sub -> sub.visibleTo(null)));
        // the same built tree follows the switch: no second registration needed
        field(p, "switches", Feature.Switches.without(Feature.MARKET));
        assertFalse(tree.children().get("market").visibleTo(null));
        assertTrue(tree.children().get("info").visibleTo(null));
        field(p, "switches", Feature.Switches.without(Feature.PLOTS));
        for (var sub : tree.children().entrySet()) assertEquals(sub.getKey().equals("reload"), sub.getValue().visibleTo(null), sub.getKey());
        field(p, "switches", Feature.Switches.without());
        assertTrue(tree.children().values().stream().allMatch(sub -> sub.visibleTo(null)));
    }

    @Test void givenASwitchChanged_whenReloaded_thenTheCommandListIsSentAgainAndNothingIsRegistered() throws Exception {
        EstatesPlugin p = plugin(store());
        var commands = mock(Vystorm.vystorm_core._uiMethods.commands.CommandInterface.class);
        API core = TestCore.api();
        when(core.command()).thenReturn(commands);
        field(p, "core", core);
        YamlConfiguration config = new YamlConfiguration();
        doReturn(config).when(p).getConfig(); doNothing().when(p).reloadConfig(); doNothing().when(p).saveConfig();
        try (var bukkit = mockStatic(Bukkit.class); var money = mockStatic(Money.class)) {
            call(p, "load", new Class<?>[]{});
            verify(commands, never()).refresh();
            config.set(Feature.MARKET.path, false);
            call(p, "load", new Class<?>[]{});
            verify(commands).refresh();
            call(p, "load", new Class<?>[]{});
            verify(commands).refresh();
        }
        verify(commands, never()).register(any(), any(), any());
    }

    @Test void givenEachOwnerFeatureOff_whenItsCommandRuns_thenOffMessageAndThePlotIsUnchanged() throws Exception {
        UUID owner = UUID.randomUUID();
        Map<String, Feature> commands = Map.of("add", Feature.MEMBERS, "autorenew", Feature.AUTO_RENEW, "transfer", Feature.TRANSFER,
                "leave", Feature.LEAVE, "resell", Feature.RESALE);
        for (var entry : commands.entrySet()) {
            Plot plot = plot();
            plot.owner = owner;
            plot.ownerName = "Alex";
            EstatesPlugin plugin = plugin(store(plot), entry.getValue());
            Player player = player(owner);
            plugin.ownerCommand(player, entry.getKey(), new String[]{entry.getKey(), "Bob", "shop"});
            verify(lang(plugin)).send(player, "feature-off");
            assertEquals(owner, plot.owner, entry.getKey());
            assertFalse(plot.autoRenew, entry.getKey());
        }
    }

    // ------------------------------------------------------------------ protection, members, guests, roles

    @Test void givenProtectionOff_whenSomeoneBuildsInAForeignPlot_thenItIsAllowed() throws Exception {
        Plot plot = plot();
        plot.owner = UUID.randomUUID();
        plot.ownerName = "Owner";
        World world = world();
        Block block = blockIn(world, 1);
        Player stranger = player(UUID.randomUUID());
        Class<?>[] types = {Player.class, Block.class, Plot.Role.class};
        assertEquals(false, call(plugin(store(plot)), "allowed", types, stranger, block, Plot.Role.BUILD));
        assertEquals(true, call(plugin(store(plot), Feature.PROTECTION), "allowed", types, stranger, block, Plot.Role.BUILD));
        assertEquals(true, call(plugin(store(plot), Feature.PLOTS), "allowed", types, stranger, block, Plot.Role.BUILD));
    }

    @Test void givenMembersGuestsOrRolesOff_whenTheyBuild_thenTheyAreRefusedButTheOwnerIsNot() throws Exception {
        UUID owner = UUID.randomUUID(), member = UUID.randomUUID(), guest = UUID.randomUUID(), builder = UUID.randomUUID();
        Plot plot = plot();
        plot.owner = owner;
        plot.ownerName = "Owner";
        plot.members.add(member);
        plot.guests.put(guest, System.currentTimeMillis() + 60_000);
        plot.roles.put(builder, Set.of(Plot.Role.BUILD));
        World world = world();
        Block block = blockIn(world, 1);
        Class<?>[] types = {Player.class, Block.class, Plot.Role.class};
        Map<UUID, Feature> who = Map.of(member, Feature.MEMBERS, guest, Feature.GUESTS, builder, Feature.ROLES);
        for (var entry : who.entrySet()) {
            assertEquals(true, call(plugin(store(plot)), "allowed", types, player(entry.getKey()), block, Plot.Role.BUILD), entry.getValue() + " on");
            assertEquals(false, call(plugin(store(plot), entry.getValue()), "allowed", types, player(entry.getKey()), block, Plot.Role.BUILD), entry.getValue() + " off");
            assertEquals(true, call(plugin(store(plot), entry.getValue()), "allowed", types, player(owner), block, Plot.Role.BUILD), "owner");
        }
        assertTrue(plot.members.contains(member) && plot.guests.containsKey(guest) && plot.roles.containsKey(builder), "nothing is forgotten");
    }

    // ------------------------------------------------------------------ signs, limit, regions, timed checks

    @Test void givenSignsOff_whenAPlotSignIsClicked_thenNothingHappens() throws Exception {
        Plot plot = plot();
        Plots plots = mock(Plots.class);
        when(plots.bySign(any())).thenReturn(plot);
        World world = world();
        Block sign = blockIn(world, 1);
        when(sign.getState(false)).thenReturn(mock(Sign.class));
        for (boolean on : List.of(true, false)) {
            EstatesPlugin plugin = on ? plugin(plots) : plugin(plots, Feature.SIGNS);
            doNothing().when(plugin).deny(any());
            Player player = player(UUID.randomUUID());
            when(player.isSneaking()).thenReturn(true);
            PlayerInteractEvent click = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, sign, BlockFace.UP, EquipmentSlot.HAND);
            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(() -> Bukkit.getWorld(anyString())).thenReturn(null);
                bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenReturn(mock(OfflinePlayer.class));
                plugin.onSignClick(click);
            }
            assertEquals(on, click.isCancelled());
            verify(lang(plugin), times(on ? 1 : 0)).send(eq(player), eq("info"), any(Object[].class));
        }
    }

    @Test void givenPlotLimitOff_whenAPlayerOwnsMany_thenThereIsNoLimit() throws Exception {
        Player player = player(UUID.randomUUID());
        when(player.getEffectivePermissions()).thenReturn(Set.of());
        assertEquals(3, call(plugin(store()), "limit", new Class<?>[]{Player.class}, player));
        assertEquals(Integer.MAX_VALUE, call(plugin(store(), Feature.LIMIT), "limit", new Class<?>[]{Player.class}, player));
    }

    @Test void givenRegionsOff_whenPlotsAreSynced_thenCoreGetsAnEmptyRegister() throws Exception {
        for (boolean on : List.of(true, false)) {
            EstatesPlugin plugin = on ? plugin(store(plot())) : plugin(store(plot()), Feature.REGIONS);
            API core = TestCore.api();
            var area = mock(Vystorm.vystorm_core._advancedMethods.areaHandler.AreaInterface.class);
            RegionService regions = mock(RegionService.class);
            when(core.area()).thenReturn(area);
            when(area.regions()).thenReturn(regions);
            field(plugin, "core", core);
            World world = world();
            when(world.getUID()).thenReturn(UUID.randomUUID());
            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
                call(plugin, "syncRegions", new Class<?>[0]);
            }
            @SuppressWarnings("unchecked") var captor = org.mockito.ArgumentCaptor.forClass(List.class);
            var owner = plugin.owner();
            verify(regions).sync(eq(owner), eq("estate"), captor.capture());
            assertEquals(on ? 1 : 0, captor.getValue().size());
        }
    }

    @Test void givenAutoRenewOff_whenARentEnds_thenThePlotBecomesFreeInsteadOfBeingRenewed() throws Exception {
        for (boolean on : List.of(true, false)) {
            Plot plot = plot();
            plot.price = 0; // free plot: auto-renew needs no money
            plot.owner = UUID.randomUUID();
            plot.ownerName = "Alex";
            plot.until = System.currentTimeMillis() - 1;
            plot.autoRenew = true;
            EstatesPlugin plugin = on ? plugin(store(plot)) : plugin(store(plot), Feature.AUTO_RENEW);
            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(() -> Bukkit.getPlayer(any(UUID.class))).thenReturn(null);
                bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenReturn(mock(OfflinePlayer.class));
                call(plugin, "tick", new Class<?>[0]);
            }
            assertEquals(on, plot.owned(), "auto-renew " + on);
        }
    }

    @Test void givenPlotsOff_whenTheTimedCheckRuns_thenNoRentEnds() throws Exception {
        Plot plot = plot();
        plot.owner = UUID.randomUUID();
        plot.ownerName = "Alex";
        plot.until = System.currentTimeMillis() - 1;
        call(plugin(store(plot), Feature.PLOTS), "tick", new Class<?>[0]);
        assertTrue(plot.owned(), "the rent waits until plots are on again");
    }

    @Test void givenTutorialOff_whenThePluginStarts_thenNoTutorialIsRegistered() throws Exception {
        for (boolean enabled : List.of(true, false)) {
            EstatesPlugin plugin = mock(EstatesPlugin.class);
            API core = mock(API.class, RETURNS_DEEP_STUBS);
            field(plugin, "core", core);
            YamlConfiguration config = new YamlConfiguration();
            config.set("tutorial.enabled", enabled);
            when(plugin.getConfig()).thenReturn(config);
            doCallRealMethod().when(plugin).registerTutorial();
            plugin.registerTutorial();
            var owner = plugin.owner();
            verify(core, times(enabled ? 1 : 0)).registerTutorial(owner);
            if (!enabled) verify(core.gui()).unregisterMenu(owner, "tutorial");
        }
    }

    // ------------------------------------------------------------------ placeholders

    @Test void givenRegisteredValues_whenResolved_thenThePlotValuesAnswerAndAreEmptyWhilePlotsAreOff() {
        UUID alex = UUID.randomUUID();
        Plot owned = plot();
        owned.owner = alex;
        owned.ownerName = "Alex";
        owned.members.add(UUID.randomUUID());
        Plot free = new Plot("field", "world", 20, 0, 0, 29, 9, 9, Plot.Mode.BUY, 50, 1000, 10000);
        Set<Feature> off = EnumSet.noneOf(Feature.class);
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(alex);
        when(player.getName()).thenReturn("Alex");
        when(player.isOnline()).thenReturn(true);
        PlaceholderTesting testing = PlaceholderTesting.detached();
        EstatesPlaceholders.register(testing.placeholders(), PlaceholderTesting.plugin("VystormEstates"), new EstatesPlaceholders.Source() {
            @Override public boolean on(Feature feature) { return !off.contains(feature); }
            @Override public Collection<Plot> plots() { return List.of(owned, free); }
            @Override public Plot at(Player who) { return owned; }
            @Override public long owned(UUID who) { return who.equals(alex) ? 1 : 0; }
            @Override public int limit(Player who) { return 3; }
            @Override public String money(double amount) { return (long) amount + " coins"; }
            @Override public String date(long millis) { return "soon"; }
        }, key -> key);
        String text = "%vystorm_estates_plots_owned%/%vystorm_estates_plots_limit% {estates:plot} {estates:plot_owner} {estates:plot_mode} "
                + "{estates:plot_price} {estates:plot_members} {estates:plot_is_owner} {estates:plots_total} {estates:plots_free}";
        assertEquals("1/3 shop Alex rent 100 coins 1 true 2 1", testing.resolve(player, text));
        off.add(Feature.LIMIT);
        assertEquals("[]", testing.resolve(player, "[{estates:plots_limit}]"));
        off.add(Feature.PLOTS);
        assertEquals("/" + " ".repeat(8), testing.resolve(player, text));
    }

    /** Reads a private field of the plugin (tests in this class only). */
    private static final class EstatesPluginAccess {
        static Object get(EstatesPlugin plugin, String name) throws Exception {
            Field field = EstatesPlugin.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(plugin);
        }
    }

}
