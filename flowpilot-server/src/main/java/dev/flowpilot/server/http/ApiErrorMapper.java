package dev.flowpilot.server.http;

import com.fasterxml.jackson.core.JacksonException;
import dev.flowpilot.domain.exception.AdapterUnavailableException;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.DagValidationException;
import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.exception.LeaseConflictException;
import dev.flowpilot.domain.exception.SecurityPolicyException;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.server.dto.DashboardDtos.ErrorResponse;
import java.time.Clock;
import java.util.List;
import java.util.Objects;

/**
 * Translates domain exceptions, validation errors, and Jackson parse errors into HTTP status codes
 * and secret-redacted {@link ErrorResponse} envelopes without disclosing stack traces or host paths.
 */
public final class ApiErrorMapper {

    private final SecretRedactor redactor;
    private final Clock clock;

    public ApiErrorMapper(SecretRedactor redactor, Clock clock) {
        this.redactor = Objects.requireNonNull(redactor, "redactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Explicit not-found marker mapped to HTTP {@code 404 Not Found}.
     */
    public static final class ResourceNotFoundException extends RuntimeException {
        public ResourceNotFoundException(String message) {
            super(message);
        }
    }

    /**
     * HTTP payload size exception mapped to HTTP {@code 413 Payload Too Large}.
     */
    public static final class PayloadTooLargeException extends RuntimeException {
        public PayloadTooLargeException(String message) {
            super(message);
        }
    }

    /**
     * HTTP status code paired with a secret-redacted {@link ErrorResponse} body.
     */
    public record MappedError(int statusCode, ErrorResponse body) {
    }

    public MappedError map(Throwable error, String requestPath) {
        String safePath = sanitizePath(requestPath);
        if (error instanceof ResourceNotFoundException) {
            return mapped(404, "NOT_FOUND", error.getMessage(), safePath, List.of());
        }
        if (error instanceof PayloadTooLargeException) {
            return mapped(413, "PAYLOAD_TOO_LARGE", error.getMessage(), safePath, List.of());
        }
        if (error instanceof SecurityPolicyException) {
            return mapped(403, "FORBIDDEN", error.getMessage(), safePath, List.of());
        }
        if (error instanceof IllegalStateTransitionException
                || error instanceof LeaseConflictException
                || error instanceof DuplicateSubmissionException) {
            return mapped(409, "STATE_CONFLICT", error.getMessage(), safePath, List.of());
        }
        if (error instanceof DagValidationException) {
            return mapped(400, "DAG_VALIDATION_ERROR", error.getMessage(), safePath, List.of());
        }
        if (error instanceof ConfigurationException || error instanceof IllegalArgumentException) {
            return mapped(400, "INVALID_CONFIGURATION", error.getMessage(), safePath, List.of());
        }
        if (error instanceof AdapterUnavailableException) {
            return mapped(503, "ADAPTER_UNAVAILABLE", error.getMessage(), safePath, List.of());
        }
        if (error instanceof JacksonException jex) {
            return mapped(
                    400,
                    "INVALID_JSON",
                    "Malformed or invalid JSON payload: " + jex.getOriginalMessage(),
                    safePath,
                    List.of());
        }
        if (error instanceof FlowpilotException fex) {
            return mapped(400, fex.getErrorCode(), fex.getMessage(), safePath, List.of());
        }
        return mapped(500, "INTERNAL_ERROR", "Internal server error processing request", safePath, List.of());
    }

    public MappedError direct(int statusCode, String errorCode, String message, String requestPath) {
        return mapped(statusCode, errorCode, message, sanitizePath(requestPath), List.of());
    }

    private MappedError mapped(
            int statusCode, String errorCode, String rawMessage, String safePath, List<String> details) {
        String safeMessage = redactor.redact(rawMessage != null && !rawMessage.isBlank()
                ? rawMessage
                : errorCode);
        List<String> safeDetails = details.stream().map(redactor::redact).toList();
        return new MappedError(
                statusCode,
                new ErrorResponse(errorCode, safeMessage, safePath, safeDetails, clock.instant().toString())
        );
    }

    private String sanitizePath(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        int qIdx = path.indexOf('?');
        String withoutQuery = qIdx >= 0 ? path.substring(0, qIdx) : path;
        return redactor.redact(withoutQuery);
    }
}
