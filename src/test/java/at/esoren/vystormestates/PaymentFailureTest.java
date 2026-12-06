package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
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

class PaymentFailureTest {
    @TempDir Path folder;

    private EstatesPlugin plugin(Plots plots, Economy economy) throws Exception {
        var constructor = Money.Vault.class.getDeclaredConstructor(Economy.class); constructor.setAccessible(true);
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        BugFixTest.field(plugin, "plots", plots); BugFixTest.field(plugin, "economy", constructor.newInstance(economy));
        BugFixTest.field(plugin, "lang", mock(Lang.class));
        BugFixTest.field(plugin, "regionCache", new HashMap<>()); BugFixTest.field(plugin, "restoring", new HashMap<>());
        BugFixTest.field(plugin, "defaultLimit", 3); BugFixTest.field(plugin, "resaleEnabled", true);
        BugFixTest.field(plugin, "sellFraction", 0.5);
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        return plugin;
    }

    @Test void failedRefundKeepsOwnershipAndAccessRights() throws Exception {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
        plot.owner = UUID.randomUUID(); plot.members.add(UUID.randomUUID());
        Plots plots = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write); plots.add(plot);
        Economy economy = mock(Economy.class); EstatesPlugin plugin = plugin(plots, economy);
        Player owner = mock(Player.class); when(owner.getUniqueId()).thenReturn(plot.owner);
        when(owner.hasPermission("vystormestates.use")).thenReturn(true);
        when(economy.depositPlayer(owner, 50)).thenReturn(new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Rejected"));
        UUID id = plot.owner;
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(id)).thenReturn(owner);
            var yes = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            doNothing().when(plugin).confirm(eq(owner), eq("leave-confirm-title"), eq("qol-release"), yes.capture(), any(Object[].class));
            plugin.ownerAction(owner, "sell", "shop");
            verify(economy, never()).depositPlayer(owner, 50);
            assertEquals(id, plot.owner);
            yes.getValue().run();
            verify(economy).depositPlayer(owner, 50);
        }
        assertEquals(id, plot.owner); assertEquals(1, plot.members.size());
    }

    @Test void rejectedSellerPaymentRefundsBuyerAndKeepsSellerOwnership() throws Exception {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
        plot.owner = UUID.randomUUID(); plot.ownerName = "Seller"; plot.resalePrice = 50;
        UUID sellerId = plot.owner;
        Plots plots = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write); plots.add(plot);
        Economy economy = mock(Economy.class); EstatesPlugin plugin = plugin(plots, economy);
        Player buyer = mock(Player.class); when(buyer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(buyer.isOnline()).thenReturn(true); when(buyer.hasPermission("vystormestates.use")).thenReturn(true);
        OfflinePlayer seller = mock(OfflinePlayer.class);
        when(economy.has(buyer, 50)).thenReturn(true);
        when(economy.withdrawPlayer(buyer, 50)).thenReturn(new EconomyResponse(50, 0, EconomyResponse.ResponseType.SUCCESS, null));
        when(economy.depositPlayer(seller, 50)).thenReturn(new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Rejected"));
        when(economy.depositPlayer(buyer, 50)).thenReturn(new EconomyResponse(50, 50, EconomyResponse.ResponseType.SUCCESS, null));
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            bukkit.when(() -> Bukkit.getOfflinePlayer(sellerId)).thenReturn(seller);
            BugFixTest.call(plugin, "buyResale", new Class<?>[]{Player.class, Plot.class, UUID.class, double.class}, buyer, plot, sellerId, 50d);
        }
        assertEquals(sellerId, plot.owner); assertEquals(50, plot.resalePrice);
        verify(economy).depositPlayer(buyer, 50);
    }
}
