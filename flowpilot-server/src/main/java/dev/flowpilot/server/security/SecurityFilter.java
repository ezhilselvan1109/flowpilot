package dev.flowpilot.server.security;

import dev.flowpilot.server.config.ServerConfig;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Enforces constant-time bearer token authentication, scope checks ({@code flowpilot:read} vs
 * {@code flowpilot:control}), query-credential rejection, strict Origin validation for browser
 * requests, and Content-Type checks (DOC-207).
 */
public final class SecurityFilter {

    private final byte[] controlTokenBytes;
    private final byte[] readTokenBytes;
    private final Set<String> allowedOrigins;
    private final int maxRequestBytes;

    public SecurityFilter(ServerConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        this.controlTokenBytes = config.bearerToken().getBytes(StandardCharsets.UTF_8);
        this.readTokenBytes = config.readOnlyToken()
                .map(t -> t.getBytes(StandardCharsets.UTF_8))
                .orElse(null);
        this.allowedOrigins = config.allowedOrigins();
        this.maxRequestBytes = config.maxRequestBytes();
    }

    /**
     * Authorization outcome for an incoming HTTP request.
     */
    public enum AuthScope {
        READ,
        CONTROL
    }

    /**
     * Result of inspecting HTTP method, query parameters, Authorization header, and Origin header.
     */
    public record SecurityDecision(
            boolean permitted,
            int statusCode,
            String errorCode,
            String message,
            AuthScope scope
    ) {
        static SecurityDecision allow(AuthScope scope) {
            return new SecurityDecision(true, 200, null, null, scope);
        }

        static SecurityDecision deny(int statusCode, String errorCode, String message) {
            return new SecurityDecision(false, statusCode, errorCode, message, null);
        }
    }

    /**
     * Evaluates bearer authentication, URL credential leakage, origin allowlist, and role scope.
     */
    public SecurityDecision authenticateAndAuthorize(
            String method,
            String rawQuery,
            String authorizationHeader,
            String originHeader,
            String contentTypeHeader
    ) {
        return authenticateAndAuthorize(
                method, null, rawQuery, authorizationHeader, originHeader, contentTypeHeader);
    }

    /**
     * Evaluates bearer authentication, URL credential leakage, origin allowlist, role scope,
     * and JSON Content-Type requirements for endpoints accepting JSON payloads.
     */
    public SecurityDecision authenticateAndAuthorize(
            String method,
            String subPath,
            String rawQuery,
            String authorizationHeader,
            String originHeader,
            String contentTypeHeader
    ) {
        if (containsQueryTokenLeak(rawQuery)) {
            return SecurityDecision.deny(
                    401, "UNAUTHORIZED", "Bearer credentials must not be sent in query parameters");
        }

        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            return SecurityDecision.deny(401, "UNAUTHORIZED", "Missing Authorization bearer token");
        }
        String trimmedAuth = authorizationHeader.trim();
        if (trimmedAuth.length() < 8
                || !trimmedAuth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return SecurityDecision.deny(401, "UNAUTHORIZED", "Authorization header must use Bearer scheme");
        }

        String candidateToken = trimmedAuth.substring(7).trim();
        if (candidateToken.isEmpty()) {
            return SecurityDecision.deny(401, "UNAUTHORIZED", "Empty bearer token");
        }

        byte[] candidateBytes = candidateToken.getBytes(StandardCharsets.UTF_8);
        AuthScope grantedScope = null;
        if (MessageDigest.isEqual(controlTokenBytes, candidateBytes)) {
            grantedScope = AuthScope.CONTROL;
        } else if (readTokenBytes != null && MessageDigest.isEqual(readTokenBytes, candidateBytes)) {
            grantedScope = AuthScope.READ;
        }

        if (grantedScope == null) {
            return SecurityDecision.deny(401, "UNAUTHORIZED", "Invalid bearer token");
        }

        boolean isMutating = isStateChangingMethod(method);
        if (isMutating && grantedScope != AuthScope.CONTROL) {
            return SecurityDecision.deny(
                    403, "FORBIDDEN", "Operation requires flowpilot:control scope");
        }

        if (originHeader != null && !originHeader.isBlank()) {
            String normalizedOrigin = normalizeOrigin(originHeader);
            if (!isAllowedOrigin(normalizedOrigin)) {
                return SecurityDecision.deny(
                        403, "FORBIDDEN", "Untrusted Origin rejected by CSRF/CORS policy");
            }
        }

        if (isMutating && requiresJsonBody(method, subPath)) {
            if (!isJsonMediaType(contentTypeHeader)) {
                return SecurityDecision.deny(
                        400, "INVALID_CONTENT_TYPE", "Content-Type must be application/json");
            }
        }

        return SecurityDecision.allow(grantedScope);
    }

    public boolean isAllowedOrigin(String originHeader) {
        if (originHeader == null || originHeader.isBlank()) {
            return false;
        }
        String normalized = normalizeOrigin(originHeader);
        return allowedOrigins.contains(normalized);
    }

    public int maxRequestBytes() {
        return maxRequestBytes;
    }

    private static boolean containsQueryTokenLeak(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return false;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String key = (eq >= 0 ? pair.substring(0, eq) : pair).trim().toLowerCase(Locale.ROOT);
            if ("token".equals(key)
                    || "bearer".equals(key)
                    || "auth".equals(key)
                    || "access_token".equals(key)
                    || "api_key".equals(key)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isStateChangingMethod(String method) {
        if (method == null) {
            return false;
        }
        String upper = method.toUpperCase(Locale.ROOT);
        return "POST".equals(upper) || "PUT".equals(upper) || "PATCH".equals(upper) || "DELETE".equals(upper);
    }

    private static boolean requiresJsonBody(String method, String subPath) {
        if ("PUT".equalsIgnoreCase(method)) {
            return true;
        }
        if (!"POST".equalsIgnoreCase(method) || subPath == null || subPath.isBlank()) {
            return false;
        }
        String normalized = subPath;
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty()) {
            return false;
        }
        String[] parts = normalized.split("/");
        if (parts.length == 1 && "executions".equals(parts[0])) {
            return true;
        }
        if (parts.length == 3 && "executions".equals(parts[0]) && "resume".equals(parts[2])) {
            return true;
        }
        return parts.length == 3
                && "approvals".equals(parts[0])
                && ("approve".equals(parts[2]) || "reject".equals(parts[2]));
    }

    private static boolean isJsonMediaType(String contentTypeHeader) {
        if (contentTypeHeader == null) {
            return false;
        }
        String mediaType = contentTypeHeader.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return "application/json".equals(mediaType);
    }

    private static String normalizeOrigin(String origin) {
        String trimmed = origin.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
