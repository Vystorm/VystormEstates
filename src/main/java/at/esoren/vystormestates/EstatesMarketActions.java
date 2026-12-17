package at.esoren.vystormestates;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.compat.dialog.DialogInterface;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandContext;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.permissions.PermissionAttachmentInfo;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core._uiMethods.admin.AdminAction;
import Vystorm.vystorm_core._uiMethods.admin.AdminModule;
import org.bukkit.plugin.java.JavaPlugin;

/** Plot signs, the market and resale of {@link EstatesPlugin}. Server thread only unless a method says otherwise. */
final class EstatesMarketActions {
    private final EstatesPlugin ep;

    EstatesMarketActions(EstatesPlugin ep) { this.ep = ep; }

    void updateSigns(Plot plot) {
        // each sign on the thread of its place (Folia); on Paper right here
        for (Plot.SignAt at : List.copyOf(plot.signs)) {
            World world = Bukkit.getWorld(at.world());
            if (world == null) continue;
            EstatesPlugin.atPlace(ep, new Location(world, at.x(), at.y(), at.z()), () -> updateSign(plot, at));
        }
    }

    void updateSign(Plot plot, Plot.SignAt at) {
        World world = Bukkit.getWorld(at.world());
        if (world == null || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) return;
        if (!(world.getBlockAt(at.x(), at.y(), at.z()).getState() instanceof Sign sign)) { EstatesPlugin.plots(ep).unlink(at); return; }
        var side = sign.getSide(Side.FRONT);
        boolean resale = EstatesPlugin.resaleEnabled(ep) && plot.forResale();
        String state = !plot.owned() ? (plot.mode == Plot.Mode.RENT ? "sign-for-rent" : "sign-for-sale") : resale ? "sign-resale" : (plot.mode == Plot.Mode.RENT ? "sign-rented" : "sign-sold");
        String price = ep.money(resale ? plot.resalePrice : plot.price);
        SignText.line(EstatesPlugin.core(ep).compat().platform(), side, 0, EstatesPlugin.lang(ep).component(org.bukkit.Bukkit.getConsoleSender(), "sign-title"));
        SignText.line(EstatesPlugin.core(ep).compat().platform(), side, 1, EstatesPlugin.lang(ep).component(org.bukkit.Bukkit.getConsoleSender(), "sign-name", "name", plot.name));
        SignText.line(EstatesPlugin.core(ep).compat().platform(), side, 2, EstatesPlugin.lang(ep).component(org.bukkit.Bukkit.getConsoleSender(), state + "-1", "price", price, "period", Durations.format(plot.period), "owner", plot.ownerName == null ? "" : plot.ownerName));
        SignText.line(EstatesPlugin.core(ep).compat().platform(), side, 3, EstatesPlugin.lang(ep).component(org.bukkit.Bukkit.getConsoleSender(), state + "-2", "price", price, "period", Durations.format(plot.period),
                "until", plot.until > 0 ? ep.date(plot.until) : "", "owner", plot.ownerName == null ? "" : plot.ownerName));
        if (plot.pendingRestore) {
            SignText.line(EstatesPlugin.core(ep).compat().platform(), side, 2, EstatesPlugin.lang(ep).component(Bukkit.getConsoleSender(), "restoring", "name", plot.name));
            SignText.line(EstatesPlugin.core(ep).compat().platform(), side, 3, Component.empty());
        }
        sign.setWaxed(true);
        sign.update(true, false);
    }

