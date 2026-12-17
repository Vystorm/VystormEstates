package at.esoren.vystormestates;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.offer.RegionMembers;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

/**
 * Offers the owner and members of every plot to other plugins ({@link RegionMembers}, Core 0.88.2), e.g. so Vystorm
 * Locks opens the owner's chests to them. Permanent members only: guests and helpers with a single role are no members.
 *
 * <p>The only class that names Core 0.88.2 types; loaded only after the caller asked CoreApi.has(..), never before: with an older Core even loading this class fails.
 */
final class PlotMembers implements RegionMembers {
    private final Function<Location, Plot> plots;
    private final BooleanSupplier membersOn;

    PlotMembers(Function<Location, Plot> plots, BooleanSupplier membersOn) {
        this.plots = plots;
        this.membersOn = membersOn;
    }

    static void offer(Plugin plugin, API core, Function<Location, Plot> plots, BooleanSupplier plotsOn, BooleanSupplier membersOn) {
        core.offers().offer(plugin, CONTRACT, new PlotMembers(plots, membersOn), 0, plotsOn);
    }

    @Override public List<MemberArea> at(Location location) {
        Plot plot = location == null || location.getWorld() == null ? null : plots.apply(location);
        if (plot == null || plot.owner == null) return List.of();
        return List.of(new MemberArea("plot:" + plot.id, plot.name, Set.of(plot.owner), membersOn.getAsBoolean() ? plot.members : Set.of()));
    }
}
