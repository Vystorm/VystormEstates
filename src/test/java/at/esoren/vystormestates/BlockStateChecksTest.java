package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.inventory.InventoryHolder;
import org.junit.jupiter.api.Test;

class BlockStateChecksTest {
    private static Block blockWith(BlockState state, Material type) {
        Block block = mock(Block.class);
        when(block.getState(anyBoolean())).thenReturn(state);
        when(block.getState()).thenReturn(state);
        when(block.getType()).thenReturn(type);
        when(block.getBlockData()).thenReturn(mock(BlockData.class));
        return block;
    }

    @Test void signIsDetectedFromTheLightweightState() {
        Block block = blockWith(mock(Sign.class), Material.OAK_SIGN);
        assertTrue(EstatesPlugin.isSign(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
        assertFalse(EstatesPlugin.holdsInventory(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
        verify(block, never()).getState();
    }

    @Test void inventoryHolderIsDetectedAndGivesContainerRole() {
        BlockState chest = mock(BlockState.class, org.mockito.Mockito.withSettings().extraInterfaces(InventoryHolder.class));
        Block block = blockWith(chest, Material.CHEST);
        assertTrue(EstatesPlugin.holdsInventory(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
        assertFalse(EstatesPlugin.isSign(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
        assertEquals(Plot.Role.CONTAINER, EstatesPlugin.interactionRole(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
    }

    @Test void enderChestIsAContainerWithoutInventoryHolderState() {
        Block block = blockWith(mock(BlockState.class), Material.ENDER_CHEST);
        assertEquals(Plot.Role.CONTAINER, EstatesPlugin.interactionRole(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
    }

    @Test void plainBlockIsNeitherSignNorContainer() {
        Block block = blockWith(mock(BlockState.class), Material.STONE);
        assertFalse(EstatesPlugin.isSign(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
        assertFalse(EstatesPlugin.holdsInventory(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
    }

    @Test void fallsBackToSnapshotWhenTheLightweightStateIsMissing() {
        Block block = mock(Block.class);
        when(block.getState(anyBoolean())).thenThrow(new NoSuchMethodError("getState"));
        when(block.getState()).thenReturn(mock(Sign.class));
        assertTrue(EstatesPlugin.isSign(Vystorm.vystorm_core.compat.PlatformCompatInterface.DEFAULT, block));
    }
}
