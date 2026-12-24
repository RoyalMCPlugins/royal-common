package com.mystipixel.royalcommon.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * One editable YAML file in the plugin folder, backed by the copy in the jar.
 *
 * <p>The file is parsed strictly. At startup a file that does not parse is an error ({@link #load} throws), so
 * the plugin never runs on shipped defaults by accident. On a reload the last good copy stays in use
 * ({@link #reload} reports the problem). The admin's file is never written by this class.
 *
 * <pre>{@code
 * ConfigFile config = ConfigFile.of(plugin, "config.yml").build();
 * config.load();                              // onEnable; throws BadYamlException
 * ConfigFile.Reload result = config.reload(); // reload command
 * }</pre>
 */
public final class ConfigFile {

    /**
     * The outcome of {@link #reload}.
     *
     * @param problem one line naming the file, the line and what is wrong; null when ok
     */
    public record Reload(boolean ok, String problem) {
    }

    public static final class Builder {
        private final File dataFolder;
        private final String name;
        private final Function<String, InputStream> resources;
        private final Logger logger;
        private boolean defaultsFromJar = true;
        private final List<String> noDefaultsUnder = new ArrayList<>();

        private Builder(File dataFolder, String name, Function<String, InputStream> resources, Logger logger) {
            if (name == null || name.isBlank() || name.startsWith("/") || name.contains("..")) {
                throw new IllegalArgumentException("Not a file name inside the plugin folder: " + name);
            }
            this.dataFolder = dataFolder;
            this.name = name;
            this.resources = resources;
            this.logger = logger;
        }

        /**
         * Whether a key missing from the admin's file reads as the jar's value. On by default, so a new setting
         * never reads blank. Turn it off for list files (crops, zones, categories), where the jar's entries
         * must not appear next to the admin's own.
         */
        public Builder defaultsFromJar(boolean defaultsFromJar) {
            this.defaultsFromJar = defaultsFromJar;
            return this;
        }

        /**
         * Sections of a file with defaults where a key the admin deleted must stay deleted, such as shipped
         * example entries. Nothing under these paths is read from the jar.
         */
        public Builder noDefaultsUnder(String... sections) {
            noDefaultsUnder.addAll(List.of(sections));
            return this;
        }

        public ConfigFile build() {
            return new ConfigFile(this);
        }
    }

    public static Builder of(Plugin plugin, String name) {
        return new Builder(plugin.getDataFolder(), name, plugin::getResource, plugin.getLogger());
    }

    /**
     * For tests and files outside a plugin.
     *
     * @param resources opens the shipped copy of a name, or returns null when there is none
     */
    public static Builder of(File dataFolder, String name, Function<String, InputStream> resources, Logger logger) {
        return new Builder(dataFolder, name, resources, logger);
    }

    private final File file;
    private final String name;
    private final Function<String, InputStream> resources;
    private final Logger logger;
    private final boolean defaultsFromJar;
    private final List<String> noDefaultsUnder;
    private volatile YamlConfiguration yaml = new YamlConfiguration();
    private volatile boolean fromFile;

    private ConfigFile(Builder builder) {
        this.file = new File(builder.dataFolder, builder.name);
        this.name = builder.name;
        this.resources = builder.resources;
        this.logger = builder.logger;
        this.defaultsFromJar = builder.defaultsFromJar;
        this.noDefaultsUnder = List.copyOf(builder.noDefaultsUnder);
    }

    /**
     * Reads the file for the first time, copying the jar's version out when the admin has none. Call from
     * {@code onEnable} and do not start the plugin when it throws.
     *
     * @throws BadYamlException when the file exists and does not parse, is empty while the jar's copy is not
     *                          (unless {@link Builder#defaultsFromJar} is off), or cannot be read or created
     */
    public void load() throws BadYamlException {
        copyOutIfMissing();
        read();
    }

    /**
     * Reads the file again. When it does not parse, nothing changes: {@link #yaml} keeps returning the last
     * good copy, the problem is logged and returned for the command sender. The same goes for a file that has
     * disappeared since it was loaded: only a restart writes the jar's copy out again.
     */
    public Reload reload() {
        try {
            if (fromFile && !file.exists()) {
                throw new BadYamlException(name + ": is missing; put it back, or restart to get the default file", null);
            }
            read();
            return new Reload(true, null);
        } catch (BadYamlException e) {
            logger.severe(e.getMessage() + ". It was not reloaded; the values from before stay in use until it is"
                    + " fixed.");
            return new Reload(false, e.getMessage());
        }
    }

    /**
     * For a reload command: reloads every file and tells the sender about each one that was not reloaded, in
     * red, one line per file. Send your own success message only when this returns true, so the command can
     * never claim success over a broken file.
     *
     * @return true when every file was reloaded
     */
    public static boolean reloadAll(CommandSender sender, ConfigFile... files) {
        boolean ok = true;
        for (ConfigFile file : files) {
            Reload result = file.reload();
            if (!result.ok()) {
                ok = false;
                sender.sendMessage(Component.text("Not reloaded: " + result.problem()
                        + ". The values from before stay in use until it is fixed.", NamedTextColor.RED));
            }
        }
        return ok;
    }

    /**
     * The copy in use. Read-only: a reload replaces this object, so read through this method each time
     * instead of keeping sections from it.
     */
    public YamlConfiguration yaml() {
        return yaml;
    }

    public File file() {
        return file;
    }

    /** The name it was created with, e.g. {@code config.yml}. */
    public String name() {
        return name;
    }

    /** False when the jar's copy is in use because the admin has no file and it could not be copied out. */
    public boolean fromFile() {
        return fromFile;
    }

    private synchronized void read() throws BadYamlException {
        boolean own = file.isFile();
        if (!own && file.exists()) {
            throw new BadYamlException(name + ": is a folder, not a file", null);
        }
        YamlConfiguration loaded;
        if (own) {
            loaded = Yaml.parse(file, name);
        } else {
            YamlConfiguration shipped = shipped();
            loaded = shipped != null ? shipped : new YamlConfiguration();
        }
        if (defaultsFromJar && own) {
            YamlConfiguration defaults = shipped();
            if (defaults != null) {
                if (file.length() == 0 && !defaults.getKeys(false).isEmpty()) {
                    throw new BadYamlException(name + ": is empty; restore it, or delete it and restart to get the"
                            + " default file", null);
                }
                for (String section : noDefaultsUnder) {
                    defaults.set(section, null);
                }
                loaded.setDefaults(defaults);
            }
        }
        this.fromFile = own;
        this.yaml = loaded;
    }

    private void copyOutIfMissing() throws BadYamlException {
        if (file.exists()) {
            return;
        }
        try (InputStream in = resources.apply(name)) {
            if (in == null) {
                return;
            }
            AtomicFiles.write(file, in.readAllBytes());
        } catch (IOException e) {
            throw new BadYamlException(name + ": could not be created: " + e.getMessage(), e);
        }
    }

    List<String> sectionsWithoutDefaults() {
        return noDefaultsUnder;
    }

    Logger logger() {
        return logger;
    }

    /** The jar's copy as text; null when the jar has none. */
    String shippedText() throws IOException {
        try (InputStream in = resources.apply(name)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** A fresh parse of the jar's copy, comments included; null when the jar has none. */
    YamlConfiguration shipped() throws BadYamlException {
        try (InputStream in = resources.apply(name)) {
            if (in == null) {
                return null;
            }
            return Yaml.parse(new InputStreamReader(in, StandardCharsets.UTF_8), name + " (in the jar)");
        } catch (IOException e) {
            throw new BadYamlException(name + " (in the jar): could not be read: " + e.getMessage(), e);
        }
    }
}
