package com.mystipixel.royalcommon.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigFileTest {

    static final String SHIPPED = """
            # how much a listing costs
            fee: 10
            limits:
              max-listings: 5
              # added in a later version
              max-price: 1000
            zones:
              example:
                regen: true
                delay: 30
            """;

    @TempDir
    Path dir;

    private final Map<String, String> jar = new HashMap<>();

    Function<String, InputStream> resources() {
        return name -> jar.containsKey(name)
                ? new ByteArrayInputStream(jar.get(name).getBytes(StandardCharsets.UTF_8)) : null;
    }

    ConfigFile.Builder config(String name) {
        return ConfigFile.of(dir.toFile(), name, resources(), Logger.getLogger("ConfigFileTest"));
    }

    private void write(String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content);
    }

    @Test
    void copiesTheShippedFileOutOnFirstStart() throws Exception {
        jar.put("config.yml", SHIPPED);
        ConfigFile config = config("config.yml").build();
        config.load();
        assertEquals(SHIPPED, Files.readString(dir.resolve("config.yml")));
        assertEquals(10, config.yaml().getInt("fee"));
        assertTrue(config.fromFile());
    }

    @Test
    void copiesIntoSubfolders() throws Exception {
        jar.put("menus/main.yml", "title: Shop\n");
        ConfigFile config = config("menus/main.yml").build();
        config.load();
        assertEquals("Shop", config.yaml().getString("title"));
        assertTrue(Files.isRegularFile(dir.resolve("menus/main.yml")));
    }

    @Test
    void aBrokenFileAtStartupIsAnErrorAndIsLeftAlone() throws Exception {
        jar.put("config.yml", SHIPPED);
        String broken = "fee: 250\nlimits:\n\tmax-listings: 9\n";
        write("config.yml", broken);
        ConfigFile config = config("config.yml").build();

        BadYamlException error = assertThrows(BadYamlException.class, config::load);
        assertTrue(error.getMessage().startsWith("config.yml line 3: "), error.getMessage());
        assertFalse(error.getMessage().contains("\n"));
        assertEquals(broken, Files.readString(dir.resolve("config.yml")), "the admin's file must not be touched");
        assertNull(config.yaml().get("fee"), "shipped defaults must not be in use after a failed load");
    }

    @Test
    void aBrokenReloadKeepsTheLastGoodCopy() throws Exception {
        jar.put("config.yml", SHIPPED);
        write("config.yml", "fee: 250\nlimits:\n  max-listings: 9\n");
        ConfigFile config = config("config.yml").build();
        config.load();
        assertEquals(250, config.yaml().getInt("fee"));

        String broken = "fee: 300\nlimits: [unclosed\n";
        write("config.yml", broken);
        ConfigFile.Reload failed = config.reload();
        assertFalse(failed.ok());
        assertTrue(failed.problem().startsWith("config.yml line "), failed.problem());
        assertEquals(250, config.yaml().getInt("fee"), "not the broken file's 300 and not the shipped 10");
        assertEquals(9, config.yaml().getInt("limits.max-listings"));
        assertEquals(broken, Files.readString(dir.resolve("config.yml")));

        write("config.yml", "fee: 300\n");
        ConfigFile.Reload fixed = config.reload();
        assertTrue(fixed.ok());
        assertNull(fixed.problem());
        assertEquals(300, config.yaml().getInt("fee"));
    }

    @Test
    void keysMissingFromAnOlderFileReadAsShipped() throws Exception {
        jar.put("config.yml", SHIPPED);
        write("config.yml", "fee: 250\nlimits:\n  max-listings: 9\n");
        ConfigFile config = config("config.yml").build();
        config.load();
        assertEquals(1000, config.yaml().getInt("limits.max-price"));
        assertEquals(9, config.yaml().getInt("limits.max-listings"));
    }

    @Test
    void deletedKeysStayDeletedWhereDefaultsAreTurnedOff() throws Exception {
        jar.put("config.yml", SHIPPED);
        write("config.yml", "fee: 250\nzones:\n  example:\n    regen: true\n");

        ConfigFile withDefaults = config("config.yml").build();
        withDefaults.load();
        assertEquals(30, withDefaults.yaml().getInt("zones.example.delay"), "the plain behaviour this option is for");

        ConfigFile pruned = config("config.yml").noDefaultsUnder("zones").build();
        pruned.load();
        assertFalse(pruned.yaml().contains("zones.example.delay"));
        assertTrue(pruned.yaml().getBoolean("zones.example.regen"));
        assertEquals(1000, pruned.yaml().getInt("limits.max-price"), "other sections still get defaults");

        ConfigFile listFile = config("config.yml").defaultsFromJar(false).build();
        listFile.load();
        assertFalse(listFile.yaml().contains("limits.max-price"));
    }

    @Test
    void aFileWithNoShippedCopyStartsEmpty() throws Exception {
        ConfigFile config = config("extra.yml").build();
        config.load();
        assertTrue(config.yaml().getKeys(false).isEmpty());
        assertFalse(config.fromFile());
        assertFalse(Files.exists(dir.resolve("extra.yml")));
    }

    @Test
    void namesOutsideThePluginFolderAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> config("../server.properties"));
        assertThrows(IllegalArgumentException.class, () -> config("/etc/passwd"));
    }

    @Test
    void problemNamesTheLineOrIsNull() throws Exception {
        write("ok.yml", "a: 1\n");
        write("bad.yml", "a: 1\nb: [\n");
        assertNull(Yaml.problem(dir.resolve("ok.yml").toFile(), "ok.yml"));
        assertNull(Yaml.problem(dir.resolve("absent.yml").toFile(), "absent.yml"));
        String problem = Yaml.problem(dir.resolve("bad.yml").toFile(), "bad.yml");
        assertTrue(problem.startsWith("bad.yml line "), problem);
    }

    @Test
    void anEmptyConfigDoesNotRunOnShippedDefaults() throws Exception {
        jar.put("config.yml", SHIPPED);
        write("config.yml", "");
        assertThrows(BadYamlException.class, config("config.yml").build()::load);
        ConfigFile list = config("config.yml").defaultsFromJar(false).build();
        list.load();
        assertTrue(list.yaml().getKeys(false).isEmpty(), "a list file may be emptied on purpose");
    }

    @Test
    void aFolderInPlaceOfTheFileIsAnError() throws Exception {
        jar.put("config.yml", SHIPPED);
        Files.createDirectory(dir.resolve("config.yml"));
        assertThrows(BadYamlException.class, config("config.yml").build()::load);
    }

    @Test
    void aReloadWhileTheFileIsMissingKeepsTheLiveValues() throws Exception {
        jar.put("config.yml", SHIPPED);
        write("config.yml", "fee: 250\n");
        ConfigFile config = config("config.yml").build();
        config.load();
        Files.delete(dir.resolve("config.yml"));
        assertFalse(config.reload().ok());
        assertEquals(250, config.yaml().getInt("fee"));
        assertFalse(Files.exists(dir.resolve("config.yml")));
    }
}
