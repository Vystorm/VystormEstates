package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResignTest {
    @TempDir File directory;

    private Plot plot(UUID member) {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000);
        plot.owner = UUID.randomUUID();
        plot.ownerName = "Owner";
        plot.until = 123456;
        plot.autoRenew = true;
        plot.resalePrice = 500;
        plot.greeting = "Welcome";
        plot.members.add(member);
        return plot;
    }

    private EstatesPlugin plugin(Plots plots, Lang lang) throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        for (String name : List.of("plots", "lang")) {
            Field field = EstatesPlugin.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(plugin, name.equals("plots") ? plots : lang);
        }
        return plugin;
    }

    private Player player(UUID id) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission("vystormestates.use")).thenReturn(true);
        return player;
    }

    @Test
    void resignationOnlyRemovesSelfAndPersists() throws Exception {
        UUID member = UUID.randomUUID(), other = UUID.randomUUID();
        Plot plot = plot(member);
        plot.members.add(other);
        Plots plots = new Plots(new File(directory, "estates.yml"), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.add(plot);
        Lang lang = mock(Lang.class);
        Player player = player(member);
        plugin(plots, lang).resign(player, new String[]{"resign", "shop"});
        assertFalse(plot.mayBuild(member));
        assertTrue(plot.mayBuild(other));
        plots.load();
        Plot loaded = plots.named("shop");
        assertEquals(plot.owner, loaded.owner);
        assertEquals(123456, loaded.until);
        assertTrue(loaded.autoRenew);
        assertEquals(500, loaded.resalePrice);
        assertEquals("Welcome", loaded.greeting);
        assertEquals(java.util.Set.of(other), loaded.members);
        verify(lang).send(player, "resigned", "name", "shop");
    }

    @Test
    void ownersAndNonmembersCannotResignEvenWithBypass() throws Exception {
        UUID member = UUID.randomUUID();
        Plot plot = plot(member);
        Plots plots = mock(Plots.class);
        when(plots.named("shop")).thenReturn(plot);
        Lang lang = mock(Lang.class);
        EstatesPlugin plugin = plugin(plots, lang);
        Player owner = player(plot.owner), stranger = player(UUID.randomUUID());
        when(stranger.hasPermission("vystormestates.bypass")).thenReturn(true);
        plugin.resign(owner, new String[]{"resign", "shop"});
        plugin.resign(stranger, new String[]{"resign", "shop"});
        verify(lang).send(owner, "resign-owner");
        verify(lang).send(stranger, "resign-not-member", "name", "shop");
        verify(plots, never()).save();
        assertTrue(plot.members.contains(member));
    }

    @Test
    void noPermissionOrUnknownPlotNeverSaves() throws Exception {
        Plots plots = mock(Plots.class);
        Lang lang = mock(Lang.class);
        EstatesPlugin plugin = plugin(plots, lang);
        Player player = player(UUID.randomUUID());
        when(player.hasPermission("vystormestates.use")).thenReturn(false);
        plugin.resign(player, new String[]{"resign", "shop"});
        verify(lang).send(player, "denied");
        verifyNoInteractions(plots);
        when(player.hasPermission("vystormestates.use")).thenReturn(true);
        plugin.resign(player, new String[]{"resign", "missing"});
        verify(lang).send(player, "unknown-plot", "name", "missing");
        verify(plots, never()).save();
    }

    @Test
    void withoutNameUsesCurrentPlotAndOutsideIsRefused() throws Exception {
        UUID member = UUID.randomUUID();
        Player player = player(member);
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(player.getLocation()).thenReturn(new Location(world, 2, 3, 4));
        Plots plots = mock(Plots.class);
        Plot plot = plot(member);
        when(plots.at("world", 2, 3, 4)).thenReturn(plot).thenReturn(null);
        Lang lang = mock(Lang.class);
        EstatesPlugin plugin = plugin(plots, lang);
        plugin.resign(player, new String[]{"resign"});
        verify(plots).save();
        assertFalse(plot.members.contains(member));
        plugin.resign(player, new String[]{"resign"});
        verify(lang).send(player, "not-in-plot", "name", "");
    }

    @Test
    void completionOnlyListsActiveMemberships() throws Exception {
        UUID member = UUID.randomUUID();
        Plot joined = plot(member), owned = plot(member), free = plot(member), unrelated = plot(UUID.randomUUID());
        owned.owner = member;
        free.owner = null;
        Plots plots = mock(Plots.class);
        when(plots.all()).thenReturn(List.of(joined, owned, free, unrelated));
        assertEquals(List.of("shop"), plugin(plots, mock(Lang.class)).membershipNames(player(member)));
    }

    @Test
    void modelRefusesOwnerFreePlotsAndRepeatedResignation() {
        UUID member = UUID.randomUUID();
        Plot plot = plot(member);
        plot.members.add(plot.owner);
        assertFalse(plot.resign(plot.owner));
        assertTrue(plot.resign(member));
        assertFalse(plot.resign(member));
        plot.owner = null;
        plot.members.add(member);
        assertFalse(plot.resign(member));
    }
}
