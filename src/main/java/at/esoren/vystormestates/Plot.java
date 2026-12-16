package at.esoren.vystormestates;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;

/** One rentable or buyable plot: a cuboid, its price, its current owner and members, and the signs that sell it. */
public final class Plot {
    public enum Mode { RENT, BUY }
    /** Independent additional rights; existing permanent members and temporary builders retain all rights. */
    public enum Role { VISITOR, CONTAINER, BUILD }
    // changed by the owner's commands, read by protection on every region thread (Folia): synchronized
    public final Map<UUID, Set<Role>> roles = java.util.Collections.synchronizedMap(new LinkedHashMap<>());

    /** A sign position selling this plot. */
    public record SignAt(String world, int x, int y, int z) {
        static SignAt parse(String key) {
            String[] parts = key.split(";");
            if (parts.length != 4) return null;
            try { return new SignAt(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3])); }
            catch (NumberFormatException invalid) { return null; }
        }
        String key() { return world + ";" + x + ";" + y + ";" + z; }
    }

    UUID id = UUID.randomUUID();
    boolean legacySnapshot;
    public final String name;
    public final String world;
    public final int minX, minY, minZ, maxX, maxY, maxZ;
    public Mode mode;
    public double price;
    /** Rent: length of one period in milliseconds; maximum rented time ahead. */
    public long period, maxAhead;
    public UUID owner;
    public String ownerName;
    public long until;
    long warningDeadline, recoveryUntil, inactivityWarning;
    /**
     * Backup of who held the plot when it was freed for inactivity (1.25.0), so an admin can give it back from
     * /estates admin. Kept only while nobody else owns the plot.
     */
    UUID formerOwner;
    String formerOwnerName;
    long freedAt;
    final Set<UUID> formerMembers = new LinkedHashSet<>();
    String lastAuctionAward, recoveryReason;
    boolean pendingRestore, announceAfterRestore;
    double legacyRent = Double.NaN;
    double acceptedRent = Double.NaN, paidPurchase = Double.NaN;
    private final java.util.SortedMap<Long, Double> payments = new java.util.TreeMap<>();

    void recordPayment(long end, double amount) {
        if (mode == Mode.BUY) paidPurchase = amount;
        else {
            payments.headMap(end - Math.max(maxAhead, period)).clear();
            payments.put(end, amount);
        }
        until = end;
        warningDeadline = recoveryUntil = 0;
    }

    /** Pay the next period automatically when the rent runs out (if the owner can afford it). */
    public boolean autoRenew;
    /** Price the owner asks from other players (resale); 0 = not offered. */
    public double resalePrice;
    boolean resaleSuspended;
    /** Owner's welcome line shown to players walking in; null = none. Cleared when the plot changes hands. */
    public String greeting;
    /** Temporary builders: player UUID to absolute expiry time, also while offline. */
    public final Map<UUID, Long> guests = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
    public final Set<UUID> members = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
    public final List<SignAt> signs = new java.util.concurrent.CopyOnWriteArrayList<>();

    public Plot(String name, String world, int x1, int y1, int z1, int x2, int y2, int z2, Mode mode, double price, long period, long maxAhead) {
        this.name = name;
        this.world = world;
        this.minX = Math.min(x1, x2); this.maxX = Math.max(x1, x2);
        this.minY = Math.min(y1, y2); this.maxY = Math.max(y1, y2);
        this.minZ = Math.min(z1, z2); this.maxZ = Math.max(z1, z2);
        this.mode = mode;
        this.price = price;
        this.period = period;
        this.maxAhead = maxAhead;
    }

    public boolean contains(String world, int x, int y, int z) {
        return this.world.equals(world) && x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean overlaps(Plot other) {
        return world.equals(other.world) && minX <= other.maxX && maxX >= other.minX && minY <= other.maxY && maxY >= other.minY
                && minZ <= other.maxZ && maxZ >= other.minZ;
    }

    public long volume() { return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1); }

    /** Only a member of an owned plot can resign; ownership is never given up here. */
    public boolean resign(UUID player) {
        return owned() && !player.equals(owner) && members.remove(player);
    }

    public boolean owned() { return owner != null; }

    /** Owner, permanent members and guests whose deadline has not passed may build. */
    public boolean mayBuild(UUID player) { return mayBuild(player, System.currentTimeMillis()); }

    boolean mayBuild(UUID player, long now) {
        return may(player, Role.BUILD, now);
    }

    public boolean may(UUID player, Role role, long now) {
        return may(player, role, now, true, true, true);
    }

    /** Like {@link #may(UUID, Role, long)}; members, guests or roles that are switched off grant nothing (they stay stored). */
    public boolean may(UUID player, Role role, long now, boolean membersOn, boolean guestsOn, boolean rolesOn) {
        return owned() && (player.equals(owner) || membersOn && members.contains(player) || guestsOn && guests.getOrDefault(player, 0L) > now
                || rolesOn && roles.getOrDefault(player, Set.of()).contains(role));
    }

    boolean grantRole(UUID player, Role role, boolean enabled) {
        if (!owned() || player.equals(owner) || members.contains(player) || guests.getOrDefault(player, 0L) > System.currentTimeMillis()) return false;
        Set<Role> grants = new LinkedHashSet<>(roles.getOrDefault(player, Set.of()));
        if (enabled && grants.isEmpty() && roles.size() >= 50) return false;
        if (enabled) grants.add(role); else grants.remove(role);
        if (grants.isEmpty()) roles.remove(player); else roles.put(player, Set.copyOf(grants));
        return true;
    }

    /** Replace a guest deadline, never a permanent membership. Existing guests can be renewed at the limit. */
    boolean grantGuest(UUID player, long now, long duration, long maximum, int limit) {
        if (!owned() || player.equals(owner) || members.contains(player) || duration <= 0 || duration > maximum
                || now > Long.MAX_VALUE - duration) return false;
        expireGuests(now);
        if (!guests.containsKey(player) && guests.size() >= limit) return false;
        guests.put(player, now + duration);
        return true;
    }

    boolean expireGuests(long now) { return guests.values().removeIf(end -> end <= now); }

    /** A rent ran out ({@code now} past {@code until}). Bought plots never expire. */
    public boolean expired(long now) { return mode == Mode.RENT && owner != null && until > 0 && now >= until; }

    /**
     * New end of a rent when one more period is paid at {@code now}: from now for a new tenant, otherwise appended to
     * the running time. Returns -1 when that would exceed {@code maxAhead} from now.
     */
    public long extendedUntil(long now) {
        long base = owner == null || until < now ? now : until;
        if (period <= 0 || base > Long.MAX_VALUE - period) return -1;
        long next = base + period;
        return next - now > maxAhead ? -1 : next;
    }

    /** The running rent ends within {@code warnBefore} but has not ended yet: time to warn the owner. */
    public boolean endsSoon(long now, long warnBefore) {
        return mode == Mode.RENT && owner != null && until > now && until - now < warnBefore;
    }

    /**
     * Nobody of owner and members was online for {@code freeAfter} ({@code lastSeen} = latest login or logout of any of
     * them, 0 = unknown). Off when {@code freeAfter} is 0; an unknown last visit never frees a plot.
     */
    public boolean abandoned(long lastSeen, long now, long freeAfter) {
        return freeAfter > 0 && owner != null && lastSeen > 0 && now - lastSeen >= freeAfter;
    }

    /** Money back when a tenant leaves early: the unused share of the paid periods times {@code fraction}. */
    public double refund(long now, double fraction) {
        if (mode == Mode.BUY) return Math.max(0, (Double.isNaN(paidPurchase) ? price : paidPurchase) * fraction);
        if (until <= now || period <= 0) return 0;
        double value = 0;
        long legacyEnd = payments.isEmpty() ? until : payments.firstKey() - period;
        if (legacyEnd > now) value = (Double.isNaN(legacyRent) ? price : legacyRent) * ((legacyEnd - now) / (double) period);
        for (var entry : payments.tailMap(now).entrySet())
            value += entry.getValue() * Math.min(1, (entry.getKey() - now) / (double) period);
        return Math.max(0, value * fraction);
    }

    /** The owner offers the plot to other players. */
    public boolean forResale() { return owner != null && resalePrice > 0 && !resaleSuspended; }

    /** The owner may put this plot up for resale: owned, and bought (rented plots only when allowed). */
    public boolean mayResell(boolean rentedToo) { return owner != null && (mode == Mode.BUY || rentedToo); }

    /** What the seller gets for a resale of {@code price} when {@code tax} (0..1) goes to the server. */
    public static double sellerShare(double price, double tax) { return Math.max(0, price * (1 - Math.clamp(tax, 0, 1))); }

    /** Hands the plot to a buyer: new owner, no members, no auto-renew, no longer offered. The rent end stays. */
    public void handOver(UUID newOwner, String newOwnerName) {
        warningDeadline = recoveryUntil = inactivityWarning = 0;
        owner = newOwner;
        ownerName = newOwnerName;
        members.clear();
        guests.clear();
        roles.clear();
        autoRenew = false;
        resalePrice = 0;
        greeting = null;
    }


    /** A greeting as typed: control characters dropped, spaces collapsed, at most {@code max} characters; blank = null. */
    public static String cleanGreeting(String raw, int max) {
        if (raw == null) return null;
        String text = raw.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
        if (text.isEmpty() || max <= 0) return null;
        return text.length() > max ? text.substring(0, max).strip() : text;
    }
    /** Remembers owner and members, then frees the plot (inactive owners). */
    void freeForInactivity(long now) {
        UUID previous = owner;
        String previousName = ownerName;
        Set<UUID> previousMembers = new LinkedHashSet<>(members);
        clearOwner();
        remember(previous, previousName, previousMembers, now);
    }

    void remember(UUID previous, String previousName, java.util.Collection<UUID> previousMembers, long now) {
        if (previous == null || owner != null) return;
        formerOwner = previous;
        formerOwnerName = previousName;
        formerMembers.clear();
        formerMembers.addAll(previousMembers);
        freedAt = now;
    }

    /** Freed for inactivity and not taken by anybody since. */
    boolean mayGiveBack() { return owner == null && formerOwner != null; }

    /** Hands the plot back to the remembered owner and members; a rented plot gets one paid period from now, free of charge. */
    boolean giveBack(long now) {
        if (!mayGiveBack()) return false;
        owner = formerOwner;
        ownerName = formerOwnerName;
        members.addAll(formerMembers);
        acceptedRent = price;
        recordPayment(mode == Mode.RENT ? now + period : 0, 0);
        forgetFormer();
        return true;
    }

    void forgetFormer() {
        formerOwner = null;
        formerOwnerName = null;
        formerMembers.clear();
        freedAt = 0;
    }

    public void clearOwner() {
        payments.clear();
        paidPurchase = acceptedRent = legacyRent = Double.NaN;
        warningDeadline = recoveryUntil = inactivityWarning = 0;
        owner = null;
        ownerName = null;
        until = 0;
        autoRenew = false;
        resalePrice = 0;
        greeting = null;
        members.clear();
        guests.clear();
        roles.clear();
    }

    // ------------------------------------------------------------------ YAML

    void write(ConfigurationSection c) {
        c.set("rent-warning", warningDeadline == 0 ? null : warningDeadline);
        c.set("recovery-reason", recoveryUntil == 0 ? null : recoveryReason);
        c.set("recovery", recoveryUntil == 0 ? null : recoveryUntil);
        c.set("inactive-warning", inactivityWarning == 0 ? null : inactivityWarning);
        boolean former = mayGiveBack();
        c.set("former-owner", former ? formerOwner.toString() : null);
        c.set("former-owner-name", former ? formerOwnerName : null);
        c.set("former-members", former && !formerMembers.isEmpty() ? formerMembers.stream().map(UUID::toString).toList() : null);
        c.set("freed-at", former ? freedAt : null);
        c.set("restore-pending", pendingRestore ? true : null);
        c.set("announce-restored", announceAfterRestore ? true : null);
        c.set("legacy-rent", Double.isNaN(legacyRent) ? null : legacyRent);
        c.set("accepted-rent", Double.isNaN(acceptedRent) ? null : acceptedRent);
        c.set("paid-purchase", Double.isNaN(paidPurchase) ? null : paidPurchase);
        c.set("payments", null);
        payments.forEach((end, amount) -> c.set("payments." + end, amount));
        c.set("last-auction-award", lastAuctionAward);
        c.set("id", id.toString());
        c.set("legacy-snapshot", legacySnapshot ? true : null);
        c.set("world", world);
        c.set("min", List.of(minX, minY, minZ));
        c.set("max", List.of(maxX, maxY, maxZ));
        c.set("mode", mode.name().toLowerCase(Locale.ROOT));
        c.set("price", price);
        c.set("period", Durations.format(period));
        c.set("max-ahead", Durations.format(maxAhead));
        c.set("owner", owner == null ? null : owner.toString());
        c.set("owner-name", ownerName);
        c.set("until", until == 0 ? null : until);
        c.set("auto-renew", autoRenew ? true : null);
        c.set("resale-price", owned() && resalePrice > 0 ? resalePrice : null);
        c.set("greeting", owner == null ? null : greeting);
        c.set("guests", null);
        if (owned()) guests.forEach((id, end) -> c.set("guests." + id, end));
        c.set("members", List.copyOf(members).stream().map(UUID::toString).toList());
        c.set("roles", null);
        if (owned()) roles.forEach((id, values) -> c.set("roles." + id, values.stream().map(Enum::name).sorted().toList()));
        c.set("signs", signs.stream().map(SignAt::key).toList());
    }

    static Plot read(String name, ConfigurationSection c) {
        if (name.contains("/") || name.contains("\\") || name.contains(":")) throw new IllegalArgumentException("Invalid plot name");
        List<Integer> min = c.getIntegerList("min"), max = c.getIntegerList("max");
        if (min.size() != 3 || max.size() != 3) throw new IllegalArgumentException("min/max need three numbers");
        Mode mode = "buy".equalsIgnoreCase(c.getString("mode")) ? Mode.BUY : Mode.RENT;
        if (!Double.isFinite(c.getDouble("price")) || !Double.isFinite(c.getDouble("resale-price", 0)))
            throw new IllegalArgumentException("prices must be finite");
        Plot plot = new Plot(name, c.getString("world", "world"), min.get(0), min.get(1), min.get(2), max.get(0), max.get(1), max.get(2), mode,
                Math.max(0, c.getDouble("price")), Durations.parse(c.getString("period", "7d")), Durations.parse(c.getString("max-ahead", "30d")));
        if (c.contains("id")) plot.id = UUID.fromString(c.getString("id"));
        else plot.id = UUID.nameUUIDFromBytes(("estates:" + name.toLowerCase(Locale.ROOT)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        plot.legacySnapshot = c.getBoolean("legacy-snapshot", !c.contains("id"));
        plot.lastAuctionAward = c.getString("last-auction-award");
        plot.pendingRestore = c.getBoolean("restore-pending");
        plot.announceAfterRestore = c.getBoolean("announce-restored");
        String former = c.getString("former-owner");
        if (former != null && c.getString("owner") == null) {
            try {
                plot.formerOwner = UUID.fromString(former);
                plot.formerOwnerName = c.getString("former-owner-name", "?");
                plot.freedAt = c.getLong("freed-at");
                for (String member : c.getStringList("former-members")) {
                    try { plot.formerMembers.add(UUID.fromString(member)); } catch (IllegalArgumentException ignored) { }
                }
            } catch (IllegalArgumentException broken) { plot.forgetFormer(); }
        }
        String owner = c.getString("owner");
        if (owner != null) {
            plot.owner = UUID.fromString(owner);
            plot.warningDeadline = c.getLong("rent-warning");
            plot.recoveryReason = c.getString("recovery-reason");
            plot.recoveryUntil = c.getLong("recovery");
            plot.inactivityWarning = c.getLong("inactive-warning");
            plot.legacyRent = c.getDouble("legacy-rent", plot.price);
            plot.acceptedRent = c.getDouble("accepted-rent", plot.price);
            plot.paidPurchase = c.getDouble("paid-purchase", plot.price);
            ConfigurationSection paid = c.getConfigurationSection("payments");
            if (paid != null) for (String end : paid.getKeys(false)) plot.payments.put(Long.parseLong(end), paid.getDouble(end));
            plot.ownerName = c.getString("owner-name", "?");
            plot.until = c.getLong("until", 0);
            plot.autoRenew = c.getBoolean("auto-renew", false);
            plot.resalePrice = Math.max(0, c.getDouble("resale-price", 0));
            plot.greeting = cleanGreeting(c.getString("greeting"), 200);
        }
        for (String member : c.getStringList("members")) {
            try { plot.members.add(UUID.fromString(member)); } catch (IllegalArgumentException ignored) { }
        }
        ConfigurationSection guests = c.getConfigurationSection("guests");
        ConfigurationSection roles = c.getConfigurationSection("roles");
        if (plot.owned() && roles != null) for (String id : roles.getKeys(false)) {
            try {
                UUID player = UUID.fromString(id);
                for (String role : roles.getStringList(id)) {
                    try { plot.grantRole(player, Role.valueOf(role), true); } catch (IllegalArgumentException ignored) { }
                }
            } catch (IllegalArgumentException ignored) { }
        }
        if (plot.owned() && guests != null) for (String id : guests.getKeys(false)) {
            try {
                long end = guests.getLong(id);
                if (end > 0) plot.guests.put(UUID.fromString(id), end);
            } catch (IllegalArgumentException ignored) { }
        }
        for (String sign : c.getStringList("signs")) {
            SignAt at = SignAt.parse(sign);
            if (at != null) plot.signs.add(at);
        }
        return plot;
    }
}
