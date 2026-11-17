package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class GreetingTest {
    @Test
    void greetingsAreCleanedAndCut() {
        assertEquals("Welcome to the bakery!", Plot.cleanGreeting("  Welcome   to the\tbakery!  ", 64));
        assertEquals("Welcome", Plot.cleanGreeting("Welcome to the bakery", 8));
        assertNull(Plot.cleanGreeting("   ", 64));
        assertNull(Plot.cleanGreeting(null, 64));
    }

    @Test
    void greetingIsSavedWithTheOwnerAndClearedOnHandOver() {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 86_400_000L, 86_400_000L);
        plot.owner = UUID.randomUUID();
        plot.ownerName = "Alex";
        plot.greeting = "Fresh bread daily";
        YamlConfiguration yaml = new YamlConfiguration();
        plot.write(yaml.createSection("shop"));
        assertEquals("Fresh bread daily", Plot.read("shop", yaml.getConfigurationSection("shop")).greeting);
        plot.handOver(UUID.randomUUID(), "Bob");
        assertNull(plot.greeting);
        plot.greeting = "Hi";
        plot.clearOwner();
        assertNull(plot.greeting);
    }
}