    /**
     * Stage ACT, registered in {@link #handleSharedEvents} for cancelled clicks too: a plot sign is bought, extended or
     * read even where another protection denies using blocks.
     */
    public void onSignClick(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || event.getClickedBlock() == null) return;
        if (!EstatesPlugin.enabled(ep, Feature.SIGNS)) return; // signs.enabled off: plot signs do not react
        if (EstatesPlugin.setupBar(ep) != null && EstatesPlugin.setupBar(ep).ownsInventory(event.getPlayer())) return; // the set-up tools never buy or extend
        if (!EstatesPlugin.isSign(EstatesPlugin.core(ep).compat().platform(), event.getClickedBlock())) return;
        Plot plot = EstatesPlugin.plots(ep).bySign(EstatesBlocks.signAt(event.getClickedBlock()));
        if (plot == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        updateSigns(plot);
        if (player.isSneaking()) { if (!EstatesPlugin.off(ep, player, Feature.INFO)) EstatesPlugin.info(ep, player, plot); return; }
        if (!player.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        if (plot.pendingRestore) { EstatesPlugin.lang(ep).send(player, "restoring", "name", plot.name); return; }
        if (EstatesPlugin.signDialogs(ep).containsKey(player.getUniqueId())) return;
        // same decision as the purchase button in /estates market
        switch (Market.route(plot, player.getUniqueId(), EstatesPlugin.resaleEnabled(ep))) {
            case TAKE -> confirmSign(player, plot, false);
            case RESALE -> offerResale(player, plot, true);
            case NONE -> { if (player.getUniqueId().equals(plot.owner) && plot.mode == Plot.Mode.RENT) confirmSign(player, plot, true); else if (!EstatesPlugin.off(ep, player, Feature.INFO)) EstatesPlugin.info(ep, player, plot); }
        }
    }

    void confirmSign(Player player, Plot plot, boolean extending) {
        UUID viewer = player.getUniqueId();
        double price = plot.price;
        long before = plot.until;
        Plot.Mode mode = plot.mode;
        boolean rent = mode == Plot.Mode.RENT;
        long next = rent ? plot.extendedUntil(System.currentTimeMillis()) : 0;
        if (next < 0) { EstatesPlugin.lang(ep).send(player, "prepay-limit", "until", ep.deadline(player, before), "next", ep.deadline(player, before - (plot.maxAhead - plot.period))); return; }
        Object token = new Object();
        if (EstatesPlugin.signDialogs(ep).putIfAbsent(viewer, token) != null) return;
        EstatesPlugin.inactivityPolicy(ep, player, plot);
        Runnable accept = () -> {
            if (!EstatesPlugin.signDialogs(ep).remove(viewer, token)) return;
            if (!player.isOnline() || !player.hasPermission("vystormestates.use") || !EstatesPlugin.enabled(ep, Feature.SIGNS)
                    || ep.plotNamed(plot.name) != plot || plot.price != price || plot.mode != mode || plot.until != before
                    || (extending ? !viewer.equals(plot.owner) : plot.owned())) {
                EstatesPlugin.lang(ep).send(player, "market-gone", "name", plot.name);
                return;
            }
            if (extending) EstatesPlugin.extend(ep, player, plot); else EstatesPlugin.take(ep, player, plot);
        };
        ep.dialog(player, rent ? "market-confirm-rent-title" : "market-confirm-buy-title",
                rent ? "sign-rent" : "market-confirm-buy", accept, () -> EstatesPlugin.signDialogs(ep).remove(viewer, token),
                "name", plot.name, "price", ep.money(price), "until", rent ? ep.deadline(player, next) : "-",
                "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxZ - plot.minZ + 1), "world", plot.world);
    }

    Market.State marketState(Player player) {
        Market.State state = new Market.State(EstatesPlugin.marketSort(ep));
        var settings = player.getPersistentDataContainer().get(new org.bukkit.NamespacedKey(ep.owner(), "market-filters"),
                org.bukkit.persistence.PersistentDataType.TAG_CONTAINER);
        if (settings != null) {
            var string = org.bukkit.persistence.PersistentDataType.STRING;
            try {
                state.kind = Market.Kind.valueOf(settings.getOrDefault(new org.bukkit.NamespacedKey(ep.owner(), "kind"), string, "ALL"));
                state.size = Market.SizeClass.valueOf(settings.getOrDefault(new org.bukkit.NamespacedKey(ep.owner(), "size"), string, "ANY"));
                state.sort = Market.Sort.valueOf(settings.getOrDefault(new org.bukkit.NamespacedKey(ep.owner(), "sort"), string, EstatesPlugin.marketSort(ep).name()));
                state.price = settings.getOrDefault(new org.bukkit.NamespacedKey(ep.owner(), "price"), org.bukkit.persistence.PersistentDataType.INTEGER, 0);
                state.world = settings.get(new org.bukkit.NamespacedKey(ep.owner(), "world"), string);
            } catch (IllegalArgumentException obsolete) { return new Market.State(EstatesPlugin.marketSort(ep)); }
        }
        return state;
    }

    void rememberMarket(Player player, Market.State state) {
        var data = player.getPersistentDataContainer();
        var settings = data.getAdapterContext().newPersistentDataContainer();
        var string = org.bukkit.persistence.PersistentDataType.STRING;
        settings.set(new org.bukkit.NamespacedKey(ep.owner(), "kind"), string, state.kind.name());
        settings.set(new org.bukkit.NamespacedKey(ep.owner(), "size"), string, state.size.name());
        settings.set(new org.bukkit.NamespacedKey(ep.owner(), "sort"), string, state.sort.name());
        settings.set(new org.bukkit.NamespacedKey(ep.owner(), "price"), org.bukkit.persistence.PersistentDataType.INTEGER, state.price);
        if (state.world != null) settings.set(new org.bukkit.NamespacedKey(ep.owner(), "world"), string, state.world);
        data.set(new org.bukkit.NamespacedKey(ep.owner(), "market-filters"), org.bukkit.persistence.PersistentDataType.TAG_CONTAINER, settings);
    }

    /** The purchase steps of the sign, for the market's rent/buy button. */
    Market.Purchases<Player> purchases() {
        return new Market.Purchases<>() {
            @Override public void take(Player player, Plot plot) { EstatesPlugin.take(ep, player, plot); }

            @Override public void offerResale(Player player, Plot plot) { EstatesMarketActions.this.offerResale(player, plot); }

            @Override public void confirmTake(Player player, Plot plot, Runnable yes) {
                // early, friendly refusals; take() checks all of this again after the dialog
                if (EstatesPlugin.reservedAndOwned(ep, player.getUniqueId()) >= EstatesPlugin.limit(ep, player)) { EstatesPlugin.lang(ep).send(player, "limit", "max", Integer.toString(EstatesPlugin.limit(ep, player))); return; }
                if (plot.price > 0 && EstatesPlugin.eco(ep) == null) { EstatesPlugin.lang(ep).send(player, "no-economy"); return; }
                if (plot.price > 0 && !EstatesPlugin.eco(ep).has(player, plot.price)) { EstatesPlugin.lang(ep).send(player, "too-poor", "price", ep.money(plot.price)); return; }
                boolean rent = plot.mode == Plot.Mode.RENT;
                long until = rent ? plot.extendedUntil(System.currentTimeMillis()) : 0;
                if (rent && until < 0) { EstatesPlugin.lang(ep).send(player, "max-ahead"); return; }
                EstatesPlugin.inactivityPolicy(ep, player, plot);
                ep.confirm(player, rent ? "market-confirm-rent-title" : "market-confirm-buy-title", rent ? "market-confirm-rent" : "market-confirm-buy", yes,
                        "name", plot.name, "price", ep.money(plot.price), "period", Durations.format(plot.period), "ahead", Durations.format(plot.maxAhead),
                        "until", rent ? ep.deadline(player, until) : "-", "size", (plot.maxX - plot.minX + 1) + "×" + (plot.maxZ - plot.minZ + 1), "world", plot.world);
            }

            @Override public boolean stillOffered(Plot plot, Plot.Mode mode, double price) {
                return EstatesPlugin.plots(ep).named(plot.name) == plot && !plot.owned() && plot.mode == mode && plot.price == price;
            }

            @Override public void gone(Player player, Plot plot) { EstatesPlugin.lang(ep).send(player, "market-gone", "name", plot.name); }
        };
    }

    /** {@code /estates market [plot]}: the overview, or straight the detail page of one plot on offer. */
    void market(Player player, String[] args) {
        if (EstatesPlugin.off(ep, player, Feature.MARKET)) return;
        if (args.length < 2) { MarketMenu.open(ep, player); return; }
        Plot plot = EstatesPlugin.plots(ep).named(args[1]);
        if (plot == null) { EstatesPlugin.lang(ep).send(player, "unknown-plot", "name", args[1]); return; }
        MarketMenu.detail(ep, player, plot, ep.marketState(player));
    }

    /** Chat line with a button to the market page when walking into a plot on offer (once per plot per 10 minutes). */
    void enterButton(Player player, Plot plot) {
        if (!EstatesPlugin.marketEnterButton(ep) || !player.hasPermission("vystormestates.use") || Market.route(plot, player.getUniqueId(), EstatesPlugin.resaleEnabled(ep)) == Market.Route.NONE) return;
        long now = System.currentTimeMillis();
        if (EstatesPlugin.recentEntry(ep, player, plot, "offer", now) || EstatesPlugin.muted(ep, player, "offers")) return;
        EstatesPlugin.core(ep).compat().platform().sendMessage(player, EstatesPlugin.lang(ep).component(player, "market-enter-chat", "name", plot.name, "price", ep.money(Market.askedPrice(plot)))
                .append(Component.space())
                .append(EstatesPlugin.lang(ep).component(player, "market-enter-button")
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/estates market " + plot.name))
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(EstatesPlugin.lang(ep).component(player, "market-enter-hover", "name", plot.name)))));
    }

    /** The player may offer this plot to others (feature on, permission, plot kind allowed). */
    boolean resaleAllowed(Player player, Plot plot) {
        return EstatesPlugin.resaleEnabled(ep) && player.hasPermission("vystormestates.resell") && plot.mayResell(EstatesPlugin.resaleRented(ep));
    }

    /** Sign click on a plot another player sells: confirm dialog with price and seller, then {@link #buyResale}. */
    private void offerResale(Player buyer, Plot plot) { offerResale(buyer, plot, false); }

    private void offerResale(Player buyer, Plot plot, boolean sign) {
        if (EstatesPlugin.reservedAndOwned(ep, buyer.getUniqueId()) >= EstatesPlugin.limit(ep, buyer)) { EstatesPlugin.lang(ep).send(buyer, "limit", "max", Integer.toString(EstatesPlugin.limit(ep, buyer))); return; }
        if (EstatesPlugin.eco(ep) == null) { EstatesPlugin.lang(ep).send(buyer, "no-economy"); return; }
        UUID seller = plot.owner;
        double price = plot.resalePrice;
        EstatesPlugin.inactivityPolicy(ep, buyer, plot);
        UUID viewer = buyer.getUniqueId();
        Object token = new Object();
        if (sign && EstatesPlugin.signDialogs(ep).putIfAbsent(viewer, token) != null) return;
        ep.dialog(buyer, "resale-confirm-title", plot.mode == Plot.Mode.RENT ? "resale-confirm-rent" : "resale-confirm-buy",
                () -> { if (!sign || EstatesPlugin.signDialogs(ep).remove(viewer, token)) buyResale(buyer, plot, seller, price); },
                () -> { if (sign) EstatesPlugin.signDialogs(ep).remove(viewer, token); }, "name", plot.name, "owner", plot.ownerName, "price", ep.money(price),
                "until", plot.until > 0 ? ep.deadline(buyer, plot.until) : "-");
    }

    /**
     * Buys a resale plot, but only if it is still offered by the same seller for the same price (the dialog may be
     * answered much later). Both payments must succeed before ownership changes.
     */
    void buyResale(Player buyer, Plot plot, UUID seller, double price) {
        if (EstatesPlugin.storageBlocked(ep, buyer)) return;
        if (!buyer.isOnline()) return;
        if (!buyer.hasPermission("vystormestates.use")) { EstatesPlugin.lang(ep).send(buyer, "denied"); return; }
        if (plot.pendingRestore || EstatesPlugin.restoring(ep).containsKey(plot.name.toLowerCase(Locale.ROOT))) { EstatesPlugin.lang(ep).send(buyer, "restoring", "name", plot.name); return; }
        long now = System.currentTimeMillis();
        if (!EstatesPlugin.resaleEnabled(ep) || EstatesPlugin.plots(ep).named(plot.name) != plot || Bukkit.getWorld(plot.world) == null || !plot.forResale() || !seller.equals(plot.owner) || plot.resalePrice != price || plot.expired(now) || !plot.mayResell(EstatesPlugin.resaleRented(ep))) {
            EstatesPlugin.lang(ep).send(buyer, "resale-gone", "name", plot.name);
            return;
        }
        if (buyer.getUniqueId().equals(seller)) return;
        if (EstatesPlugin.reservedAndOwned(ep, buyer.getUniqueId()) >= EstatesPlugin.limit(ep, buyer)) { EstatesPlugin.lang(ep).send(buyer, "limit", "max", Integer.toString(EstatesPlugin.limit(ep, buyer))); return; }
        if (!EstatesPlugin.pay(ep, buyer, plot, price)) return;
        String sellerName = plot.ownerName;
        double share = Plot.sellerShare(price, EstatesPlugin.resaleTax(ep));
        OfflinePlayer paidTo = Bukkit.getOfflinePlayer(seller);
        if (!EstatesPlugin.refund(ep, paidTo, share)) {
            EstatesPlugin.refund(ep, buyer, price);
            EstatesPlugin.lang(ep).send(buyer, "failed");
            return;
        }
        plot.handOver(buyer.getUniqueId(), buyer.getName());
        if (plot.mode == Plot.Mode.BUY) plot.paidPurchase = price;
        ep.save();
        updateSigns(plot);
        ep.getLogger().info("Plot " + plot.name + " resold by " + sellerName + " to " + buyer.getName() + " for " + Money.plain(price) + " (seller got " + Money.plain(share) + ").");
        EstatesPlugin.lang(ep).send(buyer, "resale-bought", "name", plot.name, "owner", sellerName, "price", ep.money(price));
        EstatesPlugin.tell(ep, seller, "seller-receipt", "name", plot.name, "player", buyer.getName(), "price", ep.money(price), "tax", ep.money(price - share), "share", ep.money(share));
    }

    /** {@code /estates resell PRICE|off [plot]} after the owner check. */
    void resell(Player player, Plot plot, String value) {
        if (!EstatesPlugin.resaleEnabled(ep)) { EstatesPlugin.lang(ep).send(player, "feature-off"); return; }
        if (!player.hasPermission("vystormestates.resell")) { EstatesPlugin.lang(ep).send(player, "denied"); return; }
        if (value.equalsIgnoreCase("off")) {
            if (plot.resalePrice <= 0) { EstatesPlugin.lang(ep).send(player, "resale-not-offered", "name", plot.name); return; }
            plot.resalePrice = 0;
            ep.save();
            updateSigns(plot);
            EstatesPlugin.lang(ep).send(player, "resale-withdrawn", "name", plot.name);
            return;
        }
        if (!plot.mayResell(EstatesPlugin.resaleRented(ep))) { EstatesPlugin.lang(ep).send(player, "resale-no-rented"); return; }
        if (EstatesPlugin.eco(ep) == null) { EstatesPlugin.lang(ep).send(player, "no-economy"); return; }
        double price;
        try { price = Double.parseDouble(value.replace(',', '.')); } catch (NumberFormatException wrong) { EstatesPlugin.lang(ep).send(player, "usage-resell"); return; }
        if (!(price > 0) || Double.isInfinite(price)) { EstatesPlugin.lang(ep).send(player, "usage-resell"); return; }
        if (EstatesPlugin.resaleMaxPrice(ep) > 0 && price > EstatesPlugin.resaleMaxPrice(ep)) { EstatesPlugin.lang(ep).send(player, "resale-too-expensive", "max", ep.money(EstatesPlugin.resaleMaxPrice(ep))); return; }
        double previousPrice = plot.resalePrice;
        boolean newOffer = !plot.forResale();
        plot.resalePrice = price;
        ep.save();
        updateSigns(plot);
        if (!newOffer && price < previousPrice) EstatesPlugin.announceAvailable(ep, plot, price, true, player.getUniqueId(), previousPrice);
        if (newOffer) ep.announceAvailable(plot, price, true, player.getUniqueId());
        EstatesPlugin.lang(ep).send(player, "resale-offered", "name", plot.name, "price", ep.money(price), "share", ep.money(Plot.sellerShare(price, EstatesPlugin.resaleTax(ep))));
    }

    /** Price prompt (Core dialog) for the resale button in the plot menu. */
    void promptResale(Player player, Plot plot) {
        if (EstatesPlugin.off(ep, player, Feature.RESALE)) return;
        ep.dialogs().prompt(ep.owner(), player, EstatesPlugin.lang(ep).ref("resale-prompt-title"), EstatesPlugin.lang(ep).ref("resale-prompt"), "",
                text -> ep.ownerAction(player, "resell", text.trim(), plot.name), () -> { }, Player::isOnline);
    }

}
