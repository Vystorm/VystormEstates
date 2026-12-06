package at.esoren.vystormestates;

import java.nio.file.Path;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiteStartupTest {
    @TempDir Path folder;

    @Test void noCoreOnEnable() throws Exception {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("Vystorm.vystorm_core.CoreApi"));
        EstatesBootstrap main = mock(EstatesBootstrap.class, CALLS_REAL_METHODS);
        Server server = mock(Server.class);
        PluginManager plugins = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(plugins);
        doReturn(server).when(main).getServer();
        doReturn(folder.toFile()).when(main).getDataFolder();
        doReturn(Logger.getAnonymousLogger()).when(main).getLogger();
        main.onEnable();
        var listener = ArgumentCaptor.forClass(LiteMode.class);
        verify(plugins).registerEvents(listener.capture(), same(main));
        Player player = mock(Player.class);
        PlayerJoinEvent join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(player);
        listener.getValue().join(join);
        verify(player, never()).sendMessage(anyString());
        when(player.isOp()).thenReturn(true);
        listener.getValue().join(join);
        verify(player).sendMessage(LiteMode.NOTICE);
        main.onDisable();
    }

    @Test void adminCanReplaceTheSignForAnExistingPlotAfterRestart() throws Exception {
        var path = folder.resolve("estates.yml");
        Plot plot = new Plot("shop", "world", -16, -64, 0, -1, 319, 15, Plot.Mode.BUY, 0, 86400000, 86400000);
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        plot.write(yaml.createSection("plots.shop"));
        yaml.save(path.toFile());
        EstatesBootstrap main = mock(EstatesBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var plugins = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(plugins);
        doReturn(server).when(main).getServer();
        doReturn(folder.toFile()).when(main).getDataFolder();
        doReturn(Logger.getAnonymousLogger()).when(main).getLogger();
        main.onEnable();
        var listener = ArgumentCaptor.forClass(LiteMode.class);
        verify(plugins).registerEvents(listener.capture(), same(main));
        var event = mock(org.bukkit.event.block.SignChangeEvent.class);
        var block = mock(org.bukkit.block.Block.class);
        var world = mock(org.bukkit.World.class);
        var player = mock(Player.class);
        when(world.getName()).thenReturn("world");
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(-10);
        when(event.getPlayer()).thenReturn(player);
        when(event.getBlock()).thenReturn(block);
        when(event.getLine(0)).thenReturn("[estate]");
        when(event.getLine(1)).thenReturn("shop");
        when(event.getLine(2)).thenReturn("");
        when(player.hasPermission("vystormestates.admin")).thenReturn(true);
        listener.getValue().sign(event);
        var saved = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(path.toFile());
        assertEquals(java.util.List.of("world;-10;0;0"), saved.getStringList("plots.shop.signs"));
        assertEquals(-16, saved.getIntegerList("plots.shop.min").getFirst());
    }

    @Test void signSaleSurvivesRestartWithoutCore() {
        var main = mock(EstatesBootstrap.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        doReturn(server).when(main).getServer();
        doReturn(folder.toFile()).when(main).getDataFolder();
        doReturn(Logger.getAnonymousLogger()).when(main).getLogger();
        var world = mock(org.bukkit.World.class);
        when(world.getName()).thenReturn("world");
        when(world.getMaxHeight()).thenReturn(320);
        var block = mock(org.bukkit.block.Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getState()).thenReturn(mock(org.bukkit.block.Sign.class));
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        when(player.getName()).thenReturn("Buyer");
        when(player.hasPermission("vystormestates.use")).thenReturn(true);
        var admin = mock(Player.class);
        when(admin.hasPermission("vystormestates.admin")).thenReturn(true);
        var sign = mock(org.bukkit.event.block.SignChangeEvent.class);
        when(sign.getLine(0)).thenReturn("[estate]");
        when(sign.getLine(1)).thenReturn("Shop");
        when(sign.getLine(2)).thenReturn("buy");
        when(sign.getBlock()).thenReturn(block);
        when(sign.getPlayer()).thenReturn(admin);
        main.onEnable();
        var listener = ArgumentCaptor.forClass(LiteMode.class);
        verify(manager).registerEvents(listener.capture(), same(main));
        listener.getValue().sign(sign);
        var click = mock(org.bukkit.event.player.PlayerInteractEvent.class);
        when(click.getAction()).thenReturn(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK);
        when(click.getHand()).thenReturn(org.bukkit.inventory.EquipmentSlot.HAND);
        when(click.getClickedBlock()).thenReturn(block);
        when(click.getPlayer()).thenReturn(player);
        listener.getValue().interact(click);
        verify(player).sendMessage("You own Shop.");
        main.onDisable();
        clearInvocations(manager);
        main.onEnable();
        verify(manager).registerEvents(listener.capture(), same(main));
        listener.getValue().interact(click);
        verify(player).sendMessage("This plot belongs to Buyer.");
        var broken = mock(org.bukkit.event.block.BlockBreakEvent.class);
        when(broken.getPlayer()).thenReturn(admin);
        when(broken.getBlock()).thenReturn(block);
        listener.getValue().forgetBrokenSign(broken);
        var saved = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(folder.resolve("estates.yml").toFile());
        assertTrue(saved.getStringList("plots.Shop.signs").isEmpty());
        assertEquals(player.getUniqueId().toString(), saved.getString("plots.Shop.owner"));
        main.onDisable();
    }

    @Test void versionGate() {
        assertFalse(EstatesBootstrap.supported("0.64.99"));
        assertFalse(EstatesBootstrap.supported("unknown"));
        assertTrue(EstatesBootstrap.supported("0.65.0"));
        assertTrue(EstatesBootstrap.supported("0.79.0"));
        assertTrue(EstatesBootstrap.supported("1.0.0"));
    }
}
