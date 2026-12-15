package dev.flowpilot.engine.verification;

import dev.flowpilot.domain.exception.SecurityPolicyException;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.Verifier;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Independent {@link Verifier} executing every command in {@link TaskDefinition#verificationCommands()}
 * using tokenized {@link ProcessBuilder} arguments (zero shell concatenation), {@link CommandPolicy}
 * denylist/allowlist checks, bounded memory output draining, strict timeout termination, and
 * {@link SecretRedactor} output masking (DOC-206, DOC-303, ADR-009, ADR-010, TASK-072).
 */
public class CommandVerifier implements Verifier {

    public static final String VERIFIER_NAME = "command-verifier";
    public static final Duration DEFAULT_COMMAND_TIMEOUT = Duration.ofSeconds(120);
    public static final int DEFAULT_MAX_OUTPUT_BYTES = 64 * 1024;

    private static final Logger log = LoggerFactory.getLogger(CommandVerifier.class);
    private static final boolean IS_WINDOWS = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .contains("win");

    private final CommandPolicy commandPolicy;
    private final SecretRedactor secretRedactor;
    private final Duration commandTimeout;
    private final int maxCapturedOutputBytes;

    public CommandVerifier() {
        this(CommandPolicy.defaults(), new SecretRedactor(), DEFAULT_COMMAND_TIMEOUT, DEFAULT_MAX_OUTPUT_BYTES);
    }

    public CommandVerifier(CommandPolicy commandPolicy, Duration commandTimeout) {
        this(commandPolicy, new SecretRedactor(), commandTimeout, DEFAULT_MAX_OUTPUT_BYTES);
    }

    public CommandVerifier(
            CommandPolicy commandPolicy,
            SecretRedactor secretRedactor,
            Duration commandTimeout,
            int maxCapturedOutputBytes
    ) {
        this.commandPolicy = Objects.requireNonNull(commandPolicy, "commandPolicy must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.commandTimeout = Objects.requireNonNull(commandTimeout, "commandTimeout must not be null");
        if (commandTimeout.isZero() || commandTimeout.isNegative()) {
            throw new IllegalArgumentException("commandTimeout must be positive: " + commandTimeout);
        }
        if (maxCapturedOutputBytes < 256) {
            throw new IllegalArgumentException("maxCapturedOutputBytes must be >= 256: " + maxCapturedOutputBytes);
        }
        this.maxCapturedOutputBytes = maxCapturedOutputBytes;
    }

    @Override
    public String verifierName() {
        return VERIFIER_NAME;
    }

    @Override
    public List<CheckResult> verify(TaskDefinition task, Path workspaceRoot) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");

        List<String> commands = task.verificationCommands();
        if (commands.isEmpty()) {
            return List.of(CheckResult.fail(
                    "verification-commands",
                    "Task " + task.id().value() + " declares zero verification commands"));
        }

        Path realWorkspaceRoot;
        try {
            Path normalized = workspaceRoot.toAbsolutePath().normalize();
            if (!Files.isDirectory(normalized)) {
                return List.of(CheckResult.fail(
                        "workspace-root",
                        "Workspace root directory does not exist: " + normalized));
            }
            realWorkspaceRoot = normalized.toRealPath();
        } catch (IOException ex) {
            return List.of(CheckResult.fail(
                    "workspace-root",
                    "Failed to resolve canonical workspace root: " + ex.getMessage()));
        }

        List<CheckResult> results = new ArrayList<>(commands.size());
        for (int i = 0; i < commands.size(); i++) {
            results.add(executeSingleCommand(i + 1, commands.get(i), realWorkspaceRoot));
        }
        return List.copyOf(results);
    }

    private CheckResult executeSingleCommand(int index, String rawCommand, Path realWorkspaceRoot) {
        long startNanos = System.nanoTime();
        String redactedCmd = secretRedactor.redact(rawCommand == null ? "<null>" : rawCommand.trim());
        String checkName = "command-" + index + ":" + summarizeCheckName(redactedCmd);

        List<String> tokens;
        try {
            tokens = commandPolicy.validateAndTokenize(rawCommand);
        } catch (SecurityPolicyException secEx) {
            String sanitizedErr = secretRedactor.redact(secEx.getMessage());
            log.warn("Blocked verification command '{}': {}", redactedCmd, sanitizedErr);
            return new CheckResult(checkName, false, sanitizedErr, elapsedMillis(startNanos));
        }

        List<String> launchTokens = resolveExecutableToken(tokens);
        Process process = null;
        Thread drainThread = null;
        CapturedOutput captured = new CapturedOutput(maxCapturedOutputBytes);

        try {
            ProcessBuilder builder = new ProcessBuilder(launchTokens);
            builder.directory(realWorkspaceRoot.toFile());
            builder.redirectErrorStream(true);
            process = builder.start();

            Process activeProcess = process;
            drainThread = Thread.ofVirtual()
                    .name("flowpilot-cmd-drain-" + index)
                    .start(() -> drainBounded(activeProcess.getInputStream(), captured));

            boolean completed = process.waitFor(commandTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!completed) {
                terminateProcessTreeSafely(process);
                joinQuietly(drainThread, 1_000L);
                String outSnippet = secretRedactor.redact(captured.text());
                String detail = "Command timed out after " + commandTimeout.toMillis()
                        + " ms (terminated)"
                        + (outSnippet.isBlank() ? "" : "; captured output:\n" + outSnippet);
                log.warn("Verification command '{}' timed out after {} ms", redactedCmd, commandTimeout.toMillis());
                return new CheckResult(checkName, false, detail, elapsedMillis(startNanos));
            }

            joinQuietly(drainThread, 2_000L);
            int exitCode = process.exitValue();
            String redactedOutput = secretRedactor.redact(captured.text());
            long elapsed = elapsedMillis(startNanos);

            if (exitCode == 0) {
                String details = "Exit code 0"
                        + (redactedOutput.isBlank() ? "" : "\n" + redactedOutput);
                return new CheckResult(checkName, true, details, elapsed);
            }

            String details = "Exit code " + exitCode
                    + (redactedOutput.isBlank() ? "" : "\n" + redactedOutput);
            log.warn("Verification command '{}' failed with exit code {}", redactedCmd, exitCode);
            return new CheckResult(checkName, false, details, elapsed);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (process != null) {
                terminateProcessTreeSafely(process);
            }
            joinQuietly(drainThread, 500L);
            return new CheckResult(
                    checkName, false, "Verification command interrupted", elapsedMillis(startNanos));
        } catch (IOException ex) {
            String msg = secretRedactor.redact(ex.getMessage() != null ? ex.getMessage() : "I/O error");
            log.warn("Verification command '{}' could not be launched: {}", redactedCmd, msg);
            return new CheckResult(
                    checkName, false, "MISSING_BINARY: Failed to start command: " + msg, elapsedMillis(startNanos));
        }
    }

    private static List<String> resolveExecutableToken(List<String> tokens) {
        if (!IS_WINDOWS) {
            return tokens;
        }
        String exe = tokens.getFirst();
        if (exe.contains("/") || exe.contains("\\")) {
            return tokens;
        }
        String lower = exe.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".exe") || lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            return tokens;
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isBlank()) {
            return tokens;
        }
        for (String dir : pathEnv.split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) {
                continue;
            }
            Path baseDir;
            try {
                baseDir = Path.of(dir.trim());
            } catch (Exception ignored) {
                continue;
            }
            for (String suffix : List.of(".exe", ".cmd", ".bat")) {
                Path candidate = baseDir.resolve(exe + suffix);
                if (Files.isRegularFile(candidate)) {
                    List<String> updated = new ArrayList<>(tokens.size());
                    updated.add(candidate.toString());
                    updated.addAll(tokens.subList(1, tokens.size()));
                    return List.copyOf(updated);
                }
            }
        }
        return tokens;
    }

    private static void drainBounded(InputStream stream, CapturedOutput sink) {
        byte[] buffer = new byte[4096];
        try (InputStream in = stream) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                sink.append(buffer, read);
            }
        } catch (IOException ignored) {
            // Stream closed on process exit or forced termination.
        }
    }

    private static void terminateProcessTreeSafely(Process process) {
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (RuntimeException ignored) {
            // Ignore errors querying descendants during teardown.
        }
        process.destroyForcibly();
        try {
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static void joinQuietly(Thread thread, long timeoutMillis) {
        if (thread == null) {
            return;
        }
        try {
            thread.join(timeoutMillis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static String summarizeCheckName(String redactedCommand) {
        String singleLine = redactedCommand.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 64 ? singleLine : singleLine.substring(0, 61) + "...";
    }

    private static long elapsedMillis(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static final class CapturedOutput {
        private final int maxBytes;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(1024);
        private boolean truncated;

        CapturedOutput(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        synchronized void append(byte[] chunk, int length) {
            int remaining = maxBytes - buffer.size();
            if (remaining > 0) {
                int toWrite = Math.min(remaining, length);
                buffer.write(chunk, 0, toWrite);
                if (toWrite < length) {
                    truncated = true;
                }
            } else {
                truncated = true;
            }
        }

        synchronized String text() {
            String raw = buffer.toString(StandardCharsets.UTF_8);
            if (!truncated) {
                return raw.trim();
            }
            return raw.trim() + "\n[... output truncated after " + maxBytes + " bytes ...]";
        }
    }
}
