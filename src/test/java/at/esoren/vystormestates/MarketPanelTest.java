package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class MarketPanelTest {
    private final PlotPanel.Actions actions = (p, op, value) -> Result.ok();
    private MarketPanel.Offer offer(boolean buy, boolean teleport) {
        return new MarketPanel.Offer("Harbour", List.of(Component.text("100 per day")), "100", "81", "Alex", "market-buy-resale", buy, teleport, "market-own");
    }
    private MarketPanel.Overview overview(MarketPanel.Offer offer, boolean plots) {
        return new MarketPanel.Overview(List.of(new MarketPanel.Row("harbour", "Harbour", Material.GOLD_INGOT, "100", "player offer")),
                "harbour", offer, 20, 1, 3, "resale", "all", "p0", "any", "price",
                List.of(new MarketPanel.Option("all", "All worlds")), List.of(new MarketPanel.Option("p0", "Any price")), plots);
    }
    @Test void givenOffers_whenRendered_thenTabsFiltersSelectionAndConfirmationArePresent() throws Exception {
        var doc = PanelTesting.render(MarketPanel.overview(PanelTestSupport.context(null, "en"), overview(offer(true, true), true), actions));
        assertTrue(PanelTesting.ids(doc).containsAll(List.of("kinds", "world", "price", "size", "sort", "offers", "buy", "show", "teleport", "plots", "market-prev", "market-next")));
        assertEquals("harbour", PanelTesting.find(doc, "offers").get("selected").getAsString());
        assertEquals("resale", PanelTesting.find(doc, "kinds").get("selected").getAsString());
        assertTrue(PanelTesting.find(doc, "buy").has("confirm"));
        assertTrue(doc.toString().contains("Buy from Alex for 100"));
        assertFalse(doc.toString().contains("{owner}"));
    }
    @Test void givenOwnOfferAndHiddenFeatures_whenRendered_thenPurchaseAndTeleportAreAbsent() throws Exception {
        var doc = PanelTesting.render(MarketPanel.overview(PanelTestSupport.context(null, "en"), overview(offer(false, false), false), actions));
        var ids = PanelTesting.ids(doc);
        assertFalse(ids.contains("buy") || ids.contains("teleport") || ids.contains("plots"));
        assertTrue(ids.contains("unavailable"));
        assertTrue(doc.toString().contains("Your own offer"));
    }
    @Test void givenAllLanguages_whenRenderingOfferDetails_thenTextsResolveAndSchemaPasses() throws Exception {
        for (String code : PanelTestSupport.LANGUAGES) {
            var ctx = PanelTestSupport.context(null, code);
            var doc = PanelTesting.render(Panel.page(ctx.text("vmenu-market")).child(MarketPanel.detail(ctx, offer(true, true), actions)));
            assertFalse(doc.toString().contains("panel.buy-confirm"), code);
            assertFalse(doc.toString().contains("{price}") || doc.toString().contains("{owner}"), code);
            assertTrue(PanelTesting.ids(doc).contains("offer-stats"));
        }
    }
    @Test void givenStalePriceOwnerOrDeletedPlot_whenBuying_thenPurchaseServiceIsNeverCalled() {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class);
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class); when(plugin.lang()).thenReturn(lang);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.resaleEnabled()).thenReturn(true);
        when(p.isOnline()).thenReturn(true); when(p.hasPermission("vystormestates.use")).thenReturn(true);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        Plot plot = new Plot("Harbour", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
        when(plugin.plotNamed(plot.name)).thenReturn(plot);
        MarketPanel panel = new MarketPanel(plugin);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            assertFalse(panel.act(p, plot, 50, null, "buy").success());
            plot.owner = UUID.randomUUID(); plot.resalePrice = 100;
            assertFalse(panel.act(p, plot, 100, UUID.randomUUID(), "buy").success());
            when(plugin.plotNamed(plot.name)).thenReturn(null);
            assertFalse(panel.act(p, plot, 100, plot.owner, "buy").success());
            verify(plugin, never()).purchases();
        }
    }
    @Test void givenLostPermissionOrUnloadedWorld_whenClicking_thenNoPurchaseOrTeleportOccurs() {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class);
        when(plugin.lang()).thenReturn(mock(Vystorm.vystorm_core.lang.Lang.class));
        when(plugin.isEnabled()).thenReturn(true); when(p.isOnline()).thenReturn(true);
        Plot plot = new Plot("Harbour", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
        when(plugin.plotNamed(plot.name)).thenReturn(plot);
        MarketPanel panel = new MarketPanel(plugin);
        assertFalse(panel.act(p, plot, 100, null, "buy").success());
        when(p.hasPermission("vystormestates.use")).thenReturn(true);
        try (var bukkit = mockStatic(Bukkit.class); var menus = mockStatic(MarketMenu.class)) {
            assertFalse(panel.act(p, plot, 100, null, "buy").success());
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            assertFalse(panel.act(p, plot, 100, null, "teleport").success());
            menus.verifyNoInteractions();
        }
        verify(plugin, never()).purchases();
    }
    @Test void givenManyOffers_whenFilteringPagingAndQuitting_thenStateIsClampedAndCleared() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class); Player p = mock(Player.class); World world = mock(World.class);
        when(world.getName()).thenReturn("world"); when(p.getLocation()).thenReturn(new org.bukkit.Location(world, 0, 64, 0));
        when(p.getUniqueId()).thenReturn(UUID.randomUUID()); when(p.hasPermission("vystormestates.use")).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true); when(plugin.marketDefaultSort()).thenReturn(Market.Sort.PRICE);
        when(plugin.marketState(any())).thenAnswer(call -> new Market.State(Market.Sort.PRICE));
        when(plugin.marketSettings()).thenReturn(new Market.Settings(true, List.of(50.0, 100.0), 256, 1024, 45));
        when(plugin.money(anyDouble())).thenReturn("100"); when(plugin.economyReady()).thenReturn(true);
        var lang = mock(Vystorm.vystorm_core.lang.Lang.class); when(plugin.lang()).thenReturn(lang);
        List<Plot> plots = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Plot plot = new Plot("plot" + i, "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, i * 10, 1000, 10000);
            plots.add(plot); when(plugin.plotNamed(plot.name)).thenReturn(plot);
        }
        when(plugin.plotList()).thenReturn(plots);
        MarketPanel panel = new MarketPanel(plugin);
        var data = new java.util.concurrent.atomic.AtomicReference<MarketPanel.Overview>();
        var handler = new java.util.concurrent.atomic.AtomicReference<PlotPanel.Actions>();
        try (var layout = mockStatic(MarketPanel.class, CALLS_REAL_METHODS); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            layout.when(() -> MarketPanel.overview(any(), any(), any())).thenAnswer(call -> {
                data.set(call.getArgument(1)); handler.set(call.getArgument(2)); return Panel.page("test");
            });
            var ctx = PanelTestSupport.context(p, "en"); panel.renderOverview(ctx);
            assertEquals(9, data.get().rows().size()); assertEquals(2, data.get().pages());
            handler.get().run(p, "page", 999); panel.renderOverview(ctx);
            assertEquals(1, data.get().page()); assertEquals("plot9", data.get().offer().name());
            handler.get().run(p, "kind", "rent"); panel.renderOverview(ctx);
            assertEquals(0, data.get().page()); assertTrue(data.get().rows().isEmpty());
            handler.get().run(p, "reset", null); panel.renderOverview(ctx);
            handler.get().run(p, "price", "p1"); panel.renderOverview(ctx); assertEquals(6, data.get().count());
            handler.get().run(p, "sort", "newest"); panel.renderOverview(ctx); assertEquals("plot5", data.get().offer().name());
            assertFalse(handler.get().run(p, "world", "invented").success());
            panel.forget(p.getUniqueId()); panel.renderOverview(ctx);
            assertEquals(10, data.get().count()); assertEquals("price", data.get().sort()); assertEquals("plot0", data.get().offer().name());
        }
    }
}
