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
import java.util.List;

/**
 * Adds the settings a newer jar ships and the admin's file lacks, with their comments, so owners see new
 * options after an upgrade. Existing values, their order and the admin's comments are kept. A backup is written
 * first.
 *
 * <pre>{@code
 * MissingKeys.in(config).keepAsIs("levels", "rewards").leaveOut("limits.strict").applyAndLog();
 * }</pre>
 *
 * Call it at startup after {@link ConfigFile#load} succeeded, never from a reload command (an admin editing
 * the file while the server runs must not have it rewritten under them), and never on a {@code config.yml}
 * that eco manages. The newest three backups are kept.
 *
 * <p>New settings are inserted as whole lines, copied from the jar's file with their comments; no existing line
 * changes. Where that is not possible (the admin wrote the section on one line, or left it without entries) the
 * setting is not added and keeps reading the shipped default.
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
    private final List<String> leaveOut = new ArrayList<>();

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
     * Settings that are never added, nor anything below them. For a setting whose shipped value is not what the
     * plugin does when it is missing: writing it into the file would change a running server.
     * Each path must be on lines of its own in the shipped file, not inside a {@code {a: 1, b: 2}} line.
     */
    public MissingKeys leaveOut(String... paths) {
        leaveOut.addAll(List.of(paths));
        return this;
    }

    /**
     * {@link #apply} with the outcome in the plugin's log. Never throws: a server runs just as well without the
     * new lines in its file.
     *
     * @return true when the file changed
     */
    public boolean applyAndLog() {
        try {
            Result result = apply();
            if (result.keys().isEmpty()) {
                return false;
            }
            config.logger().info("Added new settings to " + config.name() + ": " + String.join(", ", result.keys())
                    + " (backup: " + result.backup().getName() + ").");
            return true;
        } catch (BadYamlException | IOException e) {
            config.logger().warning("Could not add new settings to " + config.name() + ", so they use their"
                    + " defaults: " + e.getMessage());
            return false;
        }
    }

    /**
     * @throws BadYamlException when the file changed on disk since it was loaded and no longer parses; nothing
     *                          is written then
     * @throws IOException when the backup or the file could not be written; the file is unchanged then
     */
    public Result apply() throws BadYamlException, IOException {
        File file = config.file();
        String shipped = config.shippedText();
        if (shipped == null || !file.isFile()) {
            return new Result(List.of(), null);
        }
        Yaml.parse(file, config.name());
        List<String> never = new ArrayList<>(config.sectionsWithoutDefaults());
        never.addAll(leaveOut);
        YamlInsert insert = new YamlInsert(Files.readString(file.toPath()), shipped, keepAsIs, never);
        insert.run();
        if (!insert.skipped().isEmpty()) {
            config.logger().info(config.name() + ": these newer settings could not be added without rewriting your"
                    + " lines, so they use their defaults: " + insert.skipped());
        }
        if (insert.added().isEmpty()) {
            return new Result(List.of(), null);
        }
        File backup = new File(file.getParentFile(), file.getName() + ".bak-" + LocalDateTime.now().format(STAMP));
        Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
        AtomicFiles.write(file, insert.text());
        pruneBackups(file);
        config.reload();
        return new Result(List.copyOf(insert.added()), backup);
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
}
