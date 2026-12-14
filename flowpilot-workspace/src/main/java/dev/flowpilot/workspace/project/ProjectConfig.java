package dev.flowpilot.workspace.project;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable project configuration loaded from {@code .flowpilot/project.yaml} (DOC-202, DOC-206, TASK-031).
 *
 * <p>All configured relative paths are validated during construction to guarantee they resolve strictly
 * inside the canonical {@code workspaceRoot}. Note that path containment checks evaluate the filesystem
 * state at construction/load time and cannot by themselves prevent subsequent concurrent filesystem
 * mutations (TOCTOU); downstream consumers performing I/O should re-verify containment at use time.
 *
 * @param workspaceRoot canonical normalized project root directory
 * @param project       project metadata block
 * @param paths         workspace directory and state file locations
 * @param defaults      default execution mode, adapter routing, and runtime limits
 * @param rules         active workspace rule document paths
 * @param verification  independent verification policy and command filters
 */
public record ProjectConfig(
        Path workspaceRoot,
        ProjectMetadata project,
        WorkspacePaths paths,
        DefaultsConfig defaults,
        RulesConfig rules,
        VerificationConfig verification
) {

    private static final int MAX_SYMLINK_DEPTH = 16;
    private static final Pattern WINDOWS_DRIVE_PREFIX = Pattern.compile("^[A-Za-z]:.*");

    /**
     * Validates non-null sections and enforces workspace root boundary containment for all configured paths.
     */
    public ProjectConfig {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        workspaceRoot = workspaceRoot.toAbsolutePath().normalize();
        project = Objects.requireNonNull(project, "project must not be null");
        paths = Objects.requireNonNull(paths, "paths must not be null");
        defaults = Objects.requireNonNull(defaults, "defaults must not be null");
        rules = Objects.requireNonNull(rules, "rules must not be null");
        verification = Objects.requireNonNull(verification, "verification must not be null");

        validateContainedPath(workspaceRoot, paths.docsDir(), "paths.docs_dir", true);
        validateContainedPath(workspaceRoot, paths.tasksDir(), "paths.tasks_dir", true);
        validateContainedPath(workspaceRoot, paths.workflowsDir(), "paths.workflows_dir", true);
        validateContainedPath(workspaceRoot, paths.skillsDir(), "paths.skills_dir", true);
        validateContainedPath(workspaceRoot, paths.rulesDir(), "paths.rules_dir", true);
        validateContainedPath(workspaceRoot, paths.templatesDir(), "paths.templates_dir", true);
        validateContainedPath(workspaceRoot, paths.databaseFile(), "paths.database_file", false);
        validateContainedPath(workspaceRoot, paths.logsDir(), "paths.logs_dir", true);
        validateContainedPath(workspaceRoot, defaults.workflow(), "defaults.workflow", false);
        for (int i = 0; i < rules.active().size(); i++) {
            validateContainedPath(workspaceRoot, rules.active().get(i), "rules.active[" + i + "]", false);
        }
    }

    /**
     * Resolves a configured relative path safely inside {@link #workspaceRoot}.
     *
     * @param configuredPath relative path inside the workspace
     * @return normalized absolute path contained inside {@link #workspaceRoot}
     * @throws ConfigurationException if the path is blank, invalid, non-relative, or escapes {@link #workspaceRoot}
     */
    public Path resolvePath(String configuredPath) {
        return validateContainedPath(workspaceRoot, configuredPath, "path", true);
    }

    /**
     * Resolves a configured file path safely inside {@link #workspaceRoot}, rejecting {@link #workspaceRoot} itself.
     *
     * @param configuredPath relative file path inside the workspace
     * @return normalized absolute file path strictly inside {@link #workspaceRoot}
     * @throws ConfigurationException if the path escapes root or resolves to {@link #workspaceRoot} itself
     */
    public Path resolveFilePath(String configuredPath) {
        return validateContainedPath(workspaceRoot, configuredPath, "file path", false);
    }

    /** Returns the normalized path to the configured documentation directory. */
    public Path resolvedDocsDir() {
        return resolvePath(paths.docsDir());
    }

    /** Returns the normalized path to the configured tasks directory. */
    public Path resolvedTasksDir() {
        return resolvePath(paths.tasksDir());
    }

    /** Returns the normalized path to the configured workflows directory. */
    public Path resolvedWorkflowsDir() {
        return resolvePath(paths.workflowsDir());
    }

    /** Returns the normalized path to the configured skills directory. */
    public Path resolvedSkillsDir() {
        return resolvePath(paths.skillsDir());
    }

    /** Returns the normalized path to the configured workspace rules directory. */
    public Path resolvedRulesDir() {
        return resolvePath(paths.rulesDir());
    }

    /** Returns the normalized path to the configured templates directory. */
    public Path resolvedTemplatesDir() {
        return resolvePath(paths.templatesDir());
    }

    /** Returns the normalized path to the configured SQLite database file. */
    public Path resolvedDatabaseFile() {
        return resolveFilePath(paths.databaseFile());
    }

    /** Returns the normalized path to the configured logs directory. */
    public Path resolvedLogsDir() {
        return resolvePath(paths.logsDir());
    }

    /** Returns the normalized path to the default workflow YAML definition. */
    public Path resolvedDefaultWorkflow() {
        return resolveFilePath(defaults.workflow());
    }

    /** Returns immutable normalized paths for all active rule files. */
    public List<Path> resolvedActiveRuleFiles() {
        return rules.active().stream()
                .map(this::resolveFilePath)
                .toList();
    }

    static Path validateContainedFilePath(Path workspaceRoot, String rawPath, String fieldName) {
        return validateContainedPath(workspaceRoot, rawPath, fieldName, false);
    }

    static Path validateContainedPath(
            Path workspaceRoot,
            String rawPath,
            String fieldName,
            boolean allowWorkspaceRoot
    ) {
        String nonBlank = requireConfigNonBlank(rawPath, fieldName);
        if (nonBlank.indexOf('\0') >= 0) {
            throw new ConfigurationException("Invalid NUL character in " + fieldName);
        }

        // Enforce cross-platform rejection of Windows drive letters/drive-relative paths, UNC paths,
        // and rooted Unix/Windows paths regardless of host OS.
        if (WINDOWS_DRIVE_PREFIX.matcher(nonBlank).matches()
                || nonBlank.startsWith("/")
                || nonBlank.startsWith("\\")) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " must be relative to workspace root: " + nonBlank);
        }

        String normalizedSeparatorPath = nonBlank.replace('\\', '/');
        Path candidate;
        try {
            candidate = Path.of(normalizedSeparatorPath);
        } catch (InvalidPathException ex) {
            throw new ConfigurationException("Invalid path in " + fieldName + ": " + nonBlank, ex);
        }

        if (candidate.isAbsolute() || candidate.getRoot() != null) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " must be relative to workspace root: " + nonBlank);
        }

        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        Path resolved = normalizedRoot.resolve(candidate).normalize();
        if (!resolved.startsWith(normalizedRoot)) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " escapes workspace root: " + nonBlank);
        }
        if (!allowWorkspaceRoot && resolved.equals(normalizedRoot)) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " must point inside workspace root rather than root itself: "
                            + nonBlank);
        }

        enforceRealPathContainment(normalizedRoot, resolved, fieldName, nonBlank);
        return resolved;
    }

    static void enforceRealPathContainment(
            Path normalizedRoot,
            Path resolved,
            String fieldName,
            String rawPath
    ) {
        if (!Files.exists(normalizedRoot, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Path realRoot = normalizedRoot.toRealPath();
            Path relative = normalizedRoot.relativize(resolved);
            Path candidateInRealRoot = realRoot.resolve(relative).normalize();
            verifySegmentContainment(realRoot, candidateInRealRoot, fieldName, rawPath, 0);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to verify real path for " + fieldName + ": " + rawPath, ex);
        }
    }

    private static void verifySegmentContainment(
            Path realRoot,
            Path candidateInRealRoot,
            String fieldName,
            String rawPath,
            int depth
    ) throws IOException {
        if (depth > MAX_SYMLINK_DEPTH) {
            throw new ConfigurationException(
                    "Symbolic link depth exceeded while verifying " + fieldName + ": " + rawPath);
        }

        Path normalizedCandidate = candidateInRealRoot.normalize();
        if (!normalizedCandidate.startsWith(realRoot)) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " escapes workspace root: " + rawPath);
        }

        Path relative = realRoot.relativize(normalizedCandidate);
        Path current = realRoot;
        for (Path segment : relative) {
            String segmentName = segment.toString();
            if (segmentName.isEmpty()) {
                continue;
            }
            current = current.resolve(segment);

            // NOFOLLOW_LINKS ensures dangling symlinks are detected instead of skipped.
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                break;
            }

            if (Files.isSymbolicLink(current)) {
                Path rawTarget = Files.readSymbolicLink(current);
                Path realParent = current.getParent().toRealPath();
                Path resolvedTarget = realParent.resolve(rawTarget).normalize();
                if (!resolvedTarget.startsWith(realRoot)) {
                    throw new ConfigurationException(
                            "Configured path in " + fieldName + " escapes workspace root via symlink: " + rawPath);
                }

                if (!Files.exists(current)) {
                    // Dangling internal symlink: still verify target chain in case a prefix is another symlink.
                    verifySegmentContainment(realRoot, resolvedTarget, fieldName, rawPath, depth + 1);
                    break;
                }

                Path realTarget = current.toRealPath();
                if (!realTarget.startsWith(realRoot)) {
                    throw new ConfigurationException(
                            "Configured path in " + fieldName + " escapes workspace root via symlink: " + rawPath);
                }
                current = realTarget;
            }
        }
    }

    private static String requireConfigNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new ConfigurationException("Missing or blank required configuration field: " + fieldName);
        }
        return value;
    }

    private static List<String> copyConfigStrings(List<String> values, String fieldName) {
        if (values == null) {
            throw new ConfigurationException("Missing required list configuration field: " + fieldName);
        }
        for (int i = 0; i < values.size(); i++) {
            requireConfigNonBlank(values.get(i), fieldName + "[" + i + "]");
        }
        return List.copyOf(values);
    }

    /**
     * Project identity and build toolchain metadata under {@code project}.
     */
    public record ProjectMetadata(
            String id,
            String name,
            String version,
            String language,
            String javaVersion,
            String buildTool,
            String primaryDocLanguage
    ) {
        public ProjectMetadata {
            id = requireConfigNonBlank(id, "project.id");
            name = requireConfigNonBlank(name, "project.name");
            version = requireConfigNonBlank(version, "project.version");
            language = requireConfigNonBlank(language, "project.language");
            javaVersion = requireConfigNonBlank(javaVersion, "project.java_version");
            buildTool = requireConfigNonBlank(buildTool, "project.build_tool");
            primaryDocLanguage = requireConfigNonBlank(primaryDocLanguage, "project.primary_doc_language");
        }
    }

    /**
     * Workspace directory and persistence locations under {@code paths}.
     */
    public record WorkspacePaths(
            String docsDir,
            String tasksDir,
            String workflowsDir,
            String skillsDir,
            String rulesDir,
            String templatesDir,
            String databaseFile,
            String logsDir
    ) {
        public WorkspacePaths {
            docsDir = requireConfigNonBlank(docsDir, "paths.docs_dir");
            tasksDir = requireConfigNonBlank(tasksDir, "paths.tasks_dir");
            workflowsDir = requireConfigNonBlank(workflowsDir, "paths.workflows_dir");
            skillsDir = requireConfigNonBlank(skillsDir, "paths.skills_dir");
            rulesDir = requireConfigNonBlank(rulesDir, "paths.rules_dir");
            templatesDir = requireConfigNonBlank(templatesDir, "paths.templates_dir");
            databaseFile = requireConfigNonBlank(databaseFile, "paths.database_file");
            logsDir = requireConfigNonBlank(logsDir, "paths.logs_dir");
        }
    }

    /**
     * Default workflow, adapter routing, and execution bounds under {@code defaults}.
     */
    public record DefaultsConfig(
            String workflow,
            ExecutionMode executionMode,
            String preferredAdapter,
            List<String> fallbackAdapters,
            boolean allowExperimentalAdapters,
            boolean sandboxEnabled,
            int maxPromptTokens,
            int taskTimeoutSeconds,
            int maxRetries
    ) {
        public DefaultsConfig {
            workflow = requireConfigNonBlank(workflow, "defaults.workflow");
            if (executionMode == null) {
                throw new ConfigurationException("Missing required configuration field: defaults.execution_mode");
            }
            preferredAdapter = requireConfigNonBlank(preferredAdapter, "defaults.preferred_adapter");
            fallbackAdapters = copyConfigStrings(fallbackAdapters, "defaults.fallback_adapters");
            if (maxPromptTokens <= 0) {
                throw new ConfigurationException(
                        "defaults.max_prompt_tokens must be positive: " + maxPromptTokens);
            }
            if (taskTimeoutSeconds <= 0) {
                throw new ConfigurationException(
                        "defaults.task_timeout_seconds must be positive: " + taskTimeoutSeconds);
            }
            if (maxRetries < 0) {
                throw new ConfigurationException("defaults.max_retries must not be negative: " + maxRetries);
            }
        }
    }

    /**
     * Active workspace rule list under {@code rules}.
     */
    public record RulesConfig(List<String> active) {
        public RulesConfig {
            active = copyConfigStrings(active, "rules.active");
        }
    }

    /**
     * Verification gate policy and command filtering rules under {@code verification}.
     */
    public record VerificationConfig(
            boolean requireIndependentVerification,
            List<String> commandAllowlistPrefixes,
            List<String> commandDenylistPatterns
    ) {
        public VerificationConfig {
            commandAllowlistPrefixes = copyConfigStrings(
                    commandAllowlistPrefixes, "verification.command_allowlist_prefixes");
            commandDenylistPatterns = copyConfigStrings(
                    commandDenylistPatterns, "verification.command_denylist_patterns");
        }
    }
}
