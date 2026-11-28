package at.esoren.vystormestates;

import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PickedPlayer;
import Vystorm.vystorm_core.picker.PlayerPick;
import org.bukkit.entity.Player;

/**
 * The only class that names Vystorm Core 0.71.0 types (player picker, pick return). Reached only after
 * {@code CoreApi.has("player-picker")}, so the plugin still loads on Core 0.65.0 to 0.70.x.
 */
final class EstatesPicks {
    private EstatesPicks() {}

    /** "Add guest" on the screen: the pick comes back to the guests panel with its session (the chosen duration). */
    static Result guest(EstatesPlugin plugin, PanelAction a, Plot plot, String duration) {
        return plugin.core().gui().pickers().players(a, pick(plugin, plot, duration));
    }

    /** "Add guest" in the chest: back to the guests panel, which shows the screen if it can open now, else the chest. */
    static void guest(EstatesPlugin plugin, Player player, Plot plot, String duration) {
        plugin.core().gui().pickers().players(plugin, player, pick(plugin, plot, duration),
                PickReturn.to(viewer -> PlotMenu.guests(plugin, viewer, plot, duration)));
    }

    static PlayerPick pick(EstatesPlugin plugin, Plot plot, String duration) {
        var lang = plugin.lang();
        return PlayerPick.builder(lang.ref("guest-pick-title"))
                .subtitle(lang.ref("guest-pick-subtitle-" + PlotPanel.duration(duration)))
                .includeSelf(false)
                // owners and permanent members cannot be guests (the command refuses them too)
                .filter((viewer, candidate) -> !candidate.id().equals(plot.owner) && !plot.members.contains(candidate.id()))
                .single()
                .onPick((viewer, picks) -> {
                    if (picks.chosen().isEmpty()) return Result.ok();
                    if (!plugin.mayManageGuests(viewer, plot)) return Result.error(lang.plain(viewer, "not-owner"));
                    PickedPlayer chosen = picks.chosen().getFirst();
                    plugin.guestChange(viewer, plot, chosen.id(), chosen.name(), PlotPanel.duration(duration));
                    return Result.ok();
                })
                .build();
    }
}
