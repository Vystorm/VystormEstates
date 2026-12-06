package at.esoren.vystormestates;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * The chest fallback of the 1.24.0 menus (hub, admin, plot settings, proposals) when Core's screens and dialogs are
 * not available: items with a name, lore and a left and right click action. Actions run a tick after the click.
 */
final class SetupChest implements InventoryHolder {
    private final Map<Integer, Consumer<Player>> left = new HashMap<>(), right = new HashMap<>();
    private final EstatesPlugin plugin;
    private final Player viewer;
    private Inventory inventory;

    private SetupChest(EstatesPlugin plugin, Player viewer) { this.plugin = plugin; this.viewer = viewer; }

    static SetupChest of(EstatesPlugin plugin, Player viewer, int rows, Component title) {
        SetupChest chest = new SetupChest(plugin, viewer);
        chest.inventory = plugin.core().compat().platform().createInventory(chest, Math.clamp(rows, 1, 6) * 9, title);
        return chest;
    }

    @Override public Inventory getInventory() { return inventory; }

    int size() { return inventory.getSize(); }

    SetupChest set(int slot, Material material, Component name, List<Component> lore, Consumer<Player> onLeft) {
        return set(slot, material, name, lore, onLeft, null);
    }

    SetupChest set(int slot, Material material, Component name, List<Component> lore, Consumer<Player> onLeft, Consumer<Player> onRight) {
        if (slot < 0 || slot >= inventory.getSize()) return this;
        ItemStack item = new ItemStack(material);
        var platform = plugin.core().compat().platform();
        platform.editMeta(item, meta -> {
            platform.displayName(meta, name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            if (!lore.isEmpty()) platform.lore(meta, lore.stream().map(l -> l.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)).toList());
        });
        inventory.setItem(slot, item);
        if (onLeft != null) left.put(slot, onLeft); else left.remove(slot);
        if (onRight != null) right.put(slot, onRight); else right.remove(slot);
        return this;
    }

    void open() { viewer.openInventory(inventory); }

    /** Clicks of every set-up chest; runs for cancelled clicks too (the set-up bar cancels all of its builder's clicks). */
    static final class Clicks implements Listener {
        private final EstatesPlugin plugin;
        Clicks(EstatesPlugin plugin) { this.plugin = plugin; }

        @EventHandler
        public void onClick(InventoryClickEvent event) {
            if (!(event.getInventory().getHolder() instanceof SetupChest chest)) return;
            event.setCancelled(true);
            if (event.getClickedInventory() != event.getInventory() || !(event.getWhoClicked() instanceof Player player) || player != chest.viewer) return;
            boolean rightClick = event.getClick() == ClickType.RIGHT || event.getClick() == ClickType.SHIFT_RIGHT;
            Consumer<Player> action = rightClick && chest.right.containsKey(event.getSlot()) ? chest.right.get(event.getSlot()) : chest.left.get(event.getSlot());
            if (action != null) Bukkit.getScheduler().runTask(plugin.owner(), () -> { if (player.isOnline()) action.accept(player); });
        }

        @EventHandler
        public void onDrag(InventoryDragEvent event) {
            if (event.getInventory().getHolder() instanceof SetupChest) event.setCancelled(true);
        }
    }
}
