package at.esoren.vystormestates;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * {@code /estates createbar} (1.24.0): the admin's hotbar becomes the set-up tools, like Arena's build mode. Corner 1
 * and 2 mark the plot (shown only to the builder), the price and rent terms are typed in Core dialogs, the info point
 * is where the sign goes, the selector switches rent and buy, the settings tool opens every setting (or the menu of a
 * plot clicked with it), confirm creates the plot, undo takes back the last step (also a created plot while it has no
 * owner). The inventory is kept in the player's data and comes back on leave, quit, death, reload or restart.
 */
final class SetupBar {
    enum Tool {
        CORNER_ONE(Material.LIME_DYE), CORNER_TWO(Material.LIGHT_BLUE_DYE), PRICE(Material.GOLD_INGOT), INFO(Material.OAK_SIGN),
        MODE(Material.CLOCK), SETTINGS(Material.COMPARATOR), UNDO(Material.ARROW), CONFIRM(Material.LIME_CONCRETE), CANCEL(Material.BARRIER);
        final Material material;
        Tool(Material material) { this.material = material; }
        String key() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    }

    /** One step back: the draft before it, and the plot it created (null for a plain change). */
    record Step(PlotDraft before, Plot created) {}

    static final class Session {
        PlotDraft draft;
        final Deque<Step> history = new ArrayDeque<>();
        final Map<Location, BlockData> markers = new HashMap<>();
        Session(PlotDraft draft) { this.draft = draft; }
    }

    static final int HISTORY = 50;

    private final EstatesPlugin plugin;
    private final NamespacedKey backup, held, tool, hubPref;
    private final Map<UUID, Session> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    /** Per player: until when a click still belongs to a screen that has just closed (the press that closed it also swings the tool). */
    private final Map<UUID, Long> screenQuiet = new java.util.concurrent.ConcurrentHashMap<>();
    static final long SCREEN_QUIET_MILLIS = 700;

    SetupBar(EstatesPlugin plugin) {
        this.plugin = plugin;
        backup = new NamespacedKey(plugin.owner(), "setup_inventory");
        held = new NamespacedKey(plugin.owner(), "setup_slot");
        tool = new NamespacedKey(plugin.owner(), "setup_tool");
        hubPref = new NamespacedKey(plugin.owner(), "setup_hubpref");
    }

    boolean active(Player player) { return sessions.containsKey(player.getUniqueId()); }

    PlotDraft draft(Player player) {
        Session s = sessions.get(player.getUniqueId());
        return s == null ? null : s.draft;
    }

    /** Whether the player's real inventory is stored away (also after a crash, before the join restores it). */
    boolean ownsInventory(Player player) {
        var data = player.getPersistentDataContainer();
        return data != null && data.has(backup, PersistentDataType.STRING);
    }

