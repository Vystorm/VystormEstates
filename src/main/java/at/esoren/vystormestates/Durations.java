package at.esoren.vystormestates;

import java.util.Locale;

/** "7d", "12h", "1d12h", "30m" ↔ milliseconds. */
public final class Durations {
    private Durations() {}

    public static long parse(String text) {
        try { return parseExact(text); }
        catch (ArithmeticException overflow) { throw new IllegalArgumentException("duration too large: " + text, overflow); }
    }

    private static long parseExact(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("empty duration");
        long total = 0, number = 0;
        boolean digits = false;
        for (char c : text.trim().toLowerCase(Locale.ROOT).toCharArray()) {
            if (c >= '0' && c <= '9') { number = Math.addExact(Math.multiplyExact(number, 10), c - '0'); digits = true; continue; }
            if (!digits) throw new IllegalArgumentException("bad duration: " + text);
            total = Math.addExact(total, Math.multiplyExact(number, switch (c) {
                case 'w' -> 7 * 86_400_000L;
                case 'd' -> 86_400_000L;
                case 'h' -> 3_600_000L;
                case 'm' -> 60_000L;
                case 's' -> 1_000L;
                default -> throw new IllegalArgumentException("bad duration: " + text);
            }));
            number = 0;
            digits = false;
        }
        if (digits) throw new IllegalArgumentException("missing unit in: " + text);
        if (total <= 0) throw new IllegalArgumentException("duration must be positive: " + text);
        return total;
    }

    /** Compact form, largest units first: 90000000 → "1d1h". */
    public static String format(long millis) {
        if (millis <= 0) return "0m";
        long seconds = Math.max(1, millis / 1_000L);
        long minutes = seconds / 60;
        long days = minutes / 1440, hours = minutes / 60 % 24, rest = minutes % 60;
        StringBuilder out = new StringBuilder();
        if (days > 0) out.append(days).append('d');
        if (hours > 0) out.append(hours).append('h');
        if (rest > 0) out.append(rest).append('m');
        if (seconds % 60 > 0) out.append(seconds % 60).append('s');
        return out.toString();
    }
}
