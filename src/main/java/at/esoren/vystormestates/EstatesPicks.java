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

    /** Keep the chest page and duration when the picker returns. */
    static void guest(EstatesPlugin plugin, Player player, Plot plot, String duration, int page) {
        plugin.core().gui().pickers().players(plugin.owner(), player, pick(plugin, plot, duration),
                PickReturn.to(viewer -> PlotMenu.guestsChest(plugin, viewer, plot, duration, page)));
    }

    static void manager(EstatesPlugin plugin, Player player, Plot plot, String title, java.util.function.Consumer<String> selected) {
        var chosenName = new java.util.concurrent.atomic.AtomicReference<String>();
        var pick = PlayerPick.builder(plugin.lang().ref(title)).includeSelf(false)
                .filter((viewer, candidate) -> !candidate.id().equals(plot.owner)).single()
                .onPick((viewer, choices) -> {
                    if (!choices.chosen().isEmpty()) chosenName.set(choices.chosen().getFirst().name());
                    return Result.ok();
                }).build();
        plugin.core().gui().pickers().players(plugin.owner(), player, pick, PickReturn.to(viewer -> {
            String name = chosenName.get();
            if (name == null) PlotMenu.detail(plugin, viewer, plot);
            else selected.accept(name);
        }));
    }

    static PlayerPick pick(EstatesPlugin plugin, Plot plot, String duration) {
        var lang = plugin.lang();
        return PlayerPick.builder(lang.ref("guest-pick-title"))
                .subtitle(lang.ref("guest-rights-preview"))
                .includeSelf(false)
                // owners and permanent members cannot be guests (the command refuses them too)
                .filter((viewer, candidate) -> !candidate.id().equals(plot.owner) && !plot.members.contains(candidate.id()))
                .single()
                .onPick((viewer, picks) -> {
                    if (picks.chosen().isEmpty()) return Result.ok();
                    if (!plugin.mayManageGuests(viewer, plot)) return Result.error(lang.plain(viewer, "not-owner"));
                    PickedPlayer chosen = picks.chosen().getFirst();
                    plugin.guestChange(viewer, plot, chosen.id(), chosen.name(), duration);
                    return Result.ok();
                })
                .build();
    }
}
