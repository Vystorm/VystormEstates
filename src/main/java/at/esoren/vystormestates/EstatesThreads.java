package at.esoren.vystormestates;

import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/** Thread rules of {@link EstatesPlugin} on Folia (one thread per region) and Paper: where work about a player, an entity or a place runs. Any thread. */
final class EstatesThreads {
    private EstatesThreads() {}

    /** Work about a player or entity on its thread: inline when already there (always on Paper); inline without tasks (tests). */
    static boolean onThread(EstatesPlugin plugin, Entity entity, Runnable work) {
        var group = plugin == null ? null : EstatesPlugin.tasks(plugin);
        if (group == null) { work.run(); return true; }
        return group.runFor(entity, work);
    }

    /** Work for a player one tick later on his thread (menus open after the click event); inline without tasks (tests). */
    static void nextTick(EstatesPlugin plugin, Player player, Runnable work) {
        var group = plugin == null ? null : EstatesPlugin.tasks(plugin);
        if (group == null) { work.run(); return; }
        group.entity(player, work);
    }

    /** Whether this thread may touch the place: always on Paper, on Folia only the thread of its region. */
    static boolean owns(Location at) { return !Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded() || Vystorm.vystorm_core.schedule.TaskGroup.owns(at); }

    /** Work about a place on the thread that owns it (Folia), else right here. */
    static void atPlace(EstatesPlugin plugin, Location at, Runnable work) {
        var group = plugin == null ? null : EstatesPlugin.tasks(plugin);
        if (group == null || at == null || owns(at)) work.run();
        else group.region(at, work);
    }

    /** Every online player, on Folia each on his own thread (not while disabling: players cannot be touched then). */
    static void eachPlayer(EstatesPlugin plugin, java.util.function.Consumer<Player> work) {
        var group = plugin == null ? null : EstatesPlugin.tasks(plugin);
        if (group != null && Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) {
            if (plugin.isEnabled()) group.eachPlayer(work);
            return;
        }
        for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) work.accept(player);
    }

    /** A player's command from a menu button, through Core (on his own thread on Folia). */
    static void command(EstatesPlugin plugin, Player player, String command) {
        var group = plugin == null ? null : EstatesPlugin.tasks(plugin);
        if (group == null) player.performCommand(command);
        else group.command(player, command);
    }
}
