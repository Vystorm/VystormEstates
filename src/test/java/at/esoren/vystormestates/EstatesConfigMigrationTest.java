package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Existing servers switch the auction start broadcast off once; admin choices after that are kept. */
class EstatesConfigMigrationTest {
    private static final String KEY = "auctions.announce";
    private static final YamlConfiguration BUNDLED = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));

    private static YamlConfiguration stored(String yaml) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        config.setDefaults(BUNDLED);
        return config;
    }

    @Test
    void givenOldTrue_whenMigrated_thenSwitchedOffOnceWithOneNotice() throws Exception {
        YamlConfiguration config = stored("auctions:\n  announce: true\n  extend-minutes: 7\n");
        List<String> notices = new ArrayList<>();
        assertEquals(1, EstatesConfigMigration.migrator(notices::add).migrate(config));
        assertFalse(config.getBoolean(KEY));
        assertTrue(config.isSet(KEY));
        assertEquals(7, config.getInt("auctions.extend-minutes"));
        assertEquals(1, notices.size());
        assertTrue(notices.get(0).contains(KEY));
        assertEquals(EstatesConfigMigration.CURRENT, config.getInt(EstatesConfigMigration.VERSION_KEY));
    }

    @Test
    void givenFalse_whenMigrated_thenStaysFalseWithoutNotice() throws Exception {
        YamlConfiguration config = stored("auctions:\n  announce: false\n");
        List<String> notices = new ArrayList<>();
        EstatesConfigMigration.migrator(notices::add).migrate(config);
        assertFalse(config.getBoolean(KEY));
        assertTrue(notices.isEmpty());
        assertEquals(EstatesConfigMigration.CURRENT, config.getInt(EstatesConfigMigration.VERSION_KEY));
    }

    @Test
    void givenMissingKey_whenMigrated_thenStaysMissing() throws Exception {
        YamlConfiguration config = stored("plots:\n  enabled: true\n");
        List<String> notices = new ArrayList<>();
        EstatesConfigMigration.migrator(notices::add).migrate(config);
        assertFalse(config.isSet(KEY));
        assertTrue(notices.isEmpty());
    }

    @Test
    void givenAdminTurnsChatBackOn_whenMigratedAgain_thenKeepsIt() throws Exception {
        YamlConfiguration config = stored("auctions:\n  announce: true\n");
        EstatesConfigMigration.migrator(line -> {}).migrate(config);
        config.set(KEY, true);
        YamlConfiguration reloaded = stored(config.saveToString());
        List<String> notices = new ArrayList<>();
        assertEquals(EstatesConfigMigration.CURRENT, EstatesConfigMigration.migrator(notices::add).migrate(reloaded));
        assertTrue(reloaded.getBoolean(KEY));
        assertTrue(notices.isEmpty());
    }

    @Test
    void givenBundledConfig_thenCarriesCurrentMarker() {
        assertTrue(BUNDLED.isSet(EstatesConfigMigration.VERSION_KEY));
        assertEquals(EstatesConfigMigration.CURRENT, BUNDLED.getInt(EstatesConfigMigration.VERSION_KEY));
        assertFalse(BUNDLED.getBoolean(KEY));
    }
}
