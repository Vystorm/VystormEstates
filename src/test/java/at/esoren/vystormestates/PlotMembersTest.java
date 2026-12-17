package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import Vystorm.vystorm_core.offer.RegionMembers;
import java.util.*;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

class PlotMembersTest {
    private final UUID owner = UUID.randomUUID(), member = UUID.randomUUID();

    private Plot plot() {
        Plot plot = new Plot("market", "world", 0, 60, 0, 9, 80, 9, Plot.Mode.BUY, 0, 1, 1);
        plot.owner = owner;
        plot.members.add(member);
        return plot;
    }

    @Test void permanentMembersBelongToThePlotUntilRemoved() {
        Plot plot = plot();
        boolean[] on = {true};
        List<RegionMembers> providers = List.of(new PlotMembers(at -> at.getBlockX() < 10 ? plot : null, () -> on[0]));
        Location inside = new Location(mock(World.class), 1, 64, 1), outside = new Location(inside.getWorld(), 20, 64, 1);
        assertTrue(RegionMembers.trusts(providers, inside, owner, member));
        assertFalse(RegionMembers.trusts(providers, inside, member, owner), "a member's own chest stays his");
        assertFalse(RegionMembers.trusts(providers, outside, owner, member));
        UUID guest = UUID.randomUUID();
        plot.guests.put(guest, Long.MAX_VALUE);
        assertFalse(RegionMembers.trusts(providers, inside, owner, guest), "a guest is no member");
        on[0] = false;
        assertFalse(RegionMembers.trusts(providers, inside, owner, member), "members.enabled off");
        on[0] = true;
        plot.members.remove(member);
        assertFalse(RegionMembers.trusts(providers, inside, owner, member), "removed");
        plot.members.add(member);
        plot.owner = null;
        assertFalse(RegionMembers.trusts(providers, inside, owner, member), "plot given up");
    }
}
