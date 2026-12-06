package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormestates.PlotDetector.Surface;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PlotDetectorTest {
    private static final PlotDetector.Settings SETTINGS = new PlotDetector.Settings(8, 2, 2, 3, 32, 64);

    /** A flat 40 x 40 meadow at height 64 with origin (100, 200). */
    private static PlotDetector.Terrain meadow() {
        int w = 40, l = 40;
        int[] heights = new int[w * l];
        Surface[] surfaces = new Surface[w * l];
        java.util.Arrays.fill(heights, 64);
        java.util.Arrays.fill(surfaces, Surface.GROUND);
        return new PlotDetector.Terrain(100, 200, w, l, heights, surfaces);
    }

    private static void paint(PlotDetector.Terrain t, int x1, int z1, int x2, int z2, Surface surface) {
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) t.surfaces()[(z - t.originZ()) * t.width() + (x - t.originX())] = surface;
    }

    private static void raise(PlotDetector.Terrain t, int x1, int z1, int x2, int z2, int height) {
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) t.heights()[(z - t.originZ()) * t.width() + (x - t.originX())] = height;
    }

    @Test void givenStoneBrickHouseOnRoadBlocks_whenRaisedRoadsLifted_thenHouseIsBuiltAndFlatRoadStaysRoad() {
        PlotDetector.Terrain t = meadow();
        paint(t, 105, 205, 130, 206, Surface.ROAD);          // flat road, stays
        paint(t, 110, 215, 118, 223, Surface.ROAD);          // a 9 x 9 roof of road blocks ...
        raise(t, 110, 215, 118, 223, 69);                    // ... five blocks above the meadow
        PlotDetector.liftRaisedRoads(t);
        assertEquals(Surface.ROAD, t.at(120, 205));
        assertEquals(Surface.BUILT, t.at(114, 219));
        assertEquals(Surface.BUILT, t.at(110, 215));
    }

    @Test void givenBlockNames_whenClassified_thenRoadsWaterBuildingsAndTreesAreTold() {
        Set<String> roads = Set.of("DIRT_PATH", "GRAVEL");
        assertEquals(Surface.ROAD, PlotDetector.surface("DIRT_PATH", roads));
        assertEquals(Surface.WATER, PlotDetector.surface("WATER", roads));
        assertEquals(Surface.WATER, PlotDetector.surface("LAVA", roads));
        assertEquals(Surface.BUILT, PlotDetector.surface("OAK_PLANKS", roads));
        assertEquals(Surface.BUILT, PlotDetector.surface("STONE_BRICK_STAIRS", roads));
        assertEquals(Surface.BUILT, PlotDetector.surface("WHITE_WOOL", roads));
        assertEquals(Surface.TREE, PlotDetector.surface("OAK_LEAVES", roads));
        assertEquals(Surface.TREE, PlotDetector.surface("SPRUCE_LOG", roads));
        assertEquals(Surface.GROUND, PlotDetector.surface("GRASS_BLOCK", roads));
        assertEquals(Surface.GROUND, PlotDetector.surface("SAND", roads));
    }

    @Test void givenTwoFlatSpots_whenScored_thenTheOneAtTheRoadWins() {
        PlotDetector.Terrain t = meadow();
        paint(t, 100, 220, 139, 220, Surface.ROAD); // a road across the meadow at z = 220
        double atRoad = PlotDetector.score(t, new AutoGrid.Rect(104, 212, 111, 219), SETTINGS);
        double away = PlotDetector.score(t, new AutoGrid.Rect(104, 201, 111, 208), SETTINGS);
        assertTrue(atRoad > away, atRoad + " vs " + away);
        assertTrue(away > 0);
    }

    @Test void givenSlopeWaterOrBuildings_whenScored_thenTheSpotIsRejected() {
        PlotDetector.Terrain t = meadow();
        raise(t, 110, 210, 110, 210, 70);
        assertEquals(-1, PlotDetector.score(t, new AutoGrid.Rect(105, 205, 112, 212), SETTINGS), "6 blocks higher than the rest");
        raise(t, 110, 210, 110, 210, 66);
        assertTrue(PlotDetector.score(t, new AutoGrid.Rect(105, 205, 112, 212), SETTINGS) > 0, "2 blocks is within the slope");
        paint(t, 106, 206, 106, 206, Surface.WATER);
        assertEquals(-1, PlotDetector.score(t, new AutoGrid.Rect(105, 205, 112, 212), SETTINGS));
        PlotDetector.Terrain built = meadow();
        paint(built, 106, 206, 106, 206, Surface.BUILT);
        assertEquals(-1, PlotDetector.score(built, new AutoGrid.Rect(105, 205, 112, 212), SETTINGS));
    }

    @Test void givenFlatterSpot_whenScored_thenItScoresHigher() {
        PlotDetector.Terrain t = meadow();
        raise(t, 125, 225, 126, 226, 66);
        double flat = PlotDetector.score(t, new AutoGrid.Rect(102, 202, 109, 209), SETTINGS);
        double sloped = PlotDetector.score(t, new AutoGrid.Rect(122, 222, 129, 229), SETTINGS);
        assertTrue(flat > sloped);
    }

    @Test void givenAHouse_whenDetected_thenItBecomesABuildingPlotWithMarginAndNoRoadInside() {
        PlotDetector.Terrain t = meadow();
        paint(t, 120, 210, 125, 215, Surface.BUILT);
        paint(t, 100, 217, 139, 217, Surface.ROAD); // road two blocks south of the house
        List<PlotDetector.Proposal> found = PlotDetector.detect(t, SETTINGS);
        PlotDetector.Proposal house = found.stream().filter(p -> p.kind() == PlotDetector.Kind.BUILDING).findFirst().orElseThrow();
        assertEquals(new AutoGrid.Rect(118, 208, 127, 216), house.rect(), "margin 2, cut back to keep the road out");
        assertEquals(found.getFirst(), house, "existing buildings come first");
        for (int x = house.rect().minX(); x <= house.rect().maxX(); x++)
            assertNotEquals(Surface.ROAD, t.surfaces()[(house.rect().maxZ() - 200) * 40 + (x - 100)]);
    }

    @Test void givenAMeadow_whenDetected_thenEmptyPlotsDoNotOverlapAndKeepAGap() {
        PlotDetector.Terrain t = meadow();
        paint(t, 120, 210, 125, 215, Surface.BUILT);
        List<PlotDetector.Proposal> found = PlotDetector.detect(t, SETTINGS);
        assertTrue(found.stream().filter(p -> p.kind() == PlotDetector.Kind.EMPTY).count() >= 4);
        for (PlotDetector.Proposal a : found)
            for (PlotDetector.Proposal b : found)
                if (a != b) assertFalse(PlotDetector.near(a.rect(), b.rect(), 1), a + " / " + b);
        for (PlotDetector.Proposal p : found) if (p.kind() == PlotDetector.Kind.EMPTY) {
            assertEquals(8, p.rect().width());
            assertEquals(8, p.rect().length());
        }
    }

    @Test void givenManyCandidates_whenDetected_thenTheLimitHolds() {
        PlotDetector.Settings few = new PlotDetector.Settings(4, 2, 2, 3, 32, 3);
        assertEquals(3, PlotDetector.detect(meadow(), few).size());
    }

    @Test void givenUnknownColumns_whenDetected_thenNothingIsProposedThere() {
        PlotDetector.Terrain t = meadow();
        paint(t, 100, 200, 139, 239, Surface.UNKNOWN);
        assertTrue(PlotDetector.detect(t, SETTINGS).isEmpty());
    }

    @Test void givenOverlongBuildings_whenDetected_thenTheyAreSkipped() {
        PlotDetector.Terrain t = meadow();
        paint(t, 100, 210, 139, 210, Surface.BUILT); // a wall right across: wider than max
        assertTrue(PlotDetector.detect(t, SETTINGS).stream().noneMatch(p -> p.kind() == PlotDetector.Kind.BUILDING));
    }
}
