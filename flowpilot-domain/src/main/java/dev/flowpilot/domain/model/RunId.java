package dev.flowpilot.domain.model;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Strongly typed identifier for a workflow execution run.
 *
 * @param value non-blank identifier safe for idempotency keys and file paths
 */
public record RunId(String value) {

    private static final Pattern PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    /**
     * Validates that the run identifier is safe for database keys, logs, and file paths.
     */
    public RunId {
        if (value == null || !PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid RunId: " + value);
        }
    }

    /**
     * Generates a new random UUID-backed {@link RunId}.
     *
     * @return newly generated run identifier
     */
    public static RunId generate() {
        return new RunId(UUID.randomUUID().toString());
    }
}
