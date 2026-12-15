package dev.flowpilot.workspace.project;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads, validates, and scaffolds {@code .flowpilot/project.yaml} workspace configurations
 * (DOC-202, DOC-206, TASK-031).
 *
 * <p>Containment checks validate the configuration directory and file at load/initialization time;
 * callers performing subsequent filesystem operations should re-verify containment because JVM
 * {@link Path} checks alone are subject to concurrent filesystem modification (TOCTOU).
 */
public class ProjectManager {

    public static final String FLOWPILOT_DIR = ".flowpilot";
    public static final String PROJECT_CONFIG_FILE = "project.yaml";
    private static final String CONFIG_RELATIVE_PATH = FLOWPILOT_DIR + "/" + PROJECT_CONFIG_FILE;

    private static final Logger log = LoggerFactory.getLogger(ProjectManager.class);

    private final ObjectMapper yamlMapper;

    /**
     * Creates a stateless {@code ProjectManager} with strict Jackson YAML configuration.
     */
    public ProjectManager() {
        YAMLFactory factory = YAMLFactory.builder()
                .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                .build();
        this.yamlMapper = new ObjectMapper(factory)
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
    }

    /**
     * Loads and validates {@code <workspaceRoot>/.flowpilot/project.yaml}.
     *
     * @param workspaceRoot root directory of the FLOWPILOT workspace
     * @return immutable, boundary-validated {@link ProjectConfig}
     * @throws ConfigurationException if the workspace root or YAML file is missing, unreadable, malformed, or escapes root
     */
    public ProjectConfig loadProject(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        if (!Files.exists(normalizedRoot, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(normalizedRoot)) {
            throw new ConfigurationException("Workspace root directory does not exist: " + normalizedRoot);
        }

        // Validate .flowpilot and project.yaml segment-by-segment before following or reading the file.
        Path configPath = ProjectConfig.validateContainedFilePath(
                normalizedRoot, CONFIG_RELATIVE_PATH, CONFIG_RELATIVE_PATH);
        if (Files.isSymbolicLink(configPath) && !Files.exists(configPath)) {
            throw new ConfigurationException("Project configuration file is a dangling symlink: " + configPath);
        }
        if (!Files.exists(configPath, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(configPath)) {
            throw new ConfigurationException("Project configuration file not found: " + configPath);
        }

        try {
            Path realRoot = normalizedRoot.toRealPath();
            Path realConfig = configPath.toRealPath();
            if (!realConfig.startsWith(realRoot)) {
                throw new ConfigurationException("Project configuration file escapes workspace root: " + configPath);
            }

            String yamlContent = Files.readString(realConfig, StandardCharsets.UTF_8);
            if (yamlContent.isBlank()) {
                throw new ConfigurationException("Project configuration file is empty: " + configPath);
            }
            YamlDocument doc = yamlMapper.readValue(yamlContent, YamlDocument.class);
            if (doc == null) {
                throw new ConfigurationException("Project configuration file has no YAML content: " + configPath);
            }
            ProjectConfig config = doc.toProjectConfig(normalizedRoot);
            log.debug("Loaded project configuration '{}' from {}", config.project().id(), configPath);
            return config;
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (JacksonException | IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid project configuration in " + configPath + ": " + ex.getMessage(), ex);
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to read project configuration: " + configPath, ex);
        }
    }

    /**
     * Initializes a new {@code .flowpilot/project.yaml} under {@code workspaceRoot} using default settings.
     *
     * @param workspaceRoot root directory of the workspace to initialize
     * @return loaded and validated {@link ProjectConfig}
     * @throws ConfigurationException if configuration already exists or cannot be written/validated
     */
    public ProjectConfig initProject(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        return initProject(workspaceRoot, ProjectInitOptions.defaults(workspaceRoot));
    }

    /**
     * Initializes {@code .flowpilot/project.yaml} under {@code workspaceRoot} using explicit initialization options.
     *
     * @param workspaceRoot root directory of the workspace to initialize
     * @param options       initialization metadata, default mode, and overwrite flag
     * @return loaded and validated {@link ProjectConfig}
     * @throws ConfigurationException if configuration already exists (when {@code !options.overwrite()}) or I/O fails
     */
    public ProjectConfig initProject(Path workspaceRoot, ProjectInitOptions options) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        Objects.requireNonNull(options, "options must not be null");

        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        if (Files.exists(normalizedRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(normalizedRoot)) {
            throw new ConfigurationException("Workspace root path is not a directory: " + normalizedRoot);
        }

        Path configPath = ProjectConfig.validateContainedFilePath(
                normalizedRoot, CONFIG_RELATIVE_PATH, CONFIG_RELATIVE_PATH);
        if (Files.exists(configPath, LinkOption.NOFOLLOW_LINKS)) {
            if (!options.overwrite()) {
                throw new ConfigurationException("Project configuration already exists: " + configPath);
            }
            if (!Files.isRegularFile(configPath, LinkOption.NOFOLLOW_LINKS)) {
                throw new ConfigurationException(
                        "Existing project configuration path is not a regular file: " + configPath);
            }
        }

        ProjectConfig defaultConfig = createDefaultConfig(normalizedRoot, options);
        YamlDocument doc = YamlDocument.fromProjectConfig(defaultConfig);

        // Serialize YAML in memory before mutating the filesystem.
        String yaml;
        try {
            yaml = yamlMapper.writeValueAsString(doc);
        } catch (JacksonException ex) {
            throw new ConfigurationException("Failed to serialize default project configuration", ex);
        }

        List<Path> createdDirs = new ArrayList<>();
        boolean wroteNewConfig = false;
        Path tempConfigFile = null;

        try {
            createDirectoriesTrackingNew(normalizedRoot, createdDirs);
            createDirectoriesTrackingNew(defaultConfig.resolvedRulesDir(), createdDirs);
            createDirectoriesTrackingNew(defaultConfig.resolvedTemplatesDir(), createdDirs);
            createDirectoriesTrackingNew(defaultConfig.resolvedLogsDir(), createdDirs);
            createDirectoriesTrackingNew(configPath.getParent(), createdDirs);

            if (options.overwrite()) {
                tempConfigFile = Files.createTempFile(configPath.getParent(), "project-", ".yaml.tmp");
                Files.writeString(tempConfigFile, yaml, StandardCharsets.UTF_8);
                moveReplacingAtomically(tempConfigFile, configPath);
                tempConfigFile = null;
            } else {
                Files.writeString(
                        configPath,
                        yaml,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE);
                wroteNewConfig = true;
            }

            ProjectConfig loaded = loadProject(normalizedRoot);
            log.info("Initialized FLOWPILOT project configuration at {}", configPath);
            return loaded;
        } catch (FileAlreadyExistsException ex) {
            // Another process/thread won the race when overwrite is false; do not delete shared directories.
            rollbackOnFailure(tempConfigFile, null, configPath, List.of());
            throw new ConfigurationException("Project configuration already exists: " + configPath, ex);
        } catch (ConfigurationException ex) {
            rollbackOnFailure(tempConfigFile, wroteNewConfig ? configPath : null, configPath, createdDirs);
            throw ex;
        } catch (IOException ex) {
            rollbackOnFailure(tempConfigFile, wroteNewConfig ? configPath : null, configPath, createdDirs);
            throw new ConfigurationException("Failed to initialize project configuration at " + configPath, ex);
        }
    }

    /**
     * Atomically updates supported {@code defaults} and {@code verification} fields in
     * {@code <workspaceRoot>/.flowpilot/project.yaml} while keeping {@code project.*} and {@code paths.*}
     * strictly immutable and preserving unrelated configuration sections (DOC-207).
     *
     * @param workspaceRoot root directory of an initialized workspace
     * @param patch         partial update specifying only fields to modify
     * @return reloaded and validated {@link ProjectConfig}
     * @throws ConfigurationException if existing configuration is invalid, patched values escape workspace, or I/O fails
     */
    public ProjectConfig updateSettings(Path workspaceRoot, SettingsPatch patch) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        Objects.requireNonNull(patch, "patch must not be null");

        ProjectConfig existing = loadProject(workspaceRoot);
        Path configPath = configFilePath(existing.workspaceRoot());

        ProjectConfig.DefaultsConfig prevDefaults = existing.defaults();
        ProjectConfig.DefaultsConfig nextDefaults = new ProjectConfig.DefaultsConfig(
                patch.defaultWorkflow() != null ? patch.defaultWorkflow() : prevDefaults.workflow(),
                patch.executionMode() != null ? patch.executionMode() : prevDefaults.executionMode(),
                patch.preferredAdapter() != null ? patch.preferredAdapter() : prevDefaults.preferredAdapter(),
                patch.fallbackAdapters() != null
                        ? List.copyOf(patch.fallbackAdapters())
                        : prevDefaults.fallbackAdapters(),
                patch.allowExperimentalAdapters() != null
                        ? patch.allowExperimentalAdapters()
                        : prevDefaults.allowExperimentalAdapters(),
                patch.sandboxEnabled() != null ? patch.sandboxEnabled() : prevDefaults.sandboxEnabled(),
                patch.maxPromptTokens() != null ? patch.maxPromptTokens() : prevDefaults.maxPromptTokens(),
                patch.taskTimeoutSeconds() != null
                        ? patch.taskTimeoutSeconds()
                        : prevDefaults.taskTimeoutSeconds(),
                patch.maxRetries() != null ? patch.maxRetries() : prevDefaults.maxRetries()
        );

        ProjectConfig.VerificationConfig prevVer = existing.verification();
        ProjectConfig.VerificationConfig nextVer = new ProjectConfig.VerificationConfig(
                patch.requireIndependentVerification() != null
                        ? patch.requireIndependentVerification()
                        : prevVer.requireIndependentVerification(),
                patch.commandAllowlistPrefixes() != null
                        ? List.copyOf(patch.commandAllowlistPrefixes())
                        : prevVer.commandAllowlistPrefixes(),
                patch.commandDenylistPatterns() != null
                        ? List.copyOf(patch.commandDenylistPatterns())
                        : prevVer.commandDenylistPatterns()
        );

        // Full containment and invariant validation occurs before touching disk.
        ProjectConfig candidate = new ProjectConfig(
                existing.workspaceRoot(),
                existing.project(),
                existing.paths(),
                nextDefaults,
                existing.rules(),
                nextVer
        );

        String yaml;
        try {
            yaml = yamlMapper.writeValueAsString(YamlDocument.fromProjectConfig(candidate));
        } catch (JacksonException ex) {
            throw new ConfigurationException("Failed to serialize updated project configuration", ex);
        }

        Path tempConfigFile = null;
        try {
            tempConfigFile = Files.createTempFile(configPath.getParent(), "project-settings-", ".yaml.tmp");
            Files.writeString(tempConfigFile, yaml, StandardCharsets.UTF_8);
            moveReplacingAtomically(tempConfigFile, configPath);
            tempConfigFile = null;
            return loadProject(existing.workspaceRoot());
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to update project configuration at " + configPath, ex);
        } finally {
            if (tempConfigFile != null) {
                try {
                    Files.deleteIfExists(tempConfigFile);
                } catch (IOException ignored) {
                    // Best-effort cleanup of incomplete temp file.
                }
            }
        }
    }

    /**
     * Partial settings update payload for {@link #updateSettings(Path, SettingsPatch)}; {@code null} fields
     * leave existing configuration values untouched.
     */
    public record SettingsPatch(
            String defaultWorkflow,
            ExecutionMode executionMode,
            String preferredAdapter,
            List<String> fallbackAdapters,
            Boolean allowExperimentalAdapters,
            Boolean sandboxEnabled,
            Integer maxPromptTokens,
            Integer taskTimeoutSeconds,
            Integer maxRetries,
            Boolean requireIndependentVerification,
            List<String> commandAllowlistPrefixes,
            List<String> commandDenylistPatterns
    ) {
    }

    private static void moveReplacingAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Returns the expected path to {@code .flowpilot/project.yaml} inside {@code workspaceRoot}.
     *
     * @param workspaceRoot workspace root directory
     * @return normalized path to {@code .flowpilot/project.yaml}
     */
    public static Path configFilePath(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        return workspaceRoot.toAbsolutePath().normalize()
                .resolve(FLOWPILOT_DIR)
                .resolve(PROJECT_CONFIG_FILE)
                .normalize();
    }

    private static void createDirectoriesTrackingNew(Path targetDir, List<Path> createdDirs) throws IOException {
        Path normalized = targetDir.toAbsolutePath().normalize();
        List<Path> missingAncestors = new ArrayList<>();
        Path cursor = normalized;
        while (cursor != null && !Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
            missingAncestors.add(cursor);
            cursor = cursor.getParent();
        }
        Collections.reverse(missingAncestors);
        for (Path dir : missingAncestors) {
            try {
                Files.createDirectory(dir);
                createdDirs.add(dir);
            } catch (FileAlreadyExistsException ex) {
                if (!Files.isDirectory(dir)) {
                    throw new ConfigurationException("Target path exists and is not a directory: " + dir, ex);
                }
            }
        }
        if (!Files.isDirectory(normalized)) {
            throw new ConfigurationException("Target path exists and is not a directory: " + normalized);
        }
    }

    private static void rollbackOnFailure(
            Path tempConfigFile,
            Path newConfigFile,
            Path configPath,
            List<Path> createdDirs
    ) {
        if (tempConfigFile != null) {
            try {
                Files.deleteIfExists(tempConfigFile);
            } catch (IOException ignored) {
                // Best-effort cleanup of incomplete temp file.
            }
        }
        if (newConfigFile != null) {
            try {
                Files.deleteIfExists(newConfigFile);
            } catch (IOException ignored) {
                // Best-effort cleanup of newly created config file.
            }
        }
        if (Files.exists(configPath, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        for (int i = createdDirs.size() - 1; i >= 0; i--) {
            Path dir = createdDirs.get(i);
            try {
                Files.deleteIfExists(dir);
            } catch (IOException ignored) {
                // Non-empty (pre-existing or concurrently populated) directories are never deleted.
            }
        }
    }

    private static ProjectConfig createDefaultConfig(Path normalizedRoot, ProjectInitOptions options) {
        return new ProjectConfig(
                normalizedRoot,
                new ProjectConfig.ProjectMetadata(
                        options.projectId(),
                        options.projectName(),
                        "0.1.0",
                        "java",
                        "21",
                        "maven",
                        "en"
                ),
                new ProjectConfig.WorkspacePaths(
                        "docs",
                        "tasks",
                        "workflows",
                        "skills",
                        ".flowpilot/rules",
                        ".flowpilot/templates",
                        ".flowpilot/state.db",
                        ".flowpilot/logs"
                ),
                new ProjectConfig.DefaultsConfig(
                        "workflows/hybrid.yaml",
                        options.executionMode(),
                        "antigravity-cli",
                        List.of("python-sdk-bridge"),
                        false,
                        true,
                        16000,
                        900,
                        2
                ),
                new ProjectConfig.RulesConfig(List.of(
                        ".flowpilot/rules/coding-standards.md",
                        ".flowpilot/rules/verification-rules.md",
                        ".flowpilot/rules/security-policy.md"
                )),
                new ProjectConfig.VerificationConfig(
                        true,
                        List.of("mvn", "java", "python", "git status", "git diff"),
                        List.of("rm -rf /", "git push --force", "format ", "curl * | sh")
                )
        );
    }

    /**
     * Options controlling {@link #initProject(Path, ProjectInitOptions)}.
     *
     * @param projectId     non-blank project identifier
     * @param projectName   non-blank display name
     * @param executionMode default workflow execution mode
     * @param overwrite     whether an existing {@code .flowpilot/project.yaml} may be replaced
     */
    public record ProjectInitOptions(
            String projectId,
            String projectName,
            ExecutionMode executionMode,
            boolean overwrite
    ) {
        public ProjectInitOptions {
            if (projectId == null || projectId.isBlank()) {
                throw new ConfigurationException("projectId must not be blank");
            }
            if (projectName == null || projectName.isBlank()) {
                throw new ConfigurationException("projectName must not be blank");
            }
            if (executionMode == null) {
                throw new ConfigurationException("executionMode must not be null");
            }
        }

        /**
         * Derives sensible initialization options from {@code workspaceRoot}.
         */
        public static ProjectInitOptions defaults(Path workspaceRoot) {
            Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
            Path fileName = workspaceRoot.toAbsolutePath().normalize().getFileName();
            String rawName = fileName == null ? "flowpilot-project" : fileName.toString();
            String sanitizedId = rawName.toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9-]+", "-")
                    .replaceAll("(^-|-$)", "");
            if (sanitizedId.isBlank()) {
                sanitizedId = "flowpilot-project";
            }
            String displayName = rawName.isBlank() ? sanitizedId : rawName;
            return new ProjectInitOptions(sanitizedId, displayName, ExecutionMode.HYBRID, false);
        }
    }

    private record YamlDocument(
            YamlProject project,
            YamlPaths paths,
            YamlDefaults defaults,
            YamlRules rules,
            YamlVerification verification
    ) {
        ProjectConfig toProjectConfig(Path workspaceRoot) {
            if (project == null) {
                throw new ConfigurationException("Missing required section: project");
            }
            if (paths == null) {
                throw new ConfigurationException("Missing required section: paths");
            }
            if (defaults == null) {
                throw new ConfigurationException("Missing required section: defaults");
            }
            if (rules == null) {
                throw new ConfigurationException("Missing required section: rules");
            }
            if (verification == null) {
                throw new ConfigurationException("Missing required section: verification");
            }
            return new ProjectConfig(
                    workspaceRoot,
                    project.toModel(),
                    paths.toModel(),
                    defaults.toModel(),
                    rules.toModel(),
                    verification.toModel()
            );
        }

        static YamlDocument fromProjectConfig(ProjectConfig config) {
            return new YamlDocument(
                    YamlProject.fromModel(config.project()),
                    YamlPaths.fromModel(config.paths()),
                    YamlDefaults.fromModel(config.defaults()),
                    new YamlRules(config.rules().active()),
                    YamlVerification.fromModel(config.verification())
            );
        }
    }

    private record YamlProject(
            String id,
            String name,
            String version,
            String language,
            String javaVersion,
            String buildTool,
            String primaryDocLanguage
    ) {
        ProjectConfig.ProjectMetadata toModel() {
            return new ProjectConfig.ProjectMetadata(
                    id, name, version, language, javaVersion, buildTool, primaryDocLanguage);
        }

        static YamlProject fromModel(ProjectConfig.ProjectMetadata m) {
            return new YamlProject(
                    m.id(), m.name(), m.version(), m.language(), m.javaVersion(), m.buildTool(), m.primaryDocLanguage());
        }
    }

    private record YamlPaths(
            String docsDir,
            String tasksDir,
            String workflowsDir,
            String skillsDir,
            String rulesDir,
            String templatesDir,
            String databaseFile,
            String logsDir
    ) {
        ProjectConfig.WorkspacePaths toModel() {
            return new ProjectConfig.WorkspacePaths(
                    docsDir, tasksDir, workflowsDir, skillsDir, rulesDir, templatesDir, databaseFile, logsDir);
        }

        static YamlPaths fromModel(ProjectConfig.WorkspacePaths p) {
            return new YamlPaths(
                    p.docsDir(), p.tasksDir(), p.workflowsDir(), p.skillsDir(),
                    p.rulesDir(), p.templatesDir(), p.databaseFile(), p.logsDir());
        }
    }

    private record YamlDefaults(
            String workflow,
            ExecutionMode executionMode,
            String preferredAdapter,
            List<String> fallbackAdapters,
            Boolean allowExperimentalAdapters,
            Boolean sandboxEnabled,
            Integer maxPromptTokens,
            Integer taskTimeoutSeconds,
            Integer maxRetries
    ) {
        ProjectConfig.DefaultsConfig toModel() {
            return new ProjectConfig.DefaultsConfig(
                    workflow,
                    executionMode,
                    preferredAdapter,
                    fallbackAdapters == null ? List.of() : fallbackAdapters,
                    requireBoolean(allowExperimentalAdapters, "defaults.allow_experimental_adapters"),
                    requireBoolean(sandboxEnabled, "defaults.sandbox_enabled"),
                    requireInteger(maxPromptTokens, "defaults.max_prompt_tokens"),
                    requireInteger(taskTimeoutSeconds, "defaults.task_timeout_seconds"),
                    requireInteger(maxRetries, "defaults.max_retries")
            );
        }

        static YamlDefaults fromModel(ProjectConfig.DefaultsConfig d) {
            return new YamlDefaults(
                    d.workflow(),
                    d.executionMode(),
                    d.preferredAdapter(),
                    d.fallbackAdapters(),
                    d.allowExperimentalAdapters(),
                    d.sandboxEnabled(),
                    d.maxPromptTokens(),
                    d.taskTimeoutSeconds(),
                    d.maxRetries()
            );
        }
    }

    private record YamlRules(List<String> active) {
        ProjectConfig.RulesConfig toModel() {
            return new ProjectConfig.RulesConfig(active);
        }
    }

    private record YamlVerification(
            Boolean requireIndependentVerification,
            List<String> commandAllowlistPrefixes,
            List<String> commandDenylistPatterns
    ) {
        ProjectConfig.VerificationConfig toModel() {
            return new ProjectConfig.VerificationConfig(
                    requireBoolean(requireIndependentVerification, "verification.require_independent_verification"),
                    commandAllowlistPrefixes == null ? List.of() : commandAllowlistPrefixes,
                    commandDenylistPatterns == null ? List.of() : commandDenylistPatterns
            );
        }

        static YamlVerification fromModel(ProjectConfig.VerificationConfig v) {
            return new YamlVerification(
                    v.requireIndependentVerification(),
                    v.commandAllowlistPrefixes(),
                    v.commandDenylistPatterns()
            );
        }
    }

    private static boolean requireBoolean(Boolean value, String fieldName) {
        if (value == null) {
            throw new ConfigurationException("Missing required configuration field: " + fieldName);
        }
        return value;
    }

    private static int requireInteger(Integer value, String fieldName) {
        if (value == null) {
            throw new ConfigurationException("Missing required configuration field: " + fieldName);
        }
        return value;
    }
}
