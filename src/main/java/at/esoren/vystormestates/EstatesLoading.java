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

/** Loading of {@link EstatesPlugin}: config migration and reading, plots and their data, the tutorial and rankings. Server thread only. */
final class EstatesLoading {
    private final EstatesPlugin ep;

    EstatesLoading(EstatesPlugin ep) { this.ep = ep; }

    /**
     * One-time upgrades of an existing config.yml ({@link EstatesConfigMigration}); only the marker and the touched keys
     * are written, never the jar defaults. Runs once in onEnable before the settings are read; a reload sees the marker.
     */
    void migrateConfig() {
        try {
            File file = new File(ep.getDataFolder(), "config.yml");
            // A config.yml with a YAML error loads empty: never save over it (readConfig reports the error).
            if (file.exists() && EstatesPlugin.core(ep).data().yaml().problem(file) != null) return;
            org.bukkit.configuration.file.FileConfiguration config = ep.getConfig();
            if (file.exists() && config.getKeys(false).isEmpty()) return;
            int from = EstatesConfigMigration.migrator(ep.getLogger()::info).migrate(config);
            if (from < EstatesConfigMigration.CURRENT) ep.owner().saveConfig();
        } catch (RuntimeException failure) {
            ep.getLogger().warning("config.yml could not be migrated: " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    /** Keeps the Core tutorial entry in sync with the current switch. */
    void registerTutorial() {
        if (!ep.getConfig().getBoolean(Feature.TUTORIAL.path, true)) {
            try { EstatesPlugin.core(ep).gui().unregisterMenu(ep.owner(), "tutorial"); }
            catch (LinkageError olderCore) { ep.getLogger().fine("Tutorial removal needs a Core update or restart."); }
            return;
        }
        try { EstatesPlugin.core(ep).registerTutorial(ep.owner()); } catch (RuntimeException noTutorial) { ep.getLogger().fine("Tutorial not registered: " + noTutorial); }
    }

    /** Offers or removes the rankings after the switches were read; nothing at all on a Core older than 0.67.0. */
    void applyRankings() {
        if (EstatesPlugin.core(ep) == null) return;
        Throwable refused = EstatesPlugin.rankings(CoreApi.has("placeholder-rankings"), ep.owner(), EstatesPlugin.core(ep)::placeholders,
                EstatesPlugin.enabled(ep, Feature.RANKINGS), () -> EstatesPlugin.plots(ep) == null ? List.of() : EstatesPlugin.plots(ep).all(), key -> EstatesPlugin.lang(ep) == null ? key : EstatesPlugin.lang(ep).ref(key));
        if (refused != null && !EstatesPlugin.rankingsRefused(ep)) {
            EstatesPlugin.rankingsRefused(ep, true);
            java.util.logging.Logger log = ep.getLogger();
            if (log != null) log.warning("Rankings not offered: " + refused);
        }
    }

    /**
     * Reads config.yml for start and reload. A file with a YAML error is never saved over (Bukkit would hand back an
     * empty config, and a save would write only the added keys): it stays byte-identical, the error is logged once and
     * false is returned. At start getConfig() then holds the jar defaults; on a reload the last good settings stay.
     */
    boolean readConfig() {
        EstatesPlugin.configProblem(ep, EstatesPlugin.core(ep).data().yaml().problem(new File(ep.getDataFolder(), "config.yml")));
        if (EstatesPlugin.configProblem(ep) != null) {
            ep.getLogger().severe("config.yml has a YAML error at " + EstatesPlugin.configProblem(ep) + ". The file was left unchanged; "
                    + (EstatesPlugin.configLoaded(ep) ? "the last working settings stay in use." : "the default settings are used.") + " Fix it and run /estates reload.");
            return false;
        }
        ep.reloadConfig();
        boolean newDefaults = false;
        for (String key : List.of("guests.max-duration", "guests.max-per-plot")) {
            if (!ep.getConfig().contains(key, true)) {
                ep.getConfig().set(key, key.endsWith("duration") ? "7d" : 10);
                newDefaults = true;
            }
        }
        if (newDefaults) ep.saveConfig();
        return true;
    }

    void load() {
        if (!ep.readConfig() && EstatesPlugin.configLoaded(ep)) return;
        EstatesPlugin.configLoaded(ep, true);
        Feature.Switches before = EstatesPlugin.switches(ep);
        EstatesPlugin.switches(ep, Feature.Switches.read(ep.getConfig()));
        if (before == null || before.on(Feature.TUTORIAL) != EstatesPlugin.switches(ep).on(Feature.TUTORIAL)) ep.registerTutorial();
        EstatesPlugin.durationProblems(ep, "");
        EstatesPlugin.guestMaxDuration(ep, EstatesPlugin.durationConfig(ep, "guests.max-duration", "7d"));
        EstatesPlugin.guestLimit(ep, Math.max(0, ep.getConfig().getInt("guests.max-per-plot", 10)));
        if (EstatesPlugin.lang(ep) != null) EstatesPlugin.lang(ep).reload();
        EstatesPlugin.flags(ep, EstateFlags.load(EstatesPlugin.supportsAreaFlags(ep), EstatesPlugin.core(ep), ep.owner(), EstatesPlugin.lang(ep)));
        EstatesPlugin.protectUnowned(ep, EstatesPlugin.enabled(ep, Feature.UNOWNED));
        EstatesPlugin.protectExplosions(ep, EstatesPlugin.enabled(ep, Feature.EXPLOSIONS));
        EstatesPlugin.protectFluids(ep, EstatesPlugin.enabled(ep, Feature.FLUIDS));
        EstatesPlugin.protectHoppers(ep, EstatesPlugin.enabled(ep, Feature.HOPPERS));
        EstatesPlugin.protectMobGrief(ep, EstatesPlugin.enabled(ep, Feature.MOB_GRIEF));
        EstatesPlugin.refundFraction(ep, Math.clamp(EstatesPlugin.finiteConfig(ep, "refund.leave-rent", 0.5), 0, 1));
        EstatesPlugin.sellFraction(ep, Math.clamp(EstatesPlugin.finiteConfig(ep, "refund.sell-bought", 0.5), 0, 1));
        EstatesPlugin.defaultLimit(ep, Math.max(0, ep.getConfig().getInt("plots-per-player", 3)));
        EstatesPlugin.warnBefore(ep, EstatesPlugin.durationConfig(ep, "warn-before", "1d"));
        EstatesPlugin.dateFormat(ep, ep.getConfig().getString("date-format", "dd.MM. HH:mm"));
        EstatesPlugin.restoreOnFree(ep, EstatesPlugin.enabled(ep, Feature.SNAPSHOTS) && EstatesPlugin.enabled(ep, Feature.RESTORE_WHEN_FREED));
        EstatesPlugin.maxSnapshotBlocks(ep, Math.max(1000, ep.getConfig().getLong("snapshots.max-blocks", 500_000)));
        EstatesPlugin.restoreBlocksPerTick(ep, Math.clamp(ep.getConfig().getInt("snapshots.blocks-per-tick", 8_000), 100, 200_000));
        EstatesPlugin.enterMessages(ep, EstatesPlugin.enabled(ep, Feature.ENTER_MESSAGES));
        EstatesPlugin.greetingsOn(ep, EstatesPlugin.enabled(ep, Feature.GREETINGS));
        EstatesPlugin.greetingMax(ep, Math.clamp(ep.getConfig().getInt("greetings.max-length", 64), 8, 200));
        EstatesPlugin.plotMenu(ep, EstatesPlugin.enabled(ep, Feature.PLOT_MENU));
        EstatesPlugin.resaleEnabled(ep, EstatesPlugin.enabled(ep, Feature.RESALE));
        EstatesPlugin.resaleRented(ep, ep.getConfig().getBoolean("resale.rented-plots", true));
        EstatesPlugin.resaleTax(ep, Math.clamp(EstatesPlugin.finiteConfig(ep, "resale.tax", 0), 0, 1));
        EstatesPlugin.resaleMaxPrice(ep, Math.max(0, EstatesPlugin.finiteConfig(ep, "resale.max-price", 0)));
        List<Double> steps = ep.getConfig().isList("market.price-steps") ? ep.getConfig().getDoubleList("market.price-steps") : List.of(100.0, 1000.0, 10000.0);
        EstatesPlugin.marketSettings(ep, new Market.Settings(EstatesPlugin.resaleEnabled(ep), steps, ep.getConfig().getLong("market.size-small", 256),
                ep.getConfig().getLong("market.size-large", 1024), ep.getConfig().getInt("market.page-size", 45)));
        EstatesPlugin.marketSort(ep, Market.parseSort(ep.getConfig().getString("market.sort", "price")));
        EstatesPlugin.marketDistance(ep, EstatesPlugin.enabled(ep, Feature.MARKET_DISTANCE));
        EstatesPlugin.marketEnterButton(ep, EstatesPlugin.enabled(ep, Feature.MARKET) && EstatesPlugin.enabled(ep, Feature.ENTER_BUTTON));
        String inactive = ep.getConfig().getString("inactive-owners.free-after", "0");
        try { EstatesPlugin.freeInactiveAfter(ep, inactive == null || inactive.trim().matches("0+[a-zA-Z]?") ? 0 : Durations.parse(inactive)); }
        catch (IllegalArgumentException wrong) { EstatesPlugin.freeInactiveAfter(ep, 0); ep.getLogger().warning("inactive-owners.free-after: '" + inactive + "' is not a duration like 60d, so it is off."); }
        EstatesPlugin.restores(ep).clear();
        EstatesPlugin.restoring(ep).clear();
        EstatesPlugin.plots(ep).load();
        EstatesPlugin.storageProblem(ep, EstatesPlugin.plots(ep).broken());
        if (before != null && before.on(Feature.AUCTIONS) && !EstatesPlugin.switches(ep).on(Feature.AUCTIONS) && EstatesPlugin.auctions(ep) != null && !EstatesPlugin.auctions(ep).all().isEmpty()) {
            for (Player online : Bukkit.getOnlinePlayers()) if (online.hasPermission("vystormestates.admin")) ep.auctionList(online);
            ep.getLogger().info("Active auction holds: " + ep.auctionNames());
        }
        EstatesPlugin.plots(ep).applyRentedResale(EstatesPlugin.resaleRented(ep));
        for (Plot plot : EstatesPlugin.plots(ep).all()) if (plot.mode == Plot.Mode.RENT && plot.resalePrice > 0) EstatesPlugin.updateSigns(ep, plot);
        EstatesPlugin.syncRegions(ep);
        if (EstatesPlugin.rankingsReady(ep)) ep.applyRankings();   // rankings.enabled and plots.enabled apply without a restart
        if (EstatesPlugin.looks(ep) != null) EstatesPlugin.looks(ep).reload(ep.getConfig());
        EstatesPlugin.economy(ep, Money.find(ep.owner()));
        if (EstatesPlugin.economy(ep) == null) ep.getLogger().info("No Vault economy found yet: only free plots (price 0) can be rented or bought until one is installed.");
        // help and tab completion ask the switches live; only send online players their command list again
        if (before != null && !before.equals(EstatesPlugin.switches(ep))) {
            try { EstatesPlugin.core(ep).command().refresh(); }
            catch (RuntimeException failure) { ep.getLogger().log(Level.WARNING, "Command list not sent again", failure); }
        }
    }
}
