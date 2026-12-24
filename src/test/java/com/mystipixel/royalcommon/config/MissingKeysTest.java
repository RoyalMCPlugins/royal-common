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
        assertEquals(List.of("fee", "limits", "levels", "rewards", "sold-message"), List.copyOf(after.getKeys(false)));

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
}
