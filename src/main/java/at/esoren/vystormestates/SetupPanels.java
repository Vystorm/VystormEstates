package at.esoren.vystormestates;

import at.esoren.vystormestates.SetupMenus.Stat;
import at.esoren.vystormestates.SetupMenus.Settings;
import at.esoren.vystormestates.SetupMenus.HubRow;
import at.esoren.vystormestates.SetupMenus.Hub;
import at.esoren.vystormestates.SetupMenus.AdminRow;
import at.esoren.vystormestates.SetupMenus.Admin;
import at.esoren.vystormestates.SetupMenus.ProposalRow;
import at.esoren.vystormestates.SetupMenus.Proposals;

import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** The setup screens as Core panels: plot settings, the hub, the admin overview and proposals, built from plain data. Server thread only. */
final class SetupPanels {
    private SetupPanels() {}

    static Panel settingsPanel(PanelContext ctx, Settings s, PlotPanel.Actions actions) {
        Ui.Kv kv = Ui.kv().id("settings-stats");
        for (Stat stat : s.stats()) kv.row(stat.label(), stat.value());
        Ui.Section terms = Ui.section(ctx.text("setup.menu-section-terms"));
        terms.child(Ui.row().gap(4).wrap().children(
                PlotPanel.button(ctx, "price", "setup.btn-price", Material.GOLD_INGOT, actions, true),
                PlotPanel.button(ctx, "mode", "setup.btn-mode", Material.CLOCK, actions, false).disabled(s.owned()),
                PlotPanel.button(ctx, "terms", "setup.btn-terms", Material.CLOCK, actions, true).disabled(s.owned() || !s.rent())));
        Ui.Section owner = Ui.section(ctx.text("setup.menu-section-owner"));
        Ui.Box ownerButtons = Ui.row().gap(4).wrap().child(PlotPanel.button(ctx, "owner", "setup.btn-owner", Material.NAME_TAG, actions, true));
        if (s.giveBack()) ownerButtons.child(PlotPanel.button(ctx, "giveback", "setup.btn-give-back", Material.TOTEM_OF_UNDYING, actions, true).primary());
        if (s.owned()) {
            ownerButtons.child(PlotPanel.button(ctx, "free", "setup.btn-free", Material.BARRIER, actions, true).danger());
            if (s.members()) ownerButtons.child(PlotPanel.button(ctx, "members", "setup.btn-members", Material.PLAYER_HEAD, actions, true));
        }
        owner.child(ownerButtons);
        Ui.Section flags = Ui.section(ctx.text("setup.menu-section-flags"));
        if (s.owned() && s.rent() && s.renewOn())
            flags.child(Ui.toggle("renew", ctx.text("setup.btn-renew")).value(s.renew()).onChange((a, on) -> PlotPanel.change(a, actions, "renew", on)));
        Ui.Box flagButtons = Ui.row().gap(4).wrap();
        if (s.greeting()) flagButtons.child(PlotPanel.button(ctx, "greeting", "setup.btn-greeting", Material.PAPER, actions, false));
        if (s.offered()) flagButtons.child(PlotPanel.button(ctx, "withdraw", "setup.btn-resale", Material.GOLD_NUGGET, actions, false));
        if (s.border()) flagButtons.child(PlotPanel.button(ctx, "border", "plot-show", Material.GLOWSTONE_DUST, actions, true));
        if (s.teleport()) flagButtons.child(PlotPanel.button(ctx, "teleport", "plot-teleport", Material.ENDER_PEARL, actions, true));
        flagButtons.child(PlotPanel.button(ctx, "delete", "setup.btn-delete", Material.LAVA_BUCKET, actions, true).danger());
        flags.child(flagButtons);
        return Panel.page(ctx.text("setup.menu-title", "name", s.name())).icon(Ui.item(Material.OAK_SIGN)).size(Panel.Size.LARGE)
                .child(Ui.col().gap(6).scrollY(200).children(kv, terms, owner, flags)); // Core's own Back leads to the admin list
    }

