package dev.flowpilot.workspace.project;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable project configuration loaded from {@code .flowpilot/project.yaml} (DOC-202, DOC-206, TASK-031).
 *
 * <p>All configured relative paths are validated during construction using segment-by-segment
 * symbolic-link resolution to guarantee they remain inside the canonical {@code workspaceRoot}.
 * Because JVM {@link Path} checks reflect filesystem state at load/construction time (TOCTOU),
 * downstream consumers performing I/O should re-verify containment at use time.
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

    static final int MAX_SYMLINK_DEPTH = 16;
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
        return validateContainedPath(workspaceRoot, rawPath, fieldName, false, SymlinkOps.SYSTEM);
    }

    static Path validateContainedPath(
            Path workspaceRoot,
            String rawPath,
            String fieldName,
            boolean allowWorkspaceRoot
    ) {
        return validateContainedPath(workspaceRoot, rawPath, fieldName, allowWorkspaceRoot, SymlinkOps.SYSTEM);
    }

    static Path validateContainedPath(
            Path workspaceRoot,
            String rawPath,
            String fieldName,
            boolean allowWorkspaceRoot,
            SymlinkOps symlinkOps
    ) {
        String nonBlank = requireConfigNonBlank(rawPath, fieldName);
        if (nonBlank.indexOf('\0') >= 0) {
            throw new ConfigurationException("Invalid NUL character in " + fieldName);
        }

        if (isNonRelativePathText(nonBlank)) {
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

        enforceRealPathContainment(
                normalizedRoot, normalizedSeparatorPath, fieldName, nonBlank, allowWorkspaceRoot, symlinkOps);
        return resolved;
    }

    static void enforceRealPathContainment(
            Path normalizedRoot,
            String normalizedSeparatorPath,
            String fieldName,
            String rawPath,
            boolean allowWorkspaceRoot,
            SymlinkOps symlinkOps
    ) {
        if (!symlinkOps.existsNoFollow(normalizedRoot)) {
            return;
        }
        try {
            Path realRoot = symlinkOps.toRealPath(normalizedRoot);
            verifySegmentContainment(
                    normalizedRoot,
                    realRoot,
                    extractUnnormalizedSegments(normalizedSeparatorPath),
                    fieldName,
                    rawPath,
                    allowWorkspaceRoot,
                    symlinkOps);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to verify real path for " + fieldName + ": " + rawPath, ex);
        }
    }

    private static void verifySegmentContainment(
            Path normalizedRoot,
            Path realRoot,
            List<String> initialSegments,
            String fieldName,
            String rawPath,
            boolean allowWorkspaceRoot,
            SymlinkOps symlinkOps
    ) throws IOException {
        Deque<String> remaining = new ArrayDeque<>(initialSegments);
        Path current = realRoot;
        int symlinkHops = 0;

        while (!remaining.isEmpty()) {
            String segment = remaining.removeFirst();
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (current.equals(realRoot)) {
                    throw new ConfigurationException(
                            "Configured path in " + fieldName + " escapes workspace root: " + rawPath);
                }
                Path parent = current.getParent();
                if (parent == null || !parent.startsWith(realRoot)) {
                    throw new ConfigurationException(
                            "Configured path in " + fieldName + " escapes workspace root: " + rawPath);
                }
                current = parent;
                continue;
            }

            Path next = current.resolve(segment);
            if (!next.startsWith(realRoot)) {
                throw new ConfigurationException(
                        "Configured path in " + fieldName + " escapes workspace root: " + rawPath);
            }

            if (symlinkOps.existsNoFollow(next) && symlinkOps.isSymbolicLink(next)) {
                symlinkHops++;
                if (symlinkHops > MAX_SYMLINK_DEPTH) {
                    throw new ConfigurationException(
                            "Symbolic link depth exceeded (" + MAX_SYMLINK_DEPTH + ") while verifying "
                                    + fieldName + ": " + rawPath);
                }

                String rawTarget = symlinkOps.readSymbolicLink(next);
                if (rawTarget == null || rawTarget.isBlank() || rawTarget.indexOf('\0') >= 0) {
                    throw new ConfigurationException(
                            "Invalid symbolic link target for " + fieldName + ": " + rawPath);
                }
                String targetSlash = rawTarget.replace('\\', '/');

                if (isNonRelativePathText(targetSlash)) {
                    List<String> rebased = rebaseAbsoluteTargetSegments(
                            normalizedRoot, realRoot, targetSlash, fieldName, rawPath);
                    current = realRoot;
                    prependSegments(remaining, rebased);
                } else {
                    // Relative symlink targets resolve from the symlink's canonical parent directory (`current`),
                    // preserving unnormalized segments (`..`) so `<symlink>/../` traverses the real target first.
                    prependSegments(remaining, extractUnnormalizedSegments(targetSlash));
                }
                continue;
            }

            current = next;
        }

        if (!current.startsWith(realRoot)) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " escapes workspace root: " + rawPath);
        }
        if (!allowWorkspaceRoot && current.equals(realRoot)) {
            throw new ConfigurationException(
                    "Configured path in " + fieldName + " must point inside workspace root rather than root itself: "
                            + rawPath);
        }
    }

    private static List<String> rebaseAbsoluteTargetSegments(
            Path normalizedRoot,
            Path realRoot,
            String targetSlash,
            String fieldName,
            String rawPath
    ) {
        Path targetPath;
        try {
            targetPath = Path.of(targetSlash);
        } catch (InvalidPathException ex) {
            throw new ConfigurationException(
                    "Invalid symbolic link target for " + fieldName + ": " + rawPath, ex);
        }

        if (targetPath.startsWith(realRoot)) {
            return extractUnnormalizedSegments(realRoot.relativize(targetPath).toString().replace('\\', '/'));
        }
        if (targetPath.startsWith(normalizedRoot)) {
            return extractUnnormalizedSegments(normalizedRoot.relativize(targetPath).toString().replace('\\', '/'));
        }

        String realRootSlash = toComparableSlashPath(realRoot);
        String normRootSlash = toComparableSlashPath(normalizedRoot);
        if (matchesDirectoryPrefix(targetSlash, realRootSlash)) {
            String remainder = targetSlash.length() == realRootSlash.length()
                    ? ""
                    : targetSlash.substring(realRootSlash.length() + 1);
            return extractUnnormalizedSegments(remainder);
        }
        if (matchesDirectoryPrefix(targetSlash, normRootSlash)) {
            String remainder = targetSlash.length() == normRootSlash.length()
                    ? ""
                    : targetSlash.substring(normRootSlash.length() + 1);
            return extractUnnormalizedSegments(remainder);
        }

        throw new ConfigurationException(
                "Configured path in " + fieldName + " escapes workspace root via symlink: " + rawPath);
    }

    private static boolean matchesDirectoryPrefix(String targetSlash, String rootSlash) {
        return targetSlash.equals(rootSlash) || targetSlash.startsWith(rootSlash + "/");
    }

    private static String toComparableSlashPath(Path path) {
        String s = path.toAbsolutePath().normalize().toString().replace('\\', '/');
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static void prependSegments(Deque<String> remaining, List<String> segmentsToPrepend) {
        for (int i = segmentsToPrepend.size() - 1; i >= 0; i--) {
            remaining.addFirst(segmentsToPrepend.get(i));
        }
    }

    private static List<String> extractUnnormalizedSegments(String slashPath) {
        if (slashPath == null || slashPath.isEmpty()) {
            return List.of();
        }
        String[] parts = slashPath.split("/");
        List<String> result = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (!part.isEmpty()) {
                result.add(part);
            }
        }
        return result;
    }

    private static boolean isNonRelativePathText(String pathText) {
        return WINDOWS_DRIVE_PREFIX.matcher(pathText).matches()
                || pathText.startsWith("/")
                || pathText.startsWith("\\");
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
     * Package-private filesystem probe seam enabling deterministic unit tests of symlink traversal logic
     * alongside OS symlink integration tests while keeping production execution bound directly to {@link Files}.
     */
    interface SymlinkOps {
        SymlinkOps SYSTEM = new SymlinkOps() {
            @Override
            public boolean existsNoFollow(Path path) {
                return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
            }

            @Override
            public boolean isSymbolicLink(Path path) {
                return Files.isSymbolicLink(path);
            }

            @Override
            public String readSymbolicLink(Path path) throws IOException {
                return Files.readSymbolicLink(path).toString();
            }

            @Override
            public Path toRealPath(Path path) throws IOException {
                return path.toRealPath();
            }
        };

        boolean existsNoFollow(Path path);

        boolean isSymbolicLink(Path path);

        String readSymbolicLink(Path path) throws IOException;

        Path toRealPath(Path path) throws IOException;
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
