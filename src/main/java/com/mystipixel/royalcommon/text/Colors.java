package com.mystipixel.royalcommon.text;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.ChatColor;

/**
 * Colours in text from a config: {@code &a} codes and {@code &#RRGGBB}, the same in every plugin.
 *
 * <p>The result is a legacy string, for {@code sendMessage(String)}, menu titles and the like. A plugin that
 * builds components can use Adventure's {@code legacyAmpersand()} directly, which reads both forms already.
 */
public final class Colors {

    private static final Pattern HEX = Pattern.compile("&#([0-9a-fA-F]{6})");

    private Colors() {
    }

    /**
     * Translate the template first and fill in player names and other foreign text afterwards, or a player can
     * colour the line. Null reads as an empty text.
     */
    public static String legacy(String text) {
        if (text == null) {
            return "";
        }
        // &#ff8800 is written §x§f§f§8§8§0§0
        String hex = HEX.matcher(text).replaceAll(match ->
                Matcher.quoteReplacement("&x" + match.group(1).replaceAll(".", "&$0")));
        return ChatColor.translateAlternateColorCodes('&', hex);
    }
}
