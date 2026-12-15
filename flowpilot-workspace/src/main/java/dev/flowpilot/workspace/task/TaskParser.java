package dev.flowpilot.workspace.task;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stateless, deterministic parser that transforms FLOWPILOT task specification files
 * ({@code tasks/phase-XX/TASK-XXX.md}) containing YAML frontmatter and structured Markdown sections
 * into immutable {@link TaskDefinition} domain models (ADR-005, DOC-202, DOC-203, TASK-033).
 *
 * <p>Because {@link TaskDefinition} does not declare dedicated fields for static frontmatter {@code status}
 * or prose sections beyond {@code objective}, {@code expectedFiles}, {@code acceptanceCriteria}, and
 * {@code verificationCommands}, validated {@code status} and non-empty auxiliary sections
 * ({@code scope}, {@code instructions}, {@code technical_requirements}, {@code constraints},
 * {@code failure_conditions}, {@code completion_requirements}, {@code next_task}) are preserved in
 * {@link TaskDefinition#metadata()}.
 */
public class TaskParser {

    public static final int DEFAULT_TIMEOUT_SECONDS = 900;

    private static final String FRONTMATTER_DELIMITER = "---";
    private static final Pattern TOP_LEVEL_HEADING = Pattern.compile("^#\\s+(.*)$");
    private static final Pattern ORDERED_LIST_PREFIX = Pattern.compile("^\\d+\\.\\s+.*$");
    private static final Pattern BOLD_PREFIX = Pattern.compile("^\\*\\*([^*]+?)\\*\\*(?::)?\\s*(.*)$");

    private final ObjectMapper yamlMapper;

    /**
     * Creates a stateless {@code TaskParser} with strict Jackson YAML frontmatter deserialization.
     */
    public TaskParser() {
        YAMLFactory factory = YAMLFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        YAMLMapper mapper = YAMLMapper.builder(factory)
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .build();
        mapper.coercionConfigFor(LogicalType.Integer)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        this.yamlMapper = mapper;
    }

    /**
     * Parses a task specification file without explicit workspace root bounds using
     * {@link #DEFAULT_TIMEOUT_SECONDS} unless overridden in YAML frontmatter.
     *
     * @param taskFile path to the task Markdown file
     * @return validated immutable {@link TaskDefinition}
     * @throws ConfigurationException if the file cannot be read, contains invalid UTF-8, or is malformed
     */
    public TaskDefinition parseFile(Path taskFile) {
        return parseFile(taskFile, DEFAULT_TIMEOUT_SECONDS);
    }

    /**
     * Parses a task specification file using {@code defaultTimeoutSeconds} when frontmatter omits
     * {@code timeout_seconds}.
     *
     * @param taskFile              path to the task Markdown file
     * @param defaultTimeoutSeconds positive fallback timeout in seconds
     * @return validated immutable {@link TaskDefinition}
     * @throws ConfigurationException if the file or its contents are invalid
     */
    public TaskDefinition parseFile(Path taskFile, int defaultTimeoutSeconds) {
        Objects.requireNonNull(taskFile, "taskFile must not be null");
        validatePositiveTimeout(defaultTimeoutSeconds, "defaultTimeoutSeconds");

        String displayName = taskFile.getFileName() == null ? "task file" : taskFile.getFileName().toString();
        if (Files.isSymbolicLink(taskFile) && !Files.exists(taskFile)) {
            throw new ConfigurationException("Task file is a dangling symlink: " + displayName);
        }
        if (!Files.exists(taskFile, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(taskFile)) {
            throw new ConfigurationException("Task file not found or not a regular file: " + displayName);
        }

        try {
            byte[] rawBytes = Files.readAllBytes(taskFile);
            String markdownContent = decodeStrictUtf8(rawBytes, displayName);
            return parse(markdownContent, defaultTimeoutSeconds);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to read task file: " + displayName, ex);
        }
    }

    /**
     * Parses a workspace-relative task file with strict {@link ProjectConfig} containment verification
     * (rejecting path traversal, external symlinks, and dangling symlinks) and applies
     * {@code config.defaults().taskTimeoutSeconds()}.
     *
     * @param config           validated workspace configuration
     * @param relativeTaskPath workspace-relative path (e.g., {@code tasks/phase-03/TASK-033.md})
     * @return validated immutable {@link TaskDefinition}
     * @throws ConfigurationException if the path escapes workspace root or task contents are invalid
     */
    public TaskDefinition parseFile(ProjectConfig config, String relativeTaskPath) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(relativeTaskPath, "relativeTaskPath must not be null");

        Path containedFile = config.resolveFilePath(relativeTaskPath);
        String safeDisplay = relativeTaskPath.replace('\\', '/');
        return readAndParseContainedFile(config, containedFile, safeDisplay);
    }

    /**
     * Parses a task file located inside {@code config.workspaceRoot()}, verifying workspace containment
     * via {@link ProjectConfig} before reading bytes.
     *
     * @param config   validated workspace configuration
     * @param taskFile relative or absolute path expected inside {@code config.workspaceRoot()}
     * @return validated immutable {@link TaskDefinition}
     * @throws ConfigurationException if the path escapes workspace root or task contents are invalid
     */
    public TaskDefinition parseFile(ProjectConfig config, Path taskFile) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(taskFile, "taskFile must not be null");

        String relativePath;
        if (taskFile.isAbsolute()) {
            Path normalizedRoot = config.workspaceRoot().toAbsolutePath().normalize();
            Path normalizedFile = taskFile.toAbsolutePath().normalize();
            if (!normalizedFile.startsWith(normalizedRoot)) {
                throw new ConfigurationException("Task file path escapes workspace root");
            }
            relativePath = normalizedRoot.relativize(normalizedFile).toString().replace('\\', '/');
        } else {
            relativePath = taskFile.toString().replace('\\', '/');
        }

        Path containedFile = config.resolveFilePath(relativePath);
        return readAndParseContainedFile(config, containedFile, relativePath);
    }

    /**
     * Parses raw Markdown containing YAML frontmatter and structured sections using
     * {@link #DEFAULT_TIMEOUT_SECONDS}.
     *
     * @param markdownContent complete UTF-8 Markdown task content
     * @return validated immutable {@link TaskDefinition}
     * @throws ConfigurationException if frontmatter or Markdown sections are invalid
     */
    public TaskDefinition parse(String markdownContent) {
        return parse(markdownContent, DEFAULT_TIMEOUT_SECONDS);
    }

    /**
     * Parses raw Markdown containing YAML frontmatter and structured sections using
     * {@code defaultTimeoutSeconds} when {@code timeout_seconds} is absent in frontmatter.
     *
     * @param markdownContent       complete UTF-8 Markdown task content
     * @param defaultTimeoutSeconds positive fallback timeout in seconds
     * @return validated immutable {@link TaskDefinition}
     * @throws ConfigurationException if frontmatter or Markdown sections are invalid
     */
    public TaskDefinition parse(String markdownContent, int defaultTimeoutSeconds) {
        Objects.requireNonNull(markdownContent, "markdownContent must not be null");
        validatePositiveTimeout(defaultTimeoutSeconds, "defaultTimeoutSeconds");
        if (markdownContent.isBlank()) {
            throw new ConfigurationException("Task content must not be empty");
        }

        FrontmatterSplit split = splitFrontmatterAndBody(markdownContent);
        FrontmatterDto frontmatter = parseFrontmatter(split.yamlBlock());
        Map<String, String> sections = parseSections(split.markdownBody());

        return buildTaskDefinition(frontmatter, sections, defaultTimeoutSeconds);
    }

    private TaskDefinition readAndParseContainedFile(
            ProjectConfig config,
            Path containedFile,
            String displayRelativePath
    ) {
        if (Files.isSymbolicLink(containedFile) && !Files.exists(containedFile)) {
            throw new ConfigurationException("Task file is a dangling symlink: " + displayRelativePath);
        }
        if (!Files.exists(containedFile, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(containedFile)) {
            throw new ConfigurationException("Task file not found or not a regular file: " + displayRelativePath);
        }

        try {
            Path realRoot = config.workspaceRoot().toRealPath();
            Path realFile = containedFile.toRealPath();
            if (!realFile.startsWith(realRoot) || !Files.isRegularFile(realFile)) {
                throw new ConfigurationException("Task file escapes workspace root: " + displayRelativePath);
            }
            byte[] rawBytes = Files.readAllBytes(realFile);
            String content = decodeStrictUtf8(rawBytes, displayRelativePath);
            return parse(content, config.defaults().taskTimeoutSeconds());
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to read task file: " + displayRelativePath, ex);
        }
    }

    private static FrontmatterSplit splitFrontmatterAndBody(String rawContent) {
        String normalized = stripUtf8Bom(rawContent)
                .replace("\r\n", "\n")
                .replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);

        if (lines.length == 0 || !lines[0].trim().equals(FRONTMATTER_DELIMITER)) {
            throw new ConfigurationException(
                    "Missing YAML frontmatter opening delimiter '---' on first line");
        }

        int closingIndex = -1;
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].trim().equals(FRONTMATTER_DELIMITER)) {
                closingIndex = i;
                break;
            }
        }
        if (closingIndex < 0) {
            throw new ConfigurationException(
                    "Unterminated YAML frontmatter: missing closing '---' delimiter");
        }

        StringBuilder yamlBuilder = new StringBuilder();
        for (int i = 1; i < closingIndex; i++) {
            yamlBuilder.append(lines[i]).append('\n');
        }
        String yamlBlock = yamlBuilder.toString();
        if (yamlBlock.isBlank()) {
            throw new ConfigurationException("YAML frontmatter must not be empty");
        }

        StringBuilder bodyBuilder = new StringBuilder();
        for (int i = closingIndex + 1; i < lines.length; i++) {
            if (i > closingIndex + 1) {
                bodyBuilder.append('\n');
            }
            bodyBuilder.append(lines[i]);
        }
        return new FrontmatterSplit(yamlBlock, bodyBuilder.toString());
    }

    private FrontmatterDto parseFrontmatter(String yamlBlock) {
        try {
            FrontmatterDto dto = yamlMapper.readValue(yamlBlock, FrontmatterDto.class);
            if (dto == null) {
                throw new ConfigurationException("YAML frontmatter parsed to empty content");
            }
            return dto;
        } catch (JacksonException ex) {
            throw new ConfigurationException("Invalid YAML frontmatter: " + ex.getOriginalMessage(), ex);
        }
    }

    private static Map<String, String> parseSections(String markdownBody) {
        Map<String, String> sections = new LinkedHashMap<>();
        String[] lines = markdownBody.split("\n", -1);

        String currentHeading = null;
        StringBuilder currentBody = new StringBuilder();
        boolean inCodeFence = false;
        char fenceChar = 0;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                char marker = trimmed.charAt(0);
                if (!inCodeFence) {
                    inCodeFence = true;
                    fenceChar = marker;
                } else if (fenceChar == marker) {
                    inCodeFence = false;
                    fenceChar = 0;
                }
            }

            if (!inCodeFence) {
                if (line.equals("#")) {
                    throw new ConfigurationException("Malformed empty Markdown heading '#'");
                }
                Matcher headingMatcher = TOP_LEVEL_HEADING.matcher(line);
                if (headingMatcher.matches()) {
                    String headingTitle = headingMatcher.group(1).trim();
                    if (headingTitle.isBlank()) {
                        throw new ConfigurationException("Malformed Markdown section heading with blank title");
                    }
                    String normalizedKey = normalizeSectionKey(headingTitle);
                    if (currentHeading != null) {
                        sections.put(currentHeading, currentBody.toString().trim());
                    }
                    if (sections.containsKey(normalizedKey)) {
                        throw new ConfigurationException("Duplicate Markdown section heading: '# " + headingTitle + "'");
                    }
                    currentHeading = normalizedKey;
                    currentBody.setLength(0);
                    continue;
                }
            }

            if (currentHeading != null) {
                if (currentBody.length() > 0) {
                    currentBody.append('\n');
                }
                currentBody.append(line);
            } else if (!trimmed.isEmpty()) {
                throw new ConfigurationException(
                        "Unexpected Markdown content before first '# Section' heading");
            }
        }

        if (inCodeFence) {
            throw new ConfigurationException("Malformed Markdown body: unterminated fenced code block");
        }
        if (currentHeading != null) {
            sections.put(currentHeading, currentBody.toString().trim());
        }
        return sections;
    }

    private static TaskDefinition buildTaskDefinition(
            FrontmatterDto fm,
            Map<String, String> sections,
            int defaultTimeoutSeconds
    ) {
        String rawId = requireNonBlankField(fm.id(), "id");
        TaskId taskId;
        try {
            taskId = new TaskId(rawId.trim());
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid task id '" + rawId + "': expected TASK-XXX", ex);
        }

        String title = requireNonBlankField(fm.title(), "title").trim();
        String phase = requireNonBlankField(fm.phase(), "phase").trim();
        Priority priority = parseEnum(Priority.class, fm.priority(), "priority");
        TaskStatus status = parseEnum(TaskStatus.class, fm.status(), "status");
        ExecutionMode executionMode = parseEnum(ExecutionMode.class, fm.executionMode(), "execution_mode");

        if (fm.dependencies() == null) {
            throw new ConfigurationException("Missing required frontmatter field: dependencies");
        }
        List<TaskId> dependencies = parseDependencies(taskId, fm.dependencies());

        if (fm.maxRetries() == null) {
            throw new ConfigurationException("Missing required frontmatter field: max_retries");
        }
        int maxRetries = fm.maxRetries();
        if (maxRetries < 0) {
            throw new ConfigurationException("max_retries must not be negative: " + maxRetries);
        }

        int timeoutSeconds = defaultTimeoutSeconds;
        if (fm.timeoutSeconds() != null) {
            timeoutSeconds = fm.timeoutSeconds();
            validatePositiveTimeout(timeoutSeconds, "timeout_seconds");
        }

        String objective = sections.get("objective");
        if (objective == null || objective.isBlank()) {
            throw new ConfigurationException("Missing or empty mandatory Markdown section: '# Objective'");
        }

        String verificationRaw = sections.get("verification_commands");
        if (verificationRaw == null || verificationRaw.isBlank()) {
            throw new ConfigurationException(
                    "Missing or empty mandatory Markdown section: '# Verification Commands'");
        }
        List<String> verificationCommands = extractStrictBulletItems(verificationRaw, "Verification Commands", true);
        if (verificationCommands.isEmpty()) {
            throw new ConfigurationException(
                    "Mandatory '# Verification Commands' section must contain at least one command");
        }

        List<String> expectedFiles = extractStrictBulletItems(
                sections.get("expected_files"), "Expected Files", true);
        List<String> acceptanceCriteria = extractCriteriaItems(sections.get("acceptance_criteria"));

        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("status", status.name());
        addOptionalSectionMetadata(metadata, sections, "scope");
        addOptionalSectionMetadata(metadata, sections, "instructions");
        addOptionalSectionMetadata(metadata, sections, "technical_requirements");
        addOptionalSectionMetadata(metadata, sections, "constraints");
        addOptionalSectionMetadata(metadata, sections, "failure_conditions");
        addOptionalSectionMetadata(metadata, sections, "completion_requirements");
        addOptionalSectionMetadata(metadata, sections, "next_task");

        try {
            return new TaskDefinition(
                    taskId,
                    title,
                    phase,
                    priority,
                    dependencies,
                    executionMode,
                    maxRetries,
                    timeoutSeconds,
                    objective,
                    expectedFiles,
                    acceptanceCriteria,
                    verificationCommands,
                    metadata
            );
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid TaskDefinition for " + taskId.value() + ": " + ex.getMessage(), ex);
        }
    }

    private static List<TaskId> parseDependencies(TaskId selfId, List<String> rawDeps) {
        List<TaskId> deps = new ArrayList<>(rawDeps.size());
        Set<TaskId> seen = new HashSet<>();
        for (int i = 0; i < rawDeps.size(); i++) {
            String rawDep = rawDeps.get(i);
            if (rawDep == null || rawDep.isBlank()) {
                throw new ConfigurationException("Blank dependency entry at dependencies[" + i + "]");
            }
            TaskId depId;
            try {
                depId = new TaskId(rawDep.trim());
            } catch (IllegalArgumentException ex) {
                throw new ConfigurationException(
                        "Invalid dependency TaskId at dependencies[" + i + "]: '" + rawDep + "'", ex);
            }
            if (depId.equals(selfId)) {
                throw new ConfigurationException("Task cannot depend on itself: " + selfId.value());
            }
            if (!seen.add(depId)) {
                throw new ConfigurationException(
                        "Duplicate dependency '" + depId.value() + "' in task " + selfId.value());
            }
            deps.add(depId);
        }
        return List.copyOf(deps);
    }

    private static List<String> extractStrictBulletItems(
            String sectionBody,
            String sectionLabel,
            boolean unwrapOuterBackticks
    ) {
        if (sectionBody == null || sectionBody.isBlank()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (String line : sectionBody.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String extracted = extractSingleListItem(trimmed);
            if (extracted == null) {
                throw new ConfigurationException(
                        "Malformed entry in '# " + sectionLabel + "': expected bullet item, found '" + trimmed + "'");
            }
            String cleaned = cleanListValue(extracted, unwrapOuterBackticks);
            if (cleaned.isBlank()) {
                throw new ConfigurationException("Blank item in '# " + sectionLabel + "'");
            }
            items.add(cleaned);
        }
        return List.copyOf(items);
    }

    private static List<String> extractCriteriaItems(String sectionBody) {
        if (sectionBody == null || sectionBody.isBlank()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (String line : sectionBody.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String extracted = extractSingleListItem(trimmed);
            String cleaned = cleanListValue(extracted != null ? extracted : trimmed, false);
            if (!cleaned.isBlank()) {
                items.add(cleaned);
            }
        }
        return List.copyOf(items);
    }

    private static String extractSingleListItem(String trimmedLine) {
        if (trimmedLine.startsWith("- ") || trimmedLine.startsWith("* ")) {
            return trimmedLine.substring(2).trim();
        }
        if (ORDERED_LIST_PREFIX.matcher(trimmedLine).matches()) {
            int dotIndex = trimmedLine.indexOf('.');
            return trimmedLine.substring(dotIndex + 1).trim();
        }
        return null;
    }

    private static String cleanListValue(String rawItem, boolean unwrapOuterBackticks) {
        String value = rawItem.trim();
        Matcher boldMatcher = BOLD_PREFIX.matcher(value);
        if (boldMatcher.matches()) {
            String label = boldMatcher.group(1).trim();
            if (label.endsWith(":")) {
                label = label.substring(0, label.length() - 1).trim();
            }
            String rest = boldMatcher.group(2).trim();
            if (unwrapOuterBackticks && !rest.isEmpty() && isSingleBacktickWrapped(rest)) {
                return unwrapOuterBackticks(rest);
            }
            value = rest.isEmpty() ? label : label + ": " + rest;
        }
        if (unwrapOuterBackticks && isSingleBacktickWrapped(value)) {
            value = unwrapOuterBackticks(value);
        }
        return value.trim();
    }

    private static boolean isSingleBacktickWrapped(String text) {
        return text.length() >= 2
                && text.charAt(0) == '`'
                && text.charAt(text.length() - 1) == '`'
                && text.indexOf('`', 1) == text.length() - 1;
    }

    private static String unwrapOuterBackticks(String text) {
        return text.substring(1, text.length() - 1).trim();
    }

    private static void addOptionalSectionMetadata(
            Map<String, String> metadata,
            Map<String, String> sections,
            String sectionKey
    ) {
        String content = sections.get(sectionKey);
        if (content != null && !content.isBlank()) {
            metadata.put(sectionKey, content);
        }
    }

    private static String normalizeSectionKey(String headingTitle) {
        return headingTitle.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("(^_|_$)", "");
    }

    private static String requireNonBlankField(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new ConfigurationException("Missing or blank required frontmatter field: " + fieldName);
        }
        return value;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumType, String rawValue, String fieldName) {
        String nonBlank = requireNonBlankField(rawValue, fieldName);
        try {
            return Enum.valueOf(enumType, nonBlank.trim());
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException(
                    "Invalid " + fieldName + " value '" + rawValue + "'", ex);
        }
    }

    private static void validatePositiveTimeout(int timeoutSeconds, String fieldName) {
        if (timeoutSeconds <= 0) {
            throw new ConfigurationException(fieldName + " must be positive: " + timeoutSeconds);
        }
    }

    private static String decodeStrictUtf8(byte[] bytes, String displayName) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw new ConfigurationException("Invalid UTF-8 encoding in task file: " + displayName, ex);
        }
    }

    private static String stripUtf8Bom(String content) {
        return !content.isEmpty() && content.charAt(0) == '\uFEFF'
                ? content.substring(1)
                : content;
    }

    private record FrontmatterSplit(String yamlBlock, String markdownBody) {
    }

    private record FrontmatterDto(
            String id,
            String title,
            String phase,
            String priority,
            String status,
            List<String> dependencies,
            String executionMode,
            Integer maxRetries,
            Integer timeoutSeconds
    ) {
    }
}
