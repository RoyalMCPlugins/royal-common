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

    @Test
    void aFileEmptiedByACrashDoesNotReplaceTheGoodBackup() throws Exception {
        DataFile data = DataFile.of(dir.toFile(), "data.yml");
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("votes.alice", 3);
        data.save(yaml);
        data.save(yaml);
        Files.writeString(dir.resolve("data.yml"), "");

        DataFile next = DataFile.of(dir.toFile(), "data.yml");
        assertTrue(assertThrows(BadYamlException.class, next::load).getMessage().contains("data.yml.bak"));
        assertThrows(IOException.class, () -> next.save(new YamlConfiguration()));
        assertEquals(3, YamlConfiguration.loadConfiguration(data.backup()).getInt("votes.alice"));
    }

    @Test
    void anEmptyFileWithoutABackupIsJustEmpty() throws Exception {
        Files.writeString(dir.resolve("data.yml"), "");
        assertTrue(DataFile.of(dir.toFile(), "data.yml").load().getKeys(false).isEmpty());
    }

    @Test
    void dataThatBecameEmptyOnPurposeLoadsAgain() throws Exception {
        DataFile data = DataFile.of(dir.toFile(), "data.yml");
        YamlConfiguration yaml = data.load();
        yaml.set("a", 1);
        data.save(yaml);
        data.save(new YamlConfiguration());
        assertTrue(data.load().getKeys(false).isEmpty());
    }

    @Test
    void savingWithoutLoadingFirstStillProtectsACorruptFile() throws Exception {
        Files.writeString(dir.resolve("data.yml"), "a: [\n");
        assertThrows(IOException.class, () -> DataFile.of(dir.toFile(), "data.yml").save(new YamlConfiguration()));
        assertEquals("a: [\n", Files.readString(dir.resolve("data.yml")));
    }

    @Test
    void keepsPermissionsAndFollowsASymlink() throws Exception {
        Path shared = Files.createDirectory(dir.resolve("shared")).resolve("data.yml");
        Files.writeString(shared, "a: 1\n");
        Files.setPosixFilePermissions(shared, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        Files.createSymbolicLink(dir.resolve("data.yml"), shared);
        DataFile data = DataFile.of(dir.toFile(), "data.yml");
        YamlConfiguration yaml = data.load();
        yaml.set("a", 2);
        data.save(yaml);
        assertTrue(Files.isSymbolicLink(dir.resolve("data.yml")));
        assertEquals("a: 2\n", Files.readString(shared));
        assertEquals("rw-r--r--", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(shared)));
    }
}
