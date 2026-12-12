package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.lang.Lang;
import java.util.*;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class QolFlowsTest {
    private final EstatesPlugin plugin = mock(EstatesPlugin.class, CALLS_REAL_METHODS);
    private final Player player = mock(Player.class);
    private final Plot plot = new Plot("shop", "world", 0, 0, 0, 3, 3, 3, Plot.Mode.BUY, 100, 1, 1);
    private final Plots plots = mock(Plots.class);
    private final API core = mock(API.class, RETURNS_DEEP_STUBS);
    private final Lang lang = mock(Lang.class);
    private final ArgumentCaptor<Runnable> yes = ArgumentCaptor.forClass(Runnable.class);

    @BeforeEach void bind() throws Exception {
        BugFixTest.field(plugin, "core", core);
        BugFixTest.field(plugin, "lang", lang);
        BugFixTest.field(plugin, "plots", plots);
        BugFixTest.field(plugin, "alerts", new PlotAlerts());
        BugFixTest.field(plugin, "restoring", new HashMap<>());
        TestCore.bindOwner(plugin);
        when(plots.named("shop")).thenReturn(plot);
        when(player.hasPermission(anyString())).thenReturn(true);
        plot.owner = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(plot.owner);
        doNothing().when(plugin).save();
        doNothing().when(plugin).confirm(eq(player), anyString(), anyString(), yes.capture(), any(Object[].class));
    }

    @Test void transferRejectsSelfAndOnlyClearsAccessAfterConfirmation() {
        var target = mock(OfflinePlayer.class);
        UUID recipient = UUID.randomUUID();
        when(core.compat().platform().getOfflinePlayerIfCached("Alex")).thenReturn(target);
        when(target.getUniqueId()).thenReturn(plot.owner);
        plot.members.add(recipient);
        plugin.ownerAction(player, "transfer", "Alex", "shop");
        verify(lang).send(player, "qol-self");
        assertTrue(yes.getAllValues().isEmpty());
        when(target.getUniqueId()).thenReturn(recipient);
        plugin.ownerAction(player, "transfer", "Alex", "shop");
        assertEquals(player.getUniqueId(), plot.owner);
        assertTrue(plot.members.contains(recipient));
        yes.getValue().run();
        assertEquals(recipient, plot.owner);
        assertTrue(plot.members.isEmpty());
    }

    @Test void removingSomeoneWithoutAccessSaysSoAndAddingTheOwnerIsRefused() {
        var target = mock(OfflinePlayer.class);
        UUID stranger = UUID.randomUUID();
        when(core.compat().platform().getOfflinePlayerIfCached("Alex")).thenReturn(target);
        when(target.getUniqueId()).thenReturn(stranger);
        when(target.getName()).thenReturn("Alex");
        plugin.ownerCommand(player, "remove", new String[]{"remove", "Alex", "shop"});
        verify(lang).send(player, "member-none", "player", "Alex", "name", "shop");
        verify(lang, never()).send(eq(player), eq("member-removed"), any(Object[].class));
        verify(plugin, never()).save();

        when(target.getUniqueId()).thenReturn(plot.owner);
        plugin.ownerCommand(player, "add", new String[]{"add", "Alex", "shop"});
        verify(lang).send(player, "member-owner", "player", "Alex", "name", "shop");
        assertFalse(plot.members.contains(plot.owner));
        verify(plugin, never()).save();
    }

    @Test void destructivePreviewsRejectChangedOwnerAndConsoleActsImmediately() {
        for (String op : List.of("delete", "reset")) {
            plugin.adminCommand(player, op, new String[]{op, "shop"});
            verify(plugin, never()).save();
            plot.owner = UUID.randomUUID();
            yes.getValue().run();
            verify(plugin, never()).save();
        }
        var console = mock(ConsoleCommandSender.class);
        when(console.hasPermission("vystormestates.admin")).thenReturn(true);
        plugin.adminCommand(console, "delete", new String[]{"delete", "shop"});
        verify(plots).remove(plot);
    }

    @Test void memberExitUsesResignThenRefreshesTheOverview() {
        try (var menus = mockStatic(PlotMenu.class)) {
            doNothing().when(plugin).resign(eq(player), any());
            plugin.confirmResign(player, plot);
            verify(plugin, never()).resign(any(), any());
            yes.getValue().run();
            verify(plugin).resign(player, new String[]{"resign", "shop"});
            menus.verify(() -> PlotMenu.overview(plugin, player));
        }
    }

    @Test void biddingUsesTheTypedAmountOnlyAfterConfirmation() {
        var offer = new Auctions.Auction("shop", Long.MAX_VALUE, 10, null, null, 0, 0);
        doReturn(offer).when(plugin).marketAuction(plot);
        doReturn(new org.bukkit.configuration.file.YamlConfiguration()).when(plugin).getConfig();
        doReturn("25").when(plugin).money(25);
        doNothing().when(plugin).auctionBid(eq(player), eq("shop"), anyString());
        when(lang.ref(anyString())).thenAnswer(call -> call.getArgument(0));
        plugin.promptBid(player, plot);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.function.Consumer<String>> input = ArgumentCaptor.forClass(java.util.function.Consumer.class);
        verify(core.dialogs()).prompt(eq(plugin.owner()), eq(player), eq("qol-bid"), eq("panel.price"), eq("10.0"), input.capture(), any(), any());
        input.getValue().accept("25");
        verify(plugin, never()).auctionBid(any(), any(), any());
        yes.getValue().run();
        verify(plugin).auctionBid(player, "shop", "25.0");
        doReturn(null).when(plugin).marketAuction(plot);
        yes.getValue().run();
        verify(plugin, times(1)).auctionBid(any(), any(), any());
    }

    @Test void buyFormOnlyOffersRentalTermsForRent() {
        var request = ArgumentCaptor.forClass(DialogRequest.class);
        when(lang.component(eq(player), anyString(), any(Object[].class))).thenReturn(net.kyori.adventure.text.Component.text("field"));
        doReturn(new org.bukkit.configuration.file.YamlConfiguration()).when(plugin).getConfig();
        plugin.createForm(player);
        verify(core.dialogs()).open(eq(plugin.owner()), eq(player), request.capture());
        var modes = request.getValue().buttons();
        modes.get(3).action().accept(player, null);
        verify(core.dialogs(), times(2)).open(eq(plugin.owner()), eq(player), request.capture());
        assertEquals(List.of("name", "price", "height"), request.getValue().inputs().stream().map(input -> input.key()).toList());
        modes.get(2).action().accept(player, null);
        verify(core.dialogs(), times(3)).open(eq(plugin.owner()), eq(player), request.capture());
        assertEquals(List.of("name", "price", "period", "ahead", "height"), request.getValue().inputs().stream().map(input -> input.key()).toList());
    }
}
