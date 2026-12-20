package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** 1.27.0 menu polish: everyday buttons first, no repeated headings, short captions, a greeting button. */
class MenuPolishTest {
    private final PlotPanel.Actions actions = (p, op, value) -> Result.ok();

    private static PlotPanel.Detail owner(boolean greeting) {
        return new PlotPanel.Detail("Harbour", List.of(Component.text("Paid until tomorrow")), true, true, true, true, false, true, 2, "100", "50", "200", "1d",
                true, true, true, true, true, true, 1, true, greeting);
    }

    @Test void thePlotButtonsPutTheEverydayOnesFirstAndGiveUpLast() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        var ids = PanelTesting.ids(PanelTesting.render(Panel.page("test").child(PlotPanel.detail(ctx, owner(true), actions))));
        List<String> order = List.of("extend", "teleport", "show", "members", "guests", "roles", "greeting", "resale", "transfer", "leave");
        int last = -1;
        for (String id : order) {
            int at = ids.indexOf(id);
            assertTrue(at > last, id + " in " + ids);
            last = at;
        }
    }

    @Test void theGreetingButtonOnlyWhenOffered() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        var without = PanelTesting.ids(PanelTesting.render(Panel.page("test").child(PlotPanel.detail(ctx, owner(false), actions))));
        assertFalse(without.contains("greeting"));
        var old = new PlotPanel.Detail("Harbour", List.of(), true, true, true, true, false, true, 2, "100", "50", "200", "1d");
        assertFalse(old.greetingOn(), "the older constructors offer no greeting");
        var member = PanelTesting.ids(PanelTesting.render(Panel.page("test").child(PlotPanel.detail(ctx,
                new PlotPanel.Detail("Harbour", List.of(), false, false, false, false, false, true, 2, "100", "50", "200", "1d",
                        true, true, true, true, true, true, 0, true, true), actions))));
        assertFalse(member.contains("greeting"), "members never get it");
        assertTrue(member.indexOf("teleport") < member.indexOf("resign"), member.toString());
    }

    @Test void aDetailPageDoesNotRepeatItsTitleAsHeading() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        String with = PanelTesting.render(Panel.page("Plot Harbour").child(PlotPanel.detail(ctx, owner(false), actions, true))).toString();
        String without = PanelTesting.render(Panel.page("Plot Harbour").child(PlotPanel.detail(ctx, owner(false), actions, false))).toString();
        assertTrue(with.contains("\"heading\""), with);
        assertFalse(without.contains("\"heading\""), without);
        var offer = new MarketPanel.Offer("Harbour", List.of(), "100", "81", "Alex", "market-buy", true, true, "market-own");
        assertFalse(PanelTesting.render(Panel.page("Plot Harbour").child(MarketPanel.detail(ctx, offer, actions, false))).toString().contains("\"heading\""));
    }

    private static String describe(Plot plot, boolean detail) throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class);
        when(plugin.lang()).thenReturn(PanelTestSupport.lang());
        when(plugin.money(anyDouble())).thenAnswer(c -> "$" + Math.round((double) c.getArgument(0)));
        when(plugin.fullHeight(any())).thenReturn(false);
        when(plugin.economyReady()).thenReturn(true);
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        StringBuilder out = new StringBuilder();
        for (Component line : MarketMenu.describe(plugin, p, plot, detail))
            out.append(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line)).append('\n');
        return out.toString();
    }

    @Test void theOfferDetailSaysPriceAndSizeOnlyInItsRows() throws Exception {
        for (int i = 0; i < 4; i++) {
            Plot.Mode mode = Plot.Mode.values()[i % 2];
            Plot plot = new Plot("Harbour", "world", 0, 60, 0, 9, 79, 9, mode, i < 2 ? 250 : 40, 86_400_000L, 864_000_000L);
            if (i >= 2) { plot.owner = UUID.randomUUID(); plot.ownerName = "Alex"; plot.resalePrice = 250; } // a player's offer
            String lore = describe(plot, false), detail = describe(plot, true);
            assertTrue(lore.contains("$250") && lore.contains("100 m²"), "the chest lore keeps both: " + lore);
            assertFalse(detail.contains("$250"), "the price is in the Price row only: " + detail);
            assertFalse(detail.contains("100 m²"), "the blocks are in the Blocks row only: " + detail);
            assertTrue(detail.contains("10×10") && detail.contains("20 high"), "width, length and height stay: " + detail);
            assertFalse(detail.contains("{"), detail);
        }
        var offer = new MarketPanel.Offer("Harbour", List.of(), "$250", "100", "Alex", "market-buy", true, true, "market-own");
        String stats = PanelTesting.find(PanelTesting.render(Panel.page("Plot Harbour").child(MarketPanel.detail(PanelTestSupport.context(null, "en"), offer, actions, false))), "offer-stats").toString();
        assertTrue(stats.contains("$250") && stats.contains("100"), stats);
    }

    @Test void theOfferDetailLinesExistInEveryLanguage() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            YamlConfiguration c = new YamlConfiguration();
            try (var in = getClass().getResourceAsStream("/lang/" + code + ".yml")) { c.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8)); }
            for (String k : List.of("rent", "buy", "resale-buy", "resale-rent", "auction", "size-full", "size")) {
                List<String> lines = c.getStringList("market-detail-" + k);
                assertFalse(lines.isEmpty(), code + " market-detail-" + k);
                assertFalse(String.join(" ", lines).contains("{price}") || String.join(" ", lines).contains("{area}"), code + " " + k);
            }
        }
    }

    @Test void theHubTabIsShort() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        var data = new PlotPanel.Overview(List.of(new PlotPanel.Row("harbour", "Harbour", Material.OAK_SIGN, "Alex")), "harbour", owner(false), 1, 0, 1);
        String tabs = PanelTesting.find(PanelTesting.render(PlotPanel.overview(ctx, data, actions)), "plot-navigation").toString();
        assertTrue(tabs.contains("\"Hub\""), tabs);
        assertFalse(tabs.contains("/vmenu"), tabs);
    }

    @Test void theGreetingActionOpensThePromptForTheOwner() {
        EstatesPlugin plugin = mock(EstatesPlugin.class);
        Player p = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(p.getUniqueId()).thenReturn(id);
        when(p.isOnline()).thenReturn(true);
        when(p.hasPermission("vystormestates.use")).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.plotMenuEnabled()).thenReturn(true);
        Plot plot = new Plot("Harbour", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000);
        plot.owner = id;
        when(plugin.plotNamed(plot.name)).thenReturn(plot);
        assertTrue(new PlotPanel(plugin).act(p, plot, "greeting", null).success());
        verify(plugin).promptGreeting(p, plot);
    }

    @Test void newKeysExistEverywhereAndListLabelsAreShort() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            YamlConfiguration c = new YamlConfiguration();
            try (var in = getClass().getResourceAsStream("/lang/" + code + ".yml")) {
                c.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            for (String k : List.of("tab-hub", "plot-greeting", "greeting-prompt-title", "greeting-prompt")) assertNotNull(c.getString(k), code + " " + k);
            assertFalse(c.getStringList("plot-greeting-lore").isEmpty(), code);
            assertTrue(c.getString("tab-hub").length() <= 10, code);
            // labels of Core's key-value lists are cut above about 11 letters
            for (String k : List.of("panel.price", "panel.members", "panel.area", "setup.menu-where", "setup.menu-owner", "setup.menu-mode", "setup.menu-terms",
                    "setup.menu-until", "setup.menu-signs", "setup.menu-frees", "setup.menu-freed"))
                assertTrue(c.getString(k).length() <= 11, code + " " + k + ": " + c.getString(k));
        }
    }
}
