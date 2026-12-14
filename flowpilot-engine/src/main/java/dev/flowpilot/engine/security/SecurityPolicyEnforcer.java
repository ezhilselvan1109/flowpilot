package dev.flowpilot.engine.security;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.SecurityPolicyException;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.engine.verification.CommandPolicy;
import dev.flowpilot.engine.verification.CommandVerifier;
import dev.flowpilot.engine.verification.DefaultVerificationEngine;
import dev.flowpilot.engine.verification.FileExistsVerifier;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Centralized fail-closed security enforcer verifying command policies (denylist, allowlist, shell
 * injection guards), canonical workspace and symlink containment ({@link Path#toRealPath}), and
 * mandatory secret redaction across verification and reporting boundaries (DOC-206, ADR-010, TASK-083).
 */
public class SecurityPolicyEnforcer {

    private static final int MAX_SYMLINK_DEPTH = 16;
    private static final Pattern WINDOWS_DRIVE_PREFIX = Pattern.compile("^[A-Za-z]:.*");
    private static final List<String> MANDATORY_BASELINE_DENYLIST = List.of(
            "rm -rf /",
            "mkfs",
            "git push --force",
            "format ",
            "curl * | sh"
    );

    private final Path workspaceRoot;
    private final CommandPolicy commandPolicy;
    private final boolean requireIndependentVerification;
    private final SecretRedactor secretRedactor;

    /**
     * Creates a {@code SecurityPolicyEnforcer} bound to a {@link ProjectConfig} with default {@link SecretRedactor}.
     *
     * @param config validated project configuration
     * @return configured {@code SecurityPolicyEnforcer}
     * @throws SecurityPolicyException if policy initialization fails (fail closed)
     */
    public static SecurityPolicyEnforcer fromProjectConfig(ProjectConfig config) {
        return fromProjectConfig(config, new SecretRedactor());
    }

    /**
     * Creates a {@code SecurityPolicyEnforcer} bound to a {@link ProjectConfig} and explicit {@link SecretRedactor}.
     *
     * @param config         validated project configuration
     * @param secretRedactor secret redactor applied at policy boundaries
     * @return configured {@code SecurityPolicyEnforcer}
     * @throws SecurityPolicyException if policy initialization fails (fail closed)
     */
    public static SecurityPolicyEnforcer fromProjectConfig(ProjectConfig config, SecretRedactor secretRedactor) {
        try {
            if (config == null) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: ProjectConfig must not be null");
            }
            if (secretRedactor == null) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: SecretRedactor must not be null");
            }
            ProjectConfig.VerificationConfig ver = config.verification();
            Set<String> mergedDeny = new LinkedHashSet<>(MANDATORY_BASELINE_DENYLIST);
            mergedDeny.addAll(ver.commandDenylistPatterns());
            CommandPolicy policy = new CommandPolicy(
                    ver.commandAllowlistPrefixes(), List.copyOf(mergedDeny));
            return new SecurityPolicyEnforcer(
                    config.workspaceRoot(),
                    policy,
                    ver.requireIndependentVerification(),
                    secretRedactor);
        } catch (SecurityPolicyException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw failClosed(secretRedactor != null ? secretRedactor : new SecretRedactor(),
                    "Policy initialization failed", ex);
        }
    }

    /**
     * Creates a {@code SecurityPolicyEnforcer} using explicit collaborators and canonicalizes {@code workspaceRoot}.
     *
     * @throws SecurityPolicyException if {@code workspaceRoot} cannot be canonicalized or inputs are invalid
     */
    public SecurityPolicyEnforcer(
            Path workspaceRoot,
            CommandPolicy commandPolicy,
            boolean requireIndependentVerification,
            SecretRedactor secretRedactor
    ) {
        try {
            if (workspaceRoot == null) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: workspaceRoot must not be null");
            }
            if (commandPolicy == null) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: commandPolicy must not be null");
            }
            if (secretRedactor == null) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: secretRedactor must not be null");
            }
            Path normalized = workspaceRoot.toAbsolutePath().normalize();
            if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(normalized)) {
                throw new SecurityPolicyException(
                        "SECURITY_VIOLATION: Workspace root does not exist or is not a directory: " + normalized);
            }
            this.workspaceRoot = normalized.toRealPath();
            this.commandPolicy = commandPolicy;
            this.requireIndependentVerification = requireIndependentVerification;
            this.secretRedactor = secretRedactor;
        } catch (SecurityPolicyException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw failClosed("Failed initializing workspace security boundary", ex);
        }
    }

    /**
     * Returns the canonical workspace root enforced by this instance.
     */
    public Path workspaceRoot() {
        return workspaceRoot;
    }

    /**
     * Returns the enforced {@link CommandPolicy}.
     */
    public CommandPolicy commandPolicy() {
        return commandPolicy;
    }

    /**
     * Validates and tokenizes a single command against denylist patterns, shell injection rules, and allowlist
     * prefixes. Fails closed on any evaluation error.
     *
     * @param rawCommand command string
     * @return tokenized command arguments safe for {@link ProcessBuilder}
     * @throws SecurityPolicyException if rejected by policy or if evaluation fails unexpectedly
     */
    public List<String> validateCommand(String rawCommand) {
        try {
            List<String> tokens = commandPolicy.validateAndTokenize(rawCommand);
            if (tokens == null || tokens.isEmpty()) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: Command tokenized to empty argument list");
            }
            return List.copyOf(tokens);
        } catch (SecurityPolicyException ex) {
            throw new SecurityPolicyException(secretRedactor.redact(ex.getMessage()), ex);
        } catch (RuntimeException ex) {
            throw failClosed("Command policy evaluation failed", ex);
        }
    }

    /**
     * Enforces command policy across every declared verification command on {@code task}.
     */
    public void enforceTaskCommands(TaskDefinition task) {
        if (task == null) {
            throw new SecurityPolicyException("SECURITY_VIOLATION: task must not be null");
        }
        for (String command : task.verificationCommands()) {
            validateCommand(command);
        }
    }

    /**
     * Resolves and canonicalizes a relative or workspace-contained path, inspecting every path segment for
     * symbolic link or {@code ..} traversal escapes (including dangling symlinks).
     *
     * @param candidatePath relative path or workspace-contained path
     * @return canonical normalized target path inside {@link #workspaceRoot()}
     * @throws SecurityPolicyException if the path escapes workspace, uses symlinks pointing outside, or cannot be checked
     */
    public Path enforceContainedPath(String candidatePath) {
        try {
            if (candidatePath == null || candidatePath.isBlank()) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: Path must not be blank");
            }
            String trimmed = candidatePath.trim();
            if (trimmed.indexOf('\0') >= 0) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: Path contains forbidden NUL byte");
            }
            if (trimmed.startsWith("/") || trimmed.startsWith("\\")
                    || WINDOWS_DRIVE_PREFIX.matcher(trimmed).matches()) {
                throw new SecurityPolicyException(
                        "SECURITY_VIOLATION: Absolute or drive-relative path escapes workspace root: " + trimmed);
            }

            Path rawRelative;
            try {
                rawRelative = Path.of(trimmed);
            } catch (InvalidPathException ex) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: Invalid path syntax: " + trimmed, ex);
            }
            if (rawRelative.isAbsolute()) {
                throw new SecurityPolicyException(
                        "SECURITY_VIOLATION: Absolute path is not permitted inside workspace: " + trimmed);
            }

            Path lexicallyNormalized = workspaceRoot.resolve(rawRelative).normalize();
            if (!lexicallyNormalized.startsWith(workspaceRoot)) {
                throw new SecurityPolicyException(
                        "SECURITY_VIOLATION: Path escapes workspace root: " + trimmed);
            }

            verifySegmentsContained(workspaceRoot, rawRelative, 0);
            if (Files.exists(lexicallyNormalized, LinkOption.NOFOLLOW_LINKS)) {
                Path realTarget = lexicallyNormalized.toRealPath();
                if (!realTarget.startsWith(workspaceRoot)) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: Symlink escape detected outside workspace root: " + trimmed);
                }
                return realTarget;
            }
            return lexicallyNormalized;
        } catch (SecurityPolicyException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw failClosed("Path containment verification failed", ex);
        }
    }

    /**
     * Validates an output file destination (e.g., {@code flowpilot report --out <path>}), preventing unintended
     * workspace escapes or external symlinks while optionally allowing explicit non-workspace user output paths
     * when {@code allowExplicitExternal} is {@code true}.
     *
     * @param requestedOutput       requested output path
     * @param allowExplicitExternal whether explicit paths outside {@link #workspaceRoot()} are permitted
     * @return canonicalized normalized target file path
     * @throws SecurityPolicyException if unsafe traversal, external symlink, or unauthorized escape is detected
     */
    public Path enforceOutputPath(Path requestedOutput, boolean allowExplicitExternal) {
        try {
            if (requestedOutput == null) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: Output path must not be null");
            }
            String text = requestedOutput.toString();
            if (text.isBlank() || text.indexOf('\0') >= 0) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: Output path is blank or contains NUL");
            }
            Path normalizedTarget = requestedOutput.isAbsolute()
                    ? requestedOutput.toAbsolutePath().normalize()
                    : workspaceRoot.resolve(requestedOutput).normalize();

            boolean insideWorkspace = normalizedTarget.startsWith(workspaceRoot);
            if (!requestedOutput.isAbsolute() && !insideWorkspace) {
                throw new SecurityPolicyException(
                        "SECURITY_VIOLATION: Relative output path escapes workspace root: " + text);
            }
            if (!insideWorkspace) {
                if (!allowExplicitExternal) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: Output path outside workspace is forbidden: " + normalizedTarget);
                }
                if (Files.isSymbolicLink(normalizedTarget)) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: External output path must not be a symlink: " + normalizedTarget);
                }
                return normalizedTarget;
            }

            String rel = workspaceRoot.relativize(normalizedTarget).toString().replace('\\', '/');
            if (rel.isEmpty()) {
                throw new SecurityPolicyException(
                        "SECURITY_VIOLATION: Output path cannot point directly to workspace root");
            }
            return enforceContainedPath(rel);
        } catch (SecurityPolicyException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw failClosed("Output path policy verification failed", ex);
        }
    }

    /**
     * Redacts secrets using the configured {@link SecretRedactor}.
     */
    public String redact(String text) {
        if (text == null) {
            return "";
        }
        return secretRedactor.redact(text);
    }

    /**
     * Creates a hardened {@link DefaultVerificationEngine} backed by this enforcer's command policy,
     * workspace containment verifier, and {@link SecretRedactor}.
     */
    public DefaultVerificationEngine createVerificationEngine(Duration commandTimeout, Clock clock) {
        Objects.requireNonNull(commandTimeout, "commandTimeout must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        return new DefaultVerificationEngine(
                List.of(
                        new FileExistsVerifier(),
                        new CommandVerifier(
                                commandPolicy,
                                secretRedactor,
                                commandTimeout,
                                CommandVerifier.DEFAULT_MAX_OUTPUT_BYTES)),
                requireIndependentVerification,
                secretRedactor,
                clock
        );
    }

    private void verifySegmentsContained(Path rootRealPath, Path relativePath, int depth) throws IOException {
        if (depth > MAX_SYMLINK_DEPTH) {
            throw new SecurityPolicyException(
                    "SECURITY_VIOLATION: Symlink resolution depth exceeded " + MAX_SYMLINK_DEPTH);
        }

        Path cursor = rootRealPath;
        for (int i = 0; i < relativePath.getNameCount(); i++) {
            Path part = relativePath.getName(i);
            cursor = cursor.resolve(part);
            String segment = part.toString();
            if (".".equals(segment) || segment.isEmpty()) {
                continue;
            }
            if ("..".equals(segment)) {
                cursor = cursor.normalize();
                if (!cursor.startsWith(rootRealPath)) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: Traversal segment '..' escapes workspace root");
                }
                continue;
            }

            if (!Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
                Path remaining = i + 1 < relativePath.getNameCount()
                        ? relativePath.subpath(i + 1, relativePath.getNameCount())
                        : Path.of(".");
                if (!cursor.resolve(remaining).normalize().startsWith(rootRealPath)) {
                    throw new SecurityPolicyException("SECURITY_VIOLATION: Non-existent path escapes workspace root");
                }
                return;
            }

            if (Files.isSymbolicLink(cursor)) {
                Path linkTarget = Files.readSymbolicLink(cursor);
                Path rawResolved = linkTarget.isAbsolute()
                        ? linkTarget.normalize()
                        : cursor.getParent().resolve(linkTarget).normalize();
                if (!rawResolved.startsWith(rootRealPath)) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: Symlink target escapes workspace root: " + cursor);
                }
                if (!Files.exists(cursor, LinkOption.NOFOLLOW_LINKS) || !Files.exists(cursor)) {
                    Path relFromRoot = rootRealPath.relativize(rawResolved);
                    verifySegmentsContained(rootRealPath, relFromRoot, depth + 1);
                    Path tail = i + 1 < relativePath.getNameCount()
                            ? relativePath.subpath(i + 1, relativePath.getNameCount())
                            : null;
                    if (tail != null) {
                        verifySegmentsContained(rootRealPath, relFromRoot.resolve(tail), depth + 1);
                    }
                    return;
                }
                Path realSegment = cursor.toRealPath();
                if (!realSegment.startsWith(rootRealPath)) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: Resolved symlink escapes workspace root: " + realSegment);
                }
                cursor = realSegment;
            } else {
                Path realSegment = cursor.toRealPath();
                if (!realSegment.startsWith(rootRealPath)) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: Canonical segment escapes workspace root: " + realSegment);
                }
            }
        }
    }

    private static SecurityPolicyException failClosed(
            SecretRedactor redactor, String prefix, Throwable cause) {
        String detail = cause.getMessage() != null && !cause.getMessage().isBlank()
                ? redactor.redact(cause.getMessage())
                : cause.getClass().getSimpleName();
        return new SecurityPolicyException("SECURITY_VIOLATION: " + prefix + ": " + detail, cause);
    }

    private SecurityPolicyException failClosed(String prefix, Throwable cause) {
        return failClosed(secretRedactor, prefix, cause);
    }

    /**
     * Wraps a {@link ConfigurationException} or policy check inside {@link SecurityPolicyException}
     * if validation fails in security contexts.
     */
    public void validateRelativeConfigPath(ProjectConfig config, String relativePath) {
        try {
            if (config == null) {
                throw new SecurityPolicyException("SECURITY_VIOLATION: ProjectConfig must not be null");
            }
            config.resolvePath(relativePath);
            enforceContainedPath(relativePath);
        } catch (SecurityPolicyException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw failClosed("Config path containment failed", ex);
        }
    }
}
