package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class EstatesPanelsTest {
    @Test void givenPanels_whenRegistered_thenAllScreensHaveAccessGuardsAndDirectChestFallbacks() {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Panels panels = mock(Panels.class);
        var owner = TestCore.bindOwner(plugin);
        Player p = mock(Player.class); when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.hasPermission("vystormestates.use")).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.plotMenuEnabled()).thenReturn(true);
        Lang lang = mock(Lang.class); when(plugin.lang()).thenReturn(lang); when(lang.ref(anyString())).thenAnswer(c -> c.getArgument(0));
        when(plugin.marketDefaultSort()).thenReturn(Market.Sort.PRICE);
        when(plugin.marketState(any())).thenAnswer(call -> new Market.State(Market.Sort.PRICE));
        Map<String, PanelSpec> specs = new HashMap<>();
        doAnswer(call -> { specs.put(call.getArgument(0), call.getArgument(1)); return null; }).when(panels).register(anyString(), any());
        try (var factory = mockStatic(Panels.class); var plots = mockStatic(PlotMenu.class); var market = mockStatic(MarketMenu.class)) {
            factory.when(() -> Panels.of(owner)).thenReturn(panels);
            EstatesPanels integration = new EstatesPanels(plugin, Vystorm.vystorm_core.panel.PanelsInterface.DEFAULT); integration.register();
            assertEquals(java.util.Set.of("plots", "plot", "members", "guests", "market", "market-detail"), specs.keySet());
            for (PanelSpec spec : specs.values()) { assertNotNull(spec.fallback()); assertTrue(spec.access().test(p)); }
            assertNotNull(specs.get("plots").menuCategory()); assertNotNull(specs.get("market").menuCategory());
            assertNull(specs.get("members").menuCategory()); assertNull(specs.get("guests").menuCategory());
            specs.get("plots").fallback().accept(p); plots.verify(() -> PlotMenu.overviewChest(plugin, p));
            specs.get("market").fallback().accept(p); market.verify(() -> MarketMenu.overviewChest(eq(plugin), eq(p), any()));
            plots.verify(() -> PlotMenu.overview(plugin, p), never()); market.verify(() -> MarketMenu.open(plugin, p), never());
            when(p.hasPermission("vystormestates.use")).thenReturn(false);
            specs.forEach((name, spec) -> assertEquals(name.startsWith("market"), spec.access().test(p), name));
        }
    }
    @Test void givenPanelOpenResult_whenInterpreted_thenNoneRequiresTheChestFallback() {
        assertFalse(EstatesPanels.opened(PanelOpenResult.NONE)); assertFalse(EstatesPanels.opened(null));
        for (PanelOpenResult result : PanelOpenResult.values()) if (result != PanelOpenResult.NONE) assertTrue(EstatesPanels.opened(result));
    }
    @Test void givenOpenReturnsNoneOrThrows_whenMenuOpens_thenTheChestFallbackRuns() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Panels panels = mock(Panels.class);
        var owner = TestCore.bindOwner(plugin); Player p = mock(Player.class);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.plotMenuEnabled()).thenReturn(true);
        when(p.hasPermission("vystormestates.use")).thenReturn(true); when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.openPlotPanel(p, null, false)).thenCallRealMethod();
        when(plugin.openMarketPanel(eq(p), isNull(), any())).thenCallRealMethod();
        when(plugin.marketDefaultSort()).thenReturn(Market.Sort.PRICE);
        when(plugin.marketState(any())).thenAnswer(call -> new Market.State(Market.Sort.PRICE));
        try (var factory = mockStatic(Panels.class); var plots = mockStatic(PlotMenu.class);
             var market = mockStatic(MarketMenu.class)) {
            factory.when(() -> Panels.of(owner)).thenReturn(panels);
            var field = EstatesPlugin.class.getDeclaredField("panelMenus"); field.setAccessible(true);
            field.set(plugin, new EstatesPanels(plugin, Vystorm.vystorm_core.panel.PanelsInterface.DEFAULT));
            plots.when(() -> PlotMenu.overview(plugin, p)).thenCallRealMethod();
            market.when(() -> MarketMenu.open(plugin, p)).thenCallRealMethod();
            market.when(() -> MarketMenu.overview(eq(plugin), eq(p), any())).thenCallRealMethod();
            when(panels.open(p, "plots")).thenReturn(PanelOpenResult.NONE).thenThrow(new IllegalStateException("open"));
            PlotMenu.overview(plugin, p); PlotMenu.overview(plugin, p);
            plots.verify(() -> PlotMenu.overviewChest(plugin, p), times(2));
            when(panels.open(p, "market")).thenThrow(new IllegalStateException("unavailable"));
            MarketMenu.open(plugin, p);
            market.verify(() -> MarketMenu.overviewChest(eq(plugin), eq(p), any()));
        }
    }
}
