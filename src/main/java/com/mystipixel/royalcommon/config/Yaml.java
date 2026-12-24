package com.mystipixel.royalcommon.config;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;

/**
 * Strict YAML parsing. {@code YamlConfiguration.loadConfiguration} and {@code JavaPlugin.reloadConfig} turn a
 * syntax error into an empty config, which reads as "every value at its shipped default": a typo then quietly
 * swaps the live prices, limits and rewards. Here a broken file is an error the caller has to handle.
 */
public final class Yaml {

    private Yaml() {
    }

    /**
     * @param label the name the file goes by in the error, e.g. {@code config.yml} or {@code zones/mine.yml}
     */
    public static YamlConfiguration parse(File file, String label) throws BadYamlException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException e) {
            throw new BadYamlException(label + ": could not be read: " + oneLine(e.getMessage()), e);
        } catch (InvalidConfigurationException | RuntimeException e) {
            throw new BadYamlException(describe(label, e), e);
        }
        return yaml;
    }

    public static YamlConfiguration parse(Reader reader, String label) throws BadYamlException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(reader);
        } catch (IOException e) {
            throw new BadYamlException(label + ": could not be read: " + oneLine(e.getMessage()), e);
        } catch (InvalidConfigurationException | RuntimeException e) {
            throw new BadYamlException(describe(label, e), e);
        }
        return yaml;
    }

    /** The one-line problem with the file, or null when it parses or does not exist. */
    public static String problem(File file, String label) {
        if (!file.isFile()) {
            return null;
        }
        try {
            parse(file, label);
            return null;
        } catch (BadYamlException e) {
            return e.getMessage();
        }
    }

    static String describe(String label, Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof MarkedYAMLException marked) {
                Mark mark = marked.getProblemMark() != null ? marked.getProblemMark() : marked.getContextMark();
                String problem = marked.getProblem() != null ? marked.getProblem() : marked.getContext();
                return label + (mark != null ? " line " + (mark.getLine() + 1) : "") + ": " + oneLine(problem);
            }
            if (t.getCause() == t) {
                break;
            }
        }
        Throwable cause = error.getCause() != null ? error.getCause() : error;
        return label + ": " + oneLine(cause.getMessage());
    }

    private static String oneLine(String text) {
        if (text == null || text.isBlank()) {
            return "invalid YAML";
        }
        return text.strip().split("\\R", 2)[0];
    }
}
