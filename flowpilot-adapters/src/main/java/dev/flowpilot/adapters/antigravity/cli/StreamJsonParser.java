package dev.flowpilot.adapters.antigravity.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.security.SecretRedactor;
import java.util.Objects;
import java.util.Optional;

/**
 * Deterministic parser for {@code agy --output-format stream-json} NDJSON events verified against
 * {@code agy.exe 1.5.30} in {@code TASK-061} (DOC-402, TASK-062).
 */
public class StreamJsonParser {

    private final ObjectMapper objectMapper;
    private final SecretRedactor secretRedactor;

    public StreamJsonParser() {
        this(new ObjectMapper(), new SecretRedactor());
    }

    public StreamJsonParser(ObjectMapper objectMapper, SecretRedactor secretRedactor) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
    }

    /**
     * Sealed hierarchy of parsed NDJSON events emitted by {@code agy --output-format stream-json}.
     */
    public sealed interface StreamEvent permits InitEvent, StepUpdateEvent, ResultEvent, IgnoredLineEvent {
    }

    public record InitEvent(
            Optional<String> conversationId,
            Optional<String> cwd,
            Optional<String> permissionMode
    ) implements StreamEvent {
    }

    public record StepUpdateEvent(
            Optional<String> conversationId,
            int stepIndex,
            String state,
            String stepType,
            Optional<String> textDelta,
            Optional<String> thoughtDelta,
            Optional<String> toolName,
            Optional<String> toolSummary,
            Optional<TokenUsage> usage
    ) implements StreamEvent {
    }

    public record ResultEvent(
            Optional<String> conversationId,
            String status,
            String response,
            Optional<String> error,
            Optional<String> finishedReason,
            Optional<TokenUsage> usage
    ) implements StreamEvent {
        public boolean isSuccess() {
            return "SUCCESS".equalsIgnoreCase(status);
        }

        public boolean isCancelled() {
            return "CANCELLED".equalsIgnoreCase(status) || "CANCELED".equalsIgnoreCase(status);
        }
    }

    public record IgnoredLineEvent(String redactedDiagnostic, boolean malformedJson) implements StreamEvent {
    }

    /**
     * Parses one trimmed or raw stdout line from {@code agy --output-format stream-json}.
     */
    public StreamEvent parseLine(String rawLine) {
        if (rawLine == null || rawLine.isBlank()) {
            return new IgnoredLineEvent("", false);
        }
        String trimmed = rawLine.trim();
        if (!trimmed.startsWith("{")) {
            return new IgnoredLineEvent(secretRedactor.redact(trimmed), false);
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(trimmed);
        } catch (JsonProcessingException ex) {
            return new IgnoredLineEvent(
                    "Malformed NDJSON line: " + secretRedactor.redact(trimmed), true);
        }

        String eventType = textOrNull(root, "event");
        if (eventType == null) {
            // Also accept --output-format json single-object response payloads gracefully
            if (root.has("status") && root.has("response")) {
                return parseResultPayload(root);
            }
            return new IgnoredLineEvent(
                    "JSON line missing 'event' discriminator: " + secretRedactor.redact(trimmed), true);
        }

        return switch (eventType) {
            case "init" -> parseInitEvent(root);
            case "step_update" -> parseStepUpdateEvent(root);
            case "result" -> parseResultPayload(root.path("result").isObject() ? root.path("result") : root);
            default -> new IgnoredLineEvent(
                    "Ignored unknown event '" + eventType + "'", false);
        };
    }

    private InitEvent parseInitEvent(JsonNode root) {
        Optional<String> convId = optionalNonBlankText(root, "conversation_id");
        JsonNode init = root.path("init");
        Optional<String> cwd = init.isObject() ? optionalNonBlankText(init, "cwd") : Optional.empty();
        Optional<String> perm = init.isObject()
                ? optionalNonBlankText(init, "permission_mode")
                : Optional.empty();
        return new InitEvent(convId, cwd, perm);
    }

    private StepUpdateEvent parseStepUpdateEvent(JsonNode root) {
        JsonNode payload = root.path("step_update").isObject() ? root.path("step_update") : root;
        Optional<String> convId = optionalNonBlankText(payload, "conversation_id")
                .or(() -> optionalNonBlankText(root, "conversation_id"));
        int stepIndex = payload.path("step_index").asInt(-1);
        String state = optionalNonBlankText(payload, "state").orElse("UNKNOWN");
        String stepType = optionalNonBlankText(payload, "step_type").orElse("unknown");

        Optional<String> textDelta = optionalRawText(payload, "text_delta");
        Optional<String> thoughtDelta = optionalRawText(payload, "thought_delta")
                .or(() -> optionalRawText(payload, "thinking_delta"));
        Optional<String> toolName = optionalNonBlankText(payload, "tool_name")
                .or(() -> optionalNonBlankText(payload.path("tool_call"), "name"));
        Optional<String> toolSummary = optionalRawText(payload, "tool_summary")
                .or(() -> optionalRawText(payload.path("tool_call"), "args"))
                .map(secretRedactor::redact);
        Optional<TokenUsage> usage = parseUsage(payload.path("usage"));

        return new StepUpdateEvent(
                convId, stepIndex, state, stepType, textDelta, thoughtDelta, toolName, toolSummary, usage);
    }

    private ResultEvent parseResultPayload(JsonNode resultNode) {
        Optional<String> convId = optionalNonBlankText(resultNode, "conversation_id");
        String status = optionalNonBlankText(resultNode, "status").orElse("ERROR");
        String response = resultNode.has("response") && !resultNode.get("response").isNull()
                ? resultNode.get("response").asText("")
                : "";
        Optional<String> error = optionalNonBlankText(resultNode, "error")
                .map(secretRedactor::redact);
        Optional<String> finishedReason = optionalNonBlankText(resultNode, "finished_reason");
        Optional<TokenUsage> usage = parseUsage(resultNode.path("usage"));
        return new ResultEvent(convId, status, response, error, finishedReason, usage);
    }

    private static Optional<TokenUsage> parseUsage(JsonNode usageNode) {
        if (usageNode == null || !usageNode.isObject()) {
            return Optional.empty();
        }
        int input = Math.max(0, usageNode.path("input_tokens").asInt(0));
        int output = Math.max(0, usageNode.path("output_tokens").asInt(0));
        int total = usageNode.has("total_tokens")
                ? Math.max(0, usageNode.get("total_tokens").asInt(0))
                : Math.addExact(input, output);
        return Optional.of(new TokenUsage(input, output, total));
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isTextual()) {
            return null;
        }
        String text = value.asText();
        return text.isBlank() ? null : text;
    }

    private static Optional<String> optionalNonBlankText(JsonNode node, String field) {
        return Optional.ofNullable(textOrNull(node, field));
    }

    private static Optional<String> optionalRawText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isTextual()) {
            return Optional.empty();
        }
        String text = value.asText();
        return text.isEmpty() ? Optional.empty() : Optional.of(text);
    }
}
