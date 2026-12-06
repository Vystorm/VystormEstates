package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlotLooksTest {
    private static Plot plot(Plot.Mode mode) { return new Plot("p", "world", 0, -64, 0, 9, 319, 9, mode, 100, 86_400_000L, 86_400_000L * 7); }

    @Test void givenPlots_whenClassified_thenFreeSaleRentedSoldAndOwnAreTold() {
        UUID me = UUID.randomUUID(), other = UUID.randomUUID();
        Plot free = plot(Plot.Mode.RENT);
        assertEquals(PlotLooks.State.FREE, PlotLooks.state(free, me, true));
        assertEquals(PlotLooks.State.FREE, PlotLooks.state(plot(Plot.Mode.BUY), me, true));
        Plot rented = plot(Plot.Mode.RENT);
        rented.owner = other;
        assertEquals(PlotLooks.State.RENTED, PlotLooks.state(rented, me, true));
        Plot sold = plot(Plot.Mode.BUY);
        sold.owner = other;
        assertEquals(PlotLooks.State.SOLD, PlotLooks.state(sold, me, true));
        sold.resalePrice = 50;
        assertEquals(PlotLooks.State.FOR_SALE, PlotLooks.state(sold, me, true));
        assertEquals(PlotLooks.State.SOLD, PlotLooks.state(sold, me, false), "resale switched off");
        assertEquals(PlotLooks.State.OWNED, PlotLooks.state(sold, other, true));
        sold.members.add(me);
        assertEquals(PlotLooks.State.OWNED, PlotLooks.state(sold, me, true), "members see their own colour");
        assertEquals(PlotLooks.State.SOLD, PlotLooks.state(rented.owned() ? sold : sold, null, false));
    }

    @Test void givenConfiguredColours_whenRead_thenHexWorksAndBadValuesFallBack() {
        assertEquals(0x00FF00, PlotLooks.color("#00ff00", 1));
        assertEquals(0x123456, PlotLooks.color("123456", 1));
        assertEquals(7, PlotLooks.color("green", 7));
        assertEquals(7, PlotLooks.color(null, 7));
        assertEquals(7, PlotLooks.color("#12345", 7));
        Map<PlotLooks.State, Integer> defaults = PlotLooks.DEFAULT_COLORS;
        assertEquals(PlotLooks.State.values().length, defaults.size());
        assertEquals(defaults.size(), defaults.values().stream().distinct().count(), "every state its own colour");
    }

    @Test void givenAPlayerNearOneSide_whenEdgesArePlanned_thenOnlyNearPointsWithinTheBudgetAreDrawn() {
        Plot p = new Plot("p", "world", 0, 0, 0, 99, 10, 99, Plot.Mode.RENT, 0, 1, 1);
        List<double[]> near = PlotLooks.edgePoints(p, -2, 50, 8, 1, 1000);
        assertFalse(near.isEmpty());
        for (double[] point : near) {
            assertEquals(0, point[0], 1e-9, "only the west side is close");
            assertTrue(Math.hypot(point[0] + 2, point[1] - 50) <= 8);
        }
        assertEquals(5, PlotLooks.edgePoints(p, -2, 50, 8, 1, 5).size(), "budget");
        assertTrue(PlotLooks.edgePoints(p, -200, 50, 8, 1, 1000).isEmpty(), "too far");
    }

    @Test void givenASmallPlot_whenTheWholeBorderIsNear_thenEveryCornerIsPartOfIt() {
        Plot p = new Plot("p", "world", 0, 0, 0, 3, 10, 3, Plot.Mode.RENT, 0, 1, 1);
        List<double[]> all = PlotLooks.edgePoints(p, 2, 2, 50, 1, 1000);
        // outline of a 4 x 4 plot drawn on block edges: 4 sides of length 4, one point per block step
        assertEquals(16, all.size());
        assertTrue(all.stream().anyMatch(pt -> pt[0] == 0 && pt[1] == 0));
        assertTrue(all.stream().anyMatch(pt -> pt[0] == 4 && pt[1] == 4));
    }

    @Test void givenAViewerInsideAPlot_whenEdgesAreChosen_thenPointsCloserThanTheMinimumAreLeftOut() {
        Plot p = new Plot("p", "world", 0, 0, 0, 3, 10, 3, Plot.Mode.RENT, 0, 1, 1);
        List<double[]> all = PlotLooks.edgePoints(p, 2, 2, 50, 0, 1, 1000);
        List<double[]> farther = PlotLooks.edgePoints(p, 2, 2, 50, 2.1, 1, 1000);
        assertTrue(farther.size() < all.size());
        for (double[] pt : farther) assertTrue(Math.hypot(pt[0] - 2, pt[1] - 2) >= 2.1);
    }

    @Test void givenAPlotWithASign_whenTheHologramCornerIsChosen_thenTheCornerNearestTheSignIsUsed() {
        Plot p = new Plot("p", "world", 0, 0, 0, 9, 10, 9, Plot.Mode.RENT, 0, 1, 1);
        assertArrayEquals(new int[] {0, 0}, PlotLooks.corner(p));
        p.signs.add(new Plot.SignAt("world", 11, 64, 8));
        assertArrayEquals(new int[] {9, 9}, PlotLooks.corner(p));
    }
}
