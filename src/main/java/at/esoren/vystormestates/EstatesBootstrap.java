package at.esoren.vystormestates;

import Vystorm.vystorm_core.CoreApi;
import org.bukkit.plugin.java.JavaPlugin;

/** The plugin.yml main class: checks the Vystorm Core version, then starts {@link EstatesPlugin}. */
public final class EstatesBootstrap extends JavaPlugin {
    private Object delegate;
    private Runnable shutdown;

    /** Returns the running implementation for optional integrations, or null before start and after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        if (!CoreApi.atLeast(EstatesPlugin.MIN_CORE)) {
            getLogger().severe("Vystorm Core " + EstatesPlugin.MIN_CORE + " or newer is required; please update Core first.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        EstatesPlugin full = EstatesPlugin.start(this);
        delegate = full;
        shutdown = full::onDisable;
    }

    @Override public void onDisable() {
        delegate = null;
        if (shutdown != null) shutdown.run();
        shutdown = null;
    }
}
