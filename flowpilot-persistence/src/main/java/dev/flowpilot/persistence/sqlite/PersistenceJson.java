package dev.flowpilot.persistence.sqlite;

import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.security.SecretRedactor;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Package-private UTC timestamp formatting and pure-Java JSON serialization/redaction utilities
 * keeping {@code flowpilot-persistence} independent of external JSON libraries.
 */
final class PersistenceJson {

    private static final DateTimeFormatter FIXED_UTC_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSSS'Z'").withZone(ZoneOffset.UTC);

    private static final Set<String> SENSITIVE_JSON_KEYS = Set.of(
            "password", "passwd", "pwd", "clientsecret", "apikey",
            "accesstoken", "refreshtoken", "secretkey");

    private PersistenceJson() {
    }

    static String formatInstant(Instant instant) {
        Objects.requireNonNull(instant, "instant must not be null");
        return FIXED_UTC_FORMATTER.format(instant);
    }

    static Instant parseInstant(String value) {
        Objects.requireNonNull(value, "timestamp string must not be null");
        return Instant.parse(value);
    }

    static void setNullableString(java.sql.PreparedStatement stmt, int index, String value)
            throws java.sql.SQLException {
        if (value == null) {
            stmt.setNull(index, java.sql.Types.VARCHAR);
        } else {
            stmt.setString(index, value);
        }
    }

