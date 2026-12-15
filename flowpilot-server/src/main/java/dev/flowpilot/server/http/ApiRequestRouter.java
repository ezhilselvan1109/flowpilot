package dev.flowpilot.server.http;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.server.dto.DashboardDtos.ApprovalDecisionInput;
import dev.flowpilot.server.dto.DashboardDtos.ResumeRequest;
import dev.flowpilot.server.dto.DashboardDtos.StartExecutionRequest;
import dev.flowpilot.server.dto.DashboardDtos.UpdateProjectSettingsRequest;
import dev.flowpilot.server.http.ApiErrorMapper.MappedError;
import dev.flowpilot.server.http.ApiErrorMapper.PayloadTooLargeException;
import dev.flowpilot.server.http.ApiErrorMapper.ResourceNotFoundException;
import dev.flowpilot.server.security.SecurityFilter;
import dev.flowpilot.server.security.SecurityFilter.SecurityDecision;
import dev.flowpilot.server.service.DashboardService;
import dev.flowpilot.server.sse.ExecutionEventHub;
import dev.flowpilot.server.sse.ExecutionEventHub.SseSubscriber;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;

/**
 * Thin JDK {@link HttpHandler} routing all 18 path templates (19 HTTP operations) under {@code /api/v1}
 * while delegating security validation, serialization, and business calls cleanly (DOC-207).
 */
public final class ApiRequestRouter implements HttpHandler {

    public static final String API_PREFIX = "/api/v1";

    private final DashboardService service;
    private final ExecutionEventHub eventHub;
    private final SecurityFilter securityFilter;
    private final ApiErrorMapper errorMapper;
    private final ObjectMapper jsonMapper;

    public ApiRequestRouter(
            DashboardService service,
            ExecutionEventHub eventHub,
            SecurityFilter securityFilter,
            ApiErrorMapper errorMapper
    ) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.eventHub = Objects.requireNonNull(eventHub, "eventHub must not be null");
        this.securityFilter = Objects.requireNonNull(securityFilter, "securityFilter must not be null");
        this.errorMapper = Objects.requireNonNull(errorMapper, "errorMapper must not be null");
        this.jsonMapper = new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String rawPath = exchange.getRequestURI().getRawPath();
        String rawQuery = exchange.getRequestURI().getRawQuery();
        String origin = exchange.getRequestHeaders().getFirst("Origin");

