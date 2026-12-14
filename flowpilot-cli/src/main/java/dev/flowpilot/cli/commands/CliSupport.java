package dev.flowpilot.cli.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import dev.flowpilot.cli.ExitCode;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.DagValidationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.exception.LeaseConflictException;
import dev.flowpilot.domain.exception.SecurityPolicyException;
import dev.flowpilot.domain.model.RunId;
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
import dev.flowpilot.persistence.state.TaskStateMachineValidator;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Objects;

/**
 * Shared thin CLI wiring, repository lookup, exception-to-exit-code translation, and redacted output
 * utilities for FLOWPILOT subcommands (ADR-012, TASK-081..084).
 */
public final class CliSupport {

    private static final SecretRedactor REDACTOR = new SecretRedactor();
    private static final ObjectMapper JSON_MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private CliSupport() {
    }

    public static Path normalizeWorkspace(Path workspaceOption) {
        Path raw = workspaceOption != null ? workspaceOption : Path.of(".");
        return raw.toAbsolutePath().normalize();
    }

    public static ObjectMapper jsonMapper() {
        return JSON_MAPPER;
    }

    public static SecretRedactor redactor() {
        return REDACTOR;
    }

    public static String redact(String value) {
        return value == null ? "" : REDACTOR.redact(value);
    }

    public static PersistenceBundle openPersistence(ProjectConfig config, Path dbOverride, Clock clock) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        Path dbPath = resolveDatabasePath(config, dbOverride);
        ensureParentDirectoryExists(dbPath);
        SqliteConnectionManager cm = new SqliteConnectionManager(dbPath);
        new MigrationRunner(cm).migrate();
        return createBundle(cm, clock);
    }

    public static PersistenceBundle openExistingPersistenceIfPresent(
            ProjectConfig config, Path dbOverride, Clock clock) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        Path dbPath = resolveDatabasePath(config, dbOverride);
        if (!Files.exists(dbPath, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        if (Files.isSymbolicLink(dbPath) || !Files.isRegularFile(dbPath)) {
            throw new ConfigurationException("Database path must be a regular file inside workspace: " + dbPath);
        }
        SqliteConnectionManager cm = new SqliteConnectionManager(dbPath);
        new MigrationRunner(cm).migrate();
        return createBundle(cm, clock);
    }

    public static Path resolveDatabasePath(ProjectConfig config, Path dbOverride) {
        if (dbOverride == null) {
            return config.resolvedDatabaseFile();
        }
        if (dbOverride.isAbsolute()) {
            Path normalized = dbOverride.toAbsolutePath().normalize();
            Path root = config.workspaceRoot();
            if (!normalized.startsWith(root)) {
                throw new ConfigurationException(
                        "Explicit database override escapes workspace root: " + normalized);
            }
            return config.resolvePath(root.relativize(normalized).toString().replace('\\', '/'));
        }
        return config.resolvePath(dbOverride.toString().replace('\\', '/'));
    }

    private static void ensureParentDirectoryExists(Path dbPath) {
        Path parent = dbPath.getParent();
        if (parent != null && !Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.createDirectories(parent);
            } catch (Exception ex) {
                throw new ConfigurationException("Failed to create database directory: " + parent, ex);
            }
        }
    }

    private static PersistenceBundle createBundle(SqliteConnectionManager cm, Clock clock) {
        TransactionManager tx = new TransactionManager(cm);
        RunRepository runs = new SqliteRunRepository(tx);
        TaskExecutionRepository tasks = new SqliteTaskExecutionRepository(tx);
        AuditEventRepository audits = new SqliteAuditEventRepository(tx, REDACTOR);
        ExecutionStateManager stateManager = new ExecutionStateManager(
                tx, tasks, audits, new TaskStateMachineValidator(), clock);
        LeaseAndIdempotencyService leaseService = new LeaseAndIdempotencyService(tx, runs, tasks, clock);
        return new PersistenceBundle(cm, tx, runs, tasks, audits, stateManager, leaseService);
    }

    public static RunId parseRunId(String rawRunId) {
        try {
            return new RunId(rawRunId);
        } catch (IllegalArgumentException ex) {
            throw new ConfigurationException("Invalid run ID '" + rawRunId + "': " + ex.getMessage(), ex);
        }
    }

    public static int mapExceptionToExitCode(PrintWriter err, Throwable throwable) {
        String rawMessage = throwable.getMessage() != null && !throwable.getMessage().isBlank()
                ? throwable.getMessage()
                : throwable.getClass().getSimpleName();
        String safeMessage = redact(rawMessage);

        if (throwable instanceof ConfigurationException
                || throwable instanceof DagValidationException
                || throwable instanceof IllegalArgumentException) {
            err.println("Configuration/Validation error: " + safeMessage);
            return ExitCode.CONFIG_ERROR;
        }
        if (throwable instanceof SecurityPolicyException) {
            err.println("Security policy violation: " + safeMessage);
            return ExitCode.FAILURE;
        }
        if (throwable instanceof IllegalStateTransitionException) {
            err.println("Invalid state transition: " + safeMessage);
            return ExitCode.CONFIG_ERROR;
        }
        if (throwable instanceof LeaseConflictException) {
            err.println("Run lease conflict: " + safeMessage);
            return ExitCode.FAILURE;
        }
        err.println("Error: " + safeMessage);
        return ExitCode.FAILURE;
    }

    public record PersistenceBundle(
            SqliteConnectionManager connectionManager,
            TransactionManager transactionManager,
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ExecutionStateManager stateManager,
            LeaseAndIdempotencyService leaseService
    ) {
    }
}
