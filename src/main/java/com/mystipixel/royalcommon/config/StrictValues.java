package com.mystipixel.royalcommon.config;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Reads costs, durations and counts so that a typo is reported instead of becoming zero.
 *
 * <p>Every method returns empty both for a key that is absent and for one that is unreadable. Only the
 * unreadable one adds to the {@link ConfigProblems}. A caller applies its default for an absent key, and must
 * treat an unreadable one as "cannot be bought" or "keep the old value", never as free.
 */
public final class StrictValues {

    // 5000, 5,000, 5_000, 2.5k, 1.2m, 3b
    private static final Pattern COST = Pattern.compile("(\\d{1,3}(?:[,_]\\d{3})+|\\d+)(\\.\\d+)?\\s*([kmb])?");
    private static final Pattern DURATION_PART = Pattern.compile("(\\d+)\\s*([dhms])\\s*");
    private static final Pattern WHOLE = Pattern.compile("[+-]?\\d+");

    private StrictValues() {
    }

    /**
     * An amount of money, zero or more. An explicit 0 is a valid cost (free on purpose); decimals are kept as
     * written, and rounding to the currency's digits is the economy hook's job.
     */
    public static OptionalDouble cost(ConfigurationSection section, String path, ConfigProblems problems) {
        Object raw = section == null ? null : section.get(path);
        if (raw == null) {
            return OptionalDouble.empty();
        }
        OptionalDouble cost = raw instanceof Number number ? finite(number.doubleValue()) : parseCost(raw.toString());
        if (cost.isEmpty()) {
            problems.add(path(section, path), "'" + raw + "' is not an amount (use a number such as 5000, 5,000 or 2.5k)");
        }
        return cost;
    }

    /** A length of time in milliseconds, zero or more. A bare number is seconds. */
    public static OptionalLong durationMillis(ConfigurationSection section, String path, ConfigProblems problems) {
        return durationMillis(section, path, TimeUnit.SECONDS, problems);
    }

    /**
     * A length of time in milliseconds, zero or more.
     *
     * @param bareUnit what a number without a unit means. Pass what the key has always meant (minutes, or
     *                 {@code null} for ticks), so moving an existing setting to this parser changes nothing.
     */
    public static OptionalLong durationMillis(ConfigurationSection section, String path, TimeUnit bareUnit,
                                              ConfigProblems problems) {
        Object raw = section == null ? null : section.get(path);
        if (raw == null) {
            return OptionalLong.empty();
        }
        OptionalLong millis = parseDurationMillis(raw.toString(), bareUnit);
        if (millis.isEmpty()) {
            problems.add(path(section, path), "'" + raw + "' is not a duration (use for example 45s, 4h30m, 2d,"
                    + " or a whole number of " + (bareUnit == null ? "ticks" : bareUnit.name().toLowerCase(Locale.ROOT))
                    + ")");
        }
        return millis;
    }

    /** A whole number from min to max, both included. */
    public static OptionalInt wholeNumber(ConfigurationSection section, String path, int min, int max,
                                          ConfigProblems problems) {
        Object raw = section == null ? null : section.get(path);
        if (raw == null) {
            return OptionalInt.empty();
        }
        Long value = null;
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            value = ((Number) raw).longValue();
        } else if (raw instanceof String text && WHOLE.matcher(text.trim()).matches() && text.trim().length() <= 18) {
            value = Long.parseLong(text.trim());
        }
        if (value == null || value < min || value > max) {
            problems.add(path(section, path), "'" + raw + "' is not a whole number from " + min + " to " + max);
            return OptionalInt.empty();
        }
        return OptionalInt.of(value.intValue());
    }

    /** {@code "5000"}, {@code "5,000"}, {@code "5_000"}, {@code "2.5k"}, {@code "1.2m"}, {@code "3b"}; empty for anything else. */
    public static OptionalDouble parseCost(String text) {
        if (text == null) {
            return OptionalDouble.empty();
        }
        Matcher matcher = COST.matcher(text.trim().toLowerCase(Locale.ROOT));
        if (!matcher.matches()) {
            return OptionalDouble.empty();
        }
        String digits = matcher.group(1).replace(",", "").replace("_", "");
        BigDecimal amount = new BigDecimal(digits + (matcher.group(2) == null ? "" : matcher.group(2)));
        String suffix = matcher.group(3);
        if (suffix != null) {
            amount = amount.movePointRight(switch (suffix) {
                case "k" -> 3;
                case "m" -> 6;
                default -> 9;
            });
        }
        return finite(amount.doubleValue());
    }

    /**
     * {@code "45s"}, {@code "4h30m"}, {@code "1h 5m"}, {@code "2d"}, {@code "0"}, or a whole number of
     * seconds; empty for anything else, fractions included.
     */
    public static OptionalLong parseDurationMillis(String text) {
        return parseDurationMillis(text, TimeUnit.SECONDS);
    }

    /** As {@link #parseDurationMillis(String)}, with a number without a unit read as bareUnit, or ticks when null. */
    public static OptionalLong parseDurationMillis(String text, TimeUnit bareUnit) {
        if (text == null) {
            return OptionalLong.empty();
        }
        String trimmed = text.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return OptionalLong.empty();
        }
        try {
            if (trimmed.chars().allMatch(Character::isDigit)) {
                long bare = Long.parseLong(trimmed);
                return OptionalLong.of(bareUnit == null ? Math.multiplyExact(bare, 50L)
                        : Math.multiplyExact(bare, bareUnit.toMillis(1)));
            }
            Matcher part = DURATION_PART.matcher(trimmed);
            long total = 0;
            int end = 0;
            while (part.lookingAt()) {
                long unit = switch (part.group(2).charAt(0)) {
                    case 'd' -> 86_400_000L;
                    case 'h' -> 3_600_000L;
                    case 'm' -> 60_000L;
                    default -> 1_000L;
                };
                total = Math.addExact(total, Math.multiplyExact(Long.parseLong(part.group(1)), unit));
                end = part.end();
                part.region(end, trimmed.length());
            }
            return end == trimmed.length() ? OptionalLong.of(total) : OptionalLong.empty();
        } catch (ArithmeticException | NumberFormatException tooLarge) {
            return OptionalLong.empty();
        }
    }

    private static OptionalDouble finite(double value) {
        return Double.isFinite(value) && value >= 0 ? OptionalDouble.of(value) : OptionalDouble.empty();
    }

    private static String path(ConfigurationSection section, String path) {
        String at = section.getCurrentPath();
        return at == null || at.isEmpty() ? path : at + "." + path;
    }
}
