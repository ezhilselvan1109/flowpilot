package dev.flowpilot.workspace.project;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Immutable project configuration loaded from {@code .flowpilot/project.yaml} (DOC-202, TASK-031).
 *
 * <p>All configured relative paths are validated during construction to guarantee they resolve strictly
 * inside the canonical {@code workspaceRoot}.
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

        validateContainedPath(workspaceRoot, paths.docsDir(), "paths.docs_dir");
        validateContainedPath(workspaceRoot, paths.tasksDir(), "paths.tasks_dir");
        validateContainedPath(workspaceRoot, paths.workflowsDir(), "paths.workflows_dir");
        validateContainedPath(workspaceRoot, paths.skillsDir(), "paths.skills_dir");
        validateContainedPath(workspaceRoot, paths.rulesDir(), "paths.rules_dir");
        validateContainedPath(workspaceRoot, paths.templatesDir(), "paths.templates_dir");
        validateContainedPath(workspaceRoot, paths.databaseFile(), "paths.database_file");
        validateContainedPath(workspaceRoot, paths.logsDir(), "paths.logs_dir");
        validateContainedPath(workspaceRoot, defaults.workflow(), "defaults.workflow");
        for (int i = 0; i < rules.active().size(); i++) {
            validateContainedPath(workspaceRoot, rules.active().get(i), "rules.active[" + i + "]");
        }
    }

    /**
     * Resolves a configured path safely inside {@link #workspaceRoot}.
     *
     * @param configuredPath relative path inside the workspace
     * @return normalized absolute path contained inside {@link #workspaceRoot}
     * @throws ConfigurationException if the path is blank, invalid, or escapes {@link #workspaceRoot}
     */
    public Path resolvePath(String configuredPath) {
        return validateContainedPath(workspaceRoot, configuredPath, "path");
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
        return resolvePath(paths.databaseFile());
    }

    /** Returns the normalized path to the configured logs directory. */
    public Path resolvedLogsDir() {
        return resolvePath(paths.logsDir());
    }

    /** Returns the normalized path to the default workflow YAML definition. */
    public Path resolvedDefaultWorkflow() {
        return resolvePath(defaults.workflow());
    }

    /** Returns immutable normalized paths for all active rule files. */
    public List<Path> resolvedActiveRuleFiles() {
        return rules.active().stream()
                .map(this::resolvePath)
                .toList();
    }

    static Path validateContainedPath(Path workspaceRoot, String rawPath, String fieldName) {
        String nonBlank = requireConfigNonBlank(rawPath, fieldName);
        if (nonBlank.indexOf('\0') >= 0) {
            throw new ConfigurationException("Invalid NUL character in " + fieldName);
        }

        // Normalize Windows-style separators on POSIX hosts so relative traversal checks stay consistent.
        String normalizedSeparatorPath = nonBlank.replace('\\', '/');
        Path candidate;
        try {
            candidate = Path.of(normalizedSeparatorPath);
        } catch (InvalidPathException ex) {
            throw new ConfigurationException("Invalid path in " + fieldName + ": " + nonBlank, ex);
        }

        if (candidate.isAbsolute() || normalizedSeparatorPath.startsWith("/")) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " must be relative to workspace root: " + nonBlank);
        }

        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        Path resolved = normalizedRoot.resolve(candidate).normalize();
        if (!resolved.startsWith(normalizedRoot)) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " escapes workspace root: " + nonBlank);
        }

        enforceRealPathContainment(normalizedRoot, resolved, fieldName, nonBlank);
        return resolved;
    }

    private static void enforceRealPathContainment(
            Path normalizedRoot,
            Path resolved,
            String fieldName,
            String rawPath
    ) {
        if (!Files.exists(normalizedRoot)) {
            return;
        }
        try {
            Path realRoot = normalizedRoot.toRealPath();
            if (Files.exists(resolved)) {
                Path realTarget = resolved.toRealPath();
                if (!realTarget.startsWith(realRoot)) {
                    throw new ConfigurationException(
                            "Configured path in " + fieldName + " escapes workspace root via symlink: " + rawPath);
                }
                return;
            }
            Path probe = resolved.getParent();
            while (probe != null && !probe.equals(normalizedRoot) && !Files.exists(probe)) {
                probe = probe.getParent();
            }
            if (probe != null && Files.exists(probe)) {
                Path realProbe = probe.toRealPath();
                if (!realProbe.startsWith(realRoot)) {
                    throw new ConfigurationException(
                            "Configured path in " + fieldName + " resolves through symlink outside workspace root: " + rawPath);
                }
            }
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to verify real path for " + fieldName + ": " + rawPath, ex);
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
