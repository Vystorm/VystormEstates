package at.esoren.vystormestates;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Every feature of the plugin with its on/off key in config.yml. All but the two chat lines (auction start, offer button on entering) are on by default, so a config written before a
 * key existed behaves as before. The description shown in {@code /vadmin features} is the language key
 * {@code switches.<id>} (see {@link #description()}). Keys that existed before 1.19.0 keep their names.
 */
enum Feature {
    /** Master switch: plots, signs, protection, menus, commands (except reload) and the timed checks. */
    PLOTS("plots.enabled"),
    SIGNS("signs.enabled"),
    PROTECTION("protection.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    UNOWNED("protection.unowned-plots"),
    /** Older key that keeps its name; declared as a feature. */
    EXPLOSIONS("protection.explosions"),
    /** Older key that keeps its name; declared as a feature. */
    FLUIDS("protection.fluids-and-pistons"),
    /** Hoppers and hopper minecarts outside a plot cannot pull items out of it (1.25.0). */
    HOPPERS("protection.hoppers"),
    /** Endermen, withers, ravagers and door-breaking zombies change no blocks inside plots (1.25.0). */
    MOB_GRIEF("protection.mob-grief"),
    MEMBERS("members.enabled"),
    GUESTS("guests.enabled"),
    ROLES("roles.enabled"),
    LEAVE("leave.enabled"),
    AUTO_RENEW("auto-renew.enabled"),
    RENT_WARNINGS("rent-warnings.enabled"),
    LIMIT("plot-limit.enabled"),
    TRANSFER("transfer.enabled"),
    BORDER("border.enabled"),
    INFO("info.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    ENTER_MESSAGES("enter-messages"),
    GREETINGS("greetings.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    PLOT_MENU("plot-menu"),
    RESALE("resale.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    RESALE_RENTED("resale.rented-plots"),
    MARKET("market.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    MARKET_DISTANCE("market.show-distance"),
    /** Older key that keeps its name; declared as a feature. */
    /** Off by default since 1.24.2: a chat line every time a player walks into a plot on offer. */
    ENTER_BUTTON("market.enter-button", false),
    TELEPORT("teleport.enabled"),
    AUCTIONS("auctions.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    /** Chat line to every other player when an auction starts; off by default (events explain themselves, no chat). */
    AUCTION_ANNOUNCE("auctions.announce", false),
    ALERTS("alerts.enabled"),
    SNAPSHOTS("snapshots.enabled"),
    /** Older key that keeps its name; declared as a feature. */
    RESTORE_WHEN_FREED("snapshots.restore-when-freed"),
    INACTIVE("inactive-owners.enabled"),
    REGIONS("regions.enabled"),
    /** The rankings estates:plots and estates:area in Core's placeholders (1.20.0; needs Core 0.67.0, otherwise nothing is offered). */
    RANKINGS("rankings.enabled"),
    /** {@code /estates createbar}: the set-up hotbar for admins (1.24.0). */
    SETUP_BAR("setup-bar.enabled"),
    /** Bare {@code /estates} and {@code /estates hub}: map and list of the plots around, teleport (1.24.0). Off: bare /estates opens the plot menu as before. */
    HUB("hub.enabled"),
    /** {@code /estates admin}: all plots and their settings (1.24.0). */
    ADMIN_MENU("admin-menu.enabled"),
    /** {@code /estates auto}: plots in a grid with roads, like PlotSquared (1.24.0). */
    AUTO_GRID("auto-grid.enabled"),
    /** {@code /estates detect}: plot proposals read from the world (1.24.0). */
    DETECTION("auto-detect.enabled"),
    /** Coloured particles along the plot borders near players (1.24.0). */
    EDGES("edges.enabled"),
    /** Text displays with owner or "Free" at a plot corner (1.24.0). */
    HOLOGRAMS("holograms.enabled"),
    /** Read once when the plugin starts. */
    TUTORIAL("tutorial.enabled");

    final String path;

    /** Value when the key is missing; only chat announcements ship off. */
    final boolean defaultOn;

    Feature(String path) { this(path, true); }

    Feature(String path, boolean defaultOn) { this.path = path; this.defaultOn = defaultOn; }

    /** Language key of the one-line description. */
    String description() { return "switches." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    /** Language key of the readable name shown in {@code /vadmin features}. */
    String label() { return "switch-names." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    /** Applies only after a server restart. */
    boolean needsRestart() { return this == TUTORIAL; }

    /** The switches as read from a config; a missing key counts as on. */
    static final class Switches {
        private final Set<Feature> off = EnumSet.noneOf(Feature.class);

        static Switches read(ConfigurationSection config) {
            Switches switches = new Switches();
            if (config != null) for (Feature feature : values()) if (!config.getBoolean(feature.path, feature.defaultOn)) switches.off.add(feature);
            return switches;
        }

        /** The defaults (everything on except the features that ship off), minus the given features. */
        static Switches without(Feature... off) {
            Switches switches = new Switches();
            for (Feature feature : values()) if (!feature.defaultOn) switches.off.add(feature);
            switches.off.addAll(List.of(off));
            return switches;
        }

        boolean on(Feature feature) { return !off.contains(feature); }

        Set<Feature> off() { return off.isEmpty() ? EnumSet.noneOf(Feature.class) : EnumSet.copyOf(off); }

        @Override public boolean equals(Object other) { return other instanceof Switches s && s.off.equals(off); }

        @Override public int hashCode() { return off.hashCode(); }
    }
}
