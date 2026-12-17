package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.commands.CommandTesting;
import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** /estates through Core's command tree with the real language files: names, routing, completion and help. */
class EstatesCommandsTest {
    private static final String[] FILES = {"en.yml", "de.yml", "zh_cn.yml"};
    private static final String USE = "vystormestates.use", ADMIN = "vystormestates.admin";
    private final List<String> chat = new ArrayList<>();

    private static String read(String name) throws Exception {
        try (InputStream in = EstatesCommandsTest.class.getResourceAsStream("/lang/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private CommandRegistration registration(EstatesPlugin handlers) throws Exception {
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getName()).thenReturn("VystormEstates");
        Lang lang = Lang.create("VystormEstates", Map.of("en", read("en.yml"), "de", read("de.yml"), "zh_cn", read("zh_cn.yml")));
        return CommandTesting.detached(plugin, lang, EstatesCommands.commandSpec(handlers));
    }

    private <T extends CommandSender> T capture(T sender) {
        doAnswer(i -> { chat.add(PlainTextComponentSerializer.plainText().serialize((Component) i.getArgument(0))); return null; })
                .when(sender).sendMessage(any(Component.class));
        return sender;
    }

    private Player player(Locale locale, String... permissions) {
        Player p = mock(Player.class);
        when(p.locale()).thenReturn(locale);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.hasPermission(anyString())).thenAnswer(i -> List.of(permissions).contains((String) i.getArgument(0)));
        return capture(p);
    }

    private ConsoleCommandSender console() {
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        return capture(console);
    }

    @Test
    void givenLanguages_whenCompleting_thenSubcommandsInPlayersLanguage() throws Exception {
        CommandRegistration r = registration(null);
        String[] none = {""};
        assertEquals(List.of("menu", "hub", "info", "list", "market", "notices", "alerts", "auction", "show", "add", "remove", "transfer", "extend", "autorenew", "resell", "greeting", "leave", "sell", "resign", "guest", "guests", "role", "roles", "help"),
                r.suggest(player(Locale.US, USE), "estates", none));
        assertEquals(List.of("menü", "übersicht", "einrichten", "verwaltung", "raster", "erkennen", "info", "liste", "markt", "notices", "alerts", "auction", "zeigen", "hinzufügen", "entfernen", "übertragen", "verlängern", "autoverlängern",
                        "weiterverkaufen", "begruessung", "aufgeben", "verkaufen", "austreten", "gast", "gaeste", "rolle", "rechte", "pos1", "pos2", "erstellen", "löschen", "preis", "zurücksetzen", "schnappschuss",
                        "wiederherstellen", "neuladen", "hilfe"),
                r.suggest(player(Locale.GERMANY, USE, ADMIN), "estates", none));
        assertEquals(List.of("菜单", "总览", "信息", "列表", "市场", "notices", "alerts", "auction", "显示", "添加", "移除", "转让", "续租", "自动续租", "转售", "欢迎语", "退租", "出售", "退出成员", "访客", "访客列表", "权限", "权限列表", "帮助"),
                r.suggest(player(Locale.SIMPLIFIED_CHINESE, USE), "estates", none));
        assertEquals(List.of("info", "list", "market", "show", "help"), r.suggest(player(Locale.US), "estates", none), "without vystormestates.use");
        assertEquals(List.of("alle", "frei", "meine"), r.suggest(player(Locale.GERMANY, USE), "estates", new String[]{"liste", ""}));
        assertEquals(List.of("estate"), r.fixedAliases());
    }