        try {
            if ("OPTIONS".equalsIgnoreCase(method)) {
                handlePreflight(exchange, origin, rawPath);
                return;
            }

            if (rawPath == null || !rawPath.startsWith(API_PREFIX)) {
                writeMappedError(exchange, errorMapper.direct(404, "NOT_FOUND", "Endpoint not found", rawPath));
                return;
            }

            String subPath = rawPath.substring(API_PREFIX.length());
            SecurityDecision sec = securityFilter.authenticateAndAuthorize(
                    method,
                    subPath,
                    rawQuery,
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    origin,
                    exchange.getRequestHeaders().getFirst("Content-Type"));
            if (!sec.permitted()) {
                writeMappedError(exchange, errorMapper.direct(
                        sec.statusCode(), sec.errorCode(), sec.message(), rawPath));
                return;
            }

            addCommonSecurityHeaders(exchange, origin);
            Map<String, String> query = parseQueryParams(rawQuery);
            dispatchRoute(exchange, method, subPath, query, rawPath);
        } catch (Throwable ex) {
            MappedError mapped = errorMapper.map(ex, rawPath);
            writeMappedError(exchange, mapped);
        }
    }

    private void dispatchRoute(
            HttpExchange exchange,
            String method,
            String subPath,
            Map<String, String> query,
            String rawPath
    ) throws IOException {
        String[] segments = splitPathSegments(subPath);

        if (segments.length == 1) {
            switch (segments[0]) {
                case "events" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        handleSseEvents(exchange, query);
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "projects" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        writeJson(exchange, 200, service.listProjects());
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "tasks" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        String projectId = requireQueryParam(query, "projectId");
                        writeJson(exchange, 200, service.listTasks(
                                projectId,
                                query.get("runId"),
                                query.get("phase"),
                                query.get("status"),
                                query.get("priority"),
                                query.get("executionMode"),
                                query.get("search")));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "workflows" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        String projectId = requireQueryParam(query, "projectId");
                        writeJson(exchange, 200, service.listWorkflows(projectId));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "executions" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        Integer limit = parseOptionalInt(query.get("limit"), "limit");
                        writeJson(exchange, 200, service.listExecutions(
                                query.get("projectId"), query.get("status"), limit));
                        return;
                    }
                    if ("POST".equalsIgnoreCase(method)) {
                        StartExecutionRequest body = readJsonBody(exchange, StartExecutionRequest.class);
                        writeJson(exchange, 202, service.startExecution(body));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "approvals" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        writeJson(exchange, 200, service.listApprovals(
                                query.get("projectId"), query.get("executionId")));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "agents" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        writeJson(exchange, 200, service.listAgents(query.get("projectId")));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                default -> { }
            }
        }

        if (segments.length == 2) {
            String resource = segments[0];
            String id = urlDecode(segments[1]);
            switch (resource) {
                case "projects" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        writeJson(exchange, 200, service.getProjectDetails(id));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "tasks" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        String projectId = requireQueryParam(query, "projectId");
                        writeJson(exchange, 200, service.getTaskDetails(projectId, id, query.get("runId")));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                case "executions" -> {
                    if ("GET".equalsIgnoreCase(method)) {
                        writeJson(exchange, 200, service.getExecutionDetails(id));
                        return;
                    }
                    methodNotAllowed(exchange, rawPath);
                    return;
                }
                default -> { }
            }
        }

        if (segments.length == 3) {
            String resource = segments[0];
            String id = urlDecode(segments[1]);
            String action = segments[2];
            if ("projects".equals(resource) && "settings".equals(action)) {
                if ("PUT".equalsIgnoreCase(method)) {
                    UpdateProjectSettingsRequest body = readJsonBody(exchange, UpdateProjectSettingsRequest.class);
                    writeJson(exchange, 200, service.updateProjectSettings(id, body));
                    return;
                }
                methodNotAllowed(exchange, rawPath);
                return;
            }
            if ("executions".equals(resource)) {
                switch (action) {
                    case "dag" -> {
                        if ("GET".equalsIgnoreCase(method)) {
                            writeJson(exchange, 200, service.getExecutionDag(id));
                            return;
                        }
                        methodNotAllowed(exchange, rawPath);
                        return;
                    }
                    case "logs" -> {
                        if ("GET".equalsIgnoreCase(method)) {
                            Long afterSeq = parseOptionalLong(query.get("afterSequence"), "afterSequence");
                            Integer limit = parseOptionalInt(query.get("limit"), "limit");
                            writeJson(exchange, 200, service.getExecutionLogs(id, afterSeq, limit));
                            return;
                        }
                        methodNotAllowed(exchange, rawPath);
                        return;
                    }
                    case "pause" -> {
                        if ("POST".equalsIgnoreCase(method)) {
                            writeJson(exchange, 200, service.pauseExecution(id));
                            return;
                        }
                        methodNotAllowed(exchange, rawPath);
                        return;
                    }
                    case "resume" -> {
                        if ("POST".equalsIgnoreCase(method)) {
                            ResumeRequest body = readJsonBody(exchange, ResumeRequest.class);
                            writeJson(exchange, 202, service.resumeExecution(id, body));
                            return;
                        }
                        methodNotAllowed(exchange, rawPath);
                        return;
                    }
                    case "cancel" -> {
                        if ("POST".equalsIgnoreCase(method)) {
                            writeJson(exchange, 200, service.cancelExecution(id));
                            return;
                        }
                        methodNotAllowed(exchange, rawPath);
                        return;
                    }
                    default -> { }
                }
            }
            if ("approvals".equals(resource)) {
                switch (action) {
                    case "approve" -> {
                        if ("POST".equalsIgnoreCase(method)) {
                            ApprovalDecisionInput body = readJsonBody(exchange, ApprovalDecisionInput.class);
                            writeJson(exchange, 200, service.decideApproval(id, true, body));
                            return;
                        }
                        methodNotAllowed(exchange, rawPath);
                        return;
                    }
                    case "reject" -> {
                        if ("POST".equalsIgnoreCase(method)) {
                            ApprovalDecisionInput body = readJsonBody(exchange, ApprovalDecisionInput.class);
                            writeJson(exchange, 200, service.decideApproval(id, false, body));
                            return;
                        }
                        methodNotAllowed(exchange, rawPath);
                        return;
                    }
                    default -> { }
                }
            }
        }

        throw new ResourceNotFoundException("Endpoint not found");
    }

    private void handleSseEvents(HttpExchange exchange, Map<String, String> query) throws IOException {
        Optional<Long> lastEventId = Optional.empty();
        String rawLastId = exchange.getRequestHeaders().getFirst("Last-Event-ID");
        if (rawLastId != null && !rawLastId.isBlank()) {
            try {
                lastEventId = Optional.of(Long.parseLong(rawLastId.trim()));
            } catch (NumberFormatException ex) {
                throw new ConfigurationException("Invalid Last-Event-ID header");
            }
        }

        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", "text/event-stream; charset=utf-8");
        headers.set("Cache-Control", "no-cache, no-store");
        headers.set("X-Accel-Buffering", "no");
        exchange.sendResponseHeaders(200, 0);

        OutputStream out = exchange.getResponseBody();
        out.write(": connected\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();

        CountDownLatch closedLatch = new CountDownLatch(1);
        SseSubscriber subscriber = eventHub.subscribe(
                query.get("projectId"),
                query.get("executionId"),
                lastEventId,
                out,
                closedLatch::countDown);

        try {
            closedLatch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            eventHub.unsubscribe(subscriber);
        }
    }

    private void handlePreflight(HttpExchange exchange, String origin, String rawPath) throws IOException {
        if (origin == null || !securityFilter.isAllowedOrigin(origin)) {
            writeMappedError(exchange, errorMapper.direct(
                    403, "FORBIDDEN", "Origin rejected by CORS policy", rawPath));
            return;
        }
        Headers headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", origin.trim());
        headers.set("Vary", "Origin");
        headers.set("Access-Control-Allow-Methods", "GET, POST, PUT, OPTIONS");
        headers.set("Access-Control-Allow-Headers", "Authorization, Content-Type, Last-Event-ID");
        headers.set("Access-Control-Max-Age", "600");
        exchange.sendResponseHeaders(204, -1);
        exchange.close();
    }

    private <T> T readJsonBody(HttpExchange exchange, Class<T> type) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) {
            throw new ConfigurationException("Content-Type must be application/json");
        }
        int maxBytes = securityFilter.maxRequestBytes();
        byte[] rawBytes;
        try (InputStream in = exchange.getRequestBody();
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(chunk)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new PayloadTooLargeException(
                            "Request body exceeds maximum allowed size of " + maxBytes + " bytes");
                }
                buffer.write(chunk, 0, read);
            }
            rawBytes = buffer.toByteArray();
        }
        if (rawBytes.length == 0) {
            throw new ConfigurationException("Request body must not be empty");
        }
        return jsonMapper.readValue(rawBytes, type);
    }

    private void writeJson(HttpExchange exchange, int statusCode, Object body) throws IOException {
        byte[] json = jsonMapper.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(statusCode, json.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(json);
        }
    }

    private void writeMappedError(HttpExchange exchange, MappedError mapped) throws IOException {
        addCommonSecurityHeaders(exchange, exchange.getRequestHeaders().getFirst("Origin"));
        writeJson(exchange, mapped.statusCode(), mapped.body());
    }

    private void methodNotAllowed(HttpExchange exchange, String rawPath) throws IOException {
        writeMappedError(exchange, errorMapper.direct(
                405, "METHOD_NOT_ALLOWED", "HTTP method not allowed for this endpoint", rawPath));
    }

    private void addCommonSecurityHeaders(HttpExchange exchange, String origin) {
        Headers headers = exchange.getResponseHeaders();
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Cache-Control", "no-store");
        headers.set("X-Frame-Options", "DENY");
        if (origin != null && securityFilter.isAllowedOrigin(origin)) {
            headers.set("Access-Control-Allow-Origin", origin.trim());
            headers.set("Vary", "Origin");
        }
    }

    private static String[] splitPathSegments(String subPath) {
        if (subPath == null || subPath.isBlank() || "/".equals(subPath)) {
            return new String[0];
        }
        String trimmed = subPath.startsWith("/") ? subPath.substring(1) : subPath;
        if (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? new String[0] : trimmed.split("/", -1);
    }

    private static Map<String, String> parseQueryParams(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return Map.of();
        }
        Map<String, String> map = new LinkedHashMap<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String key = urlDecode(idx >= 0 ? pair.substring(0, idx) : pair);
            String val = idx >= 0 ? urlDecode(pair.substring(idx + 1)) : "";
            map.put(key, val);
        }
        return map;
    }

    private static String requireQueryParam(Map<String, String> query, String key) {
        String val = query.get(key);
        if (val == null || val.isBlank()) {
            throw new ConfigurationException("Missing required query parameter: " + key);
        }
        return val.trim();
    }

    private static Integer parseOptionalInt(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            throw new ConfigurationException("Invalid integer parameter '" + field + "'");
        }
    }

    private static Long parseOptionalLong(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            throw new ConfigurationException("Invalid integer parameter '" + field + "'");
        }
    }

    private static String urlDecode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
