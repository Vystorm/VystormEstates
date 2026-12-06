package at.esoren.vystormestates;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.playermenu.PlayerMenu;
import Vystorm.vystorm_core.playermenu.PlayerMenuEntry;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Entry in the Vystorm Core player menu (sneak + right-click a player): the owner of the plot the
 * viewer stands on adds the target as member or removes them again, through the same code as
 * {@code /estates add|remove PLAYER}.
 */
final class EstatesMenuEntries {
    private EstatesMenuEntries() {}

    /** The viewer manages this plot (owner, or bypass on an owned plot) and the target is not its owner. */
    static boolean canToggleMember(Plot plot, UUID viewer, boolean bypass, UUID target) {
        if (plot == null || !plot.owned() || target.equals(plot.owner) || target.equals(viewer)) return false;
        return viewer.equals(plot.owner) || bypass;
    }

    /**
     * @param here     the plot a player stands on (or null)
     * @param command  runs {@code /estates <add|remove> <target>} as the viewer
     */
    static void register(EstatesPlugin plugin, API core, Lang lang, Function<Player, Plot> here, MemberCommand command) {
        var platform = core.compat().platform();
        core.gui().playerMenu().register(plugin.owner(), PlayerMenuEntry.builder("plot-member")
                .priority(120)
                .visibleWhen((viewer, target) -> EstatesPlugin.enabled(plugin, Feature.MEMBERS) && viewer.hasPermission("vystormestates.use")
                        && canToggleMember(here.apply(viewer), viewer.getUniqueId(), viewer.hasPermission("vystormestates.bypass"), target.getUniqueId()))
                .icon((viewer, target) -> {
                    Plot plot = here.apply(viewer);
                    if (plot == null) return null;
                    boolean member = plot.members.contains(target.getUniqueId());
                    ItemStack item = new ItemStack(member ? Material.IRON_DOOR : Material.OAK_DOOR);
                    platform.editMeta(item, meta -> {
                        platform.displayName(meta, lang.component(viewer, member ? "menu-member-remove" : "menu-member-add", "player", target.getName(), "name", plot.name)
                                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
                        platform.lore(meta, lang.lines(viewer, member ? "menu-member-remove-lore" : "menu-member-add-lore", "player", target.getName(), "name", plot.name).stream()
                                .map(line -> line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)).toList());
                    });
                    return item;
                })
                .onClick((viewer, target, click) -> {
                    Plot plot = here.apply(viewer);
                    if (plot == null) return PlayerMenu.Result.CLOSE;
                    command.run(viewer, plot.members.contains(target.getUniqueId()) ? "remove" : "add", target.getName());
                    return PlayerMenu.Result.REFRESH;
                })
                .build());
    }

    @FunctionalInterface
    interface MemberCommand { void run(Player viewer, String sub, String targetName); }
}
