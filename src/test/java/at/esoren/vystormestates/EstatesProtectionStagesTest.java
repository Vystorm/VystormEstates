package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Sign;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The remaining protection handlers of Estates (using blocks and entities, hitting, inventories, explosions) and the
 * plot sign click, called by Vystorm Core's real stage dispatcher together with the handlers of a second plugin: what
 * a plot denies never reaches an ADJUST, ACT or OBSERVE handler, and the plot sign still works on a cancelled click.
 */
class EstatesProtectionStagesTest {
    private final List<String> calls = new ArrayList<>();
    private final Plugin feature = EventStageTesting.plugin("AFeaturePlugin");
    private final Player player = mock(Player.class);
    private final Lang lang = mock(Lang.class);
    private final World world = mock(World.class);
    private EventStageTesting stages;
    private EstatesPlugin estates;
    private Plots plots;
    private Block block;

    @BeforeEach
    void setUp() throws Exception {
        plots = mock(Plots.class);
        estates = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        for (var entry : Map.<String, Object>of("core", TestCore.api(), "plots", plots, "lang", lang, "protectExplosions", true).entrySet()) {
            Field field = EstatesPlugin.class.getDeclaredField(entry.getKey());
            field.setAccessible(true);
            field.set(estates, entry.getValue());
        }
        TestCore.bindOwner(estates);
        doReturn(true).when(estates).isEnabled();
        BugFixTest.field(estates, "closingInventories", new java.util.HashSet<>());
        doNothing().when(estates).onServerThread(any());
        doNothing().when(estates).deny(any());
        doNothing().when(estates).deny(any(), any(), any());
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(world.getName()).thenReturn("world");
        block = block(0);
        when(block.getType()).thenReturn(Material.CHEST);
        when(block.getState(false)).thenReturn(mock(Chest.class));
        stages = EventStageTesting.detached();
    }

    private Block block(int x) {
        Block at = mock(Block.class);
        when(at.getWorld()).thenReturn(world);
        when(at.getX()).thenReturn(x);
        when(at.getState(false)).thenReturn(mock(BlockState.class));
        return at;
    }

    /** Every block with x = 0 lies in a plot of somebody else. */
    private void foreignPlot() {
        Plot plot = mock(Plot.class);
        when(plot.owned()).thenReturn(true);
        when(plot.may(any(), any(), anyLong())).thenReturn(false);
        when(plots.at(anyString(), eq(0), anyInt(), anyInt())).thenReturn(plot);
    }

    /** A second plugin that registers first and sorts first by name: only the stage puts Estates ahead of it. */
    private <E extends Event> void aFeaturePluginHandles(Class<E> type) {
        for (EventStage stage : List.of(EventStage.ADJUST, EventStage.ACT, EventStage.OBSERVE))
            stages.handle(feature, type, stage, event -> calls.add(stage.name()));
        estates.handleSharedEvents(stages.stages());
    }

    private <T extends Entity> T entityInThePlot(Class<T> type) {
        T entity = mock(type);
        Location location = mock(Location.class);
        when(location.getBlock()).thenReturn(block);
        when(entity.getLocation()).thenReturn(location);
        return entity;
    }

