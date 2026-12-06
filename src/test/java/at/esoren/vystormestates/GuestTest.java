package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GuestTest {
    @TempDir File directory;

    private Plot plot() {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
        plot.owner = UUID.randomUUID();
        plot.ownerName = "Owner";
        return plot;
    }

    @Test
    void accessExpiresAtTheDeadlineWithoutWaitingForCleanup() {
        Plot plot = plot();
        UUID guest = UUID.randomUUID();
        assertTrue(plot.grantGuest(guest, 1000, 500, 1000, 1));
        assertTrue(plot.mayBuild(guest, 1499));
        assertFalse(plot.mayBuild(guest, 1500));
        assertFalse(plot.mayBuild(guest, 1501));
        assertFalse(PlotMenu.manages(plot, guest, false));
        assertFalse(plot.members.contains(guest));
        assertTrue(plot.expireGuests(1500));
        assertFalse(plot.expireGuests(1500));
    }

    @Test
    void limitAllowsRenewalsAndReusesExpiredSlots() {
        Plot plot = plot();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        assertTrue(plot.grantGuest(first, 1000, 100, 1000, 1));
        assertFalse(plot.grantGuest(second, 1000, 100, 1000, 1));
        assertTrue(plot.grantGuest(first, 1050, 200, 1000, 1));
        assertEquals(1250L, plot.guests.get(first));
        assertTrue(plot.grantGuest(second, 1250, 100, 1000, 1));
        assertFalse(plot.guests.containsKey(first));
        assertFalse(plot.grantGuest(first, 1250, 100, 1000, 0));
    }

    @Test
    void rejectsInvalidDurationsOwnerMembersAndUnownedPlots() {
        Plot plot = plot();
        UUID guest = UUID.randomUUID();
        assertFalse(plot.grantGuest(guest, 1000, 0, 100, 1));
        assertFalse(plot.grantGuest(guest, 1000, -1, 100, 1));
        assertFalse(plot.grantGuest(guest, 1000, 101, 100, 1));
        assertFalse(plot.grantGuest(guest, Long.MAX_VALUE, 1, 100, 1));
        assertFalse(plot.grantGuest(plot.owner, 1000, 100, 100, 1));
        plot.members.add(guest);
        assertFalse(plot.grantGuest(guest, 1000, 100, 100, 1));
        plot.members.clear();
        plot.owner = null;
        assertFalse(plot.grantGuest(guest, 1000, 100, 100, 1));
        plot.guests.put(guest, 2000L);
        assertFalse(plot.mayBuild(guest, 1000));
    }

    @Test
    void deadlinesSurviveDiskRoundTripAndTimeOffline() throws Exception {
        Plots plots = new Plots(new File(directory, "estates.yml"), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        Plot plot = plot();
        UUID guest = UUID.randomUUID();
        plot.grantGuest(guest, 1000, 500, 1000, 1);
        plots.add(plot);
        plots.save();
        plots.load();
        Plot loaded = plots.named("shop");
        assertEquals(Map.of(guest, 1500L), loaded.guests);
        assertTrue(loaded.mayBuild(guest, 1499));
        assertFalse(loaded.mayBuild(guest, 1500));
    }

    @Test
    void oldFilesAndMalformedGuestEntriesLoadSafely() {
        Plot plot = plot();
        YamlConfiguration yaml = new YamlConfiguration();
        plot.write(yaml);
        assertTrue(Plot.read("shop", yaml).guests.isEmpty());
        UUID guest = UUID.randomUUID();
        yaml.set("guests.invalid", 2000);
        yaml.set("guests." + guest, "wrong");
        assertTrue(Plot.read("shop", yaml).guests.isEmpty());
        yaml.set("guests." + guest, 2000);
        yaml.set("owner", null);
        assertTrue(Plot.read("shop", yaml).guests.isEmpty());
    }

    @Test
    void ownershipChangesAndFreeingClearGuestRights() {
        Plot plot = plot();
        UUID guest = UUID.randomUUID();
        plot.grantGuest(guest, 1000, 100, 100, 1);
        plot.handOver(UUID.randomUUID(), "Buyer");
        assertTrue(plot.guests.isEmpty());
        plot.grantGuest(guest, 1000, 100, 100, 1);
        plot.clearOwner();
        assertTrue(plot.guests.isEmpty());
    }

    @Test
    void durationOverflowCannotBypassTheLimit() {
        for (String value : new String[]{"18446744073709551617s", "9223372036854775807d", "9223372036854775s999s", "0s", "-1h"})
            assertThrows(IllegalArgumentException.class, () -> Durations.parse(value), value);
        assertEquals(5_400_000, Durations.parse("1h30m"));
    }

    private EstatesPlugin plugin(Plots plots, Lang lang) throws Exception {
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(plugin).getLogger();
        for (var entry : Map.<String, Object>of("core", TestCore.api(), "plots", plots, "lang", lang, "guestMaxDuration", 86_400_000L,
                "guestLimit", 1, "dateFormat", "yyyy-MM-dd HH:mm").entrySet()) {
            Field field = EstatesPlugin.class.getDeclaredField(entry.getKey());
            field.setAccessible(true);
            field.set(plugin, entry.getValue());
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
    void commandGrantsListsAndRevokesPersistedAccess() throws Exception {
        Plot plot = plot();
        Plots plots = new Plots(new File(directory, "estates.yml"), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.add(plot);
        Lang lang = mock(Lang.class);
        EstatesPlugin plugin = plugin(plots, lang);
        Player owner = player(plot.owner);
        OfflinePlayer guest = mock(OfflinePlayer.class);
        UUID id = UUID.randomUUID();
        when(guest.getUniqueId()).thenReturn(id);
        when(guest.getName()).thenReturn("Guest");
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Guest")).thenReturn(guest);
            bukkit.when(() -> Bukkit.getOfflinePlayer(id)).thenReturn(guest);
            plugin.guest(owner, new String[]{"guest", "Guest", "1h", "shop"});
            assertTrue(plot.mayBuild(id));
            plugin.guestList(owner, new String[]{"guests", "shop"});
            verify(lang).send(owner, "guests-header", "name", "shop", "count", "1");
            plots.load();
            assertTrue(plots.named("shop").mayBuild(id));
            plugin.guest(owner, new String[]{"guest", "Guest", "off", "shop"});
            plots.load();
            assertFalse(plots.named("shop").mayBuild(id));
            verify(lang).send(owner, "guest-removed", "name", "shop", "player", "Guest");
        }
    }

    @Test
    void shorteningAnActiveGuestRequiresTheCurrentDeadlineAndConfirmation() throws Exception {
        Plot plot = plot();
        UUID guest = UUID.randomUUID();
        long old = System.currentTimeMillis() + 72_000_000L;
        plot.guests.put(guest, old);
        Plots plots = new Plots(new File(directory, "estates.yml"), Logger.getAnonymousLogger(),
                Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.add(plot);
        EstatesPlugin plugin = plugin(plots, mock(Lang.class));
        Player owner = player(plot.owner);
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(plugin).onServerThread(any());
        var yes = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        doNothing().when(plugin).confirm(eq(owner), anyString(), eq("guest-shorten"), yes.capture(), any(Object[].class));
        plugin.guestChange(owner, plot, guest, "Guest", "1h");
        assertEquals(old, plot.guests.get(guest));
        plot.guests.put(guest, old + 1);
        yes.getValue().run();
        assertEquals(old + 1, plot.guests.get(guest));
        plugin.guestChange(owner, plot, guest, "Guest", "1h");
        try (var bukkit = mockStatic(Bukkit.class)) { yes.getValue().run(); }
        assertTrue(plot.guests.get(guest) < old);
    }

    @Test
    void unauthorizedAndInvalidCommandsDoNotSave() throws Exception {
        Plot plot = plot();
        Plots plots = mock(Plots.class);
        when(plots.named("shop")).thenReturn(plot);
        Lang lang = mock(Lang.class);
        EstatesPlugin plugin = plugin(plots, lang);
        Player stranger = player(UUID.randomUUID());
        plugin.guest(stranger, new String[]{"guest", "Guest", "1h", "shop"});
        plugin.guestList(stranger, new String[]{"guests", "shop"});
        verify(lang, times(2)).send(stranger, "not-owner");
        when(stranger.hasPermission("vystormestates.use")).thenReturn(false);
        plugin.guest(stranger, new String[]{"guest", "Guest", "1h", "shop"});
        verify(lang).send(stranger, "denied");
        Player owner = player(plot.owner);
        OfflinePlayer guest = mock(OfflinePlayer.class);
        when(guest.getUniqueId()).thenReturn(UUID.randomUUID());
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Guest")).thenReturn(guest);
            for (String duration : new String[]{"2d", "nonsense", "18446744073709551617s"})
                plugin.guest(owner, new String[]{"guest", "Guest", duration, "shop"});
            verify(lang, times(3)).send(owner, "guest-duration", "max", "1d");
        }
        verify(plots, never()).save();
        assertTrue(plot.guests.isEmpty());
    }

    @Test
    void openContainersRejectClicksAndDragsAfterExpiryButKeepBypassAndPluginMenus() throws Exception {
        Plot plot = plot();
        Plots plots = new Plots(new File(directory, "estates.yml"), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.add(plot);
        EstatesPlugin plugin = plugin(plots, mock(Lang.class));
        UUID id = UUID.randomUUID();
        Player guest = player(id);
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(world.getName()).thenReturn("world");
        org.bukkit.block.Block block = mock(org.bukkit.block.Block.class);
        when(block.getWorld()).thenReturn(world);
        org.bukkit.block.Chest chest = mock(org.bukkit.block.Chest.class);
        when(chest.getBlock()).thenReturn(block);
        org.bukkit.inventory.Inventory inventory = mock(org.bukkit.inventory.Inventory.class);
        when(inventory.getHolder()).thenReturn(chest);
        var click = mock(org.bukkit.event.inventory.InventoryClickEvent.class);
        when(click.getWhoClicked()).thenReturn(guest);
        when(click.getInventory()).thenReturn(inventory);
        var drag = mock(org.bukkit.event.inventory.InventoryDragEvent.class);
        when(drag.getWhoClicked()).thenReturn(guest);
        when(drag.getInventory()).thenReturn(inventory);
        TestCore.bindOwner(plugin);
        doReturn(true).when(plugin).isEnabled();
        var stages = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.detached();
        plugin.handleSharedEvents(stages.stages());
        plot.grantGuest(id, System.currentTimeMillis(), 60_000, 60_000, 1);
        stages.fire(click);
        stages.fire(drag);
        verify(click, never()).setCancelled(true);
        verify(drag, never()).setCancelled(true);
        plot.guests.put(id, 1L);
        stages.fire(click);
        stages.fire(drag);
        verify(click).setCancelled(true);
        verify(drag).setCancelled(true);
        clearInvocations(click, drag);
        when(guest.hasPermission("vystormestates.bypass")).thenReturn(true);
        stages.fire(click);
        verify(click, never()).setCancelled(true);
        when(guest.hasPermission("vystormestates.bypass")).thenReturn(false);
        when(inventory.getHolder()).thenReturn(mock(org.bukkit.inventory.InventoryHolder.class));
        stages.fire(click);
        stages.fire(drag);
        verify(click, never()).setCancelled(true);
        verify(drag, never()).setCancelled(true);
    }
}
