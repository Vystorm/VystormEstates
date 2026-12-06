package at.esoren.vystormestates;

import Vystorm.vystorm_core.panel.MapMarker;
import Vystorm.vystorm_core.panel.MapView;
import Vystorm.vystorm_core.panel.Ui;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntFunction;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * The only class that names Vystorm Core 0.76.0 map types ({@code MapView}, {@code MapMarker}, {@code Ui.map}). It is
 * reached only after {@code CoreApi.has("panel-map")} (see {@link SetupMenus}), so the plugin still enables on Core
 * 0.65.0 and shows the plot list alone. Nothing else may import these classes: a class that names {@code Ui.MapElement}
 * in a method body fails verification on an older Core, which kills the whole plugin at {@code onEnable}.
 */
final class HubMap {
    private HubMap() {}

    /**
     * @param nearest the nearest plots, at most the given count
     * @param describe the tooltip of a plot
     * @return a {@code MapView}, typed as Object so callers never name the class
     */
    static Object build(Player p, int radius, IntFunction<List<Plot>> nearest, Function<Plot, String> describe, Function<Plot, Integer> color) {
        Location at = p.getLocation();
        // zoom in on the nearest plots (the map is 2 x 2 tiles), so their marks are not lost on a 190 block radius
        List<Plot> shown = nearest.apply(MapView.MAX_MARKERS);
        // the nearest plots fill the map, plots farther out sit at its edge as arrows
        double extent = 24;
        if (!shown.isEmpty()) {
            Plot first = shown.getFirst();
            extent = Math.max(extent, 2.5 * SetupMenus.distance(first, at.getX(), at.getZ()) + Math.max(first.maxX - first.minX, first.maxZ - first.minZ));
        }
        double scale = Math.min(radius / 64.0, extent / 60.0);
        MapView.Builder view = MapView.around(at).scale(Math.clamp(scale, MapView.MIN_SCALE, MapView.MAX_SCALE));
        for (Plot plot : shown)
            view.marker(MapMarker.of((plot.minX + plot.maxX + 1) / 2.0, (plot.minZ + plot.maxZ + 1) / 2.0,
                    MapMarker.Shape.SQUARE, color.apply(plot), // the biggest shape Core draws (5 x 5 px)
                    describe.apply(plot)));
        return view.build();
    }

    /** Adds the map element (2 x 2 tiles) in front of the list. */
    static void attach(Ui.Box body, Object map) {
        body.child(Ui.map("hub-map", (MapView) map).tiles(2, 2));
    }
}