    private PlayerInteractEvent rightClick() {
        return new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP, EquipmentSlot.HAND);
    }

    /** Stepping on a block: the one use of a block that is decided without the server's block registry. */
    private PlayerInteractEvent trigger() {
        return new PlayerInteractEvent(player, Action.PHYSICAL, null, block, BlockFace.SELF, null);
    }

    @Test
    void givenForeignPlot_whenAStrangerTriggersABlock_thenNoLaterStageSeesIt() {
        foreignPlot();
        aFeaturePluginHandles(PlayerInteractEvent.class);

        assertTrue(stages.fire(trigger()).isCancelled());

        assertEquals(List.of(), calls);
    }

    @Test
    void givenWilderness_whenAPlayerTriggersABlock_thenTheLaterStagesRun() {
        aFeaturePluginHandles(PlayerInteractEvent.class);

        assertFalse(stages.fire(trigger()).isCancelled());

        assertEquals(List.of("ADJUST", "ACT", "OBSERVE"), calls);
        verify(estates, never()).deny(any());
    }

    @Test
    void givenPlotSign_whenItIsClickedAlthoughAnotherProtectionDeniedTheClick_thenTheSignStillAnswers() {
        foreignPlot();
        when(block.getState(false)).thenReturn(mock(Sign.class));
        when(plots.bySign(any())).thenReturn(new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000));
        aFeaturePluginHandles(PlayerInteractEvent.class);
        PlayerInteractEvent event = rightClick();
        event.setUseInteractedBlock(Event.Result.DENY);

        stages.fire(event);

        assertTrue(event.isCancelled());
        // the sign answered (here: the player lacks the right to take a plot); the plot protection stayed silent
        verify(lang).send(player, "denied");
        verify(estates, never()).deny(any());
        assertEquals(List.of(), calls);
    }

    @Test
    void givenPlotSign_whenItIsClicked_thenTheClickIsConsumedBeforeAnyObserver() {
        when(block.getState(false)).thenReturn(mock(Sign.class));
        when(plots.bySign(any())).thenReturn(new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.RENT, 100, 1000, 10000));
        stages.handle(feature, PlayerInteractEvent.class, EventStage.ADJUST, event -> calls.add("ADJUST"));
        stages.handle(feature, PlayerInteractEvent.class, EventStage.FINISH, event -> calls.add("FINISH"));
        stages.handle(feature, PlayerInteractEvent.class, EventStage.OBSERVE, event -> calls.add("OBSERVE"));
        estates.handleSharedEvents(stages.stages());

        assertTrue(stages.fire(rightClick()).isCancelled());

        assertEquals(List.of("ADJUST"), calls);
        verify(lang).send(player, "denied");
    }

    @Test
    void givenForeignPlot_whenAStrangerHitsAnAnimal_thenNoLaterStageSeesTheHit() {
        foreignPlot();
        aFeaturePluginHandles(EntityDamageEvent.class);
        Cow cow = entityInThePlot(Cow.class);

        EntityDamageByEntityEvent hit = stages.fire(new EntityDamageByEntityEvent(player, cow, EntityDamageEvent.DamageCause.ENTITY_ATTACK, mock(DamageSource.class), 2));
        assertTrue(hit.isCancelled());
        assertEquals(List.of(), calls);
        verify(estates).deny(player);

        // damage without a player behind it and monsters are none of the plot's business
        assertFalse(stages.fire(new EntityDamageEvent(cow, EntityDamageEvent.DamageCause.FALL, mock(DamageSource.class), 2)).isCancelled());
        assertFalse(stages.fire(new EntityDamageByEntityEvent(player, entityInThePlot(Zombie.class), EntityDamageEvent.DamageCause.ENTITY_ATTACK, mock(DamageSource.class), 2)).isCancelled());
        assertEquals(List.of("ADJUST", "ACT", "OBSERVE", "ADJUST", "ACT", "OBSERVE"), calls);
    }

    @Test
    void givenForeignPlot_whenAStrangerUsesOrBreaksAnItemFrame_thenNoLaterStageSeesIt() {
        foreignPlot();
        aFeaturePluginHandles(PlayerInteractEntityEvent.class);
        for (EventStage stage : List.of(EventStage.ADJUST, EventStage.ACT, EventStage.OBSERVE))
            stages.handle(feature, HangingBreakByEntityEvent.class, stage, event -> calls.add("hanging " + stage.name()));
        ItemFrame frame = entityInThePlot(ItemFrame.class);

        assertTrue(stages.fire(new PlayerInteractEntityEvent(player, frame)).isCancelled());
        assertTrue(stages.fire(new HangingBreakByEntityEvent(frame, player)).isCancelled());

        assertEquals(List.of(), calls);
        verify(estates, times(1)).deny(player);
    }

    @Test
    void givenForeignPlot_whenAStrangerClicksInItsOpenChest_thenNoLaterStageSeesTheClick() {
        foreignPlot();
        aFeaturePluginHandles(InventoryClickEvent.class);
        Chest chest = mock(Chest.class);
        when(chest.getBlock()).thenReturn(block);
        Inventory inventory = mock(Inventory.class);
        when(inventory.getHolder()).thenReturn(chest);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(inventory);
        when(view.getPlayer()).thenReturn(player);

        assertTrue(stages.fire(new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL)).isCancelled());
        assertEquals(List.of(), calls);
        verify(estates.lang()).send(player, "container-revoked");

        // a menu of a plugin (any other holder) is none of the plot's business
        when(inventory.getHolder()).thenReturn(mock(org.bukkit.inventory.InventoryHolder.class));
        assertFalse(stages.fire(new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL)).isCancelled());
        assertEquals(List.of("ADJUST", "ACT", "OBSERVE"), calls);
    }

    @Test
    void givenPlot_whenSomethingExplodes_thenLaterStagesGetTheListWithoutThePlotBlocks() {
        foreignPlot();
        Block outside = block(40);
        stages.handle(feature, EntityExplodeEvent.class, EventStage.ADJUST, event -> calls.add("entity explosion, blocks: " + event.blockList().size()));
        stages.handle(feature, BlockExplodeEvent.class, EventStage.OBSERVE, event -> calls.add("block explosion, blocks: " + event.blockList().size()));
        estates.handleSharedEvents(stages.stages());

        EntityExplodeEvent byEntity = stages.fire(new EntityExplodeEvent(mock(Entity.class), new Location(null, 0, 64, 0),
                new ArrayList<>(List.of(block, outside)), 1f, ExplosionResult.DESTROY));
        BlockExplodeEvent byBlock = stages.fire(new BlockExplodeEvent(block(41), mock(BlockState.class), new ArrayList<>(List.of(outside, block)), 1f, ExplosionResult.DESTROY));

        assertEquals(List.of(outside), byEntity.blockList());
        assertEquals(List.of(outside), byBlock.blockList());
        assertEquals(List.of("entity explosion, blocks: 1", "block explosion, blocks: 1"), calls);
    }
}
