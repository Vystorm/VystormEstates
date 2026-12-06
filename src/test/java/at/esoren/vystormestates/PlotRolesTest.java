package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlotRolesTest {
    @TempDir Path folder;
    private Plot plot() {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 10, 1000, 10000);
        plot.owner = UUID.randomUUID(); return plot;
    }
    @Test void separateRightsSurviveRestartAndDoNotGrantManagement() throws Exception {
        Plot plot = plot(); UUID visitor = UUID.randomUUID(), storage = UUID.randomUUID(), builder = UUID.randomUUID();
        assertTrue(plot.grantRole(visitor, Plot.Role.VISITOR, true));
        assertTrue(plot.grantRole(storage, Plot.Role.CONTAINER, true));
        assertTrue(plot.grantRole(builder, Plot.Role.BUILD, true));
        Plots store = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write); store.add(plot);
        store.backgroundWrites(); store.save(); store.saveConfirmed(); store.close();
        Plots restart = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write); restart.load();
        Plot read = restart.named("shop");
        assertTrue(read.may(visitor, Plot.Role.VISITOR, 1)); assertFalse(read.mayBuild(visitor));
        assertTrue(read.may(storage, Plot.Role.CONTAINER, 1)); assertFalse(read.mayBuild(storage));
        assertTrue(read.mayBuild(builder)); assertFalse(read.may(builder, Plot.Role.CONTAINER, 1));
        assertFalse(PlotMenu.manages(read, builder, false));
        assertTrue(read.grantRole(storage, Plot.Role.CONTAINER, false));
        assertFalse(read.may(storage, Plot.Role.CONTAINER, 1));
        read.handOver(UUID.randomUUID(), "Buyer"); assertTrue(read.roles.isEmpty());
    }
    @Test void legacyMembersAndTemporaryBuildersKeepTheirRights() {
        Plot plot = plot(); UUID member = UUID.randomUUID(), guest = UUID.randomUUID(); plot.members.add(member);
        plot.grantGuest(guest, 1000, 500, 1000, 10);
        for (Plot.Role right : Plot.Role.values()) {
            assertTrue(plot.may(plot.owner, right, 1001)); assertTrue(plot.may(member, right, 1001));
            assertTrue(plot.may(guest, right, 1499)); assertFalse(plot.may(guest, right, 1500));
            assertFalse(plot.grantRole(member, right, false));
        }
        plot.clearOwner(); assertFalse(plot.may(member, Plot.Role.BUILD, 1001));
    }
}
