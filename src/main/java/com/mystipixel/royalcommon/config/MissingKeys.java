package com.mystipixel.royalcommon.config;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Adds the settings a newer jar ships and the admin's file lacks, with their comments, so owners see new
 * options after an upgrade. Existing values, their order and the admin's comments are kept. A backup is written
 * first.
 *
 * <pre>{@code
 * MissingKeys.Result added = MissingKeys.in(config).keepAsIs("levels", "rewards").apply();
 * if (!added.keys().isEmpty()) {
 *     getLogger().info("Added new settings to config.yml: " + added.keys() + " (backup: " + added.backup().getName() + ")");
 * }
 * }</pre>
 *
 * Call it at startup after {@link ConfigFile#load} succeeded, never from a reload command (an admin editing
 * the file while the server runs must not have it rewritten under them), and never on a {@code config.yml}
 * that eco manages. The newest three backups are kept. Saving re-emits the YAML, so the quoting and
 * wrapping of existing lines can change the first time keys are added; values and comments do not.
 */
public final class MissingKeys {

    /**
     * @param keys the paths that were added, in file order; empty when nothing was missing
     * @param backup the copy of the file from before, or null when nothing was written
     */
    public record Result(List<String> keys, File backup) {
    }

    static final int BACKUPS_KEPT = 3;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final ConfigFile config;
    private final List<String> keepAsIs = new ArrayList<>();

    private MissingKeys(ConfigFile config) {
        this.config = config;
    }

    public static MissingKeys in(ConfigFile config) {
        return new MissingKeys(config);
    }

    /**
     * List-like sections (levels, categories, rewards, zones): when the admin's file has the section, nothing
     * is added inside it, or an entry they deleted would come back. A section that is missing entirely is
     * still added whole. Sections named in {@link ConfigFile.Builder#noDefaultsUnder} are never added at all and
     * need not be repeated here.
     */
    public MissingKeys keepAsIs(String... sections) {
        keepAsIs.addAll(List.of(sections));
        return this;
    }

    /**
     * @throws BadYamlException when the file changed on disk since it was loaded and no longer parses; nothing
     *                          is written then
     * @throws IOException when the backup or the file could not be written; the file is unchanged then
     */
    public Result apply() throws BadYamlException, IOException {
        File file = config.file();
        YamlConfiguration shipped = config.shipped();
        if (shipped == null || !file.isFile()) {
            return new Result(List.of(), null);
        }
        YamlConfiguration own = Yaml.parse(file, config.name());
        Set<String> closed = new HashSet<>();
        Map<?, ?> raw = raw(file);
        for (String section : keepAsIs) {
            if (own.isSet(section)) {
                closed.add(section);
            } else if (hasKey(raw, section)) {
                // "zones:" with every entry deleted. Bukkit drops a key without a value when it saves, and the
                // next start would then see no section, so it is written as an empty one
                own.createSection(section);
                closed.add(section);
            }
        }
        List<String> added = new ArrayList<>();
        for (String path : shipped.getKeys(true)) {
            if (own.isSet(path) || underAny(path, closed) || atOrUnder(path, config.sectionsWithoutDefaults()) || blockedByValue(own, path)) {
                continue;
            }
            Object value = shipped.get(path);
            if (value instanceof ConfigurationSection) {
                own.createSection(path);
            } else {
                own.set(path, value);
            }
            own.setComments(path, shipped.getComments(path));
            own.setInlineComments(path, shipped.getInlineComments(path));
            added.add(path);
        }
        if (added.isEmpty()) {
            return new Result(List.of(), null);
        }
        own.options().width(4096);
        String content = own.saveToString();
        File backup = new File(file.getParentFile(), file.getName() + ".bak-" + LocalDateTime.now().format(STAMP));
        Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
        AtomicFiles.write(file, content);
        pruneBackups(file);
        config.reload();
        return new Result(List.copyOf(added), backup);
    }

    // one backup per upgrade that added keys; the newest few are enough to go back
    private static void pruneBackups(File file) {
        // only names written by apply(); an admin's own config.yml.bak-old is not ours to delete
        Pattern ours = Pattern.compile(Pattern.quote(file.getName()) + "\\.bak-\\d{8}-\\d{6}");
        File[] backups = file.getAbsoluteFile().getParentFile()
                .listFiles((dir, name) -> ours.matcher(name).matches());
        if (backups == null || backups.length <= BACKUPS_KEPT) {
            return;
        }
        // the timestamp sorts as text
        Arrays.sort(backups, Comparator.comparing(File::getName));
        for (int i = 0; i < backups.length - BACKUPS_KEPT; i++) {
            try {
                Files.deleteIfExists(backups[i].toPath());
            } catch (IOException ignored) {
                // an old backup that will not delete is harmless
            }
        }
    }

    private static Map<?, ?> raw(File file) throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setMaxAliasesForCollections(Integer.MAX_VALUE);
        Object root = new org.yaml.snakeyaml.Yaml(new SafeConstructor(options)).load(Files.readString(file.toPath()));
        return root instanceof Map<?, ?> map ? map : Map.of();
    }

    private static boolean hasKey(Map<?, ?> root, String path) {
        Object at = root;
        for (String part : path.split("\\.")) {
            if (!(at instanceof Map<?, ?> map) || !map.containsKey(part)) {
                return false;
            }
            at = map.get(part);
        }
        return true;
    }

    private static boolean atOrUnder(String path, List<String> sections) {
        return sections.contains(path) || underAny(path, Set.copyOf(sections));
    }

    private static boolean underAny(String path, Set<String> sections) {
        for (String section : sections) {
            if (path.startsWith(section + ".")) {
                return true;
            }
        }
        return false;
    }

    // the admin replaced a shipped section with a plain value (rewards: none); adding below it would turn
    // their value back into a section
    private static boolean blockedByValue(YamlConfiguration own, String path) {
        for (int dot = path.lastIndexOf('.'); dot > 0; dot = path.lastIndexOf('.', dot - 1)) {
            String parent = path.substring(0, dot);
            if (own.isSet(parent) && !own.isConfigurationSection(parent)) {
                return true;
            }
        }
        return false;
    }
}
