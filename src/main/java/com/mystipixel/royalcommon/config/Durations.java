package com.mystipixel.royalcommon.config;

/** Durations as text. Parsing is in {@link StrictValues}. */
public final class Durations {

    private Durations() {
    }

    /** At most two units, rounded up to the second: {@code 1h 5m}, {@code 30s}, {@code 0s}. */
    public static String format(long millis) {
        long seconds = Math.max(0, millis / 1000 + (millis % 1000 > 0 ? 1 : 0));
        long[] amounts = {seconds / 86_400, seconds % 86_400 / 3_600, seconds % 3_600 / 60, seconds % 60};
        char[] units = {'d', 'h', 'm', 's'};
        StringBuilder out = new StringBuilder();
        int parts = 0;
        for (int i = 0; i < amounts.length && parts < 2; i++) {
            if (amounts[i] > 0) {
                if (out.length() > 0) {
                    out.append(' ');
                }
                out.append(amounts[i]).append(units[i]);
                parts++;
            }
        }
        return out.length() == 0 ? "0s" : out.toString();
    }
}
