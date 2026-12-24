package com.mystipixel.royalcommon.config;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** Collects the values of one file that could not be read, so they are reported together after a load. */
public final class ConfigProblems {

    private final String file;
    private final List<String> lines = new ArrayList<>();

    /** @param file the name the file goes by in the messages, e.g. {@code config.yml} */
    public ConfigProblems(String file) {
        this.file = file;
    }

    public void add(String path, String problem) {
        lines.add(file + ": " + path + ": " + problem);
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    /** One line per problem: {@code "config.yml: plots.cost: '5,000 coins' is not an amount"}. */
    public List<String> lines() {
        return List.copyOf(lines);
    }

    /** Logs every problem as a warning. */
    public void logTo(Logger logger) {
        lines.forEach(logger::warning);
    }
}
