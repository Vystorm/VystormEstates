package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class SetupMenusTest {
    private final PlotPanel.Actions actions = (p, op, value) -> Result.ok();

    private static SetupMenus.Settings settings(boolean owned, boolean rent) {
        return new SetupMenus.Settings("harbour", List.of(new SetupMenus.Stat("Owner", owned ? "Alex" : "nobody"), new SetupMenus.Stat("Price", "100")),
                owned, rent, true, true, true, true, true, true, true);
    }

    @Test void givenAFreeRentPlot_whenItsSettingsAreRendered_thenTermsCanChangeAndOwnerToolsWait() throws Exception {
        var doc = PanelTesting.render(SetupPanels.settingsPanel(PanelTestSupport.context(null, "en"), settings(false, true), actions));
        var ids = PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of("settings-stats", "price", "mode", "terms", "owner", "border", "teleport", "delete")), ids.toString());
        assertFalse(PanelTesting.find(doc, "mode").has("disabled") && PanelTesting.find(doc, "mode").get("disabled").getAsBoolean());
        for (String ownerOnly : List.of("free", "members", "renew")) assertFalse(ids.contains(ownerOnly), ownerOnly);
        assertTrue(doc.toString().contains("Settings: harbour"));
    }

    @Test void givenAnOwnedPlot_whenItsSettingsAreRendered_thenModeAndTermsAreLockedAndOwnerToolsShow() throws Exception {
        var doc = PanelTesting.render(SetupPanels.settingsPanel(PanelTestSupport.context(null, "en"), settings(true, true), actions));
        assertTrue(PanelTesting.find(doc, "mode").get("disabled").getAsBoolean());
        assertTrue(PanelTesting.find(doc, "terms").get("disabled").getAsBoolean());
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("free", "members", "renew", "greeting", "withdraw")));
    }

    @Test void givenNearbyPlots_whenTheHubIsRendered_thenListStatesAndTeleportShow() throws Exception {
        var rows = List.of(new SetupMenus.HubRow("a", "harbour", PlotLooks.State.FREE, "free · 4 m · 100", true),
                new SetupMenus.HubRow("b", "mill", PlotLooks.State.RENTED, "rented · 30 m · Alex", false));
        var doc = PanelTesting.render(SetupPanels.hubPanel(PanelTestSupport.context(null, "en"), new SetupMenus.Hub(rows, "b", null, true, true, true, 192), actions));
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("hub-list", "teleport", "offer", "mine", "market")));
        assertTrue(PanelTesting.find(doc, "offer").get("disabled").getAsBoolean(), "the rented plot is not on offer");
        assertFalse(PanelTesting.find(doc, "teleport").has("disabled") && PanelTesting.find(doc, "teleport").get("disabled").getAsBoolean());
        assertTrue(doc.toString().contains("rented · 30 m · Alex"));
    }

    @Test void givenNoTeleportRight_whenTheHubIsRendered_thenNoTeleportButton() throws Exception {
        var doc = PanelTesting.render(SetupPanels.hubPanel(PanelTestSupport.context(null, "en"), new SetupMenus.Hub(List.of(), null, null, false, false, true, 64), actions));
        assertFalse(PanelTesting.ids(doc).contains("teleport"));
        assertTrue(doc.toString().contains("No plots within 64 blocks."));
    }

    @Test void givenEveryLanguage_whenAllNewMenusAreRendered_thenNoLanguageKeyIsLeftRaw() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(null, code);
            String all = PanelTesting.render(SetupPanels.settingsPanel(ctx, settings(true, true), actions)).toString()
                    + PanelTesting.render(SetupPanels.hubPanel(ctx, new SetupMenus.Hub(List.of(), null, null, true, true, true, 64), actions))
                    + PanelTesting.render(SetupPanels.adminPanel(ctx, new SetupMenus.Admin(List.of(new SetupMenus.AdminRow("k", "harbour", PlotLooks.State.SOLD, "sold")),
                            "k", List.of(new SetupMenus.Stat("Owner", "Alex")), 0, 2, 11), actions))
                    + PanelTesting.render(SetupPanels.proposalsPanel(ctx, new SetupMenus.Proposals(List.of(new SetupMenus.ProposalRow("0", "#1", "16×16")), "0"), actions));
            assertFalse(all.matches("(?s).*\"setup\\.[a-z-]+\".*"), code + ": " + all);
            assertFalse(all.contains("setup."), code);
        }
    }

    @Test void givenTheAdminView_whenRendered_thenPagesAndToolsAreThere() throws Exception {
        var doc = PanelTesting.render(SetupPanels.adminPanel(PanelTestSupport.context(null, "en"), new SetupMenus.Admin(
                List.of(new SetupMenus.AdminRow("k", "harbour", PlotLooks.State.FREE, "free")), "k", List.of(new SetupMenus.Stat("Owner", "nobody")), 0, 2, 11), actions));
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("admin-list", "admin-stats", "settings", "teleport", "border", "admin-prev", "admin-next", "createbar", "auto", "detect")));
        assertTrue(PanelTesting.find(doc, "admin-prev").get("disabled").getAsBoolean());
        assertFalse(PanelTesting.find(doc, "admin-next").get("disabled").getAsBoolean());
        assertTrue(doc.toString().contains("11 plots"));
    }

    @Test void givenNoProposals_whenRendered_thenNoDeadButtonsAndAClearLine() throws Exception {
        var doc = PanelTesting.render(SetupPanels.proposalsPanel(PanelTestSupport.context(null, "en"), new SetupMenus.Proposals(List.of(), null), actions));
        var ids = PanelTesting.ids(doc);
        for (String button : List.of("accept", "skip", "show", "all")) assertFalse(ids.contains(button), button);
        assertTrue(doc.toString().contains("No sensible plots"));
        assertTrue(doc.toString().contains("/estates pos1"));
    }

    @Test void givenProposals_whenAcceptAllIsShown_thenItAsksFirst() throws Exception {
        var doc = PanelTesting.render(SetupPanels.proposalsPanel(PanelTestSupport.context(null, "en"),
                new SetupMenus.Proposals(List.of(new SetupMenus.ProposalRow("0", "#1 Building", "10×9 at 1 2")), "0"), actions));
        assertTrue(PanelTesting.find(doc, "all").has("confirm"));
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("proposal-list", "accept", "skip", "show")));
    }

    @Test void givenPlotsAroundAPoint_whenMeasured_thenTheDistanceIsToTheNearestEdge() {
        Plot plot = new Plot("p", "world", 0, 0, 0, 9, 10, 9, Plot.Mode.RENT, 0, 1, 1);
        assertEquals(0, SetupMenus.distance(plot, 5, 5), 1e-9, "inside");
        assertEquals(5, SetupMenus.distance(plot, 15, 5), 1e-9, "east of the edge at x = 10");
        assertEquals(5, SetupMenus.distance(plot, 13, 14), 1e-9);
    }

    /** Every {@code setup.*} key the code asks for exists in every language (also the built ones: tools, hints, states). */
    @Test void givenTheCode_whenItAsksForSetupTexts_thenEveryLanguageHasThem() throws Exception {
        Set<String> keys = new TreeSet<>();
        Pattern quoted = Pattern.compile("\"(setup\\.[a-z0-9-]+)\"");
        for (File source : new File("src/main/java/at/esoren/vystormestates").listFiles((dir, name) -> name.endsWith(".java"))) {
            Matcher m = quoted.matcher(Files.readString(source.toPath()));
            while (m.find()) if (!m.group(1).endsWith("-")) keys.add(m.group(1));
        }
        for (SetupBar.Tool tool : SetupBar.Tool.values()) { keys.add("setup.tool-" + tool.key()); keys.add("setup.hint-" + tool.key()); }
        for (PlotLooks.State state : PlotLooks.State.values()) keys.add(SetupPanels.stateKey(state));
        assertTrue(keys.size() > 100, keys.toString());
        for (String code : PanelTestSupport.LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : keys) assertFalse(lang.getString(key, "").isBlank(), code + " " + key);
        }
    }

    @Test void givenYaws_whenASignIsPlaced_thenItFacesTheBuilder() {
        assertEquals(org.bukkit.block.BlockFace.NORTH, SetupBar.facing(0));     // looking south
        assertEquals(org.bukkit.block.BlockFace.SOUTH, SetupBar.facing(180));   // looking north
        assertEquals(org.bukkit.block.BlockFace.EAST, SetupBar.facing(90));     // looking west
        assertEquals(org.bukkit.block.BlockFace.WEST, SetupBar.facing(-90));    // looking east
    }
}
