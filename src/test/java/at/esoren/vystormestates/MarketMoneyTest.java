package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Money paths of a resale purchase: who pays what, and that nothing moves when the offer changed or money is short. */
class MarketMoneyTest {
    @TempDir Path folder;

    private EstatesPlugin plugin(Plots plots, Economy economy, double tax) throws Exception {
        var constructor = Money.Vault.class.getDeclaredConstructor(Economy.class); constructor.setAccessible(true);
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        BugFixTest.field(plugin, "plots", plots); BugFixTest.field(plugin, "economy", constructor.newInstance(economy));
        BugFixTest.field(plugin, "lang", mock(Lang.class));
        BugFixTest.field(plugin, "regionCache", new HashMap<>()); BugFixTest.field(plugin, "restoring", new HashMap<>());
        BugFixTest.field(plugin, "defaultLimit", 3); BugFixTest.field(plugin, "resaleEnabled", true);
        BugFixTest.field(plugin, "sellFraction", 0.5);
        EstatesPlugin.resaleTax(plugin, tax);
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        doNothing().when(plugin).save();
        return plugin;
    }

    private record Scene(Plot plot, UUID sellerId, Player buyer, OfflinePlayer seller, Economy economy, EstatesPlugin plugin) {}

    private Scene scene(double tax) throws Exception {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
        plot.owner = UUID.randomUUID(); plot.ownerName = "Seller"; plot.resalePrice = 50;
        Plots plots = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write); plots.add(plot);
        Economy economy = mock(Economy.class);
        Player buyer = mock(Player.class); when(buyer.getUniqueId()).thenReturn(UUID.randomUUID()); when(buyer.getName()).thenReturn("Buyer");
        when(buyer.isOnline()).thenReturn(true); when(buyer.hasPermission("vystormestates.use")).thenReturn(true);
        return new Scene(plot, plot.owner, buyer, mock(OfflinePlayer.class), economy, plugin(plots, economy, tax));
    }

    private void buy(Scene s, double price) throws Exception {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            bukkit.when(() -> Bukkit.getOfflinePlayer(s.sellerId())).thenReturn(s.seller());
            BugFixTest.call(s.plugin(), "buyResale", new Class<?>[]{Player.class, Plot.class, UUID.class, double.class}, s.buyer(), s.plot(), s.sellerId(), price);
        }
    }

    @Test void resaleChargesTheBuyerAndPaysTheSellerHisShareAfterTax() throws Exception {
        Scene s = scene(0.1);
        when(s.economy().has(s.buyer(), 50)).thenReturn(true);
        when(s.economy().withdrawPlayer(s.buyer(), 50)).thenReturn(new EconomyResponse(50, 0, EconomyResponse.ResponseType.SUCCESS, null));
        when(s.economy().depositPlayer(s.seller(), 45)).thenReturn(new EconomyResponse(45, 45, EconomyResponse.ResponseType.SUCCESS, null));
        buy(s, 50);
        verify(s.economy()).withdrawPlayer(s.buyer(), 50);
        verify(s.economy()).depositPlayer(s.seller(), 45);
        assertEquals(s.buyer().getUniqueId(), s.plot().owner);
        assertEquals(50, s.plot().paidPurchase);
        assertFalse(s.plot().forResale(), "a sold plot is no longer offered");
    }

    @Test void buyerWithoutEnoughMoneyPaysNothingAndTheSellerKeepsThePlot() throws Exception {
        Scene s = scene(0);
        when(s.economy().has(s.buyer(), 50)).thenReturn(false);
        buy(s, 50);
        verify(s.economy(), never()).withdrawPlayer(any(OfflinePlayer.class), anyDouble());
        verify(s.economy(), never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
        assertEquals(s.sellerId(), s.plot().owner);
    }

    @Test void priceChangedWhileTheDialogWasOpenMovesNoMoney() throws Exception {
        Scene s = scene(0);
        s.plot().resalePrice = 80;
        when(s.economy().has(any(OfflinePlayer.class), anyDouble())).thenReturn(true);
        buy(s, 50);
        verifyNoInteractions(s.economy());
        assertEquals(s.sellerId(), s.plot().owner);
        assertEquals(80, s.plot().resalePrice);
    }

    private static <T> T any(Class<T> type) { return org.mockito.ArgumentMatchers.any(type); }
}
