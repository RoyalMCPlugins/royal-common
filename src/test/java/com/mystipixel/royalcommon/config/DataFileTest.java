package com.mystipixel.royalcommon.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataFileTest {

    @TempDir
    Path dir;

    @Test
    void savesAndLoadsAndKeepsThePreviousFile() throws Exception {
        DataFile data = DataFile.of(dir.toFile(), "data.yml");
        YamlConfiguration yaml = data.load();
        assertTrue(yaml.getKeys(false).isEmpty());

        yaml.set("votes.alice", 3);
        data.save(yaml);
        assertFalse(data.backup().exists(), "nothing to back up on the first save");

        yaml.set("votes.alice", 4);
        data.save(yaml);
        assertEquals(4, data.load().getInt("votes.alice"));
        assertEquals(3, YamlConfiguration.loadConfiguration(data.backup()).getInt("votes.alice"));
        try (var files = Files.list(dir)) {
            assertEquals(2, files.count(), "no temp files left behind");
        }
    }

    @Test
    void aCorruptFileIsNeverReplaced() throws Exception {
        String corrupt = "votes:\n  alice: 3\n bob: [\n";
        Files.writeString(dir.resolve("data.yml"), corrupt);
        DataFile data = DataFile.of(dir.toFile(), "data.yml");

        BadYamlException error = assertThrows(BadYamlException.class, data::load);
        assertTrue(error.getMessage().startsWith("data.yml line "), error.getMessage());

        YamlConfiguration empty = new YamlConfiguration();
        empty.set("votes.carol", 1);
        assertThrows(IOException.class, () -> data.save(empty));
        assertEquals(corrupt, Files.readString(dir.resolve("data.yml")));

        // the admin moves it away: the plugin may start fresh
        Files.move(dir.resolve("data.yml"), dir.resolve("data.yml.broken"));
        data.save(empty);
        assertEquals(1, data.load().getInt("votes.carol"));
    }
}
