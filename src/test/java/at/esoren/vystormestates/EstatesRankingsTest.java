package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderRanking;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** The rankings estates:plots and estates:area in Core's placeholders (Core 0.67.0). */
class EstatesRankingsTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    private static final Plugin ESTATES = PlaceholderTesting.plugin("VystormEstates");
    private static final UUID ALEX = UUID.nameUUIDFromBytes("alex".getBytes()), SAM = UUID.nameUUIDFromBytes("sam".getBytes()),
            KIM = UUID.nameUUIDFromBytes("kim".getBytes());

    private static Plot plot(String name, int x, int width, int length, UUID owner, String ownerName) {
        Plot plot = new Plot(name, "world", x, 60, 0, x + width - 1, 80, length - 1, Plot.Mode.RENT, 100, 1000, 10000);
        plot.owner = owner;
        plot.ownerName = ownerName;
        return plot;
    }

    /** Sam: three small plots (3 x 100 blocks); Alex: one large plot (50 x 40 = 2000 blocks); Kim: one 10 x 10; one free plot. */
    private static List<Plot> fixture() {
        return List.of(plot("a", 0, 10, 10, SAM, "Sam"), plot("b", 100, 10, 10, SAM, "Sam"), plot("c", 200, 10, 10, SAM, "Sam"),
                plot("big", 300, 50, 40, ALEX, "Alex"), plot("k", 500, 10, 10, KIM, "Kim"), plot("free", 600, 30, 30, null, null));
    }

    private static Throwable declare(PlaceholderTesting placeholders, boolean coreHasRankings, boolean on, Collection<Plot> plots) {
        return EstatesPlugin.rankings(coreHasRankings, ESTATES, placeholders::placeholders, on, () -> plots, key -> "ref:" + key);
    }

    @Test void givenOwnedPlots_whenDeclared_thenBothRankingsListTheOwnersInOrder() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(declare(placeholders, true, true, fixture()));
        assertEquals(List.of("estates:area", "estates:plots"), placeholders.rankings().stream().map(PlaceholderRanking::id).sorted().toList());

        List<RankingSource.Row> plots = placeholders.top("estates:plots", 10);
        assertEquals(List.of("Sam", "Alex", "Kim"), plots.stream().map(RankingSource.Row::name).toList());
        assertEquals(List.of(SAM, ALEX, KIM), plots.stream().map(RankingSource.Row::player).toList());
        assertEquals(List.of(3.0, 1.0, 1.0), plots.stream().map(RankingSource.Row::value).toList());

        List<RankingSource.Row> area = placeholders.top("estates:area", 10);
        assertEquals(List.of("Alex", "Sam", "Kim"), area.stream().map(RankingSource.Row::name).toList());
        assertEquals(List.of(2000.0, 300.0, 100.0), area.stream().map(RankingSource.Row::value).toList());

        assertEquals("Sam", placeholders.resolve(null, "%vystorm_estates_top_plots_1_name%"));
        assertEquals("2,000", placeholders.resolve(null, "%vystorm_estates_top_area_1_value%"));
        assertEquals("2.000", placeholders.language("de").resolve(null, "%vystorm_estates_top_area_1_value%"));
        assertEquals("Kim", placeholders.resolve(null, "{estates:top_area:3:name}"));
        assertEquals("", placeholders.resolve(null, "%vystorm_estates_top_plots_4_name%"), "the free plot has no owner");
        assertEquals("ref:rankings.plots.label", placeholders.ranking("estates:plots").orElseThrow().info().label());
        assertEquals("ref:rankings.area.description", placeholders.ranking("estates:area").orElseThrow().info().description());
        assertEquals(List.of(), placeholders.warnings());
        // the existing values of the namespace still answer
        assertEquals(1, EstatesRankings.top(fixture(), p -> 1, 1).size());
    }

    @Test void givenAPlotChangingHands_whenAskedAgain_thenTheRankingFollows() {
        List<Plot> plots = new ArrayList<>(fixture());
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        declare(placeholders, true, true, plots);
        Plot big = plots.get(3);
        big.owner = KIM;
        big.ownerName = "Kim";
        placeholders.advanceTicks(1);
        assertEquals("Kim", placeholders.resolve(null, "%vystorm_estates_top_area_1_name%"));
        assertEquals("2100", placeholders.resolve(null, "%vystorm_estates_top_area_1_raw%"));
    }

    @Test void givenTheSwitchOff_whenDeclared_thenNothingIsOfferedAndTurnedOffRankingsAreRemoved() throws Exception {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(declare(placeholders, true, false, fixture()));
        assertTrue(placeholders.rankings().isEmpty());
        assertNull(declare(placeholders, true, true, fixture()));
        assertEquals(2, placeholders.rankings().size());
        assertNull(declare(placeholders, true, false, fixture()));   // reload with rankings.enabled: false
        assertTrue(placeholders.rankings().isEmpty());

        // plots.enabled off switches the rankings off too
        EstatesPlugin plugin = org.mockito.Mockito.mock(EstatesPlugin.class);
        assertTrue(EstatesPlugin.enabled(plugin, Feature.RANKINGS), "all on before the first load");
        var switches = EstatesPlugin.class.getDeclaredField("switches");
        switches.setAccessible(true);
        switches.set(plugin, Feature.Switches.without(Feature.PLOTS));
        assertFalse(EstatesPlugin.enabled(plugin, Feature.RANKINGS));
        switches.set(plugin, Feature.Switches.without(Feature.RANKINGS));
        assertFalse(EstatesPlugin.enabled(plugin, Feature.RANKINGS));
        assertTrue(EstatesPlugin.enabled(plugin, Feature.PLOTS));
    }

    @Test void givenACoreWithoutRankings_whenApplied_thenNothingIsDeclaredAndNothingThrows() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(EstatesPlugin.rankings(false, ESTATES, () -> { throw new AssertionError("an older Core must not be asked"); }, true, () -> fixture(), key -> key));
        assertTrue(placeholders.rankings().isEmpty());
        assertInstanceOf(NoClassDefFoundError.class,
                EstatesPlugin.rankings(true, ESTATES, () -> { throw new NoClassDefFoundError("RankingInfo"); }, true, () -> fixture(), key -> key));
        PlaceholderTesting taken = PlaceholderTesting.detached();
        taken.register(PlaceholderTesting.plugin("SomeoneElse"), "estates");
        assertInstanceOf(IllegalStateException.class, declare(taken, true, true, fixture()));
    }

    @Test void givenNoPlotsYet_whenAsked_thenTheRankingsAreEmpty() {
        assertEquals(List.of(), EstatesRankings.top(null, p -> 1, 10));
        assertEquals(List.of(), EstatesRankings.top(List.of(), p -> 1, 10));
        assertEquals(100, EstatesRankings.area(plot("x", 0, 10, 10, null, null)));
    }

    @Test void givenEveryLanguage_whenRead_thenBothRankingsHaveALabelAndADescription() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : List.of("plots", "area")) {
                assertFalse(lang.getString("rankings." + key + ".label", "").isBlank(), code + " " + key);
                assertFalse(lang.getString("rankings." + key + ".description", "").isBlank(), code + " " + key);
            }
            assertFalse(lang.getString(Feature.RANKINGS.label(), "").isBlank(), code);
            assertFalse(lang.getString(Feature.RANKINGS.description(), "").isBlank(), code);
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertTrue(config.getBoolean("rankings.enabled", false), "on by default");
        assertEquals("0.91.0", EstatesPlugin.MIN_CORE, "the minimum Core version (0.91.0: YAML checks)");
    }

    /** Only EstatesRankings may name Core's ranking types: on an older Core a class that does fails to load. */
    @Test void givenTheSources_whenRead_thenOnlyEstatesRankingsNamesCoresRankingTypes() throws Exception {
        List<String> offending = new ArrayList<>();
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (file.getFileName().toString().equals("EstatesRankings.java")) continue;
                String text = Files.readString(file);
                for (String type : List.of("RankingInfo", "RankingSource", "PlaceholderRanking", "removeRanking"))
                    if (java.util.regex.Pattern.compile("\\b" + type + "\\b").matcher(text).find()) offending.add(file.getFileName() + ": " + type);
            }
        }
        assertEquals(List.of(), offending);
    }
}
