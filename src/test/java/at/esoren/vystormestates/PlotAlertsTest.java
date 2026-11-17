package at.esoren.vystormestates;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlotAlertsTest {
    private static final UUID A = UUID.randomUUID(), B = UUID.randomUUID(), SELLER = UUID.randomUUID();

    @Test
    void givenWatchersAndPriceAlerts_whenPlotAvailable_thenTheRightPlayersMatch() {
        PlotAlerts alerts = new PlotAlerts();
        assertEquals("on", alerts.toggle(A, "Harbour"));
        alerts.maxPrice(B, 500);
        assertEquals(List.of(A), alerts.matches("harbour", 900, SELLER));
        assertTrue(alerts.matches("hill", 600, SELLER).isEmpty());
        assertEquals(List.of(B), alerts.matches("hill", 400, SELLER));
        assertTrue(alerts.matches("harbour", 400, A).contains(B));
        assertFalse(alerts.matches("harbour", 400, A).contains(A), "the seller is never told about their own plot");
    }

    @Test
    void givenWatchLimit_whenFull_thenRefused() {
        PlotAlerts alerts = new PlotAlerts();
        for (int i = 0; i < PlotAlerts.MAX_WATCHED; i++) assertEquals("on", alerts.toggle(A, "p" + i));
        assertEquals("full", alerts.toggle(A, "extra"));
        assertEquals("off", alerts.toggle(A, "p0"));
        assertEquals("on", alerts.toggle(A, "extra"));
    }

    @Test
    void givenDeletedPlot_whenForgotten_thenNobodyWatchesIt() {
        PlotAlerts alerts = new PlotAlerts();
        alerts.toggle(A, "harbour");
        alerts.forget("HARBOUR");
        assertTrue(alerts.matches("harbour", 1, null).isEmpty());
        assertTrue(alerts.of(A).empty());
    }

    @Test
    void givenAlerts_whenSavedAndLoaded_thenTheySurvive() {
        PlotAlerts alerts = new PlotAlerts();
        alerts.toggle(A, "harbour");
        alerts.maxPrice(A, 250.5);
        PlotAlerts back = new PlotAlerts();
        back.load(alerts.save());
        assertTrue(back.of(A).plots.contains("harbour"));
        assertEquals(250.5, back.of(A).maxPrice);
        assertFalse(back.dirty());
    }
}
