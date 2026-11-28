package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** The guests menu of 1.21.0: layout, duration choice, the detail button and the shared guest code. */
class GuestsMenuTest {
    private final PlotPanel.Actions actions = (p, op, value) -> Result.ok();
    private static final UUID ALEX = UUID.fromString("00000000-0000-0000-0000-00000000a1e7");

    @Test void givenGuests_whenRendered_thenDurationAddAndConfirmedRemoveRowsAppear() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        var data = new PlotPanel.Guests("Harbour", List.of(new PlotPanel.Guest(ALEX.toString(), "Alex", "3h")), "1d");
        var doc = PanelTesting.render(PlotPanel.guests(ctx, data, actions, a -> Result.ok()));
        var ids = PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of(PlotPanel.DURATION, "add-guest", "guest-" + ALEX, "detail")), ids.toString());
        assertEquals("1d", PanelTesting.find(doc, PlotPanel.DURATION).get("value").getAsString());
        assertTrue(PanelTesting.find(doc, "guest-" + ALEX).has("confirm"));
        assertTrue(doc.toString().contains("3h left"));
        assertTrue(doc.toString().contains("Remove the guest access of Alex on Harbour?"));
    }

    @Test void givenNoGuests_whenRenderedInEveryLanguage_thenNoKeyIsLeftAndNoRemoveRow() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(null, code);
            var doc = PanelTesting.render(PlotPanel.guests(ctx, new PlotPanel.Guests("Harbour", List.of(), "1h"), actions, a -> Result.ok()));
            String json = doc.toString();
            for (String key : List.of("guests-none", "guest-add", "guest-duration-1h", "guest-duration-1d", "guests-title-plot", "guests-add-section", "guest-duration-label"))
                assertFalse(json.contains(key), code + " " + key);
            assertTrue(PanelTesting.ids(doc).stream().noneMatch(id -> id.startsWith("guest-0")), code);
        }
    }

    @Test void givenOwnerDetail_whenGuestsOn_thenTheGuestsButtonShowsTheCount() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        var on = new PlotPanel.Detail("Harbour", List.of(Component.text("x")), true, false, false, false, false, false, 1, "1", "1", "1", "1d",
                true, true, true, true, true, true, 2);
        var doc = PanelTesting.render(Panel.page("test").child(PlotPanel.detail(ctx, on, actions)));
        assertEquals("Guests (2)", PanelTesting.plain(PanelTesting.find(doc, "guests").get("label")));
        var off = new PlotPanel.Detail("Harbour", List.of(Component.text("x")), true, false, false, false, false, false, 1, "1", "1", "1", "1d",
                true, true, true, true, true, false, 0);
        assertFalse(PanelTesting.ids(PanelTesting.render(Panel.page("test").child(PlotPanel.detail(ctx, off, actions)))).contains("guests"));
        var member = new PlotPanel.Detail("Harbour", List.of(Component.text("x")), false, false, false, false, false, false, 1, "1", "1", "1", "1d",
                true, true, true, true, true, true, 2);
        assertFalse(PanelTesting.ids(PanelTesting.render(Panel.page("test").child(PlotPanel.detail(ctx, member, actions)))).contains("guests"));
    }

    @Test void givenDurations_whenRead_thenOnlyTheTwoChoicesAreKept() {
        assertEquals("1h", PlotPanel.duration(null));
        assertEquals("1d", PlotPanel.duration("1d"));
        assertEquals("1h", PlotPanel.duration("7d"));
    }

    @Test void givenOtherPlayersDetailAction_whenNotManaging_thenGuestsAreNotOpened() {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class);
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class); when(plugin.lang()).thenReturn(lang);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID()); when(p.isOnline()).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.plotMenuEnabled()).thenReturn(true);
        when(p.hasPermission("vystormestates.use")).thenReturn(true);
        Plot plot = new Plot("Harbour", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000);
        plot.owner = UUID.randomUUID(); when(plugin.plotNamed(plot.name)).thenReturn(plot);
        try (var menu = mockStatic(PlotMenu.class, CALLS_REAL_METHODS)) {
            assertFalse(new PlotPanel(plugin).act(p, plot, "guests", null).success());
            menu.verify(() -> PlotMenu.guests(any(), any(), any(), any()), never());
        }
    }

    /** Load-time trap (LESSONS 2026-11-24): only EstatesPicks may name the Core 0.71.0 picker types. */
    @Test void givenOlderCore_whenMenuClassesLoad_thenTheyNameNoPickerType() throws Exception {
        for (Class<?> type : List.of(PlotPanel.class, PlotMenu.class, EstatesPanels.class, EstatesPlugin.class)) {
            String pool;
            try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
                pool = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            }
            for (String newer : List.of("vystorm_core/picker/", "FallbackContext")) assertFalse(pool.contains(newer), type.getSimpleName() + " names " + newer);
        }
    }
}
