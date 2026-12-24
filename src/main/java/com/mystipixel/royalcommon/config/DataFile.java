package com.mystipixel.royalcommon.config;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * A YAML file the plugin writes itself (data.yml, state.yml). A file that does not parse is never replaced:
 * {@link #load} throws, and {@link #save} refuses to write over it until a load succeeds or the admin moves
 * the file away. Saves go through a temp file, and the previous good file is kept as {@code <name>.bak}.
 */
public final class DataFile {

    private final File file;
    private final String name;
    // guarded by this; true while the file on disk is one this class could not parse
    private boolean broken;
    // guarded by this; whether the file on disk has been looked at, by load() or by save()
    private boolean checked;

    private DataFile(File dataFolder, String name) {
        if (name == null || name.isBlank() || name.startsWith("/") || name.contains("..")) {
            throw new IllegalArgumentException("Not a file name inside the plugin folder: " + name);
        }
        this.file = new File(dataFolder, name);
        this.name = name;
    }

    public static DataFile of(Plugin plugin, String name) {
        return new DataFile(plugin.getDataFolder(), name);
    }

    public static DataFile of(File dataFolder, String name) {
        return new DataFile(dataFolder, name);
    }

    public File file() {
        return file;
    }

    /** Where {@link #save} keeps the previous good file. */
    public File backup() {
        return new File(file.getParentFile(), file.getName() + ".bak");
    }

    /**
     * @return the file's content; an empty config when the file does not exist yet
     * @throws BadYamlException when the file exists and does not parse. Do not start with empty data: tell the
     *                          admin the file, the line and that {@link #backup} holds the previous good copy.
     */
    public synchronized YamlConfiguration load() throws BadYamlException {
        checked = true;
        if (!file.exists()) {
            broken = false;
            return new YamlConfiguration();
        }
        try {
            YamlConfiguration yaml = Yaml.parse(file, name);
            if (isBlank(file) && !isBlank(backup())) {
                throw new BadYamlException(name + ": is empty, but " + backup().getName() + " still holds data (a crash"
                        + " while saving can do this). Copy it back, or delete both files to start fresh", null);
            }
            broken = false;
            return yaml;
        } catch (BadYamlException e) {
            broken = true;
            throw e;
        }
    }

    private static boolean isBlank(File file) throws BadYamlException {
        try {
            return !file.isFile() || Files.readString(file.toPath()).isBlank();
        } catch (IOException e) {
            throw new BadYamlException(file.getName() + ": could not be read: " + e.getMessage(), e);
        }
    }

    /**
     * Writes the data. Safe to call off the main thread; calls on one {@code DataFile} run one at a time.
     *
     * @throws IOException when the write failed (the file on disk is unchanged), or when the file on disk
     *                     does not parse
     */
    public synchronized void save(YamlConfiguration yaml) throws IOException {
        if (!checked) {
            try {
                load();
            } catch (BadYamlException e) {
                throw new IOException(e.getMessage() + "; refusing to overwrite it", e);
            }
        }
        if (broken && file.exists()) {
            throw new IOException(name + " could not be parsed and has not been fixed or moved away;"
                    + " refusing to overwrite it");
        }
        broken = false;
        String content = yaml.saveToString();
        if (content.isBlank()) {
            content = "{}\n";   // so that an empty file always means a write that went wrong
        }
        if (file.isFile() && file.length() > 0) {
            Files.copy(file.toPath(), backup().toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        AtomicFiles.write(file, content);
    }
}
