package at.esoren.vystormestates;

import static at.esoren.vystormestates.BugFixTest.call;
import static at.esoren.vystormestates.BugFixTest.field;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Wishes from GriefPrevention/HuskClaims users (1.25.0): leaks through hoppers, mobs, rods and blasts; inactive owners given back. */
class EstatesWishesTest {
    @TempDir Path folder;

    private final World world = mock(World.class);

    { when(world.getName()).thenReturn("world"); }

    private Plot owned() {
        Plot plot = new Plot("shop", "world", 0, 0, 0, 9, 9, 9, Plot.Mode.BUY, 100, 1000, 10000);
        plot.owner = UUID.randomUUID();
        plot.ownerName = "Owner";
        return plot;
    }

    private EstatesPlugin plugin(Plot plot) throws Exception {
        Plots plots = new Plots(folder.resolve("estates.yml").toFile(), Logger.getAnonymousLogger(), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        plots.add(plot);
        EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
        field(plugin, "plots", plots);
        field(plugin, "lang", mock(Lang.class));
        field(plugin, "core", TestCore.api());
        field(plugin, "regionCache", new HashMap<>());
        field(plugin, "restores", new java.util.concurrent.ConcurrentLinkedDeque<>());
        field(plugin, "restoring", new HashMap<>());
        field(plugin, "protectUnowned", true);
        field(plugin, "protectExplosions", true);
        field(plugin, "protectHoppers", true);
        field(plugin, "protectMobGrief", true);
        field(plugin, "dateFormat", "yyyy-MM-dd");
        doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        doReturn(new YamlConfiguration()).when(plugin).getConfig();
        return plugin;
    }

    private Location at(int x, int y, int z) { return new Location(world, x, y, z); }

    private Block block(int x, int y, int z) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getLocation()).thenReturn(at(x, y, z));
        return block;
    }

    private Inventory inventory(Location location) {
        Inventory inventory = mock(Inventory.class);
        when(inventory.getLocation()).thenReturn(location);
        return inventory;
    }

    /** A hopper (or hopper minecart) at {@code to} pulling from the container at {@code from}. */
    private InventoryMoveItemEvent pull(Location from, Location to) {
        Inventory destination = inventory(to);
        return new InventoryMoveItemEvent(inventory(from), item(), destination, false);
    }

    private static org.bukkit.inventory.ItemStack item() { return mock(org.bukkit.inventory.ItemStack.class); }

    private <T extends Entity> T entity(Class<T> type, Location location) {
        T entity = mock(type);
        when(entity.getLocation()).thenReturn(location);
        when(entity.getWorld()).thenReturn(world);
        return entity;
    }

    @Test void hoppersOutsideCannotEmptyAPlotButMayFillIt() throws Exception {
        EstatesPlugin plugin = plugin(owned());
        var stolen = pull(at(5, 1, 0), at(5, 0, -1));
        plugin.onItemMove(stolen);
        assertTrue(stolen.isCancelled(), "chest inside, hopper outside");
        var inside = pull(at(5, 1, 0), at(5, 0, 0));
        plugin.onItemMove(inside);
        assertFalse(inside.isCancelled(), "both inside the plot");
        var filling = pull(at(5, 1, -1), at(5, 0, 0));
        plugin.onItemMove(filling);
        assertFalse(filling.isCancelled(), "items pushed into the plot");
        var minecart = pull(at(5, 1, 0), null);
        plugin.onItemMove(minecart);
        assertTrue(minecart.isCancelled(), "nowhere is outside");
        Inventory ownHopper = inventory(at(5, 1, 0));
        var pushedOut = new InventoryMoveItemEvent(ownHopper, item(), inventory(at(5, 1, -1)), true);
        plugin.onItemMove(pushedOut);
        assertFalse(pushedOut.isCancelled(), "the owner's hopper inside may push items out");
        field(plugin, "protectHoppers", false);
        var off = pull(at(5, 1, 0), at(5, 0, -1));
        plugin.onItemMove(off);
        assertFalse(off.isCancelled(), "switch off");
    }

    @Test void griefingMobsChangeNothingInsideButSheepStillEat() throws Exception {
        EstatesPlugin plugin = plugin(owned());
        Block inside = block(3, 1, 3), outside = block(30, 1, 3);
        var enderman = new EntityChangeBlockEvent(entity(Enderman.class, at(3, 1, 3)), inside, mock(org.bukkit.block.data.BlockData.class));
        plugin.onEntityChangeBlock(enderman);
        assertTrue(enderman.isCancelled());
        var wither = new EntityChangeBlockEvent(entity(Wither.class, at(30, 1, 3)), outside, mock(org.bukkit.block.data.BlockData.class));
        plugin.onEntityChangeBlock(wither);
        assertFalse(wither.isCancelled(), "outside plots");
        var sheep = new EntityChangeBlockEvent(entity(Sheep.class, at(3, 1, 3)), inside, mock(org.bukkit.block.data.BlockData.class));
        plugin.onEntityChangeBlock(sheep);
        assertFalse(sheep.isCancelled(), "vanilla animals keep eating grass");
        Player stranger = mock(Player.class);
        when(stranger.getUniqueId()).thenReturn(UUID.randomUUID());
        Arrow arrow = entity(Arrow.class, at(3, 1, 3));
        when(arrow.getShooter()).thenReturn(stranger);
        var pot = new EntityChangeBlockEvent(arrow, inside, mock(org.bukkit.block.data.BlockData.class));
        plugin.onEntityChangeBlock(pot);
        assertTrue(pot.isCancelled(), "a stranger's arrow breaks no decorated pot");
    }

    @Test void fishingRodsAndBlastsLeaveStandsAndAnimalsInside() throws Exception {
        EstatesPlugin plugin = plugin(owned());
        Player stranger = mock(Player.class);
        when(stranger.getUniqueId()).thenReturn(UUID.randomUUID());
        Cow cow = entity(Cow.class, at(3, 1, 3));
        Block cowBlock = block(3, 1, 3);
        when(cow.getLocation()).thenReturn(mock(Location.class));
        when(cow.getLocation().getBlock()).thenReturn(cowBlock);
        doNothing().when(plugin).deny(any(Player.class));
        var pull = new PlayerFishEvent(stranger, cow, mock(FishHook.class), PlayerFishEvent.State.CAUGHT_ENTITY);
        plugin.onFish(pull);
        assertTrue(pull.isCancelled());

        ArmorStand stand = entity(ArmorStand.class, at(3, 1, 3));
        EntityDamageEvent blast = mock(EntityDamageEvent.class);
        when(blast.getEntity()).thenReturn(stand);
        when(blast.getCause()).thenReturn(EntityDamageEvent.DamageCause.BLOCK_EXPLOSION);
        plugin.onBlastDamage(blast);
        verify(blast).setCancelled(true);
        ItemFrame frame = entity(ItemFrame.class, at(3, 1, 3));
        var bed = new HangingBreakEvent(frame, HangingBreakEvent.RemoveCause.EXPLOSION);
        plugin.onHangingBlast(bed);
        assertTrue(bed.isCancelled());
        ItemFrame far = entity(ItemFrame.class, at(30, 1, 3));
        var outside = new HangingBreakEvent(far, HangingBreakEvent.RemoveCause.EXPLOSION);
        plugin.onHangingBlast(outside);
        assertFalse(outside.isCancelled());
    }

    @Test void inactiveOwnersPlotIsRememberedAndCanBeGivenBack() throws Exception {
        Plot plot = owned();
        UUID owner = plot.owner, member = UUID.randomUUID();
        plot.members.add(member);
        EstatesPlugin plugin = plugin(plot);
        var core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        field(plugin, "core", core);
        var coreOwner = TestCore.bindOwner(plugin);
        when(core.message().inbox().send(eq(coreOwner), any(UUID.class), anyString(), any(Object[].class))).thenReturn(true);
        OfflinePlayer away = mock(OfflinePlayer.class);
        when(away.getLastPlayed()).thenReturn(1L);
        field(plugin, "freeInactiveAfter", 1000L);
        doNothing().when(plugin).announceAvailable(any(), anyDouble(), anyBoolean(), any());
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenReturn(away);
            assertTrue(plugin.freesAt(plot) > 0, "admin menu shows when it is freed");
            call(plugin, "tick", new Class<?>[0]);
            plot.inactivityWarning = 1;
            call(plugin, "tick", new Class<?>[0]);
        }
        assertNull(plot.owner);
        assertTrue(plot.mayGiveBack());
        assertEquals(owner, plot.formerOwner);

        YamlConfiguration saved = new YamlConfiguration();
        plot.write(saved.createSection("shop"));
        Plot loaded = Plot.read("shop", saved.getConfigurationSection("shop"));
        assertEquals(owner, loaded.formerOwner);
        assertEquals(Set.of(member), loaded.formerMembers);
        assertTrue(loaded.freedAt > 0);

        Player admin = mock(Player.class);
        when(admin.hasPermission("vystormestates.admin")).thenReturn(true);
        when(admin.getName()).thenReturn("Admin");
        doNothing().when(plugin).plotChanged(any());
        assertTrue(plugin.giveBack(admin, plot));
        assertEquals(owner, plot.owner);
        assertEquals(Set.of(member), plot.members);
        assertFalse(plot.mayGiveBack());
        assertFalse(plugin.giveBack(admin, plot), "only once");
    }

    @Test void somebodyElseTakingThePlotDropsTheBackup() {
        Plot plot = owned();
        UUID first = plot.owner;
        plot.freeForInactivity(5);
        assertEquals(first, plot.formerOwner);
        plot.owner = UUID.randomUUID();
        assertFalse(plot.mayGiveBack());
        YamlConfiguration saved = new YamlConfiguration();
        plot.write(saved.createSection("shop"));
        assertNull(saved.getString("shop.former-owner"));
    }
}
