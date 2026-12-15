package dev.flowpilot.workspace.document;

import dev.flowpilot.domain.exception.ConfigurationException;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable catalog record for an indexed workspace document, active rule, or template
 * (DOC-202, TASK-032).
 *
 * <p>The {@code sha256Checksum} field uses the canonical 64-character lowercase hexadecimal encoding
 * of the SHA-256 digest computed over the UTF-8 byte sequence of {@code content}.
 *
 * @param relativePath   workspace-relative path normalized with {@code /} separators
 * @param category       logical document category ({@link DocumentCategory})
 * @param content        complete decoded UTF-8 document text (may be empty for 0-byte files)
 * @param sha256Checksum 64-character lowercase hexadecimal SHA-256 digest of UTF-8 content
 * @param byteSize       UTF-8 encoded byte length ({@code >= 0})
 */
public record DocumentRecord(
        String relativePath,
        DocumentCategory category,
        String content,
        String sha256Checksum,
        long byteSize
) {

    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    /**
     * Enforces non-null fields, normalized relative path separators, and SHA-256 digest format invariants.
     */
    public DocumentRecord {
        if (relativePath == null || relativePath.isBlank()) {
            throw new ConfigurationException("relativePath must not be blank");
        }
        relativePath = relativePath.replace('\\', '/');
        category = Objects.requireNonNull(category, "category must not be null");
        content = Objects.requireNonNull(content, "content must not be null");
        if (sha256Checksum == null || !SHA256_HEX_PATTERN.matcher(sha256Checksum).matches()) {
            throw new ConfigurationException(
                    "sha256Checksum must be a 64-character lowercase hex digest");
        }
        if (byteSize < 0) {
            throw new ConfigurationException("byteSize must not be negative: " + byteSize);
        }
    }

    /**
     * Logical classification of workspace Markdown documents indexed by {@link DocumentManager}.
     */
    public enum DocumentCategory {
        /** Project documentation files under configured {@code docs_dir}. */
        DOC,
        /** Workspace rules under configured {@code rules_dir} or {@code rules.active}. */
        RULE,
        /** Prompt and task templates under configured {@code templates_dir}. */
        TEMPLATE
    }
}
