package at.esoren.vystormestates;

import Vystorm.vystorm_core.config.ConfigMigrator;
import java.util.List;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;

/**
 * One-time upgrades of an existing {@code config.yml}. Only the version marker and the keys a step touches are written;
 * defaults are never copied into the admin's file (removed map/list entries stay removed).
 */
final class EstatesConfigMigration {
    static final String VERSION_KEY = "config-version";
    static final int CURRENT = 2;
    /** Event chat switches whose default changed from true to false (events explain themselves in the world). */
    static final List<String> KEYS = List.of("auctions.announce");

    private EstatesConfigMigration() {}

    static ConfigMigrator migrator(Consumer<String> notice) {
        return new ConfigMigrator(VERSION_KEY, CURRENT).step(2, config -> quietEventChat(config, notice));
    }

    /**
     * Switches the old default {@code true} off once. A value already false or missing stays as it is; an admin who turns
     * it back on later keeps it (the version marker stops a second run).
     */
    static void quietEventChat(ConfigurationSection config, Consumer<String> notice) {
        for (String key : KEYS) {
            // Only the value in the file counts: get(path, null) ignores the jar defaults.
            if (!Boolean.TRUE.equals(config.get(key, null))) continue;
            config.set(key, false);
            notice.accept("Event announcements now show in the world instead of chat: " + key + " was switched to false once. "
                    + "Set " + key + ": true in config.yml to get the chat lines back.");
        }
    }
}
