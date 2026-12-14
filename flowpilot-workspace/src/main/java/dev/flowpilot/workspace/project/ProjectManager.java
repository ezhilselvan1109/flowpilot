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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads, validates, and scaffolds {@code .flowpilot/project.yaml} workspace configurations
 * (DOC-202, DOC-206, TASK-031).
 */
public class ProjectManager {

    public static final String FLOWPILOT_DIR = ".flowpilot";
    public static final String PROJECT_CONFIG_FILE = "project.yaml";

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
        if (!Files.exists(normalizedRoot) || !Files.isDirectory(normalizedRoot)) {
            throw new ConfigurationException("Workspace root directory does not exist: " + normalizedRoot);
        }

        Path configPath = configFilePath(normalizedRoot);
        if (!Files.exists(configPath) || !Files.isRegularFile(configPath)) {
            throw new ConfigurationException("Project configuration file not found: " + configPath);
        }

        try {
            String yamlContent = Files.readString(configPath, StandardCharsets.UTF_8);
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
        if (Files.exists(normalizedRoot) && !Files.isDirectory(normalizedRoot)) {
            throw new ConfigurationException("Workspace root path is not a directory: " + normalizedRoot);
        }

        Path configPath = configFilePath(normalizedRoot);
        if (Files.exists(configPath) && !options.overwrite()) {
            throw new ConfigurationException("Project configuration already exists: " + configPath);
        }

        ProjectConfig defaultConfig = createDefaultConfig(normalizedRoot, options);
        YamlDocument doc = YamlDocument.fromProjectConfig(defaultConfig);

        try {
            Files.createDirectories(normalizedRoot);
            Files.createDirectories(defaultConfig.resolvedRulesDir());
            Files.createDirectories(defaultConfig.resolvedTemplatesDir());
            Files.createDirectories(defaultConfig.resolvedLogsDir());
            Files.createDirectories(configPath.getParent());

            String yaml = yamlMapper.writeValueAsString(doc);
            Files.writeString(configPath, yaml, StandardCharsets.UTF_8);
            log.info("Initialized FLOWPILOT project configuration at {}", configPath);
            return loadProject(normalizedRoot);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to initialize project configuration at " + configPath, ex);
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
