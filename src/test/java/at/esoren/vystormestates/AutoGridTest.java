package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class AutoGridTest {
    @Test void givenAnArea_whenLaidOut_thenOnlyFullPlotsFitWithRoadsBetween() {
        // 2 x 2 plots of 10 with 4 road between fit into 0..30 x 0..27; the rest stays untouched
        AutoGrid grid = AutoGrid.layout(0, 0, 30, 27, 10, 4);
        assertEquals(List.of(new AutoGrid.Rect(0, 0, 9, 9), new AutoGrid.Rect(14, 0, 23, 9),
                new AutoGrid.Rect(0, 14, 9, 23), new AutoGrid.Rect(14, 14, 23, 23)), grid.plots());
        assertEquals(new AutoGrid.Rect(0, 0, 23, 23), grid.span());
        assertEquals(AutoGrid.Kind.PLOT, grid.kind(0, 0));
        assertEquals(AutoGrid.Kind.PLOT, grid.kind(9, 9));
        assertEquals(AutoGrid.Kind.BORDER, grid.kind(10, 5), "road column next to a plot");
        assertEquals(AutoGrid.Kind.ROAD, grid.kind(11, 5));
        assertEquals(AutoGrid.Kind.ROAD, grid.kind(12, 5));
        assertEquals(AutoGrid.Kind.BORDER, grid.kind(13, 5));
        assertEquals(AutoGrid.Kind.BORDER, grid.kind(10, 10), "diagonal corner next to a plot");
        assertEquals(AutoGrid.Kind.NONE, grid.kind(29, 5), "after the last full cell");
        assertEquals(AutoGrid.Kind.NONE, grid.kind(-1, 0));
        assertEquals(AutoGrid.Kind.ROAD, grid.kind(11, 12), "road between rows");
    }

    @Test void givenNarrowRoads_whenLaidOut_thenTheyHaveNoBorder() {
        AutoGrid grid = AutoGrid.layout(0, 0, 20, 4, 5, 1);
        assertEquals(3, grid.plots().size());
        assertEquals(AutoGrid.Kind.ROAD, grid.kind(5, 0));
        assertEquals(AutoGrid.Kind.PLOT, grid.kind(6, 0));
    }

    @Test void givenNoRoad_whenLaidOut_thenPlotsTouch() {
        AutoGrid grid = AutoGrid.layout(0, 0, 9, 9, 5, 0);
        assertEquals(4, grid.plots().size());
        assertEquals(0, grid.roadColumns());
    }

    @Test void givenCornersInAnyOrder_whenLaidOut_thenTheGridStartsAtTheSmallerCorner() {
        assertEquals(AutoGrid.layout(0, 0, 30, 27, 10, 4).plots(), AutoGrid.layout(30, 27, 0, 0, 10, 4).plots());
    }

    @Test void givenRoadColumns_whenCounted_thenOnlyColumnsInsideFullCellsCount() {
        AutoGrid grid = AutoGrid.layout(0, 0, 23, 23, 10, 4);
        // 24 x 24 columns, four plots of 100
        assertEquals(176, grid.roadColumns());
        assertEquals(4, grid.plots().size());
    }

    @Test void givenBadSizes_whenLaidOut_thenTheyAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> AutoGrid.layout(0, 0, 10, 10, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> AutoGrid.layout(0, 0, 10, 10, 5, -1));
        assertThrows(IllegalArgumentException.class, () -> AutoGrid.layout(0, 0, 10, 10, 300, 2));
        assertThrows(IllegalArgumentException.class, () -> AutoGrid.layout(0, 0, 10, 10, 5, 40));
    }

    @Test void givenAnAreaSmallerThanOnePlot_whenLaidOut_thenNothingFits() {
        AutoGrid grid = AutoGrid.layout(0, 0, 3, 3, 5, 1);
        assertTrue(grid.plots().isEmpty());
        assertEquals(AutoGrid.Kind.NONE, grid.kind(0, 0));
    }
}
