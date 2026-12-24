package com.mystipixel.royalcommon.config;

/**
 * A YAML file that could not be read or parsed. The message is one line an admin can act on:
 * {@code "<file> line N: <problem>"}; the line is left out when the parser did not give one.
 */
public final class BadYamlException extends Exception {

    private static final long serialVersionUID = 1L;

    BadYamlException(String message, Throwable cause) {
        super(message, cause);
    }
}
