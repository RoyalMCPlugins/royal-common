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
        if (!file.exists()) {
            broken = false;
            return new YamlConfiguration();
        }
        try {
            YamlConfiguration yaml = Yaml.parse(file, name);
            broken = false;
            return yaml;
        } catch (BadYamlException e) {
            broken = true;
            throw e;
        }
    }

    /**
     * Writes the data. Safe to call off the main thread; calls on one {@code DataFile} run one at a time.
     *
     * @throws IOException when the write failed (the file on disk is unchanged), or when the file on disk
     *                     failed to parse on the last {@link #load} and is still there
     */
    public synchronized void save(YamlConfiguration yaml) throws IOException {
        if (broken && file.exists()) {
            throw new IOException(name + " could not be parsed and has not been fixed or moved away;"
                    + " refusing to overwrite it");
        }
        broken = false;
        String content = yaml.saveToString();
        if (file.isFile()) {
            Files.copy(file.toPath(), backup().toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        AtomicFiles.write(file, content);
    }
}