    @Test
    void givenBareCommand_whenTheHubIsOn_thenTheHubOpensInsteadOfTheMenu() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        SetupMenus menus = mock(SetupMenus.class);
        when(p.setupMenus()).thenReturn(menus);
        when(p.menuOnBareCommand()).thenReturn(true);
        Player player = player(Locale.US, USE);
        when(p.hubOnBareCommand(player)).thenReturn(true);
        registration(p).execute(player, "estates", new String[0]);
        verify(menus).openHub(player);
        verify(p, never()).menu(any());
    }

    @Test
    void givenBareCommand_whenPlayerWithMenu_thenMenuElseHelp() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        when(p.menuOnBareCommand()).thenReturn(true);
        CommandRegistration r = registration(p);
        Player player = player(Locale.US, USE);
        r.execute(player, "estates", new String[0]);
        verify(p).menu(player);
        r.execute(console(), "estates", new String[0]);
        verify(p, times(1)).menu(any());
        assertTrue(String.join("\n", chat).contains("/estates list"), chat.toString());
    }

    @Test
    void givenOldEnglishCommands_whenRun_thenSameHandlersWithSameArguments() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        CommandRegistration r = registration(p);
        Player player = player(Locale.US, USE, ADMIN);
        r.execute(player, "estates", new String[]{"menu"});
        verify(p).menu(player);
        r.execute(player, "estates", new String[]{"reload"});
        verify(p).reload(player);
        r.execute(player, "estates", new String[]{"list"});
        verify(p).list(eq(player), aryEq(new String[]{"list"}));
        r.execute(player, "estates", new String[]{"list", "free"});
        verify(p).list(eq(player), aryEq(new String[]{"list", "free"}));
        r.execute(player, "estates", new String[]{"info"});
        verify(p).infoCommand(eq(player), aryEq(new String[]{"info"}));
        r.execute(player, "estates", new String[]{"info", "shop"});
        verify(p).infoCommand(eq(player), aryEq(new String[]{"info", "shop"}));
        r.execute(player, "estates", new String[]{"market"});
        verify(p).market(eq(player), aryEq(new String[]{"market"}));
        r.execute(player, "estates", new String[]{"market", "shop"});
        verify(p).market(eq(player), aryEq(new String[]{"market", "shop"}));
        r.execute(player, "estates", new String[]{"show", "shop"});
        verify(p).show(eq(player), aryEq(new String[]{"show", "shop"}));
        for (String[] args : List.of(new String[]{"add", "Bob"}, new String[]{"add", "Bob", "shop"}, new String[]{"remove", "Bob", "shop"},
                new String[]{"transfer", "Bob"}, new String[]{"extend"}, new String[]{"extend", "shop"}, new String[]{"autorenew", "shop"},
                new String[]{"resell", "250"}, new String[]{"resell", "off", "shop"}, new String[]{"leave"}, new String[]{"sell", "shop"})) {
            r.execute(player, "estates", args);
            verify(p).ownerCommand(eq(player), eq(args[0]), aryEq(args));
        }
        for (String[] args : List.of(new String[]{"pos1"}, new String[]{"pos2"}, new String[]{"create", "shop", "rent", "100"},
                new String[]{"create", "shop", "buy", "100", "7d", "30d", "full"}, new String[]{"delete", "shop"},
                new String[]{"setprice", "shop", "50"}, new String[]{"reset", "shop"}, new String[]{"snapshot", "shop"}, new String[]{"restore", "shop"})) {
            r.execute(player, "estates", args);
            verify(p).adminCommand(eq(player), eq(args[0]), aryEq(args));
        }
        r.execute(player, "estates", new String[]{"greeting", "Welcome", "to", "my", "shop!"});
        verify(p).greeting(player, "Welcome to my shop!", false);
        r.execute(player, "estates", new String[]{"greeting", "off"});
        verify(p).greeting(player, "off", true);
        assertEquals(List.of(), chat, "no error for any old command");
    }

    @Test
    void givenLocalizedCommands_whenRun_thenEnglishIdsAndKeywordsReachTheHandler() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        CommandRegistration r = registration(p);
        Player german = player(Locale.GERMANY, USE, ADMIN);
        r.execute(german, "grundstuecke", new String[]{"liste", "frei"});
        verify(p).list(eq(german), aryEq(new String[]{"list", "free"}));
        r.execute(german, "grundstuecke", new String[]{"weiterverkaufen", "aus"});
        verify(p).ownerCommand(eq(german), eq("resell"), aryEq(new String[]{"resell", "off"}));
        r.execute(german, "grundstuecke", new String[]{"begrüßung", "aus"});
        verify(p).greeting(german, "aus", true);
        r.execute(german, "grundstuecke", new String[]{"erstellen", "laden", "kaufen", "10", "7d", "30d", "wahr"});
        verify(p).adminCommand(eq(german), eq("create"), aryEq(new String[]{"create", "laden", "buy", "10", "7d", "30d", "true"}));
        Player chinese = player(Locale.SIMPLIFIED_CHINESE, USE);
        r.execute(chinese, "地产", new String[]{"添加", "Bob", "shop"});
        verify(p).ownerCommand(eq(chinese), eq("add"), aryEq(new String[]{"add", "Bob", "shop"}));
        r.execute(chinese, "地产", new String[]{"列表", "我的"});
        verify(p).list(eq(chinese), aryEq(new String[]{"list", "mine"}));
    }

    @Test
    void givenConsole_whenAdminAndPlayerCommands_thenAdminRunsAndPlayerOnlyRefused() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        CommandRegistration r = registration(p);
        ConsoleCommandSender console = console();
        r.execute(console, "estates", new String[]{"delete", "shop"});
        verify(p).adminCommand(eq(console), eq("delete"), aryEq(new String[]{"delete", "shop"}));
        r.execute(console, "estates", new String[]{"list", "all"});
        verify(p).list(eq(console), aryEq(new String[]{"list", "all"}));
        r.execute(console, "estates", new String[]{"add", "Bob", "shop"});
        r.execute(console, "estates", new String[]{"market"});
        verify(p, never()).ownerCommand(any(), any(), any());
        verify(p, never()).market(any(), any());
        assertEquals(List.of("Only players can do that.", "Only players can do that."), chat);
    }

    @Test
    void givenNoAdmin_whenAdminCommand_thenRefused() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        registration(p).execute(player(Locale.GERMANY, USE), "estates", new String[]{"delete", "shop"});
        verify(p, never()).adminCommand(any(), any(), any());
        assertEquals("Dafür hast du keine Berechtigung.", chat.get(0));
    }

    @Test
    void givenHelp_whenGerman_thenLocalizedUsageAndDescriptions() throws Exception {
        var german = registration(null);
        german.execute(player(Locale.GERMANY, USE), "grundstuecke", new String[]{"hilfe", "2"});
        german.execute(player(Locale.GERMANY, USE), "grundstuecke", new String[]{"hilfe", "3"});
        String all = String.join("\n", chat);
        assertTrue(all.contains("/grundstuecke übertragen SPIELER [GRUNDSTÜCK] – Dein Grundstück einem anderen Spieler geben"), all);
        assertTrue(all.contains("/grundstuecke weiterverkaufen PREIS|aus [GRUNDSTÜCK]"), all);
        assertFalse(all.contains("löschen"), all);
    }

    @Test
    void givenRootAliases_whenRead_thenGermanAndChinese() throws Exception {
        Lang lang = registration(null).lang();
        assertEquals("grundstuecke\ngrundstücke", lang.raw("de", "commands.estates.aliases"));
        assertEquals("地产", lang.raw("zh_cn", "commands.estates.aliases"));
    }

    @Test
    void givenTree_whenChecked_thenNoNameConflicts() throws Exception {
        assertEquals(List.of(), registration(null).conflicts());
    }

    @Test
    void givenLanguageFiles_whenCompared_thenSameCommandKeysAndEveryNodeDescribed() {
        Set<String> english = null;
        List<CommandSpec> nodes = new ArrayList<>();
        collect(EstatesCommands.commandSpec(null), nodes);
        for (String file : FILES) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + file));
            Set<String> keys = new TreeSet<>(yaml.getConfigurationSection("commands").getKeys(true));
            if (english == null) english = keys; else assertEquals(english, keys, file);
            for (CommandSpec node : nodes) {
                assertFalse(yaml.getString(node.langPath() + ".description", "").isBlank(), file + " " + node.langPath());
                assertTrue(yaml.contains(node.langPath() + ".aliases"), file + " " + node.langPath());
            }
        }
    }

    @Test
    void resignationRoutesInEveryLanguageAndRejectsConsoleAndMissingPermission() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        CommandRegistration r = registration(p);
        for (String command : List.of("resign", "austreten", "退出成员")) {
            Player player = player(Locale.US, USE);
            r.execute(player, "estates", new String[]{command, "shop"});
            verify(p).resign(eq(player), aryEq(new String[]{"resign", "shop"}));
        }
        Player member = player(Locale.US, USE);
        r.execute(member, "estates", new String[]{"resign"});
        verify(p).resign(eq(member), aryEq(new String[]{"resign"}));
        clearInvocations(p);
        r.execute(console(), "estates", new String[]{"resign", "shop"});
        r.execute(player(Locale.US), "estates", new String[]{"resign", "shop"});
        verify(p, never()).resign(any(), any());
        assertEquals(2, chat.size());
    }

    @Test
    void guestCommandsRouteInAllLanguagesWithLocalizedOffAndPermissionChecks() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        CommandRegistration r = registration(p);
        for (String command : List.of("guest", "gast", "访客")) {
            Player owner = player(Locale.US, USE);
            r.execute(owner, "estates", new String[]{command, "Bob", "1h", "shop"});
            verify(p).guest(eq(owner), aryEq(new String[]{"guest", "Bob", "1h", "shop"}));
        }
        for (String command : List.of("guests", "gaeste", "gäste", "访客列表")) {
            Player owner = player(Locale.US, USE);
            r.execute(owner, "estates", new String[]{command});
            verify(p).guestList(eq(owner), aryEq(new String[]{"guests"}));
        }
        Player german = player(Locale.GERMANY, USE);
        r.execute(german, "estates", new String[]{"gast", "Bob", "aus"});
        verify(p).guest(eq(german), aryEq(new String[]{"guest", "Bob", "off"}));
        assertEquals(List.of("1h", "1d", "aus"), r.suggest(german, "estates", new String[]{"gast", "Bob", ""}));
        assertTrue(chat.isEmpty(), chat.toString());
        clearInvocations(p);
        r.execute(console(), "estates", new String[]{"guest", "Bob", "1h"});
        r.execute(player(Locale.US), "estates", new String[]{"guests"});
        r.execute(german, "estates", new String[]{"guest", "Bob"});
        verify(p, never()).guest(any(), any());
        verify(p, never()).guestList(any(), any());
        assertEquals("Only players can do that.", chat.get(0));
        assertTrue(String.join("\n", chat.subList(2, chat.size())).contains("/estates gast"), chat.toString());
    }

    @Test void ownerSuggestionsUseTenureAndBypassAndConsoleRepeatsTheSelectedName() throws Exception {
        EstatesPlugin p = mock(EstatesPlugin.class);
        Player owner = player(Locale.US, USE);
        Plot rent = new Plot("rent", "world", 0, 0, 0, 1, 1, 1, Plot.Mode.RENT, 0, 1, 1);
        Plot buy = new Plot("buy", "world", 0, 0, 0, 1, 1, 1, Plot.Mode.BUY, 0, 1, 1);
        Plot other = new Plot("other", "world", 0, 0, 0, 1, 1, 1, Plot.Mode.RENT, 0, 1, 1);
        rent.owner = buy.owner = owner.getUniqueId();
        other.owner = UUID.randomUUID();
        when(p.plotList()).thenReturn(List.of(rent, buy, other));
        when(p.manageableNames(any(), anyBoolean())).thenCallRealMethod();
        var commands = registration(p);
        for (String op : List.of("extend", "autorenew"))
            assertEquals(List.of("rent"), commands.suggest(owner, "estates", new String[]{op, ""}));
        assertEquals(List.of("buy", "rent"), commands.suggest(owner, "estates", new String[]{"transfer", "Bob", ""}));
        when(owner.hasPermission("vystormestates.bypass")).thenReturn(true);
        assertEquals(List.of("other", "rent"), commands.suggest(owner, "estates", new String[]{"extend", ""}));
        assertEquals(List.of("shop"), commands.suggest(console(), "estates", new String[]{"delete", "shop", ""}));
    }

    private static void collect(CommandSpec node, List<CommandSpec> out) {
        out.add(node);
        for (CommandSpec child : node.children().values()) collect(child, out);
    }
}
