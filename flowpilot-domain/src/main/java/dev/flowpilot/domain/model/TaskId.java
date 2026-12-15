package dev.flowpilot.domain.model;

import java.util.regex.Pattern;

/**
 * Strongly typed identifier for a FLOWPILOT task (e.g., {@code TASK-012} or {@code TASK-1001}).
 *
 * @param value raw identifier matching {@code TASK-\d{3,4}}
 */
public record TaskId(String value) {

    private static final Pattern PATTERN = Pattern.compile("TASK-\\d{3,4}");

    /**
     * Validates that the task identifier is non-null and conforms to {@code TASK-\d{3,4}}.
     */
    public TaskId {
        if (value == null || !PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid TaskId: " + value);
        }
    }
}