    void register(EventStages stages) {
        var owner = plugin.owner();
        stages.handle(owner, PlayerInteractEvent.class, EventStage.PROTECT, true, this::interact);
        stages.handle(owner, PlayerInteractEntityEvent.class, EventStage.PROTECT, e -> { if (ownsInventory(e.getPlayer())) e.setCancelled(true); });
        stages.handle(owner, BlockBreakEvent.class, EventStage.PROTECT, e -> { if (ownsInventory(e.getPlayer())) e.setCancelled(true); });
        stages.handle(owner, BlockPlaceEvent.class, EventStage.PROTECT, e -> { if (ownsInventory(e.getPlayer())) e.setCancelled(true); });
        stages.handle(owner, PlayerDropItemEvent.class, EventStage.PROTECT, e -> { if (ownsInventory(e.getPlayer())) e.setCancelled(true); });
        stages.handle(owner, EntityPickupItemEvent.class, EventStage.PROTECT, e -> { if (e.getEntity() instanceof Player p && ownsInventory(p)) e.setCancelled(true); });
        stages.handle(owner, InventoryClickEvent.class, EventStage.PROTECT, e -> {
            if (e.getWhoClicked() instanceof Player p && ownsInventory(p) && touchesTools(p, e)) e.setCancelled(true);
        });
        stages.handle(owner, InventoryDragEvent.class, EventStage.PROTECT, e -> {
            if (!(e.getWhoClicked() instanceof Player p) || !ownsInventory(p)) return;
            int top = e.getInventory().getSize();
            if (ownView(e.getInventory()) || e.getRawSlots().stream().anyMatch(slot -> slot >= top))
                e.setCancelled(true);
        });
        stages.handle(owner, PlayerSwapHandItemsEvent.class, EventStage.PROTECT, e -> { if (ownsInventory(e.getPlayer())) e.setCancelled(true); });
        stages.handle(owner, PlayerDeathEvent.class, EventStage.ADJUST, e -> {
            if (!ownsInventory(e.getEntity())) return;
            e.getDrops().clear(); // the tools never drop; the real inventory is stored and comes back on respawn
            e.setKeepInventory(true);
        });
        stages.handle(owner, PlayerRespawnEvent.class, EventStage.OBSERVE, e -> restoreSafely(e.getPlayer()));
        stages.handle(owner, PlayerQuitEvent.class, EventStage.OBSERVE, e -> restoreSafely(e.getPlayer()));
        stages.handle(owner, PlayerJoinEvent.class, EventStage.PREPARE, e -> restoreSafely(e.getPlayer()));
        EstatesPlugin.eachPlayer(plugin, this::restoreSafely); // a reload while someone was in the bar
    }

    /** The player's own inventory screen (its top part is the 2 x 2 crafting grid). */
    static boolean ownView(org.bukkit.inventory.Inventory top) {
        var type = top.getType();
        return type != null && "CRAFTING".equals(type.name());
    }

    /**
     * Whether a click could move a tool or put something into the stored-away inventory: every click in the builder's
     * own inventory and every shift, number-key, off-hand or collect click. Plain clicks in a menu on top (plot menus,
     * set-up chests, Core screens) stay with that menu; containers cannot be opened while in the bar.
     */
    static boolean touchesTools(Player player, InventoryClickEvent e) {
        if (e.getClickedInventory() == null || e.getClickedInventory().equals(player.getInventory())) return true;
        if (ownView(e.getInventory())) return true;
        var click = e.getClick();
        return click.isShiftClick() || click == org.bukkit.event.inventory.ClickType.NUMBER_KEY || click == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND
                || click == org.bukkit.event.inventory.ClickType.DOUBLE_CLICK || e.getAction() == org.bukkit.event.inventory.InventoryAction.COLLECT_TO_CURSOR;
    }

    /** Every second: markers, outline and status for each builder; a builder who lost the right leaves the bar. */
    void tick() {
        for (UUID id : List.copyOf(sessions.keySet())) {
            Player player = Bukkit.getPlayer(id);
            Session s = sessions.get(id);
            if (player == null || s == null) { sessions.remove(id); continue; }
            // each builder on his own thread (Folia)
            EstatesPlugin.onThread(plugin, player, () -> {
                if (sessions.get(id) != s) return;
                if (!allowed(player)) { restoreSafely(player); return; }
                show(player, s);
            });
        }
    }

    private boolean allowed(Player player) {
        return player.hasPermission("vystormestates.admin") && EstatesPlugin.enabled(plugin, Feature.SETUP_BAR) && plugin.isEnabled();
    }

