package at.esoren.vystormestates;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.AreaFlag;
import Vystorm.vystorm_core.region.AreaFlags;
import java.util.function.BiPredicate;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

record EstateFlags(BiPredicate<Player, Location> create, BiPredicate<Player, Location> enterMessages) {
    private static final BiPredicate<Player, Location> ALLOW = (player, location) -> true;
    static final EstateFlags NONE = new EstateFlags(ALLOW, ALLOW);

    static EstateFlags load(boolean supported, API core, Plugin plugin, Lang lang) {
        return supported ? Registration.register(core, plugin, lang) : NONE;
    }

    private static class Registration {
        static EstateFlags register(API core, Plugin plugin, Lang lang) {
            AreaFlags flags = core.area().flags();
            return new EstateFlags(flag(flags, plugin, lang, "plot-create")::allowedOrTell,
                    flag(flags, plugin, lang, "plot-enter-messages")::allowed);
        }

        private static AreaFlag flag(AreaFlags flags, Plugin plugin, Lang lang, String id) {
            String key = "area-flag." + id;
            return flags.register(plugin, id, AreaFlag.Kind.PLAYER, lang.ref(key), lang.ref(key + "-desc"));
        }
    }
}
