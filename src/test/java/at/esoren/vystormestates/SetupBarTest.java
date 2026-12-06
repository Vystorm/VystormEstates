package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.dataStorage.methods.DataEncoder;
import Vystorm.vystorm_core.lang.Lang;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The set-up bar stores the real inventory in the player's data and gives it back on every way out. */
class SetupBarTest {
    private EstatesPlugin plugin;
    private DataEncoder encoder;
    private final ItemStack[] original = new ItemStack[41];
    private final Map<NamespacedKey, Object> data = new HashMap<>();
    private Player player;
    private PlayerInventory inventory;

    @BeforeEach void setUp() {
        plugin = mock(EstatesPlugin.class);
        var owner = TestCore.bindOwner(plugin);
        when(owner.namespace()).thenReturn("vystormestates");
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        when(plugin.core()).thenReturn(core);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.lang()).thenReturn(mock(Lang.class));
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        encoder = mock(DataEncoder.class);
        when(core.data().dataEncoder()).thenReturn(encoder);
        when(encoder.encodeInventory(any())).thenReturn("stored-inventory");
        when(encoder.decodeInventory("stored-inventory")).thenReturn(original);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission("vystormestates.admin")).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        inventory = mock(PlayerInventory.class);
        when(inventory.getContents()).thenReturn(new ItemStack[41]);
        when(inventory.getHeldItemSlot()).thenReturn(4);
        when(player.getInventory()).thenReturn(inventory);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(pdc.has(any(NamespacedKey.class), any(PersistentDataType.class))).thenAnswer(call -> data.containsKey(call.<NamespacedKey>getArgument(0)));
        when(pdc.get(any(NamespacedKey.class), any(PersistentDataType.class))).thenAnswer(call -> data.get(call.<NamespacedKey>getArgument(0)));
        when(pdc.getOrDefault(any(NamespacedKey.class), any(PersistentDataType.class), any())).thenAnswer(call -> data.getOrDefault(call.<NamespacedKey>getArgument(0), call.getArgument(2)));
        doAnswer(call -> data.put(call.getArgument(0), call.getArgument(2))).when(pdc).set(any(NamespacedKey.class), any(PersistentDataType.class), any());
        doAnswer(call -> data.remove(call.<NamespacedKey>getArgument(0))).when(pdc).remove(any(NamespacedKey.class));
        when(player.getPersistentDataContainer()).thenReturn(pdc);
    }

    private SetupBar bar() {
        SetupBar bar = spy(new SetupBar(plugin));
        doReturn(null).when(bar).item(any(), any()); // tool items need a running server
        return bar;
    }

    @Test void givenAnAdmin_whenTheBarStarts_thenTheInventoryIsStoredAndTheHotbarHoldsTheTools() {
        SetupBar bar = bar();
        bar.command(player, false);
        assertTrue(bar.active(player));
        assertTrue(bar.ownsInventory(player));
        verify(player).saveData();
        verify(inventory).clear();
        verify(inventory, times(SetupBar.Tool.values().length)).setItem(anyInt(), any());
        assertEquals(9, SetupBar.Tool.values().length, "one hotbar");
        assertNotNull(bar.draft(player));
        assertEquals(Plot.Mode.RENT, bar.draft(player).mode());
    }

    @Test void givenTheBar_whenLeft_thenTheStoredInventoryAndHeldSlotComeBack() {
        SetupBar bar = bar();
        bar.command(player, false);
        bar.command(player, false); // the same command again leaves
        verify(inventory).setContents(original);
        verify(inventory).setHeldItemSlot(4);
        assertFalse(bar.ownsInventory(player));
        assertFalse(bar.active(player));
    }

    @Test void givenAStoredInventoryAfterACrash_whenThePlayerJoins_thenANewBarGivesItBack() {
        bar().command(player, false);
        SetupBar afterRestart = bar();
        assertFalse(afterRestart.active(player));
        afterRestart.restoreSafely(player);
        verify(inventory).setContents(original);
        assertFalse(afterRestart.ownsInventory(player));
    }

    @Test void givenABrokenStoredInventory_whenRestored_thenItStaysStoredForAnAdmin() {
        SetupBar bar = bar();
        bar.command(player, false);
        when(encoder.decodeInventory("stored-inventory")).thenReturn(new ItemStack[3]);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        bar.restoreSafely(player);
        verify(inventory, never()).setContents(any());
        assertTrue(bar.ownsInventory(player), "never thrown away");
    }

    @Test void givenAnItemOnTheCursor_whenTheBarStarts_thenNothingIsStored() {
        ItemStack cursor = mock(ItemStack.class);
        when(cursor.getType()).thenReturn(org.bukkit.Material.STONE);
        when(cursor.getAmount()).thenReturn(1);
        when(player.getItemOnCursor()).thenReturn(cursor);
        SetupBar bar = bar();
        bar.command(player, false);
        assertFalse(bar.active(player));
        assertFalse(bar.ownsInventory(player));
        verify(inventory, never()).clear();
    }

    @Test void givenNoAdminRight_whenTheBarStarts_thenItRefuses() {
        when(player.hasPermission("vystormestates.admin")).thenReturn(false);
        SetupBar bar = bar();
        bar.command(player, false);
        assertFalse(bar.active(player));
        verify(inventory, never()).clear();
    }

    @Test void givenSteps_whenUndone_thenTheDraftGoesBackOneByOne() {
        SetupBar bar = bar();
        bar.command(player, false);
        PlotDraft start = bar.draft(player);
        SetupBar.Session session = new SetupBar.Session(start);
        session.history.push(new SetupBar.Step(start, null));
        session.draft = start.withPrice(10);
        bar.undo(player, session);
        assertSame(start, session.draft);
        bar.undo(player, session);
        assertSame(start, session.draft, "nothing left to undo");
    }

    @Test void givenClicksWhileInTheBar_whenChecked_thenOnlyClicksThatCouldMoveToolsAreBlocked() {
        var top = mock(org.bukkit.inventory.Inventory.class);
        var click = mock(org.bukkit.event.inventory.InventoryClickEvent.class);
        when(click.getInventory()).thenReturn(top);
        when(click.getClickedInventory()).thenReturn(top);
        when(click.getClick()).thenReturn(org.bukkit.event.inventory.ClickType.LEFT);
        when(click.getAction()).thenReturn(org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
        assertFalse(SetupBar.touchesTools(player, click), "a plain click on a menu button");
        when(click.getClick()).thenReturn(org.bukkit.event.inventory.ClickType.SHIFT_LEFT);
        assertTrue(SetupBar.touchesTools(player, click));
        when(click.getClick()).thenReturn(org.bukkit.event.inventory.ClickType.NUMBER_KEY);
        assertTrue(SetupBar.touchesTools(player, click));
        when(click.getClick()).thenReturn(org.bukkit.event.inventory.ClickType.LEFT);
        when(click.getClickedInventory()).thenReturn(inventory);
        assertTrue(SetupBar.touchesTools(player, click), "the builder's own inventory");
    }

    @Test void givenCoreWithHubSuppression_whenTheBarStartsAndEnds_thenTheCompassIsHiddenAndReleasedWithoutTouchingTheSetting() {
        var item = plugin.core().gui().hub().item();
        when(item.suppressed(player)).thenReturn(true);
        SetupBar bar = bar();
        bar.command(player, false);
        verify(item).suppress(plugin.owner(), player);
        verify(plugin.core().settings().prefs(), never()).setBool(any(), any(), eq("hub-item"), anyBoolean());
        bar.command(player, true);
        verify(item).release(plugin.owner(), player);
        assertFalse(bar.ownsInventory(player));
    }
}
