package dev.flowpilot.domain.model;

import java.util.List;
import java.util.Objects;

/**
 * Internal validation utilities for domain model invariants and defensive copies.
 */
final class Validation {

    private Validation() {
    }

    static String requireNonBlank(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    static List<String> copyNonBlankStrings(List<String> values, String fieldName) {
        Objects.requireNonNull(values, fieldName + " must not be null");
        for (int i = 0; i < values.size(); i++) {
            requireNonBlank(values.get(i), fieldName + "[" + i + "]");
        }
        return List.copyOf(values);
    }

    static int requireNonNegative(int value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative: " + value);
        }
        return value;
    }

    static int requirePositive(int value, String fieldName) {
        if (value <= 0) {
            throw new IllegalArgumentException(fieldName + " must be positive: " + value);
        }
        return value;
    }
}
