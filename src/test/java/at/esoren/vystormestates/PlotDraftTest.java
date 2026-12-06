package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import org.junit.jupiter.api.Test;

class PlotDraftTest {
    private static final long DAY = 86_400_000L;

    private static PlotDraft fresh() { return PlotDraft.start(Plot.Mode.RENT, 7 * DAY, 30 * DAY, true); }

    @Test void givenNoCorners_whenChecked_thenCornersAreAskedFirst() {
        assertEquals("setup.need-corners", fresh().problem(10_000));
        assertEquals("setup.need-corners", fresh().withFirst("world", 0, 64, 0).problem(10_000));
    }

    @Test void givenBothCorners_whenSelected_thenSizeIsInclusiveInAnyOrder() {
        PlotDraft d = fresh().withFirst("world", 10, 64, 5).withSecond("world", 1, 70, 14);
        assertTrue(d.selected());
        assertEquals(10, d.width());
        assertEquals(10, d.length());
        assertEquals(100, d.area());
        assertNull(d.problem(10_000));
    }

    @Test void givenCornersInTwoWorlds_whenTheFirstMoves_thenTheOtherCornerIsDropped() {
        PlotDraft d = fresh().withFirst("world", 0, 64, 0).withSecond("world", 5, 64, 5).withFirst("nether", 1, 1, 1);
        assertFalse(d.selected());
        assertNull(d.second());
        assertEquals("nether", d.world());
    }

    @Test void givenAnAreaOverTheLimit_whenChecked_thenItIsTooLarge() {
        PlotDraft d = fresh().withFirst("world", 0, 64, 0).withSecond("world", 99, 64, 99);
        assertEquals("setup.too-large", d.problem(9_999));
        assertNull(d.problem(10_000));
    }

    @Test void givenTypedPrices_whenParsed_thenOnlyFiniteNonNegativeAmountsPass() {
        assertEquals(12.5, PlotDraft.parsePrice(" 12,5 "));
        assertEquals(0, PlotDraft.parsePrice("0"));
        for (String bad : new String[] {"-1", "NaN", "Infinity", "abc", "", null, "1e400"})
            assertThrows(IllegalArgumentException.class, () -> PlotDraft.parsePrice(bad), String.valueOf(bad));
        assertThrows(IllegalArgumentException.class, () -> fresh().withPrice(-3));
        assertEquals(250, fresh().withPrice(250).price());
    }

    @Test void givenRentTerms_whenSet_thenRenewalIsNeverShorterThanOnePeriod() {
        PlotDraft d = fresh().withRent(2 * DAY, 10 * DAY);
        assertEquals(2 * DAY, d.period());
        assertEquals(10 * DAY, d.maxAhead());
        assertThrows(IllegalArgumentException.class, () -> fresh().withRent(0, DAY));
        assertThrows(IllegalArgumentException.class, () -> fresh().withRent(7 * DAY, DAY), "renewal shorter than one period");
        PlotDraft noRenewal = fresh().withRent(3 * DAY, 3 * DAY);
        assertFalse(noRenewal.renewable(), "max ahead == period: no paying ahead");
        assertTrue(d.renewable());
    }

    @Test void givenBuyMode_whenConverted_thenRentTermsDoNotLimitThePlot() {
        PlotDraft d = fresh().withMode(Plot.Mode.BUY).withFirst("world", 0, 60, 0).withSecond("world", 3, 61, 3).withName("Shop_1");
        assertFalse(d.renewable());
        Plot plot = d.toPlot("shop_1", -64, 319);
        assertEquals(Plot.Mode.BUY, plot.mode);
        assertEquals(-64, plot.minY);
        assertEquals(319, plot.maxY);
        assertEquals(plot.period, plot.maxAhead);
    }

    @Test void givenSelectedHeight_whenNotFullHeight_thenTheCornersHeightsAreKept() {
        Plot plot = fresh().withFullHeight(false).withFirst("world", 0, 70, 0).withSecond("world", 3, 60, 3).toPlot("p", -64, 319);
        assertEquals(60, plot.minY);
        assertEquals(70, plot.maxY);
        assertEquals(7 * DAY, plot.period);
        assertEquals(30 * DAY, plot.maxAhead);
    }

    @Test void givenModes_whenCycled_thenRentAndBuyAlternate() {
        assertEquals(Plot.Mode.BUY, fresh().nextMode().mode());
        assertEquals(Plot.Mode.RENT, fresh().nextMode().nextMode().mode());
    }

    @Test void givenNames_whenChecked_thenTheCreateRulesApply() {
        assertNull(PlotDraft.cleanName(null));
        assertEquals("harbour-2", PlotDraft.cleanName(" Harbour-2 "));
        assertThrows(IllegalArgumentException.class, () -> PlotDraft.cleanName("bad name"));
        assertThrows(IllegalArgumentException.class, () -> PlotDraft.cleanName("x".repeat(33)));
    }

    @Test void givenTakenNames_whenANameIsProposed_thenTheFirstFreeNumberIsUsed() {
        java.util.Set<String> taken = java.util.Set.of("plot-1", "plot-2", "plot-4");
        assertEquals("plot-3", PlotDraft.nextName("plot", taken::contains));
        assertEquals("lot-1", PlotDraft.nextName("Lot", name -> false));
    }

    @Test void givenChanges_whenUndone_thenEachStepGoesBackInOrder() {
        var history = new ArrayDeque<PlotDraft>();
        PlotDraft a = fresh();
        PlotDraft b = a.withFirst("world", 0, 64, 0);
        PlotDraft c = b.withPrice(50);
        history.push(a); history.push(b);
        assertSame(b, history.pop());
        assertSame(a, history.pop());
        assertNotSame(b, c);
        assertEquals(0, b.price(), "a draft is never changed in place");
    }

    @Test void givenAnInfoPoint_whenSet_thenItIsKeptAcrossOtherChanges() {
        PlotDraft d = fresh().withInfo("world", 3, 65, 4).withPrice(10).withMode(Plot.Mode.BUY);
        assertEquals(new PlotDraft.Pos(3, 65, 4), d.info());
        assertEquals("world", d.infoWorld());
    }
}
