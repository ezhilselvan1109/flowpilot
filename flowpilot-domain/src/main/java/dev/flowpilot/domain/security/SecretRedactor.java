package dev.flowpilot.domain.security;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, stateless regex-based utility for masking sensitive credentials before text
 * reaches logs, SQLite audit tables, verification reports, or prompts (DOC-206, TASK-014).
 *
 * <p>Supported secret patterns:
 * <ul>
 *   <li>Google API keys ({@code AIza...})</li>
 *   <li>OpenAI-style API keys ({@code sk-...})</li>
 *   <li>GitHub personal access tokens ({@code ghp_...})</li>
 *   <li>Bearer authorization credentials ({@code Bearer <token>})</li>
 *   <li>Credential key-value pairs ({@code password}, {@code passwd}, {@code pwd},
 *       {@code client_secret}, {@code api_key}, {@code access_token}, etc.) with {@code =} or {@code :}</li>
 * </ul>
 *
 * <p>Matched secrets are replaced with {@link #REDACTION_MARKER} ({@code ***REDACTED***}).
 * Limitations: regex matching targets common credential prefixes and key-value assignments,
 * so arbitrary unlabeled passwords or high-entropy strings without recognized markers are not
 * masked automatically, and redaction must be invoked explicitly at logging/persistence boundaries.
 */
public class SecretRedactor {

    /**
     * Exact marker replacing any sensitive credential value.
     */
    public static final String REDACTION_MARKER = "***REDACTED***";

    private static final String QUOTED_MARKER = Matcher.quoteReplacement(REDACTION_MARKER);

    private static final Pattern GOOGLE_API_KEY_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_-])AIza[0-9A-Za-z_-]{8,}");

    private static final Pattern OPENAI_API_KEY_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_-])sk-[A-Za-z0-9_-]{8,}");

    private static final Pattern GITHUB_TOKEN_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_-])ghp_[A-Za-z0-9]{8,}");

    private static final Pattern BEARER_TOKEN_PATTERN = Pattern.compile(
            "(?i)(\\bBearer[ \\t]+)(?!\\*\\*\\*REDACTED\\*\\*\\*)(?!of\\b|is\\b|for\\b|to\\b|the\\b|token\\b)"
                    + "[A-Za-z0-9][A-Za-z0-9._~+/-]{4,}[A-Za-z0-9_=~+/-]");

    private static final String SENSITIVE_KEYS =
            "(?:client[_-]?secret|api[_-]?key|access[_-]?token|refresh[_-]?token|secret[_-]?key|password|passwd|pwd)";

    private static final Pattern QUOTED_KEY_VALUE_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_-])((?:[\"']?)" + SENSITIVE_KEYS + "(?:[\"']?)[ \\t]*[:=][ \\t]*)([\"'])"
                    + "(?!\\*\\*\\*REDACTED\\*\\*\\*\\2)((?:\\\\.|(?!\\2)[^\\r\\n])+)\\2");

    private static final Pattern UNQUOTED_KEY_VALUE_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_-])((?:[\"']?)" + SENSITIVE_KEYS + "(?:[\"']?)[ \\t]*[:=][ \\t]*)"
                    + "(?!\\*\\*\\*REDACTED\\*\\*\\*)([^\\s,;)}\\]\"'\\r\\n]+)");

    /**
     * Redacts recognized API keys, bearer tokens, and secret key-value assignments from {@code input}.
     *
     * @param input raw string to sanitize (may be {@code null})
     * @return sanitized non-null string with sensitive values replaced by {@link #REDACTION_MARKER},
     *         or {@code ""} if {@code input} is {@code null} or empty
     */
    public String redact(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String sanitized = input;
        sanitized = GOOGLE_API_KEY_PATTERN.matcher(sanitized).replaceAll(QUOTED_MARKER);
        sanitized = OPENAI_API_KEY_PATTERN.matcher(sanitized).replaceAll(QUOTED_MARKER);
        sanitized = GITHUB_TOKEN_PATTERN.matcher(sanitized).replaceAll(QUOTED_MARKER);
        sanitized = BEARER_TOKEN_PATTERN.matcher(sanitized).replaceAll("$1" + QUOTED_MARKER);
        sanitized = QUOTED_KEY_VALUE_PATTERN.matcher(sanitized).replaceAll("$1$2" + QUOTED_MARKER + "$2");
        sanitized = UNQUOTED_KEY_VALUE_PATTERN.matcher(sanitized).replaceAll("$1" + QUOTED_MARKER);
        return sanitized;
    }
}
