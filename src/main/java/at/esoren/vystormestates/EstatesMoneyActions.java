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

/** Money of {@link EstatesPlugin}: paying and refunding through the economy and money texts. Server thread only. */
final class EstatesMoneyActions {
    private final EstatesPlugin ep;

    EstatesMoneyActions(EstatesPlugin ep) { this.ep = ep; }

    /** The economy, looked up again lazily in case the economy plugin registered after us. */
    Money eco() {
        if (EstatesPlugin.economy(ep) == null) EstatesPlugin.economy(ep, Money.find(ep.owner()));
        return EstatesPlugin.economy(ep);
    }

    String money(double amount) {
        Money eco = eco();
        if (eco != null) try { return eco.format(amount); }
        catch (RuntimeException unavailable) { ep.getLogger().fine("Economy formatter unavailable: " + unavailable); }
        return Money.plain(amount);
    }

    /** Takes {@code amount} from the player; true when paid (or free). */
    boolean pay(Player player, Plot plot, double amount) {
        if (amount <= 0) return true;
        Money eco = eco();
        if (eco == null) { EstatesPlugin.lang(ep).send(player, "no-economy"); return false; }
        try {
            if (!eco.has(player, amount)) { EstatesPlugin.lang(ep).send(player, "too-poor", "price", ep.money(amount)); return false; }
            if (eco.withdraw(player, amount)) return true;
        } catch (RuntimeException failure) { ep.getLogger().log(Level.WARNING, "Withdrawal failed for " + plot.name, failure); }
        EstatesPlugin.lang(ep).send(player, "charge-failed", "name", plot.name, "price", ep.money(amount));
        return false;
    }

    boolean refund(OfflinePlayer player, double amount) {
        if (amount <= 0) return true;
        Money eco = eco();
        if (Double.isFinite(amount) && eco != null && eco.deposit(player, amount)) return true;
        ep.getLogger().severe("Could not pay " + Money.plain(amount) + " to " + player.getUniqueId() + ". Check the economy provider.");
        return false;
    }



}
