package dev.flowpilot.server.config;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteAuditEventRepository;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import dev.flowpilot.persistence.state.LeaseAndIdempotencyService;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Startup-validated registry of allowed FLOWPILOT workspaces (DOC-207).
 *
 * <p>Validates every workspace at boot using {@link ProjectManager#loadProject(Path)} and refuses
 * duplicate project IDs, missing workspaces, symlinked roots, or client-supplied workspace paths.
 */
public final class ProjectRegistry {

    private static final SecretRedactor REDACTOR = new SecretRedactor();

    private final Map<String, RegisteredProject> projectsById;
    private final ProjectManager projectManager;

    private ProjectRegistry(Map<String, RegisteredProject> projectsById, ProjectManager projectManager) {
        this.projectsById = Map.copyOf(projectsById);
        this.projectManager = projectManager;
    }

    /**
     * Loads and validates all workspaces configured in {@code config}.
     */
    public static ProjectRegistry initialize(
            ServerConfig config,
            ProjectManager projectManager,
            Clock clock
    ) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(projectManager, "projectManager must not be null");
        Objects.requireNonNull(clock, "clock must not be null");

        Map<String, RegisteredProject> indexed = new LinkedHashMap<>();
        for (ServerConfig.ProjectRegistration reg : config.projects()) {
            String projectId = reg.id();
            if (indexed.containsKey(projectId)) {
                throw new ConfigurationException("Duplicate project id in registry: " + projectId);
            }

            Path rawRoot = reg.workspacePath().toAbsolutePath().normalize();
            if (Files.isSymbolicLink(rawRoot)) {
                throw new ConfigurationException(
                        "Registered workspace root for project '" + projectId + "' must not be a symlink");
            }
            if (!Files.exists(rawRoot, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(rawRoot)) {
                throw new ConfigurationException(
                        "Registered workspace directory does not exist for project '" + projectId + "'");
            }

            Path canonicalRoot;
            try {
                canonicalRoot = rawRoot.toRealPath();
            } catch (IOException ex) {
                throw new ConfigurationException(
                        "Failed to resolve canonical workspace root for project '" + projectId + "'", ex);
            }

            ProjectConfig loadedConfig;
            try {
                loadedConfig = projectManager.loadProject(canonicalRoot);
            } catch (ConfigurationException ex) {
                String safeReason = REDACTOR.redact(String.valueOf(ex.getMessage()))
                        .replace(canonicalRoot.toString(), "<workspace:" + projectId + ">")
                        .replace(rawRoot.toString(), "<workspace:" + projectId + ">");
                throw new ConfigurationException(
                        "Invalid project configuration for '" + projectId + "': " + safeReason, ex);
            }

            Path dbFile = loadedConfig.resolvedDatabaseFile();
            SqliteConnectionManager connectionManager = new SqliteConnectionManager(dbFile);
            new MigrationRunner(connectionManager).migrate();
            TransactionManager txManager = new TransactionManager(connectionManager);
            SqliteRunRepository runRepository = new SqliteRunRepository(txManager);
            SqliteTaskExecutionRepository taskExecutionRepository = new SqliteTaskExecutionRepository(txManager);
            SqliteAuditEventRepository auditEventRepository = new SqliteAuditEventRepository(txManager, REDACTOR);
            ExecutionStateManager stateManager =
                    new ExecutionStateManager(txManager, taskExecutionRepository, auditEventRepository);
            LeaseAndIdempotencyService leaseService =
                    new LeaseAndIdempotencyService(txManager, runRepository, taskExecutionRepository, clock);

            indexed.put(projectId, new RegisteredProject(
                    projectId,
                    canonicalRoot,
                    loadedConfig,
                    projectManager,
                    runRepository,
                    taskExecutionRepository,
                    auditEventRepository,
                    stateManager,
                    leaseService
            ));
        }

        return new ProjectRegistry(indexed, projectManager);
    }

    public List<RegisteredProject> listProjects() {
        return List.copyOf(projectsById.values());
    }

    public OptionalRegistered requireProject(String projectId) {
        if (projectId == null || !ServerConfig.PROJECT_ID_PATTERN.matcher(projectId).matches()) {
            throw new ConfigurationException("Invalid projectId format");
        }
        RegisteredProject found = projectsById.get(projectId);
        if (found == null) {
            return OptionalRegistered.notFound(projectId);
        }
        return OptionalRegistered.found(found);
    }

    public Collection<RegisteredProject> all() {
        return projectsById.values();
    }

    public ProjectManager projectManager() {
        return projectManager;
    }

    /**
     * Explicit lookup wrapper differentiating validation failures ({@code 400}) from missing registered
     * projects ({@code 404}).
     */
    public record OptionalRegistered(RegisteredProject project, String missingId) {
        static OptionalRegistered found(RegisteredProject p) {
            return new OptionalRegistered(p, null);
        }

        static OptionalRegistered notFound(String id) {
            return new OptionalRegistered(null, id);
        }

        public boolean isPresent() {
            return project != null;
        }
    }

    /**
     * Thread-safe registered project handle binding validated workspace paths to SQLite persistence.
     */
    public static final class RegisteredProject {

        private final String projectId;
        private final Path workspaceRoot;
        private volatile ProjectConfig currentConfig;
        private final ProjectManager projectManager;
        private final RunRepository runRepository;
        private final TaskExecutionRepository taskExecutionRepository;
        private final AuditEventRepository auditEventRepository;
        private final ExecutionStateManager stateManager;
        private final LeaseAndIdempotencyService leaseService;

        RegisteredProject(
                String projectId,
                Path workspaceRoot,
                ProjectConfig currentConfig,
                ProjectManager projectManager,
                RunRepository runRepository,
                TaskExecutionRepository taskExecutionRepository,
                AuditEventRepository auditEventRepository,
                ExecutionStateManager stateManager,
                LeaseAndIdempotencyService leaseService
        ) {
            this.projectId = projectId;
            this.workspaceRoot = workspaceRoot;
            this.currentConfig = currentConfig;
            this.projectManager = projectManager;
            this.runRepository = runRepository;
            this.taskExecutionRepository = taskExecutionRepository;
            this.auditEventRepository = auditEventRepository;
            this.stateManager = stateManager;
            this.leaseService = leaseService;
        }

        public String projectId() {
            return projectId;
        }

        public Path workspaceRoot() {
            return workspaceRoot;
        }

        public ProjectConfig config() {
            return currentConfig;
        }

        public synchronized ProjectConfig reloadConfig() {
            ProjectConfig reloaded = projectManager.loadProject(workspaceRoot);
            this.currentConfig = reloaded;
            return reloaded;
        }

        public synchronized ProjectConfig updateSettings(ProjectManager.SettingsPatch patch) {
            ProjectConfig updated = projectManager.updateSettings(workspaceRoot, patch);
            this.currentConfig = updated;
            return updated;
        }

        public RunRepository runRepository() {
            return runRepository;
        }

        public TaskExecutionRepository taskExecutionRepository() {
            return taskExecutionRepository;
        }

        public AuditEventRepository auditEventRepository() {
            return auditEventRepository;
        }

        public ExecutionStateManager stateManager() {
            return stateManager;
        }

        public LeaseAndIdempotencyService leaseService() {
            return leaseService;
        }
    }
}
