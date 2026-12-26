package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A config or data file with a YAML error is never saved over (1.19.1). */
class BrokenYamlTest {
    private static final String BROKEN = "# my settings\nplots:\n  enabled: true\nthis line has no colon\nplots-per-player: 7\n";
    @TempDir Path dir;
    /** Bukkit's loadConfiguration logs through Bukkit.getLogger(), which needs a server. */
    private org.mockito.MockedStatic<org.bukkit.Bukkit> bukkit;

    @org.junit.jupiter.api.BeforeEach void bukkitLogger() {
        bukkit = mockStatic(org.bukkit.Bukkit.class);
        bukkit.when(org.bukkit.Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @org.junit.jupiter.api.AfterEach void closeBukkit() { bukkit.close(); }

    /** A plugin whose getConfig/reloadConfig/saveConfig behave like Bukkit's: a broken file loads as an empty config. */
    private EstatesPlugin plugin() throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        File configFile = dir.resolve("config.yml").toFile();
        AtomicReference<FileConfiguration> config = new AtomicReference<>(new YamlConfiguration());
        doReturn(dir.toFile()).when(plugin).getDataFolder();
        doReturn(Logger.getLogger("BrokenYamlTest")).when(plugin).getLogger();
        doAnswer(call -> config.get()).when(plugin).getConfig();
        doAnswer(call -> { config.set(bukkitLoad(configFile)); return null; }).when(plugin).reloadConfig();
        doAnswer(call -> { config.get().save(configFile); return null; }).when(plugin).saveConfig();
        field(plugin, "lang", mock(Lang.class));
        field(plugin, "core", TestCore.api());
        return plugin;
    }

    @Test void givenABrokenConfig_whenTheStartReadsIt_thenTheFileIsByteIdenticalAndNothingIsSaved() throws Exception {
        Path config = Files.writeString(dir.resolve("config.yml"), BROKEN);
        EstatesPlugin plugin = plugin();
        assertFalse(plugin.readConfig());
        verify(plugin, never()).saveConfig();
        assertArrayEquals(BROKEN.getBytes(), Files.readAllBytes(config));
    }

    @Test void givenABrokenConfig_whenReloaded_thenTheFileStaysAndTheAnswerNamesLineAndColumn() throws Exception {
        Path config = Files.writeString(dir.resolve("config.yml"), BROKEN);
        EstatesPlugin plugin = plugin();
        field(plugin, "configLoaded", true);
        CommandSender admin = mock(CommandSender.class);
        plugin.reload(admin);
        assertArrayEquals(BROKEN.getBytes(), Files.readAllBytes(config));
        Lang lang = (Lang) get(plugin, "lang");
        verify(lang).send(admin, "config-broken", "file", "config.yml", "problem", "line 5, column 1: could not find expected ':'");
        verify(lang, never()).send(eq(admin), eq("reloaded"), any(Object[].class));
    }

    @Test void givenAValidConfigWithoutTheGuestKeys_whenRead_thenTheyAreAdded() throws Exception {
        Path config = Files.writeString(dir.resolve("config.yml"), "plots-per-player: 7\n");
        assertTrue(plugin().readConfig());
        YamlConfiguration saved = YamlConfiguration.loadConfiguration(config.toFile());
        assertEquals(7, saved.getInt("plots-per-player"));
        assertEquals("7d", saved.getString("guests.max-duration"));
    }

    @Test void givenABrokenAlertsFile_whenLoadedAndLaterSaved_thenItStaysUntilTheWriteAndIsCopiedAsideFirst() throws Exception {
        String broken = "watch:\n  " + UUID.randomUUID() + ": [shop\n";
        Path file = Files.writeString(dir.resolve("alerts.yml"), broken);
        EstatesPlugin plugin = plugin();
        PlotAlerts alerts = new PlotAlerts();
        field(plugin, "alerts", alerts);
        plugin.loadAlerts(file.toFile());
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(file), "start path");
        plugin.saveAlerts();
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(file), "nothing changed, nothing written");
        alerts.toggle(UUID.randomUUID(), "market");
        plugin.saveAlerts();
        File[] copies = dir.toFile().listFiles((d, name) -> name.startsWith("alerts.yml.broken-"));
        assertEquals(1, copies.length);
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(copies[0].toPath()));
    }

    @Test void givenABrokenAuctionsFile_whenLoadedAndLaterChanged_thenItIsCopiedAsideBeforeTheWrite() throws Exception {
        String broken = "auctions:\n  shop:\n    plot: shop\n    end: [\n";
        Path file = Files.writeString(dir.resolve("auctions.yml"), broken);
        Auctions auctions = new Auctions(file, AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT, Logger.getLogger("BrokenYamlTest"));
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(file), "start path");
        auctions.start("barn", System.currentTimeMillis() + 60_000, 10);
        File[] copies = dir.toFile().listFiles((d, name) -> name.startsWith("auctions.yml.broken-"));
        assertEquals(1, copies.length);
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(copies[0].toPath()));
    }

    @Test void givenABrokenAuctionsFileThatCannotBeCopied_whenChanged_thenItIsNotWritten() throws Exception {
        String broken = "auctions:\n  shop:\n    plot: shop\n    end: [\n";
        Path file = Files.writeString(dir.resolve("auctions.yml"), broken);
        var yaml = mock(Vystorm.vystorm_core.config.YamlFilesInterface.class);
        when(yaml.problem(any())).thenReturn("line 4, column 10: broken");
        when(yaml.backupBroken(any(), any())).thenReturn(null);
        Auctions auctions = new Auctions(file, AtomicFilesInterface.DEFAULT, yaml, Logger.getLogger("BrokenYamlTest"));
        assertThrows(java.io.IOException.class, () -> auctions.start("barn", System.currentTimeMillis() + 60_000, 10));
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(file), "never written without its copy");
    }

    /** Bukkit's YamlConfiguration.loadConfiguration without a server: a parse error only gives an empty config. */
    static YamlConfiguration bukkitLoad(File file) {
        YamlConfiguration yaml = new YamlConfiguration();
        try { yaml.load(file); } catch (Exception logged) { /* Bukkit logs it and returns what it has */ }
        return yaml;
    }

    private static void field(Object target, String name, Object value) throws Exception {
        Field field = EstatesPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object get(Object target, String name) throws Exception {
        Field field = EstatesPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
