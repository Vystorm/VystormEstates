package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core.lang.Lang;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The block break and place handlers of Estates, called by Vystorm Core's real stage dispatcher together with the
 * handlers of a second plugin: a plot denies in PROTECT before any feature acts, and a plot sign is only forgotten
 * when its break really happens.
 */
class EstatesStagesTest {
    private final List<String> calls = new ArrayList<>();
    private final Plugin feature = EventStageTesting.plugin("AFeaturePlugin");
    private final Player player = mock(Player.class);
    private EstatesPlugin estates;
    private Plots plots;
    private Block block;

    @BeforeEach
    void setUp() throws Exception {
        plots = mock(Plots.class);
        estates = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        for (var entry : Map.<String, Object>of("core", TestCore.api(), "plots", plots, "lang", mock(Lang.class)).entrySet()) {
            Field field = EstatesPlugin.class.getDeclaredField(entry.getKey());
            field.setAccessible(true);
            field.set(estates, entry.getValue());
        }
        TestCore.bindOwner(estates);
        doReturn(true).when(estates).isEnabled();
        doNothing().when(estates).deny(any());
        doNothing().when(estates).deny(any(), any(), any());
        doNothing().when(estates).save();
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getState(false)).thenReturn(mock(BlockState.class));
    }

    /** The block lies in a plot of somebody else. */
    private void foreignPlot() {
        Plot plot = mock(Plot.class);
        when(plot.owned()).thenReturn(true);
        when(plot.may(any(), any(), anyLong())).thenReturn(false);
        when(plots.at(anyString(), anyInt(), anyInt(), anyInt())).thenReturn(plot);
    }

    /** The block is the sign of a plot. */
    private void plotSign() {
        when(block.getState(false)).thenReturn(mock(Sign.class));
        when(plots.bySign(any())).thenReturn(mock(Plot.class));
    }

    private EventStageTesting estatesAndAFeaturePlugin() {
        EventStageTesting stages = EventStageTesting.detached();
        stages.handle(feature, BlockBreakEvent.class, EventStage.ACT, event -> calls.add("break act"));
        stages.handle(feature, BlockBreakEvent.class, EventStage.OBSERVE, event -> calls.add("break observe"));
        stages.handle(feature, BlockPlaceEvent.class, EventStage.ACT, event -> calls.add("place act"));
        stages.handle(feature, BlockPlaceEvent.class, EventStage.OBSERVE, event -> calls.add("place observe"));
        estates.handleBlockEvents(stages.stages());
        return stages;
    }

    private BlockPlaceEvent placing() {
        return new BlockPlaceEvent(block, mock(BlockState.class), block, mock(ItemStack.class), player, true, EquipmentSlot.HAND);
    }

    @Test
    void givenForeignPlot_whenAStrangerBreaksOrPlaces_thenItIsDeniedBeforeAnyFeatureOrBookkeepingRuns() {
        foreignPlot();
        EventStageTesting harness = estatesAndAFeaturePlugin();

        assertTrue(harness.fire(new BlockBreakEvent(block, player)).isCancelled());
        assertTrue(harness.fire(placing()).isCancelled());

        assertEquals(List.of(), calls);
        verify(estates, org.mockito.Mockito.times(2)).deny(player, block, Plot.Role.BUILD);
    }

    @Test
    void givenWilderness_whenAPlayerBreaksOrPlaces_thenTheOtherHandlersRun() {
        EventStageTesting harness = estatesAndAFeaturePlugin();

        assertFalse(harness.fire(new BlockBreakEvent(block, player)).isCancelled());
        assertFalse(harness.fire(placing()).isCancelled());

        assertEquals(List.of("break act", "break observe", "place act", "place observe"), calls);
    }

    @Test
    void givenPlotSign_whenAPlayerWithoutAdminRightsBreaksIt_thenItIsDeniedAndStaysLinked() {
        plotSign();
        EventStageTesting harness = estatesAndAFeaturePlugin();

        assertTrue(harness.fire(new BlockBreakEvent(block, player)).isCancelled());

        assertEquals(List.of(), calls);
        verify(plots, never()).unlink(any());
    }

    @Test
    void givenPlotSign_whenAnAdminBreaksIt_thenItIsUnlinkedOnlyIfNoOtherPluginDeniedTheBreak() {
        plotSign();
        when(player.hasPermission("vystormestates.admin")).thenReturn(true);
        boolean[] deny = {true};
        EventStageTesting harness = EventStageTesting.detached();
        estates.handleBlockEvents(harness.stages());
        harness.handle(feature, BlockBreakEvent.class, EventStage.ADJUST, event -> event.setCancelled(deny[0]));

        assertTrue(harness.fire(new BlockBreakEvent(block, player)).isCancelled());
        verify(plots, never()).unlink(any());
        verify(estates, never()).save();

        deny[0] = false;
        assertFalse(harness.fire(new BlockBreakEvent(block, player)).isCancelled());
        verify(plots).unlink(new Plot.SignAt("world", 0, 0, 0));
        verify(estates).save();
    }
}