    /** {@code /estates createbar}: enters (or, when already in it, leaves) the set-up bar. */
    void command(Player player, boolean leave) {
        if (active(player) || leave) { if (active(player) || ownsInventory(player)) restoreSafely(player); return; }
        if (!allowed(player)) { plugin.lang().send(player, EstatesPlugin.enabled(plugin, Feature.SETUP_BAR) ? "denied" : "feature-off"); return; }
        if (ownsInventory(player)) { restoreSafely(player); return; }
        player.closeInventory();
        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && cursor.getType() != Material.AIR && cursor.getAmount() > 0) { plugin.lang().send(player, "setup.busy"); return; }
        String encoded;
        try { encoded = plugin.core().data().dataEncoder().encodeInventory(player.getInventory().getContents()); }
        catch (RuntimeException | LinkageError olderCore) {
            plugin.getLogger().fine("Set-up bar: inventory not stored: " + olderCore);
            plugin.lang().send(player, "setup.needs-core");
            return;
        }
        var data = player.getPersistentDataContainer();
        data.set(backup, PersistentDataType.STRING, encoded);
        data.set(held, PersistentDataType.INTEGER, player.getInventory().getHeldItemSlot());
        suppressHub(player);
        player.saveData();
        player.getInventory().clear();
        for (Tool t : Tool.values()) player.getInventory().setItem(t.ordinal(), item(player, t));
        player.getInventory().setHeldItemSlot(0);
        var config = plugin.getConfig();
        long period = durationOr(config.getString("defaults.period", "7d"), 7 * 86_400_000L);
        long ahead = durationOr(config.getString("defaults.max-ahead", "30d"), 30 * 86_400_000L);
        Plot.Mode mode = "buy".equalsIgnoreCase(config.getString("setup-bar.mode", "rent")) ? Plot.Mode.BUY : Plot.Mode.RENT;
        PlotDraft draft = PlotDraft.start(mode, period, ahead, config.getBoolean("defaults.full-height", true));
        try { draft = draft.withPrice(Math.max(0, config.getDouble("setup-bar.price", 0))); } catch (IllegalArgumentException ignored) { }
        sessions.put(player.getUniqueId(), new Session(draft));
        plugin.lang().send(player, "setup.entered");
    }

    private static long durationOr(String text, long fallback) {
        try { return Durations.parse(text); } catch (IllegalArgumentException wrong) { return fallback; }
    }

    ItemStack item(Player player, Tool t) {
        ItemStack item = new ItemStack(t.material);
        var platform = plugin.core().compat().platform();
        platform.editMeta(item, meta -> {
            platform.displayName(meta, plugin.lang().component(player, "setup.tool-" + t.key()).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            platform.lore(meta, List.of(plugin.lang().component(player, "setup.hint-" + t.key()).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)));
            meta.getPersistentDataContainer().set(tool, PersistentDataType.STRING, t.name());
        });
        return item;
    }

    /**
     * Core's hub compass is put back on the hotbar every second in creative and would push the last tool out of sight.
     * Core 0.81.0+ hides it per player on request ({@code api.gui().hub().item()}). Older Cores: the player's own
     * "hub item" setting is switched off while in the bar and put back on leaving (kept in the player's data, so a
     * crash does not lose it).
     */
    private void suppressHub(Player player) {
        try {
            if (CoreHubItem.suppress(plugin, player)) return;
        } catch (RuntimeException | LinkageError olderCore) { /* before Core 0.81.0: use the setting below */ }
        try {
            var core = Bukkit.getPluginManager().getPlugin("vystorm_core");
            if (core == null) return;
            var prefs = plugin.core().settings().prefs();
            var data = player.getPersistentDataContainer();
            if (!data.has(hubPref, PersistentDataType.STRING))
                data.set(hubPref, PersistentDataType.STRING, prefs.has(core, player, "hub-item") ? Boolean.toString(prefs.bool(core, player, "hub-item", true)) : "default");
            prefs.setBool(core, player, "hub-item", false);
        } catch (RuntimeException | LinkageError olderCore) { /* no hub item setting: nothing to suppress */ }
    }

    /** The only place that names Core 0.81.0's hub item types, so SetupBar links on every older Core. */
    private static final class CoreHubItem {
        static boolean suppress(EstatesPlugin plugin, Player player) {
            var item = plugin.core().gui().hub().item();
            item.suppress(plugin.owner(), player);
            return item.suppressed(player);
        }
        static void release(EstatesPlugin plugin, Player player) { plugin.core().gui().hub().item().release(plugin.owner(), player); }
    }

    private void restoreHub(Player player) {
        try { CoreHubItem.release(plugin, player); }
        catch (RuntimeException | LinkageError olderCore) { /* before Core 0.81.0: nothing was suppressed */ }
        var data = player.getPersistentDataContainer();
        String before = data.get(hubPref, PersistentDataType.STRING);
        if (before == null) return;
        try {
            var core = Bukkit.getPluginManager().getPlugin("vystorm_core");
            if (core != null) {
                var prefs = plugin.core().settings().prefs();
                if (before.equals("default")) prefs.clear(core, player, "hub-item");
                else prefs.setBool(core, player, "hub-item", Boolean.parseBoolean(before));
            }
        } catch (RuntimeException | LinkageError olderCore) { /* no hub item setting: nothing to restore */ }
        data.remove(hubPref);
    }

    /** Leaves the bar on every route; a broken stored inventory is logged and kept for an admin, never thrown away. */
    void restoreSafely(Player player) {
        try { restore(player); }
        catch (RuntimeException | LinkageError failure) {
            plugin.getLogger().severe("Set-up bar: inventory of " + player.getUniqueId() + " could not be restored and stays stored: " + failure);
        }
    }

    void restore(Player player) {
        Session s = sessions.remove(player.getUniqueId());
        if (s != null) clearMarkers(player, s);
        if (!ownsInventory(player)) return;
        var data = player.getPersistentDataContainer();
        ItemStack[] items = plugin.core().data().dataEncoder().decodeInventory(data.get(backup, PersistentDataType.STRING));
        if (items == null || items.length != player.getInventory().getContents().length) throw new IllegalStateException("stored inventory has the wrong size");
        player.getInventory().setContents(items);
        player.getInventory().setHeldItemSlot(Math.clamp(data.getOrDefault(held, PersistentDataType.INTEGER, 0), 0, 8));
        // After the stored hotbar is back, so Core puts its compass into the restored inventory.
        restoreHub(player);
        data.remove(backup);
        data.remove(held);
        player.saveData();
        if (player.isOnline()) plugin.lang().send(player, "setup.left");
    }

    /** Plugin disable: everybody gets the inventory back. */
    void restoreAll() {
        for (UUID id : List.copyOf(sessions.keySet())) {
            Player player = Bukkit.getPlayer(id);
            // Folia: a player of another region keeps the stored inventory; it comes back when he joins again
            if (player != null && (!Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded() || Vystorm.vystorm_core.schedule.TaskGroup.owns(player)))
                restoreSafely(player);
        }
        sessions.clear();
    }

    // ------------------------------------------------------------------ clicks

    /** A Core screen is open for the player, or one closed a moment ago: the click belongs to it, the tool must not fire. */
    boolean screenBusy(Player player) {
        long now = System.currentTimeMillis();
        boolean open;
        try { open = Vystorm.vystorm_core.screen.Screens.of(plugin.owner()).session(player).isPresent(); }
        catch (RuntimeException | LinkageError noScreens) { open = false; }
        if (open) { screenQuiet.put(player.getUniqueId(), now + SCREEN_QUIET_MILLIS); return true; }
        Long until = screenQuiet.get(player.getUniqueId());
        return until != null && now < until;
    }

    private void quiet(Player player) { screenQuiet.put(player.getUniqueId(), System.currentTimeMillis() + SCREEN_QUIET_MILLIS); }

    private Tool toolOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(tool, PersistentDataType.STRING);
        if (id == null) return null;
        try { return Tool.valueOf(id); } catch (IllegalArgumentException unknown) { return null; }
    }

    void interact(PlayerInteractEvent e) {
        Player player = e.getPlayer();
        Session s = sessions.get(player.getUniqueId());
        if (s == null) {
            if (ownsInventory(player)) { e.setCancelled(true); restoreSafely(player); }
            return;
        }
        e.setCancelled(true);
        if (!allowed(player)) { restoreSafely(player); return; }
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() == Action.PHYSICAL) return;
        if (screenBusy(player)) return; // the click pressed a button of an open screen or dialog, not the tool
        Tool t = toolOf(e.getItem());
        if (t == null) return;
        boolean left = e.getAction() == Action.LEFT_CLICK_BLOCK || e.getAction() == Action.LEFT_CLICK_AIR;
        Block clicked = e.getClickedBlock();
        Block target = clicked != null ? clicked : player.getTargetBlockExact(64);
        switch (t) {
            case CORNER_ONE, CORNER_TWO -> {
                if (target == null) { plugin.lang().send(player, "setup.look-at-block"); return; }
                Location at = target.getLocation();
                change(player, s, t == Tool.CORNER_ONE ? s.draft.withFirst(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ())
                        : s.draft.withSecond(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ()));
                plugin.lang().send(player, "setup.corner-set", "corner", t == Tool.CORNER_ONE ? 1 : 2, "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ());
            }
            case PRICE -> priceDialog(player);
            case INFO -> {
                if (left) {
                    if (s.draft.info() != null) { change(player, s, s.draft.withoutInfo()); plugin.lang().send(player, "setup.info-cleared"); }
                    return;
                }
                if (target == null) { plugin.lang().send(player, "setup.look-at-block"); return; }
                Block spot = EstatesPlugin.isSign(plugin.core().compat().platform(), target) || clicked == null ? target
                        : target.getRelative(e.getBlockFace() == null ? BlockFace.UP : e.getBlockFace());
                change(player, s, s.draft.withInfo(spot.getWorld().getName(), spot.getX(), spot.getY(), spot.getZ()));
                plugin.lang().send(player, "setup.info-set", "x", spot.getX(), "y", spot.getY(), "z", spot.getZ());
            }
            case MODE -> {
                if (player.isSneaking() || left) { termsDialog(player); return; }
                change(player, s, s.draft.nextMode());
                plugin.lang().send(player, "setup.mode-set", "mode", plugin.lang().plain(player, s.draft.mode() == Plot.Mode.RENT ? "mode-rent" : "mode-buy"));
            }
            case SETTINGS -> {
                Plot existing = target == null ? null : plugin.plotAt(target.getLocation());
                if (existing != null && clicked != null) plugin.setupMenus().openSettings(player, existing);
                else settingsDialog(player);
            }
            case UNDO -> undo(player, s);
            case CONFIRM -> confirm(player, s);
            case CANCEL -> restoreSafely(player);
        }
        show(player, s);
    }

    private void change(Player player, Session s, PlotDraft next) {
        if (next.equals(s.draft)) return;
        s.history.push(new Step(s.draft, null));
        while (s.history.size() > HISTORY) s.history.removeLast();
        s.draft = next;
        show(player, s);
    }

    void undo(Player player, Session s) {
        Step step = s.history.poll();
        if (step == null) { plugin.lang().send(player, "setup.nothing-to-undo"); return; }
        if (step.created() != null) {
            if (!plugin.removeUnowned(player, step.created())) {
                plugin.lang().send(player, "setup.undo-plot-kept", "name", step.created().name);
                return;
            }
            plugin.lang().send(player, "setup.undo-plot", "name", step.created().name);
        } else plugin.lang().send(player, "setup.undone");
        s.draft = step.before();
    }

    // ------------------------------------------------------------------ dialogs

    private Component text(Player player, String key, Object... placeholders) { return plugin.lang().component(player, key, placeholders); }

    private void open(Player player, String titleKey, List<DialogInput> inputs, Consumer<Vystorm.vystorm_core.compat.dialog.DialogResponseView> save) {
        plugin.dialogs().open(plugin.owner(), player, new DialogRequest(text(player, titleKey), List.of(), inputs,
                List.of(new DialogButton(text(player, "setup.save"), null, (who, response) -> {
                    quiet(player);
                    if (active(player)) save.accept(response);
                })), this::active, () -> quiet(player), plugin.lang().plain(player, "setup.cancel"), 2));
    }

    void priceDialog(Player player) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null) return;
        open(player, "setup.price-title", List.of(DialogInput.text("price", text(player, "setup.price-label")).initial(plain(s.draft.price())).maxLength(16).build()),
                response -> {
                    Session now = sessions.get(player.getUniqueId());
                    if (now == null) return;
                    try {
                        change(player, now, now.draft.withPrice(PlotDraft.parsePrice(response.getText("price"))));
                        plugin.lang().send(player, "setup.price-set", "price", plugin.money(now.draft.price()));
                    } catch (IllegalArgumentException wrong) { plugin.lang().send(player, "setup.bad-price"); }
                });
    }

    void termsDialog(Player player) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null) return;
        open(player, "setup.terms-title", List.of(
                DialogInput.text("period", text(player, "setup.period-label")).initial(Durations.format(s.draft.period())).maxLength(12).build(),
                DialogInput.text("renewal", text(player, "setup.renewal-label")).initial(Durations.format(s.draft.renewal())).maxLength(12).build()),
                response -> {
                    Session now = sessions.get(player.getUniqueId());
                    if (now == null) return;
                    try {
                        PlotDraft next = now.draft.withRent(Durations.parse(response.getText("period")), Durations.parse(response.getText("renewal")))
                                .withMode(Plot.Mode.RENT);
                        change(player, now, next);
                        plugin.lang().send(player, "setup.terms-set", "period", Durations.format(next.period()), "renewal", Durations.format(next.renewal()));
                    } catch (IllegalArgumentException wrong) { plugin.lang().send(player, "setup.bad-terms"); }
                });
    }

    /** Every setting of the draft in one dialog: name, price, rent or buy, period, renewal, full height. */
    void settingsDialog(Player player) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null) return;
        PlotDraft d = s.draft;
        boolean withTerms = d.mode() == Plot.Mode.RENT; // the rent period rows only exist while renting
        List<DialogInput> inputs = new ArrayList<>(List.of(
                DialogInput.text("name", text(player, "setup.name-label")).initial(d.name() == null ? "" : d.name()).maxLength(32).build(),
                DialogInput.text("price", text(player, "setup.price-label")).initial(plain(d.price())).maxLength(16).build(),
                DialogInput.bool("rent", text(player, "setup.rent-label")).initial(withTerms).build()));
        if (withTerms) {
            inputs.add(DialogInput.text("period", text(player, "setup.period-label")).initial(Durations.format(d.period())).maxLength(12).build());
            inputs.add(DialogInput.text("renewal", text(player, "setup.renewal-label")).initial(Durations.format(d.renewal())).maxLength(12).build());
        }
        inputs.add(DialogInput.bool("height", text(player, "setup.full-height-label")).initial(d.fullHeight()).build());
        open(player, "setup.settings-title", inputs,
                response -> {
                    Session now = sessions.get(player.getUniqueId());
                    if (now == null) return;
                    PlotDraft next;
                    try { next = now.draft.withName(response.getText("name")); }
                    catch (IllegalArgumentException wrong) { plugin.lang().send(player, "bad-name"); return; }
                    try { next = next.withPrice(PlotDraft.parsePrice(response.getText("price"))); }
                    catch (IllegalArgumentException wrong) { plugin.lang().send(player, "setup.bad-price"); return; }
                    if (withTerms) {
                        try { next = next.withRent(Durations.parse(response.getText("period")), Durations.parse(response.getText("renewal"))); }
                        catch (IllegalArgumentException wrong) { plugin.lang().send(player, "setup.bad-terms"); return; }
                    }
                    Boolean rent = response.getBoolean("rent"), height = response.getBoolean("height");
                    next = next.withMode(Boolean.FALSE.equals(rent) ? Plot.Mode.BUY : Plot.Mode.RENT).withFullHeight(!Boolean.FALSE.equals(height));
                    change(player, now, next);
                    plugin.lang().send(player, "setup.saved");
                    // switched to rent: the period rows were not there yet, show the dialog again with them
                    if (!withTerms && next.mode() == Plot.Mode.RENT) settingsDialog(player);
                });
    }

    private static String plain(double price) {
        return price == Math.rint(price) && Math.abs(price) < 1e15 ? Long.toString((long) price) : Double.toString(price);
    }

    // ------------------------------------------------------------------ confirm

    void confirm(Player player, Session s) {
        PlotDraft draft = s.draft;
        String problem = draft.problem(plugin.getConfig().getLong("setup-bar.max-area", 1_000_000L));
        if (problem != null) { plugin.lang().send(player, problem, "max", plugin.getConfig().getLong("setup-bar.max-area", 1_000_000L)); return; }
        World world = Bukkit.getWorld(draft.world());
        if (world == null) { plugin.lang().send(player, "setup.need-corners"); return; }
        String name = draft.name() != null ? draft.name()
                : PlotDraft.nextName(plugin.getConfig().getString("setup-bar.name-prefix", "plot"), plugin::nameInUse);
        if (plugin.nameInUse(name)) { plugin.lang().send(player, "exists", "name", name); return; }
        Plot plot = draft.toPlot(name, world.getMinHeight(), world.getMaxHeight() - 1);
        Location centre = new Location(world, (plot.minX + plot.maxX) / 2.0, player.getLocation().getY(), (plot.minZ + plot.maxZ) / 2.0);
        if (!plugin.mayCreateAt(player, centre)) return;
        Plot overlap = plugin.overlapping(plot);
        if (overlap != null) { plugin.lang().send(player, "overlap", "name", overlap.name); return; }
        plugin.confirm(player, "setup.confirm-title", "setup.confirm-text", () -> {
            Session now = sessions.get(player.getUniqueId());
            if (now == null || now != s || !Objects.equals(now.draft, draft) || !allowed(player)) { plugin.lang().send(player, "setup.changed"); return; }
            String error = plugin.addPlot(plot);
            if (error != null) { plugin.lang().send(player, error, "name", name); return; }
            placeSign(player, plot, draft);
            now.history.push(new Step(draft, plot));
            while (now.history.size() > HISTORY) now.history.removeLast();
            now.draft = draft.nextPlot();
            plugin.lang().send(player, "setup.created", "name", name);
            show(player, now);
        }, "name", name, "size", plot.maxX - plot.minX + 1 + " × " + (plot.maxZ - plot.minZ + 1), "world", plot.world,
                "mode", plugin.lang().plain(player, plot.mode == Plot.Mode.RENT ? "mode-rent" : "mode-buy"), "price", plugin.money(plot.price));
    }

    /** A sign at the info point: an existing sign is linked; a free spot gets a standing sign facing the builder. */
    private void placeSign(Player player, Plot plot, PlotDraft draft) {
        if (draft.info() == null) return;
        World world = Bukkit.getWorld(draft.infoWorld());
        if (world == null) return;
        float yaw = player.getLocation().getYaw();
        // on the thread of the sign's place (Folia); on Paper right here
        EstatesPlugin.atPlace(plugin, new org.bukkit.Location(world, draft.info().x(), draft.info().y(), draft.info().z()), () -> {
            Block block = world.getBlockAt(draft.info().x(), draft.info().y(), draft.info().z());
            var platform = plugin.core().compat().platform();
            if (!EstatesPlugin.isSign(platform, block)) {
                if (!block.getType().isAir()) { plugin.lang().send(player, "setup.sign-blocked", "name", plot.name); return; }
                block.setType(Material.OAK_SIGN, false);
                if (block.getBlockData() instanceof org.bukkit.block.data.Rotatable rotatable) {
                    rotatable.setRotation(facing(yaw));
                    block.setBlockData(rotatable, false);
                }
            }
            plugin.linkSign(plot, block);
        });
    }

    /** The sign faces back towards the builder. */
    static BlockFace facing(float yaw) {
        BlockFace[] faces = {BlockFace.NORTH, BlockFace.NORTH_EAST, BlockFace.EAST, BlockFace.SOUTH_EAST, BlockFace.SOUTH, BlockFace.SOUTH_WEST, BlockFace.WEST, BlockFace.NORTH_WEST};
        // yaw 0 looks south, so the sign's front points north (towards the player)
        int index = Math.floorMod(Math.round(yaw / 45f), 8);
        return faces[index];
    }

    // ------------------------------------------------------------------ view

    void show(Player player, Session s) {
        Map<Location, BlockData> wanted = new HashMap<>();
        PlotDraft d = s.draft;
        World world = player.getWorld();
        if (d.world() != null && d.world().equals(world.getName())) {
            if (d.first() != null) wanted.put(new Location(world, d.first().x(), d.first().y(), d.first().z()), Material.LIME_STAINED_GLASS.createBlockData());
            if (d.second() != null) wanted.put(new Location(world, d.second().x(), d.second().y(), d.second().z()), Material.LIGHT_BLUE_STAINED_GLASS.createBlockData());
        }
        if (d.info() != null && world.getName().equals(d.infoWorld())) {
            Location at = new Location(world, d.info().x(), d.info().y(), d.info().z());
            if (world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4) && EstatesPlugin.owns(at) && at.getBlock().getType().isAir())
                wanted.put(at, Material.OAK_SIGN.createBlockData());
        }
        for (var entry : List.copyOf(s.markers.entrySet()))
            if (!wanted.containsKey(entry.getKey())) { resetMarker(player, entry.getKey()); s.markers.remove(entry.getKey()); }
        for (var entry : wanted.entrySet()) {
            if (entry.getKey().distanceSquared(player.getLocation()) > 160 * 160) continue;
            player.sendBlockChange(entry.getKey(), entry.getValue());
            s.markers.put(entry.getKey(), entry.getValue());
        }
        if (d.selected() && d.world().equals(world.getName())) outline(player, d);
        plugin.core().compat().platform().sendActionBar(player, status(player, d));
    }

    private void outline(Player player, PlotDraft d) {
        Plot box = d.toPlot("draft", d.first().y(), d.second().y());
        List<double[]> ground = PlotLooks.edgePoints(box, player.getLocation().getX(), player.getLocation().getZ(), 48, 1, 160);
        if (ground.isEmpty()) return;
        double base = d.fullHeight() ? player.getLocation().getY() : Math.min(d.first().y(), d.second().y()) + 1;
        List<Vystorm.vystorm_core.visual.Point3> points = new ArrayList<>();
        for (double[] p : ground) for (int dy = 0; dy < 3; dy++) points.add(new Vystorm.vystorm_core.visual.Point3(p[0], base + 0.2 + dy, p[1]));
        try {
            plugin.core().particle().visuals().particles(player, org.bukkit.Particle.DUST, points,
                    new org.bukkit.Particle.DustOptions(org.bukkit.Color.WHITE, 1.0f));
        } catch (RuntimeException | LinkageError unsupported) { plugin.getLogger().fine("Set-up outline not drawn: " + unsupported); }
    }

    Component status(Player player, PlotDraft d) {
        var lang = plugin.lang();
        String size = d.selected() ? d.width() + "×" + d.length() : lang.plain(player, "setup.status-no-area");
        String terms = d.mode() == Plot.Mode.RENT
                ? lang.plain(player, "setup.status-terms", "period", Durations.format(d.period()), "renewal", Durations.format(d.renewal())) : "";
        return lang.component(player, "setup.status", "name", d.name() == null ? lang.plain(player, "setup.status-auto-name") : d.name(), "size", size,
                "mode", lang.plain(player, d.mode() == Plot.Mode.RENT ? "mode-rent" : "mode-buy"), "price", plugin.money(d.price()), "terms", terms,
                "sign", lang.plain(player, d.info() == null ? "setup.sign-none" : "setup.sign-set"));
    }

    private void resetMarker(Player player, Location at) {
        World world = at.getWorld();
        if (world == null || !world.equals(player.getWorld()) || !world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) return;
        player.sendBlockChange(at, at.getBlock().getBlockData());
    }

    private void clearMarkers(Player player, Session s) {
        for (Location at : s.markers.keySet()) resetMarker(player, at);
        s.markers.clear();
    }

    /** The selection of a builder for {@code /estates auto} and {@code detect}, or null. */
    PlotDraft selection(Player player) {
        Session s = sessions.get(player.getUniqueId());
        return s == null || !s.draft.selected() ? null : s.draft;
    }
}