    static Panel hubPanel(PanelContext ctx, Hub data, PlotPanel.Actions actions) {
        Ui.ListView list = Ui.list("hub-list").empty(ctx.text("setup.hub-none", "radius", data.radius())).selected(data.selected())
                .items(data.rows(), r -> Ui.listItem(r.key(), r.name()).icon(Ui.item(SetupMenus.icon(r.state()))).subtitle(r.line()))
                .onSelect((a, id) -> PlotPanel.change(a, actions, "select", id));
        list.grow(3);
        Ui.Box body = Ui.row().gap(8);
        if (data.map() != null) HubMap.attach(body, data.map());
        body.child(list);
        HubRow chosen = data.rows().stream().filter(r -> r.key().equals(data.selected())).findFirst().orElse(null);
        Panel panel = Panel.page(ctx.text("setup.hub-title")).subtitle(ctx.text("setup.hub-sub", "radius", data.radius()))
                .icon(Ui.item(Material.FILLED_MAP)).size(Panel.Size.LARGE).child(body);
        if (data.teleport()) panel.footer(PlotPanel.button(ctx, "teleport", "setup.hub-teleport", Material.ENDER_PEARL, actions, true).primary().disabled(chosen == null));
        if (data.market()) panel.footer(PlotPanel.button(ctx, "offer", "setup.hub-offer", Material.EMERALD, actions, true).disabled(chosen == null || !chosen.offer()));
        if (data.mine()) panel.footer(PlotPanel.button(ctx, "mine", "setup.hub-my", Material.OAK_DOOR, actions, true));
        if (data.market()) panel.footer(PlotPanel.button(ctx, "market", "plots-market", Material.MAP, actions, true));
        return panel;
    }

    static Panel adminPanel(PanelContext ctx, Admin data, PlotPanel.Actions actions) {
        Ui.ListView list = Ui.list("admin-list").empty(ctx.text("setup.admin-none")).selected(data.selected())
                .items(data.rows(), r -> Ui.listItem(r.key(), r.name()).icon(Ui.item(SetupMenus.icon(r.state()))).subtitle(r.line()))
                .onSelect((a, id) -> PlotPanel.change(a, actions, "select", id));
        list.grow(2);
        Ui.Box right = Ui.col().gap(6);
        right.grow(3);
        if (data.stats().isEmpty()) right.child(Ui.text(ctx.text("setup.admin-none")));
        else {
            Ui.Kv kv = Ui.kv().id("admin-stats");
            for (Stat stat : data.stats()) kv.row(stat.label(), stat.value());
            right.child(kv).child(Ui.row().gap(4).wrap().children(
                    PlotPanel.button(ctx, "settings", "setup.admin-settings", Material.COMPARATOR, actions, true).primary(),
                    PlotPanel.button(ctx, "teleport", "plot-teleport", Material.ENDER_PEARL, actions, true),
                    PlotPanel.button(ctx, "border", "plot-show", Material.GLOWSTONE_DUST, actions, true)));
        }
        return Panel.page(ctx.text("setup.admin-title")).subtitle(ctx.text("setup.admin-sub", "count", data.count()))
                .icon(Ui.item(Material.COMMAND_BLOCK)).size(Panel.Size.LARGE).child(Ui.row().gap(8).children(list, right))
                .footer(PlotPanel.page(ctx, "admin-prev", data.page() - 1, data.pages(), "page", actions),
                        PlotPanel.page(ctx, "admin-next", data.page() + 1, data.pages(), "page", actions),
                        PlotPanel.button(ctx, "createbar", "setup.admin-createbar", Material.LIME_DYE, actions, true),
                        PlotPanel.button(ctx, "auto", "setup.admin-auto", Material.GRASS_BLOCK, actions, true),
                        PlotPanel.button(ctx, "detect", "setup.admin-detect", Material.SPYGLASS, actions, true));
    }

    static Panel proposalsPanel(PanelContext ctx, Proposals data, PlotPanel.Actions actions) {
        Ui.ListView list = Ui.list("proposal-list").empty(ctx.text("setup.detect-none")).selected(data.selected())
                .items(data.rows(), r -> Ui.listItem(r.key(), r.title()).icon(Ui.item(Material.GRASS_BLOCK)).subtitle(r.line()))
                .onSelect((a, id) -> PlotPanel.change(a, actions, "select", id));
        Panel page = Panel.page(ctx.text("setup.detect-title")).subtitle(ctx.text("setup.detect-sub", "count", data.rows().size()))
                .icon(Ui.item(Material.SPYGLASS)).size(Panel.Size.LARGE);
        if (data.selected() == null || data.rows().isEmpty()) // nothing to accept: a clear line instead of dead buttons
            return page.child(Ui.col().gap(4).children(Ui.text(ctx.text("setup.detect-none")), Ui.text(ctx.text("setup.detect-empty"))));
        return page.child(list)
                .footer(PlotPanel.button(ctx, "accept", "setup.detect-accept", Material.LIME_CONCRETE, actions, false).primary(),
                        PlotPanel.button(ctx, "skip", "setup.detect-skip", Material.GRAY_CONCRETE, actions, false),
                        PlotPanel.button(ctx, "show", "plot-show", Material.GLOWSTONE_DUST, actions, false),
                        PlotPanel.button(ctx, "all", "setup.detect-all", Material.EMERALD_BLOCK, actions, false)
                                .confirm(ctx.text("setup.detect-all"), ctx.text("setup.detect-all-confirm", "count", data.rows().size())));
    }

    static String stateKey(PlotLooks.State state) { return "setup.state-" + state.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'); }
}
