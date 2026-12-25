package com.mystipixel.royalcommon.text;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.ChatColor;
import org.junit.jupiter.api.Test;

class ColorsTest {

    @Test
    void codesAndHexColoursBothWork() {
        assertEquals("§aGo §x§f§f§8§8§0§0§lnow", Colors.legacy("&aGo &#FF8800&lnow"));
        assertEquals("", Colors.legacy(null));
    }

    @Test
    void whatIsNotAColourStaysAsWritten() {
        for (String text : new String[]{"Tom & Jerry", "&#12345", "&#gggggg", "#ff8800", "a&", "$1 \\ &z"}) {
            assertEquals(text, Colors.legacy(text));
        }
    }

    @Test
    void theGameReadsTheResultAsTheSameColour() {
        Component expected = Component.text().append(Component.text("a", TextColor.color(0x12ab9f)))
                .append(Component.text("b", NamedTextColor.RED)).build();
        LegacyComponentSerializer reader = LegacyComponentSerializer.legacySection();
        assertEquals(expected.compact(), reader.deserialize(Colors.legacy("&#12aB9fa&cb")).compact());
        assertEquals("ab", ChatColor.stripColor(Colors.legacy("&#12aB9fa&cb")));
    }

    @Test
    void theAmpersandSerializerReadsTheSameForm() {
        assertEquals(LegacyComponentSerializer.legacySection().deserialize(Colors.legacy("&#12ab9fhi &lyou")).compact(),
                LegacyComponentSerializer.legacyAmpersand().deserialize("&#12ab9fhi &lyou").compact());
    }
}
