package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlotsCorruptionTest {
    @TempDir Path folder;

    @Test void malformedRootCannotBeOverwrittenBySaving() throws Exception {
        Path file = folder.resolve("estates.yml");
        String original = "plots: [keep, these, values]\n";
        Files.writeString(file, original);
        Plots plots = new Plots(file.toFile(), Logger.getLogger("corruption-test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.load();
        plots.save();
        assertEquals(original, Files.readString(file));
        assertNotNull(plots.broken());
        Files.writeString(file, "plots: {}\n");
        plots.load();
        assertNull(plots.broken());
    }

    @Test void restartStillRefusesWritesWhenOnlyTheBrokenBackupExists() throws Exception {
        Path file = folder.resolve("estates.yml");
        Files.writeString(file, "plots: [invalid");
        var files = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT;
        Plots first = new Plots(file.toFile(), Logger.getAnonymousLogger(), files::write);
        first.load();
        Plots restarted = new Plots(file.toFile(), Logger.getAnonymousLogger(), files::write);
        restarted.load();
        assertNotNull(restarted.broken());
        assertThrows(java.io.IOException.class, restarted::saveConfirmed);
        Files.writeString(file, "plots: {}\n");
        restarted.load(); restarted.saveConfirmed();
        assertNull(restarted.broken());
    }

    @Test void malformedChildSurvivesSavingAndRemovingOtherPlots() throws Exception {
        Path file = folder.resolve("estates.yml");
        Files.writeString(file, "plots:\n  damaged: [keep, me]\n");
        Plots plots = new Plots(file.toFile(), Logger.getLogger("corruption-test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.load();
        Plot valid = new Plot("valid", "world", 0, 0, 0, 5, 10, 5, Plot.Mode.BUY, 0, 0, 0);
        plots.add(valid);
        plots.save();
        assertEquals(List.of("keep", "me"), YamlConfiguration.loadConfiguration(file.toFile()).getStringList("plots.damaged"));
        plots.remove(valid);
        plots.save();
        assertEquals(List.of("keep", "me"), YamlConfiguration.loadConfiguration(file.toFile()).getStringList("plots.damaged"));
        assertThrows(IllegalArgumentException.class, () -> plots.add(new Plot("DAMAGED", "world", 0, 0, 0, 5, 10, 5, Plot.Mode.BUY, 0, 0, 0)));
    }

    @Test void invalidNestedRecordSurvivesRepeatedLoadsAndSaves() throws Exception {
        Path file = folder.resolve("estates.yml");
        Files.writeString(file, "plots:\n  damaged:\n    min: [0, 0, 0]\n    max: [5, 10, 5]\n    owner: invalid-uuid\n    custom:\n      nested: [keep, me]\n");
        Plots plots = new Plots(file.toFile(), Logger.getLogger("corruption-test"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        for (int i = 0; i < 2; i++) {
            plots.load();
            assertTrue(plots.nameInUse("DAMAGED"));
            plots.save();
            var yaml = YamlConfiguration.loadConfiguration(file.toFile());
            assertEquals("invalid-uuid", yaml.getString("plots.damaged.owner"));
            assertEquals(List.of("keep", "me"), yaml.getStringList("plots.damaged.custom.nested"));
        }
    }
}
