package com.mystipixel.royalcommon.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MissingKeysTest {

    static final String SHIPPED = """
            # RoyalTest settings
            fee: 10
            # how many listings a player may have
            limits:
              max-listings: 5
              # the highest price allowed
              max-price: 1000
            # shown when a sale completes
            sold-message: "&aSold!"   # supports colours
            levels:
              one:
                cost: 100
              two:
                cost: 200
            rewards:
              daily:
                coins: 5
            """;

    @TempDir
    Path dir;

    private final Map<String, String> jar = new HashMap<>();

    private ConfigFile load(String own) throws Exception {
        jar.put("config.yml", SHIPPED);
        Files.writeString(dir.resolve("config.yml"), own);
        Function<String, InputStream> resources = name -> jar.containsKey(name)
                ? new ByteArrayInputStream(jar.get(name).getBytes(StandardCharsets.UTF_8)) : null;
        ConfigFile config = ConfigFile.of(dir.toFile(), "config.yml", resources, Logger.getLogger("MissingKeysTest")).build();
        config.load();
        return config;
    }

    private String onDisk() throws IOException {
        return Files.readString(dir.resolve("config.yml"));
    }

    @Test
    void addsNewKeysWithTheirCommentsAndKeepsEverythingElse() throws Exception {
        String own = """
                # my server, do not touch
                fee: 250
                limits:
                  # raised for the event
                  max-listings: 9
                levels:
                  one:
                    cost: 100
                rewards:
                  daily:
                    coins: 5
                """;
        ConfigFile config = load(own);
        MissingKeys.Result result = MissingKeys.in(config).keepAsIs("levels", "rewards").apply();

        assertEquals(List.of("limits.max-price", "sold-message"), result.keys());
        String text = onDisk();
        assertTrue(text.contains("# my server, do not touch"), text);
        assertTrue(text.contains("# raised for the event"), text);
        assertTrue(text.contains("# the highest price allowed"), text);
        assertTrue(text.contains("# shown when a sale completes"), text);
        assertTrue(text.contains("# supports colours"), text);

        YamlConfiguration after = YamlConfiguration.loadConfiguration(dir.resolve("config.yml").toFile());
        assertEquals(250, after.getInt("fee"));
        assertEquals(9, after.getInt("limits.max-listings"));
        assertEquals(1000, after.getInt("limits.max-price"));
        assertEquals("&aSold!", after.getString("sold-message"));
        assertFalse(after.isSet("levels.two"), "an entry the admin deleted from a list section must not come back");
        assertEquals(List.of("fee", "limits", "sold-message", "levels", "rewards"), List.copyOf(after.getKeys(false)),
                "a new key goes after the one it follows in the shipped file");

        assertNotNull(result.backup());
        assertEquals(own, Files.readString(result.backup().toPath()));
        assertEquals(1000, config.yaml().getInt("limits.max-price"), "the ConfigFile was reloaded");
    }

    @Test
    void writesNothingWhenNothingIsMissing() throws Exception {
        ConfigFile config = load(SHIPPED);
        MissingKeys.Result result = MissingKeys.in(config).apply();
        assertTrue(result.keys().isEmpty());
        assertNull(result.backup());
        assertEquals(SHIPPED, onDisk());
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void aListSectionThatIsMissingEntirelyIsAddedWhole() throws Exception {
        ConfigFile config = load("fee: 1\nlimits:\n  max-listings: 5\n  max-price: 1000\nsold-message: hi\nrewards: {}\n");
        MissingKeys.Result result = MissingKeys.in(config).keepAsIs("levels", "rewards").apply();
        assertEquals(List.of("levels", "levels.one", "levels.one.cost", "levels.two", "levels.two.cost"), result.keys());
        YamlConfiguration after = YamlConfiguration.loadConfiguration(dir.resolve("config.yml").toFile());
        assertEquals(200, after.getInt("levels.two.cost"));
        assertFalse(after.isSet("rewards.daily"), "an emptied list section stays empty");
    }

    @Test
    void aSectionTheAdminReplacedWithAValueIsLeftAlone() throws Exception {
        ConfigFile config = load("fee: 1\nlimits: none\nsold-message: hi\nlevels: {}\nrewards: {}\n");
        MissingKeys.Result result = MissingKeys.in(config).keepAsIs("levels", "rewards").apply();
        assertTrue(result.keys().isEmpty(), result.keys().toString());
        assertEquals("none", YamlConfiguration.loadConfiguration(dir.resolve("config.yml").toFile()).getString("limits"));
    }

    @Test
    void neverWritesAFileThatBrokeSinceItWasLoaded() throws Exception {
        ConfigFile config = load("fee: 250\n");
        String broken = "fee: 250\nlimits: [\n";
        Files.writeString(dir.resolve("config.yml"), broken);
        assertThrows(BadYamlException.class, () -> MissingKeys.in(config).apply());
        assertEquals(broken, onDisk());
    }

    @Test
    void keepsOnlyTheNewestBackups() throws Exception {
        for (int i = 1; i <= 5; i++) {
            Files.writeString(dir.resolve("config.yml.bak-2026010" + i + "-000000"), "old " + i);
        }
        ConfigFile config = load("fee: 250\n");
        MissingKeys.Result result = MissingKeys.in(config).apply();
        assertFalse(result.keys().isEmpty());
        try (var files = Files.list(dir)) {
            List<String> backups = files.map(path -> path.getFileName().toString())
                    .filter(name -> name.contains(".bak-")).sorted().toList();
            assertEquals(3, backups.size(), backups.toString());
            assertEquals("config.yml.bak-20260104-000000", backups.get(0));
            assertEquals(result.backup().getName(), backups.get(2));
        }
    }

    @Test
    void aSectionEmptiedByTheAdminStaysEmpty() throws Exception {
        ConfigFile config = load("fee: 250\nlevels:\n");
        MissingKeys.Result result = MissingKeys.in(config).keepAsIs("levels").apply();
        assertTrue(result.keys().stream().noneMatch(key -> key.startsWith("levels")), result.keys().toString());
        ConfigFile next = load(Files.readString(dir.resolve("config.yml")));
        assertTrue(MissingKeys.in(next).keepAsIs("levels").apply().keys().isEmpty(), "nor on the start after that");
    }

    @Test
    void sectionsWithoutDefaultsAreNeverAdded() throws Exception {
        jar.put("config.yml", SHIPPED);
        Files.writeString(dir.resolve("config.yml"), "fee: 250\nlevels:\n  one:\n    cost: 100\n");
        ConfigFile config = ConfigFile.of(dir.toFile(), "config.yml",
                name -> new ByteArrayInputStream(jar.get(name).getBytes(StandardCharsets.UTF_8)),
                Logger.getLogger("MissingKeysTest")).noDefaultsUnder("levels", "rewards").build();
        config.load();
        List<String> keys = MissingKeys.in(config).apply().keys();
        assertTrue(keys.contains("limits.max-price"));
        assertTrue(keys.stream().noneMatch(key -> key.startsWith("levels") || key.startsWith("rewards")), keys.toString());
    }

    @Test
    void settingsLeftOutAreNeverWritten() throws Exception {
        ConfigFile config = load("fee: 250\n");
        MissingKeys.Result result = MissingKeys.in(config).leaveOut("limits.max-price", "rewards").apply();
        assertTrue(result.keys().contains("limits.max-listings"), result.keys().toString());
        assertFalse(result.keys().contains("limits.max-price"));
        assertFalse(onDisk().contains("max-price"), onDisk());
        assertFalse(onDisk().contains("highest price"), "its comment stays out as well");
        assertFalse(onDisk().contains("rewards"));
    }

    @Test
    void aSectionWithNothingLeftIsLeftOutWithoutHoldingUpItsNeighbours() throws Exception {
        jar.put("config.yml", "fee: 1\na:\n  # about b\n  b:\n    c: 1\n  d: 2\n");
        Files.writeString(dir.resolve("config.yml"), "fee: 3\n");
        ConfigFile config = ConfigFile.of(dir.toFile(), "config.yml",
                name -> new ByteArrayInputStream(jar.get(name).getBytes(StandardCharsets.UTF_8)),
                Logger.getLogger("MissingKeysTest")).build();
        config.load();
        assertEquals(List.of("a", "a.d"), MissingKeys.in(config).leaveOut("a.b.c").apply().keys());
        assertEquals("fee: 3\na:\n  d: 2\n", onDisk());
    }

    @Test
    void applyAndLogSaysWhetherTheFileChanged() throws Exception {
        assertTrue(MissingKeys.in(load("fee: 250\n")).applyAndLog());
        assertFalse(MissingKeys.in(load(onDisk())).applyAndLog());
        ConfigFile config = load("fee: 250\n");
        Files.writeString(dir.resolve("config.yml"), "fee: [250\n");
        assertFalse(MissingKeys.in(config).applyAndLog(), "broken since it was read: said in the log, not thrown");
        assertEquals("fee: [250\n", onDisk());
    }

    @Test
    void theAdminsOwnBackupsAreLeftAlone() throws Exception {
        for (String name : List.of("old", "working", "zz", "2024")) {
            Files.writeString(dir.resolve("config.yml.bak-" + name), "mine");
        }
        MissingKeys.Result result = MissingKeys.in(load("fee: 250\n")).apply();
        assertTrue(result.backup().isFile());
        for (String name : List.of("old", "working", "zz", "2024")) {
            assertTrue(Files.exists(dir.resolve("config.yml.bak-" + name)));
        }
    }

    // the admin's file must come out byte for byte the same, apart from whole new lines
    private static void assertOnlyInserted(String before, String after, String... inserted) {
        List<String> left = new java.util.ArrayList<>(List.of(after.split("\n", -1)));
        for (String line : inserted) {
            assertTrue(left.remove(line), "missing line: " + line + "\n" + after);
        }
        assertEquals(before, String.join("\n", left));
    }

    private MissingKeys.Result apply(String shipped, String own, String... keepAsIs) throws Exception {
        jar.put("config.yml", shipped);
        Files.writeString(dir.resolve("config.yml"), own);
        ConfigFile config = ConfigFile.of(dir.toFile(), "config.yml",
                name -> new ByteArrayInputStream(jar.get(name).getBytes(StandardCharsets.UTF_8)),
                Logger.getLogger("MissingKeysTest")).build();
        config.load();
        return MissingKeys.in(config).keepAsIs(keepAsIs).apply();
    }

    @Test
    void everyExistingLineStaysAsTheAdminWroteIt() throws Exception {
        String own = """
                # my server


                fee:   250    # was 10
                worlds: [ hub,  "pvp" ]   # inline list
                blocked:
                - stone   # too cheap
                # dirt is fine since May
                - 'sand'
                # - gravel
                limits:
                    # four spaces here
                    max-listings: 9
                    # max-old: 3
                text: >-
                    folded
                    text # not a comment
                """;
        MissingKeys.Result result = apply("""
                fee: 10
                worlds: []
                blocked:
                  - dirt
                # new in 2.0
                tax: 5   # percent
                limits:
                  max-listings: 5
                  # the highest price
                  max-price: 1000
                text: hi
                # the last
                # new section
                colours:
                  # main colour
                  main: "&a"
                  lines:
                    - "one"   # first
                    # between
                    - two
                """, own);
        assertEquals(List.of("tax", "limits.max-price", "colours", "colours.main", "colours.lines"), result.keys());
        String text = onDisk();
        assertOnlyInserted(own, text, "# new in 2.0", "tax: 5   # percent", "    # the highest price",
                "    max-price: 1000", "# the last", "# new section", "colours:", "  # main colour", "  main: \"&a\"",
                "  lines:", "    - \"one\"   # first", "    # between", "    - two");
        assertTrue(text.contains("# - gravel\n# new in 2.0\ntax: 5   # percent\nlimits:"), text);
        assertTrue(text.contains("    # max-old: 3\n    # the highest price\n    max-price: 1000\ntext:"), text);
        assertTrue(apply(jar.get("config.yml"), text).keys().isEmpty(), "nothing left to add on the next start");
    }

    @Test
    void windowsLineEndingsAndAMissingLastNewlineAreKept() throws Exception {
        MissingKeys.Result result = apply("a: 1\nb: 2\nc: |\n  # text, not a comment\n  more\n", "# mine\r\na: 7\r\nb: 8");
        assertEquals(List.of("c"), result.keys());
        assertEquals("# mine\r\na: 7\r\nb: 8\r\nc: |\r\n  # text, not a comment\r\n  more\r\n", onDisk());
    }

    @Test
    void aSectionInOneLineIsNotRewritten() throws Exception {
        String own = "limits: {max: 5}\nempty:\n  # nothing here yet\n";
        MissingKeys.Result result = apply("limits:\n  max: 1\n  min: 0\nempty:\n  a: 1\nfee: 2\n", own);
        assertEquals(List.of("fee"), result.keys());
        assertEquals(own + "fee: 2\n", onDisk(), "limits.min and empty.a keep reading the shipped default");
    }

    @Test
    void aFileWithOnlyCommentsGetsEverything() throws Exception {
        MissingKeys.Result result = apply("a: 1\n# two\nb:\n  c: 2\n", "# all defaults\n");
        assertEquals(List.of("a", "b", "b.c"), result.keys());
        assertEquals("# all defaults\na: 1\n# two\nb:\n  c: 2\n", onDisk());
    }

    @Test
    void whatCannotBeInsertedSafelyIsLeftOut() throws Exception {
        String own = "a: 1\n...\n";
        MissingKeys.Result result = apply("a: 1\nb: &x 2\nc: *x\n", own);
        assertEquals(1, YamlConfiguration.loadConfiguration(dir.resolve("config.yml").toFile()).getInt("a"));
        assertTrue(result.keys().size() == 2 || onDisk().equals(own), onDisk());
    }

    @Test
    void sectionsWithoutDefaultsAreCutOutOfANewSection() throws Exception {
        jar.put("config.yml", "a: 1\nshop:\n  open: true\n  # an example\n  items:\n    x: 1\n  tax: 2\n");
        Files.writeString(dir.resolve("config.yml"), "a: 1\n");
        ConfigFile config = ConfigFile.of(dir.toFile(), "config.yml",
                name -> new ByteArrayInputStream(jar.get(name).getBytes(StandardCharsets.UTF_8)),
                Logger.getLogger("MissingKeysTest")).noDefaultsUnder("shop.items").build();
        config.load();
        assertEquals(List.of("shop", "shop.open", "shop.tax"), MissingKeys.in(config).apply().keys());
        assertEquals("a: 1\nshop:\n  open: true\n  tax: 2\n", onDisk());
    }

    // the parser counts these as line breaks too
    @Test
    void unusualLineBreaksInTheFileDoNotStopTheStart() throws Exception {
        String own = "a: 1\nb: \"x\u2028\u2028y\"\n# next\u0085# line\nd: 4\n";
        assertEquals(List.of("c"), apply("a: 1\nb: x\nc: 3\nd: 4\n", own).keys());
        assertEquals("a: 1\nb: \"x\u2028\u2028y\"\nc: 3\n# next\u0085# line\nd: 4\n", onDisk());
    }

    @Test
    void aLargeCompleteFileIsCheckedQuickly() throws Exception {
        StringBuilder large = new StringBuilder();
        for (int i = 0; i < 4000; i++) {
            large.append(i % 10 == 0 ? "s" + i + ":\n" : "  k" + i + ": 1\n");
        }
        org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(8),
                () -> assertTrue(apply(large.toString(), large.toString()).keys().isEmpty()));
    }

    @Test
    void keepAsIsAlsoCoversKeysShippedOnOneLine() throws Exception {
        assertTrue(apply("levels.one: 1\nlevels.two: 2\n", "levels:\n  one: 1\n", "levels").keys().isEmpty());
        assertEquals(List.of("a.b"), apply("x: 1\na.b: 2\n", "x: 1\n").keys());
    }

    @Test
    void commentsOfTheEntryAboveAreNotCopiedAlong() throws Exception {
        String own = "list:\n  - a\n  # - b\n";
        apply(own + "# mine\nnext: 1\n", own);
        assertEquals(own + "# mine\nnext: 1\n", onDisk());
    }
}