    static String serializeCheckResults(List<CheckResult> checks) {
        Objects.requireNonNull(checks, "checks must not be null");
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < checks.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            CheckResult check = checks.get(i);
            sb.append("{\"checkName\":");
            appendJsonString(sb, check.checkName());
            sb.append(",\"passed\":").append(check.passed());
            sb.append(",\"details\":");
            appendJsonString(sb, check.details());
            sb.append(",\"durationMillis\":").append(check.durationMillis()).append('}');
        }
        sb.append(']');
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    static List<CheckResult> parseCheckResults(String detailsJson) {
        Objects.requireNonNull(detailsJson, "detailsJson must not be null");
        try {
            Object parsed = new JsonParser(detailsJson).parse();
            if (!(parsed instanceof List<?> list)) {
                throw new FlowpilotException("PERSISTENCE_JSON_ERROR", "Verification details_json must be a JSON array");
            }
            List<CheckResult> checks = new ArrayList<>(list.size());
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> rawMap)) {
                    throw new FlowpilotException("PERSISTENCE_JSON_ERROR", "Verification check entry must be a JSON object");
                }
                Map<String, Object> map = (Map<String, Object>) rawMap;
                String checkName = Objects.toString(map.get("checkName"), null);
                Object passedObj = map.get("passed");
                if (!(passedObj instanceof Boolean passed)) {
                    throw new FlowpilotException("PERSISTENCE_JSON_ERROR", "Verification check 'passed' must be boolean");
                }
                String details = Objects.toString(map.get("details"), "");
                Object durationObj = map.get("durationMillis");
                long durationMillis = (durationObj instanceof Number num) ? num.longValue() : 0L;
                checks.add(new CheckResult(checkName, passed, details, durationMillis));
            }
            return List.copyOf(checks);
        } catch (FlowpilotException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new FlowpilotException(
                    "PERSISTENCE_JSON_ERROR",
                    "Failed to deserialize verification report checks JSON",
                    ex);
        }
    }

    /**
     * Structurally sanitizes valid JSON payloads using {@link SecretRedactor} while preventing
     * regex replacements from corrupting JSON quotes or escape sequences.
     */
    static String redactJsonPayload(String payloadJson, SecretRedactor redactor) {
        Objects.requireNonNull(payloadJson, "payloadJson must not be null");
        Objects.requireNonNull(redactor, "redactor must not be null");
        try {
            Object parsed = new JsonParser(payloadJson).parse();
            Object sanitized = sanitizeNode(parsed, null, redactor);
            StringBuilder out = new StringBuilder();
            writeJsonValue(out, sanitized);
            return out.toString();
        } catch (RuntimeException ex) {
            return redactor.redact(payloadJson);
        }
    }

    private static Object sanitizeNode(Object node, String currentKey, SecretRedactor redactor) {
        if (node instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                copy.put(key, sanitizeNode(entry.getValue(), key, redactor));
            }
            return copy;
        }
        if (node instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(sanitizeNode(item, currentKey, redactor));
            }
            return copy;
        }
        if (node instanceof String text) {
            if (isSensitiveKey(currentKey) && !text.isEmpty()) {
                return SecretRedactor.REDACTION_MARKER;
            }
            return redactor.redact(text);
        }
        return node;
    }

    private static boolean isSensitiveKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return SENSITIVE_JSON_KEYS.contains(normalized);
    }

    private static void writeJsonValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value);
        } else if (value instanceof String str) {
            appendJsonString(sb, str);
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                appendJsonString(sb, String.valueOf(entry.getKey()));
                sb.append(':');
                writeJsonValue(sb, entry.getValue());
            }
            sb.append('}');
        } else if (value instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                writeJsonValue(sb, list.get(i));
            }
            sb.append(']');
        } else {
            appendJsonString(sb, String.valueOf(value));
        }
    }

    static void appendJsonString(StringBuilder sb, String raw) {
        sb.append('"');
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static final class JsonParser {
        private final String input;
        private int pos;

        JsonParser(String input) {
            this.input = input;
        }

        Object parse() {
            skipWhitespace();
            Object value = readValue();
            skipWhitespace();
            if (pos != input.length()) {
                throw new IllegalArgumentException("Unexpected trailing JSON content at index " + pos);
            }
            return value;
        }

        private Object readValue() {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new IllegalArgumentException("Unexpected end of JSON");
            }
            return switch (input.charAt(pos)) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                expect(':');
                Object val = readValue();
                map.put(key, val);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    return map;
                } else {
                    throw new IllegalArgumentException("Expected ',' or '}' at index " + pos);
                }
            }
        }

        private List<Object> readArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                list.add(readValue());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    return list;
                } else {
                    throw new IllegalArgumentException("Expected ',' or ']' at index " + pos);
                }
            }
        }

        private String readString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                char ch = input.charAt(pos++);
                if (ch == '"') {
                    return sb.toString();
                }
                if (ch == '\\') {
                    if (pos >= input.length()) {
                        throw new IllegalArgumentException("Unterminated escape in JSON string");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > input.length()) {
                                throw new IllegalArgumentException("Invalid unicode escape in JSON");
                            }
                            int code = Integer.parseInt(input.substring(pos, pos + 4), 16);
                            sb.append((char) code);
                            pos += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid JSON escape: \\" + esc);
                    }
                } else {
                    sb.append(ch);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        private Object readLiteral(String literal, Object value) {
            if (!input.startsWith(literal, pos)) {
                throw new IllegalArgumentException("Expected " + literal + " at index " + pos);
            }
            pos += literal.length();
            return value;
        }

        private Number readNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                pos++;
            }
            boolean isDecimal = false;
            if (pos < input.length() && input.charAt(pos) == '.') {
                isDecimal = true;
                pos++;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            if (pos < input.length() && (input.charAt(pos) == 'e' || input.charAt(pos) == 'E')) {
                isDecimal = true;
                pos++;
                if (pos < input.length() && (input.charAt(pos) == '+' || input.charAt(pos) == '-')) {
                    pos++;
                }
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            if (pos == start) {
                throw new IllegalArgumentException("Invalid JSON token at index " + pos);
            }
            String token = input.substring(start, pos);
            return isDecimal ? Double.valueOf(token) : Long.valueOf(token);
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        private boolean peek(char expected) {
            return pos < input.length() && input.charAt(pos) == expected;
        }

        private void expect(char expected) {
            if (pos >= input.length() || input.charAt(pos) != expected) {
                throw new IllegalArgumentException("Expected '" + expected + "' at index " + pos);
            }
            pos++;
        }
    }
}
