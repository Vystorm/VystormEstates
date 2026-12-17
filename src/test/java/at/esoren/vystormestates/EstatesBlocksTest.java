package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.junit.jupiter.api.Test;

/** The pure checks that moved out of EstatesPlugin into EstatesBlocks. */
class EstatesBlocksTest {
    @Test void thePlayerBehindIsTheDamagerOrTheShooterOfAProjectile() {
        Player player = mock(Player.class);
        assertSame(player, EstatesBlocks.playerBehind(player));
        Arrow arrow = mock(Arrow.class);
        when(arrow.getShooter()).thenReturn(player);
        assertSame(player, EstatesBlocks.playerBehind(arrow));
        Arrow skeletonArrow = mock(Arrow.class);
        when(skeletonArrow.getShooter()).thenReturn(mock(Skeleton.class));
        assertNull(EstatesBlocks.playerBehind(skeletonArrow));
        assertNull(EstatesBlocks.playerBehind(mock(Cow.class)));
    }

    @Test void decorationsGriefersAndBlastsAreTold() {
        assertTrue(EstatesBlocks.decoration(mock(ArmorStand.class)));
        assertFalse(EstatesBlocks.decoration(mock(Skeleton.class)));
        assertTrue(EstatesBlocks.griefer(mock(Enderman.class)));
        assertFalse(EstatesBlocks.griefer(mock(Cow.class)));
        assertTrue(EstatesBlocks.blast(DamageCause.ENTITY_EXPLOSION));
        assertTrue(EstatesBlocks.blast(DamageCause.BLOCK_EXPLOSION));
        assertFalse(EstatesBlocks.blast(DamageCause.FALL));
    }

    @Test void aSignSpotKeepsWorldNameAndCoordinates() {
        World world = mock(World.class);
        when(world.getName()).thenReturn("plots");
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(3);
        when(block.getY()).thenReturn(-7);
        when(block.getZ()).thenReturn(12);
        assertEquals(new Plot.SignAt("plots", 3, -7, 12), EstatesBlocks.signAt(block));
    }
}
