package com.mystipixel.royalcommon.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

class UntradeableKeysTest {

    @Test
    void parsesKeysAndNamespacesAndWarnsAboutTheRest() {
        List<String> warnings = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setFilter(record -> {
            warnings.add(record.getMessage());
            return false;
        });
        assertFalse(UntradeableKeys.parse(UntradeableKeys.DEFAULTS, logger).isEmpty());
        assertFalse(UntradeableKeys.parse(List.of(" RoyalJoin:* "), logger).isEmpty());
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertTrue(UntradeableKeys.parse(List.of("no-colon", "bad key:x", ""), logger).isEmpty());
        assertEquals(2, warnings.size());
    }
}
