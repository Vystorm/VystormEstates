package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class PlotPanelTest {
    private final PlotPanel.Actions actions = (p, op, value) -> Result.ok();
    private PlotPanel.Detail detail(boolean owner, boolean rent, boolean teleport) {
        return new PlotPanel.Detail("Harbour", List.of(Component.text("Paid until tomorrow")), owner, rent, true,
                true, false, teleport, 2, "100", "50", "200", "1d");
    }
    @Test void givenOwnedRental_whenRendered_thenSelectionStatsToggleAndConfirmedActionsAppear() throws Exception {
        var data = new PlotPanel.Overview(List.of(new PlotPanel.Row("harbour", "Harbour", Material.OAK_SIGN, "Alex")),
                "harbour", detail(true, true, true), 12, 0, 2);
        var doc = PanelTesting.render(PlotPanel.overview(PanelTestSupport.context(null, "en"), data, actions));
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("plots-list", "plot-stats", "renew", "extend", "members", "roles", "resale", "leave", "teleport")));
        assertTrue(doc.toString().contains("Harbour") && doc.toString().contains("Paid until tomorrow"));
        assertEquals("harbour", PanelTesting.find(doc, "plots-list").get("selected").getAsString());
        assertTrue(PanelTesting.find(doc, "extend").has("confirm"));
        assertFalse(PanelTesting.find(doc, "leave").has("confirm"), "Leave opens the shared command dialog");
        assertTrue(PanelTesting.ids(doc).contains("transfer"));
        assertFalse(PanelTesting.find(doc, "plots-next").get("disabled").getAsBoolean());
    }
    @Test void givenMemberWithoutTeleport_whenRendered_thenOnlyReadActionsAreOffered() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        var doc = PanelTesting.render(Panel.page("test").child(PlotPanel.detail(ctx, detail(false, false, false), actions)));
        var ids = PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of("show", "resign")));
        for (String id : List.of("extend", "renew", "members", "roles", "resale", "leave", "teleport")) assertFalse(ids.contains(id), id);
    }
    @Test void givenMembers_whenRendered_thenRemovalIsConfirmedAndUnknownNamesAreDisabled() throws Exception {
        var ctx = PanelTestSupport.context(null, "en");
        var rows = List.of(new PlotPanel.Member("known", "Alex", true), new PlotPanel.Member("unknown", "12345678", false));
        var known = PanelTesting.render(PlotPanel.members(ctx, new PlotPanel.Members("Harbour", rows, "known", 1, 3), actions));
        assertTrue(PanelTesting.find(known, "remove").has("confirm"));
        assertTrue(known.toString().contains("Remove Alex from Harbour?"));
        var unknown = PanelTesting.render(PlotPanel.members(ctx, new PlotPanel.Members("Harbour", rows, "unknown", 1, 3), actions));
        assertTrue(PanelTesting.find(unknown, "remove").get("disabled").getAsBoolean());
        assertTrue(PanelTesting.ids(unknown).containsAll(List.of("members-prev", "members-next", "add", "detail")));
    }
    @Test void givenEmptyLists_whenRenderedInEveryLanguage_thenSchemaAndTranslationsAreValid() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(null, code);
            var empty = PanelTesting.render(PlotPanel.overview(ctx, new PlotPanel.Overview(List.of(), null, null, 0, 0, 1), actions));
            assertTrue(PanelTesting.find(empty, "plots-next").get("disabled").getAsBoolean());
            var members = PanelTesting.render(PlotPanel.members(ctx, new PlotPanel.Members("Harbour", List.of(), null, 0, 1), actions));
            assertFalse(PanelTesting.ids(members).contains("remove"));
            assertFalse(members.toString().contains("panel.no-members"), code);
        }
    }
    @Test void givenChangedOwnershipOrPermission_whenActionRuns_thenServicesAreNotCalled() {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class);
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class); when(plugin.lang()).thenReturn(lang);
        when(lang.plain(p, "denied")).thenReturn("Denied");
        UUID id = UUID.randomUUID(); when(p.getUniqueId()).thenReturn(id); when(p.isOnline()).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.plotMenuEnabled()).thenReturn(true);
        when(p.hasPermission("vystormestates.use")).thenReturn(true);
        Plot plot = new Plot("Harbour", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000);
        plot.owner = id; when(plugin.plotNamed(plot.name)).thenReturn(plot);
        PlotPanel panel = new PlotPanel(plugin);
        plot.owner = UUID.randomUUID();
        assertFalse(panel.act(p, plot, "extend", null).success());
        plot.owner = id; when(p.hasPermission("vystormestates.use")).thenReturn(false);
        assertFalse(panel.act(p, plot, "renew", false).success());
        verify(plugin, never()).ownerAction(any(), anyString(), any(String[].class));
    }
    @Test void givenRentalToggle_whenRequestedValueAlreadyMatches_thenItDoesNotToggleBack() {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class);
        UUID id = UUID.randomUUID(); when(p.getUniqueId()).thenReturn(id); when(p.isOnline()).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.plotMenuEnabled()).thenReturn(true);
        when(p.hasPermission("vystormestates.use")).thenReturn(true);
        Plot plot = new Plot("Harbour", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000);
        plot.owner = id; plot.autoRenew = true; when(plugin.plotNamed(plot.name)).thenReturn(plot);
        assertTrue(new PlotPanel(plugin).act(p, plot, "renew", true).success());
        verify(plugin, never()).ownerAction(any(), anyString(), any(String[].class));
    }
    @Test void givenChangedRentPrice_whenConfirmedThenClicked_thenTheNewPriceIsNotCharged() {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class);
        when(plugin.lang()).thenReturn(mock(Vystorm.vystorm_core.lang.Lang.class));
        Plot plot = new Plot("Harbour", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000);
        var actions = new PlotPanel(plugin).actions(plot);
        plot.price = 200;
        assertFalse(actions.run(p, "extend", null).success());
        verify(plugin, never()).ownerAction(any(), anyString(), any(String[].class));
    }
    @Test void givenTenPlots_whenPagingAndSelecting_thenStateIsPerPlayerAndForgottenOnQuit() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class); Player other = mock(Player.class);
        UUID id = UUID.randomUUID(); when(p.getUniqueId()).thenReturn(id); when(other.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.hasPermission("vystormestates.use")).thenReturn(true); when(other.hasPermission("vystormestates.use")).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.plotMenuEnabled()).thenReturn(true);
        when(plugin.money(anyDouble())).thenReturn("100"); when(plugin.lang()).thenReturn(mock(Vystorm.vystorm_core.lang.Lang.class));
        List<Plot> plots = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Plot plot = new Plot("plot" + i, "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
            plot.owner = id; plot.members.add(other.getUniqueId()); plots.add(plot); when(plugin.plotNamed(plot.name)).thenReturn(plot);
        }
        when(plugin.plotList()).thenReturn(plots);
        PlotPanel panel = new PlotPanel(plugin);
        var data = new java.util.concurrent.atomic.AtomicReference<PlotPanel.Overview>();
        var handler = new java.util.concurrent.atomic.AtomicReference<PlotPanel.Actions>();
        try (var layout = mockStatic(PlotPanel.class, CALLS_REAL_METHODS)) {
            layout.when(() -> PlotPanel.overview(any(), any(), any())).thenAnswer(call -> {
                data.set(call.getArgument(1)); handler.set(call.getArgument(2)); return Panel.page("test");
            });
            var ctx = PanelTestSupport.context(p, "en");
            panel.renderOverview(ctx); assertEquals(9, data.get().rows().size()); assertEquals(2, data.get().pages());
            assertTrue(handler.get().run(p, "select", PlotPanel.key("plot2")).success());
            panel.renderOverview(ctx); assertEquals("plot2", data.get().detail().name());
            handler.get().run(p, "page", 1); panel.renderOverview(ctx);
            assertEquals(1, data.get().rows().size()); assertEquals("plot9", data.get().detail().name());
            panel.renderOverview(PanelTestSupport.context(other, "en")); assertEquals(0, data.get().page());
            panel.forget(id); panel.renderOverview(ctx); assertEquals(0, data.get().page()); assertEquals("plot0", data.get().detail().name());
        }
    }
    @Test void givenResultAndHandoff_whenHandled_thenRefreshAndDeferredWorkUseTheCorrectLifecycle() {
        PanelAction a = mock(PanelAction.class); Player p = mock(Player.class); when(a.player()).thenReturn(p);
        assertTrue(PlotPanel.change(a, actions, "renew", true).success()); verify(a).refresh();
        clearInvocations(a);
        assertFalse(PlotPanel.change(a, (player, op, value) -> Result.error("Denied"), "renew", true).success());
        verify(a, never()).refresh();
        PlotPanel.Actions deferred = mock(PlotPanel.Actions.class);
        PlotPanel.handoff(a, deferred, "roles", null);
        verify(a).closeAndThen(any()); verifyNoInteractions(deferred);
    }
}
