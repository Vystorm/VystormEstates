package at.esoren.vystormestates;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class EstatesBootstrap extends JavaPlugin {
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.\\d+)?(?:[-+].+)?");
    private Object delegate;
    private Runnable shutdown;

    /** Returns the Core-backed implementation, or null in Lite mode or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        shutdown = start(this);
    }

    private Runnable start(JavaPlugin plugin) {
        Plugin core = plugin.getServer().getPluginManager().getPlugin("vystorm_core");
        if (core != null && core.isEnabled() && supported(core.getDescription().getVersion())) {
            EstatesPlugin full = EstatesPlugin.start(plugin);
            delegate = full;
            return full::onDisable;
        }
        LiteMode.enable(plugin);
        return () -> {};
    }

    static boolean supported(String version) {
        Matcher match = VERSION.matcher(version);
        if (!match.matches()) return false;
        try {
            return Integer.parseInt(match.group(1)) > 0 || Integer.parseInt(match.group(2)) >= 65;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    @Override public void onDisable() {
        delegate = null;
        if (shutdown != null) shutdown.run();
        shutdown = null;
    }
}
