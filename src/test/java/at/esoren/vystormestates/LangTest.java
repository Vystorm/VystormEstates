package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class LangTest {
    @Test void entryButtonsAndRussianFilterInstructionsAreTranslated() {
        for (String code : new String[]{"fr", "es", "it", "pt_br", "ru", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el"}) {
            String label = load(code + ".yml").getString("market-enter-button", "").replaceAll("<[^>]+>", "");
            assertFalse(label.isBlank() || label.contains("Show offer"), code);
        }
        assertFalse(load("ru.yml").getStringList("market-filter-lore").toString().contains("click"));
    }

    @Test void snapshotFailureMessageExistsInEveryLanguage() {
        for (String code : new String[]{"en", "de", "zh_cn", "fr", "es", "pt_br", "it", "ru", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el"})
            assertFalse(load(code + ".yml").getString("failed", "").isBlank(), code);
    }
    private static final String[] TRANSLATIONS = {"de.yml", "zh_cn.yml"};
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-z_-]+}");

    private static YamlConfiguration load(String name) { return YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + name)); }

    private static String text(YamlConfiguration lang, String key) {
        return lang.isList(key) ? String.join("\n", lang.getStringList(key)) : lang.getString(key, "");
    }

    private static Set<String> placeholders(String text) {
        Set<String> found = new TreeSet<>();
        for (Matcher m = PLACEHOLDER.matcher(text); m.find(); ) found.add(m.group());
        return found;
    }

    @Test
    void translationsHaveTheSameKeysPlaceholdersAndListShapes() {
        YamlConfiguration en = load("en.yml");
        for (String file : TRANSLATIONS) {
            YamlConfiguration lang = load(file);
            assertEquals(en.getKeys(true), lang.getKeys(true), file);
            for (String key : en.getKeys(true)) {
                assertEquals(placeholders(text(en, key)), placeholders(text(lang, key)), file + " " + key);
                // commands.*: root aliases and keyword names may differ in number per language
                if (en.isList(key) && !key.startsWith("commands.")) assertEquals(en.getStringList(key).size(), lang.getStringList(key).size(), file + " " + key);
            }
        }
    }

    @Test
    void noRawArgumentTags() {
        for (String file : new String[] {"en.yml", "de.yml", "zh_cn.yml"}) {
            YamlConfiguration lang = load(file);
            for (String key : lang.getKeys(true)) assertFalse(text(lang, key).contains("<arg"), file + " " + key);
        }
    }
}
