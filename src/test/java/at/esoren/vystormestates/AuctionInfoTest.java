package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuctionInfoTest {
    @TempDir Path folder;

    private EstatesPlugin plugin(Lang lang, Auctions auctions, boolean enabled) throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        BugFixTest.field(plugin, "lang", lang);
        BugFixTest.field(plugin, "auctions", auctions);
        BugFixTest.field(plugin, "economy", mock(Money.class));
        YamlConfiguration config = new YamlConfiguration();
        config.set("auctions.enabled", enabled);
        doReturn(config).when(plugin).getConfig();
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        return plugin;
    }

    @Test void infoShowsTheAuctionOfThatPlotOnly() throws Exception {
        Auctions auctions = new Auctions(folder.resolve("auctions.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        auctions.start("Hill", System.currentTimeMillis() + 3_600_000L, 100);
        Lang lang = mock(Lang.class);
        CommandSender sender = mock(CommandSender.class);
        EstatesPlugin plugin = plugin(lang, auctions, true);
        plugin.auctionLine(sender, "hill");
        verify(lang).send(eq(sender), eq("auction.row-empty"), any(Object[].class));
        plugin.auctionLine(sender, "Bay");
        verifyNoMoreInteractions(lang);
    }

    @Test void infoStaysSilentWhenAuctionsAreSwitchedOff() throws Exception {
        Auctions auctions = new Auctions(folder.resolve("auctions.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        auctions.start("Hill", System.currentTimeMillis() + 3_600_000L, 100);
        Lang lang = mock(Lang.class);
        plugin(lang, auctions, false).auctionLine(mock(CommandSender.class), "Hill");
        verifyNoInteractions(lang);
    }
}
