package com.mystipixel.royalcommon.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class StrictValuesTest {

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    @Test
    void costsAsAdminsWriteThem() {
        assertEquals(5000, StrictValues.parseCost("5000").getAsDouble());
        assertEquals(5000, StrictValues.parseCost("5,000").getAsDouble());
        assertEquals(5000000, StrictValues.parseCost("5_000_000").getAsDouble());
        assertEquals(2500, StrictValues.parseCost("2.5k").getAsDouble());
        assertEquals(1200000, StrictValues.parseCost(" 1.2M ").getAsDouble());
        assertEquals(3e9, StrictValues.parseCost("3b").getAsDouble());
        assertEquals(0, StrictValues.parseCost("0").getAsDouble());
        assertEquals(12.75, StrictValues.parseCost("12.75").getAsDouble());
    }

    @Test
    void anythingElseIsNotACost() {
        for (String bad : List.of("5,000 coins", "", " ", "free", "-5", "5,00", "1,5", "1e9", "NaN", "Infinity",
                "5..0", "k", "5kk", "$5", "0x10", "1 000")) {
            assertTrue(StrictValues.parseCost(bad).isEmpty(), bad);
        }
        assertTrue(StrictValues.parseCost(null).isEmpty());
    }

    @Test
    void aMistypedCostIsAProblemNotFree() throws Exception {
        YamlConfiguration yaml = yaml("""
                plots:
                  cost: "5,000 coins"
                  second: 7500
                  third: "10,000"
                  negative: -1
                """);
        ConfigProblems problems = new ConfigProblems("config.yml");
        assertTrue(StrictValues.cost(yaml, "plots.cost", problems).isEmpty());
        assertEquals(7500, StrictValues.cost(yaml, "plots.second", problems).getAsDouble());
        assertEquals(10000, StrictValues.cost(yaml, "plots.third", problems).getAsDouble());
        assertTrue(StrictValues.cost(yaml, "plots.negative", problems).isEmpty());
        assertTrue(StrictValues.cost(yaml, "plots.absent", problems).isEmpty());
        assertEquals(2, problems.lines().size(), "an absent key is not a problem");
        assertTrue(problems.lines().get(0).startsWith("config.yml: plots.cost: '5,000 coins' is not an amount"),
                problems.lines().get(0));
    }

    @Test
    void problemsNameTheFullPathFromASubsection() throws Exception {
        YamlConfiguration yaml = yaml("plots:\n  cost: nope\n");
        ConfigProblems problems = new ConfigProblems("garden.yml");
        StrictValues.cost(yaml.getConfigurationSection("plots"), "cost", problems);
        assertTrue(problems.lines().get(0).startsWith("garden.yml: plots.cost: "), problems.lines().get(0));
    }

    @Test
    void durations() {
        assertEquals(45_000, StrictValues.parseDurationMillis("45s").getAsLong());
        assertEquals(16_200_000, StrictValues.parseDurationMillis("4h30m").getAsLong());
        assertEquals(3_900_000, StrictValues.parseDurationMillis("1h 5m").getAsLong());
        assertEquals(172_800_000, StrictValues.parseDurationMillis("2D").getAsLong());
        assertEquals(30_000, StrictValues.parseDurationMillis("30").getAsLong());
        assertEquals(0, StrictValues.parseDurationMillis("0").getAsLong());
        for (String bad : List.of("1.5h", "", "h", "5x", "1h30", "-5s", "5 minutes", "99999999999999999999d",
                "9223372036854775807")) {
            assertTrue(StrictValues.parseDurationMillis(bad).isEmpty(), bad);
        }
    }

    @Test
    void aMistypedDurationIsAProblemNotZero() throws Exception {
        YamlConfiguration yaml = yaml("cooldown: 1.5h\nwait: 30\nnap: 2m\n");
        ConfigProblems problems = new ConfigProblems("config.yml");
        assertTrue(StrictValues.durationMillis(yaml, "cooldown", problems).isEmpty());
        assertEquals(30_000, StrictValues.durationMillis(yaml, "wait", problems).getAsLong());
        assertEquals(120_000, StrictValues.durationMillis(yaml, "nap", problems).getAsLong());
        assertEquals(1, problems.lines().size());
        assertFalse(problems.isEmpty());
    }

    @Test
    void wholeNumbersInRange() throws Exception {
        YamlConfiguration yaml = yaml("a: 5\nb: 65\nc: 2.5\nd: '7'\ne: many\n");
        ConfigProblems problems = new ConfigProblems("config.yml");
        assertEquals(5, StrictValues.wholeNumber(yaml, "a", 0, 64, problems).getAsInt());
        assertTrue(StrictValues.wholeNumber(yaml, "b", 0, 64, problems).isEmpty());
        assertTrue(StrictValues.wholeNumber(yaml, "c", 0, 64, problems).isEmpty());
        assertEquals(7, StrictValues.wholeNumber(yaml, "d", 0, 64, problems).getAsInt());
        assertTrue(StrictValues.wholeNumber(yaml, "e", 0, 64, problems).isEmpty());
        assertTrue(StrictValues.wholeNumber(yaml, "absent", 0, 64, problems).isEmpty());
        assertEquals(3, problems.lines().size());
    }

    @Test
    void formatsAtMostTwoUnits() {
        assertEquals("0s", Durations.format(0));
        assertEquals("1s", Durations.format(1));
        assertEquals("30s", Durations.format(30_000));
        assertEquals("1h 5m", Durations.format(3_930_000));
        assertEquals("2d", Durations.format(172_800_000));
        assertEquals("1d 1s", Durations.format(86_401_000));
    }

    @Test
    void aBareNumberKeepsTheUnitTheSettingAlwaysHad() throws Exception {
        YamlConfiguration yaml = yaml("minutes: 5\nticks: 40\nmixed: 90s\n");
        ConfigProblems problems = new ConfigProblems("config.yml");
        assertEquals(300_000, StrictValues.durationMillis(yaml, "minutes", java.util.concurrent.TimeUnit.MINUTES, problems).getAsLong());
        assertEquals(2_000, StrictValues.durationMillis(yaml, "ticks", null, problems).getAsLong());
        assertEquals(90_000, StrictValues.durationMillis(yaml, "mixed", java.util.concurrent.TimeUnit.MINUTES, problems).getAsLong(),
                "a written unit always wins");
        assertTrue(problems.isEmpty());
    }
}
