package dev.flowpilot.adapters.antigravity.cli;

import dev.flowpilot.adapters.antigravity.cli.StreamJsonParser.IgnoredLineEvent;
import dev.flowpilot.adapters.antigravity.cli.StreamJsonParser.InitEvent;
import dev.flowpilot.adapters.antigravity.cli.StreamJsonParser.ResultEvent;
import dev.flowpilot.adapters.antigravity.cli.StreamJsonParser.StepUpdateEvent;
import dev.flowpilot.adapters.antigravity.cli.StreamJsonParser.StreamEvent;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Production {@link AgentAdapter} invoking the Antigravity CLI ({@code agy}) headless print mode
 * via OS-safe {@link ProcessBuilder} arguments, streaming NDJSON on Java 21 virtual threads,
 * isolating long prompts into temporary workspace files (avoiding Windows 32 KB command-line
 * limits cleanly), enforcing process-tree cancellation, and redacting diagnostics (DOC-402, TASK-062).
 */
public class AntigravityCliAdapter implements AgentAdapter {

    public static final String ADAPTER_ID = "antigravity-cli";
    public static final int DEFAULT_MAX_INLINE_PROMPT_CHARS = 8_192;
    public static final int DEFAULT_MAX_STDERR_BYTES = 32 * 1024;
    private static final Duration HEALTH_CHECK_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DESTROY_GRACE_PERIOD = Duration.ofSeconds(2);
    private static final AdapterCapabilities CAPABILITIES = new AdapterCapabilities(
            true,
            true,
            true,
            true,
            true,
            false
    );

    private static final Logger log = LoggerFactory.getLogger(AntigravityCliAdapter.class);
    private static final boolean IS_WINDOWS = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .contains("win");

    private final List<String> executablePrefix;
    private final StreamJsonParser streamParser;
    private final SecretRedactor secretRedactor;
    private final int maxInlinePromptChars;
    private final Clock clock;

    /**
     * Zero-argument constructor for {@link java.util.ServiceLoader} SPI discovery resolving the local
     * {@code agy} executable automatically.
     */
    public AntigravityCliAdapter() {
        this(
                List.of(resolveDefaultExecutable()),
                new StreamJsonParser(),
                new SecretRedactor(),
                DEFAULT_MAX_INLINE_PROMPT_CHARS,
                Clock.systemUTC()
        );
    }

    /**
     * Creates an {@code AntigravityCliAdapter} executing the supplied command prefix (useful for custom
     * binary paths or deterministic stub-script integration tests).
     */
    public AntigravityCliAdapter(
            List<String> executablePrefix,
            StreamJsonParser streamParser,
            SecretRedactor secretRedactor,
            int maxInlinePromptChars,
            Clock clock
    ) {
        Objects.requireNonNull(executablePrefix, "executablePrefix must not be null");
        if (executablePrefix.isEmpty() || executablePrefix.stream().anyMatch(s -> s == null || s.isBlank())) {
            throw new IllegalArgumentException("executablePrefix must contain at least one non-blank token");
        }
        if (maxInlinePromptChars < 64) {
            throw new IllegalArgumentException("maxInlinePromptChars must be >= 64: " + maxInlinePromptChars);
        }
        this.executablePrefix = List.copyOf(executablePrefix);
        this.streamParser = Objects.requireNonNull(streamParser, "streamParser must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.maxInlinePromptChars = maxInlinePromptChars;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public String adapterId() {
        return ADAPTER_ID;
    }

    @Override
    public AdapterCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public HealthStatus checkHealth() {
        List<String> cmd = new ArrayList<>(executablePrefix);
        cmd.add("--version");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        try {
            Process proc = pb.start();
            proc.getOutputStream().close();
            AtomicReference<String> captured = new AtomicReference<>("");
            Thread reader = Thread.ofVirtual().name("agy-health-read").start(() -> {
                captured.set(drainStreamBounded(proc.getInputStream(), 4096));
            });
            boolean finished = proc.waitFor(HEALTH_CHECK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                destroyProcessTree(proc);
                reader.join(500);
                return new HealthStatus(false, "agy --version timed out", clock.instant());
            }
            reader.join(1000);
            String versionText = secretRedactor.redact(captured.get().trim());
            if (proc.exitValue() == 0 && !versionText.isBlank()) {
                return new HealthStatus(true, "agy ready (" + versionText + ")", clock.instant());
            }
            return new HealthStatus(
                    false,
                    "agy --version exited with code " + proc.exitValue()
                            + (versionText.isBlank() ? "" : ": " + versionText),
                    clock.instant());
        } catch (IOException ex) {
            return new HealthStatus(
                    false,
                    "agy binary unavailable (" + executablePrefix.getFirst() + "): "
                            + secretRedactor.redact(ex.getMessage()),
                    clock.instant());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new HealthStatus(false, "agy health check interrupted", clock.instant());
        }
    }

    @Override
    public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(listener, "listener must not be null");

        String handleId = "agy-" + request.taskId().value() + "-" + UUID.randomUUID().toString().substring(0, 8);
        CliExecutionHandle handle = new CliExecutionHandle(handleId, request.taskId());

        Thread.ofVirtual().name("flowpilot-" + handleId).start(() -> executeSubprocess(request, listener, handle));
        return handle;
    }

    @Override
    public void cancel(ExecutionHandle handle) {
        if (handle instanceof CliExecutionHandle cliHandle) {
            cliHandle.requestCancel();
        }
    }

    private void executeSubprocess(
            ExecutionRequest request,
            AgentEventListener listener,
            CliExecutionHandle handle
    ) {
        Path tempPromptFile = null;
        Process process = null;
        try {
            Path realWorkspace = request.workspaceRoot().toAbsolutePath().normalize().toRealPath();
            PromptDispatchSpec promptSpec = preparePromptArgument(request, realWorkspace);
            tempPromptFile = promptSpec.tempPromptFile();

            List<String> command = buildCommand(request, realWorkspace, promptSpec.cliPromptValue());
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.directory(realWorkspace.toFile());
            process = pb.start();
            handle.attachProcess(process);

            // Close child stdin immediately so CLI never stalls awaiting EOF.
            try {
                process.getOutputStream().close();
            } catch (IOException ignored) {
                // Ignore close failure if subprocess exited instantaneously.
            }

            if (handle.cancelRequested.get()) {
                destroyProcessTree(process);
                completeWithOutcome(
                        handle, listener, new AgentOutcome.Cancelled("Cancelled before stream started"));
                return;
            }

            Process activeProcess = process;
            AtomicReference<StreamParseState> streamStateRef = new AtomicReference<>(new StreamParseState());
            StringBuilder stderrBuffer = new StringBuilder();

            Thread stdoutThread = Thread.ofVirtual().name("agy-stdout-" + handle.handleId()).start(() -> {
                StreamParseState state = readAndStreamStdout(activeProcess.getInputStream(), listener);
                streamStateRef.set(state);
            });
            Thread stderrThread = Thread.ofVirtual().name("agy-stderr-" + handle.handleId()).start(() -> {
                stderrBuffer.append(drainStreamBounded(activeProcess.getErrorStream(), DEFAULT_MAX_STDERR_BYTES));
            });

            boolean finished = awaitProcessWithCancelPolling(process, request.timeout(), handle);
            if (!finished) {
                destroyProcessTree(process);
                joinSafely(stdoutThread, 1500);
                joinSafely(stderrThread, 1000);
                if (handle.cancelRequested.get()) {
                    completeWithOutcome(
                            handle, listener, new AgentOutcome.Cancelled("Cancelled while executing agy CLI"));
                } else {
                    String redactedErr = secretRedactor.redact(stderrBuffer.toString().trim());
                    String timeoutMsg = "agy CLI timed out after " + request.timeout().toMillis() + " ms"
                            + (redactedErr.isBlank() ? "" : "; stderr: " + redactedErr);
                    completeWithOutcome(
                            handle, listener, new AgentOutcome.Failure("TIMEOUT", timeoutMsg, true));
                }
                return;
            }

            joinSafely(stdoutThread, 2000);
            joinSafely(stderrThread, 1500);

            if (handle.cancelRequested.get()) {
                completeWithOutcome(
                        handle, listener, new AgentOutcome.Cancelled("Cancelled by operator"));
                return;
            }

            int exitCode = process.exitValue();
            StreamParseState parsed = streamStateRef.get();
            String redactedStderr = secretRedactor.redact(stderrBuffer.toString().trim());

            AgentOutcome outcome = resolveOutcome(exitCode, parsed, redactedStderr);
            completeWithOutcome(handle, listener, outcome);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) {
                destroyProcessTree(process);
            }
            completeWithOutcome(handle, listener, new AgentOutcome.Cancelled("Interrupted running agy CLI"));
        } catch (IOException | RuntimeException ex) {
            if (process != null) {
                destroyProcessTree(process);
            }
            String safeErr = secretRedactor.redact(
                    ex.getMessage() != null && !ex.getMessage().isBlank()
                            ? ex.getMessage()
                            : ex.getClass().getSimpleName());
            completeWithOutcome(
                    handle,
                    listener,
                    new AgentOutcome.Failure("CLI_SUBPROCESS_ERROR", "Failed running agy CLI: " + safeErr, true));
        } finally {
            deleteTempPromptSafely(tempPromptFile);
        }
    }

    private List<String> buildCommand(ExecutionRequest request, Path realWorkspace, String cliPrompt) {
        List<String> cmd = new ArrayList<>(executablePrefix);
        cmd.add("--output-format");
        cmd.add("stream-json");
        cmd.add("--disable-slash-commands");
        if (request.sandboxEnabled()) {
            cmd.add("--sandbox");
        }
        cmd.add("--add-dir");
        cmd.add(realWorkspace.toString());
        request.optionalSessionId().ifPresent(session -> {
            cmd.add("--conversation");
            cmd.add(session);
        });
        request.optionalModelOverride().ifPresent(model -> {
            cmd.add("--model");
            cmd.add(model);
        });
        long timeoutSeconds = Math.max(1L, request.timeout().toSeconds());
        cmd.add("--print-timeout");
        cmd.add(timeoutSeconds + "s");
        // agy 1.5.30 requires attaching prompt directly via --print=<prompt>
        cmd.add("--print=" + cliPrompt);
        return cmd;
    }

    private PromptDispatchSpec preparePromptArgument(ExecutionRequest request, Path realWorkspace) throws IOException {
        String content = request.prompt().content();
        if (content.indexOf('\0') >= 0) {
            throw new ConfigurationException("Prompt content contains forbidden NUL byte");
        }
        // On Windows, ProcessBuilder does not escape embedded '"' inside arguments and multiline
        // values risk command-line truncation/splitting; stage such prompts into a temp file too.
        boolean requiresTempFile = content.length() > maxInlinePromptChars
                || (IS_WINDOWS && (content.indexOf('"') >= 0
                        || content.indexOf('\n') >= 0
                        || content.indexOf('\r') >= 0));
        if (!requiresTempFile) {
            return new PromptDispatchSpec(content, null);
        }
        Path tmpDir = realWorkspace.resolve(".flowpilot").resolve("tmp-prompts");
        Files.createDirectories(tmpDir);
        Path realTmpDir = tmpDir.toRealPath();
        if (!realTmpDir.startsWith(realWorkspace)) {
            throw new ConfigurationException("Prompt staging directory escapes workspace root");
        }
        String fileName = "prompt-" + UUID.randomUUID().toString().substring(0, 12) + ".md";
        Path tempPrompt = realTmpDir.resolve(fileName);
        Files.writeString(tempPrompt, content, StandardCharsets.UTF_8);
        String relativeRef = realWorkspace.relativize(tempPrompt).toString().replace('\\', '/');
        String wrapperPrompt = "Read and execute the complete task instructions stored in `" + relativeRef + "`.";
        return new PromptDispatchSpec(wrapperPrompt, tempPrompt);
    }

    private StreamParseState readAndStreamStdout(InputStream stdout, AgentEventListener listener) {
        StreamParseState state = new StreamParseState();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stdout, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                StreamEvent parsed = streamParser.parseLine(line);
                if (parsed instanceof InitEvent init) {
                    state.conversationId = init.conversationId().orElse(state.conversationId);
                } else if (parsed instanceof StepUpdateEvent step) {
                    step.conversationId().ifPresent(id -> state.conversationId = id);
                    step.thoughtDelta().ifPresent(thought -> safeNotify(() -> listener.onThoughtDelta(thought)));
                    step.textDelta().ifPresent(text -> {
                        state.streamedText.append(text);
                        safeNotify(() -> listener.onTextDelta(text));
                    });
                    if (step.toolName().isPresent()) {
                        String name = step.toolName().get();
                        String summary = step.toolSummary().orElse("");
                        safeNotify(() -> listener.onToolCall(name, summary));
                    }
                    step.usage().ifPresent(u -> state.usage = u);
                } else if (parsed instanceof ResultEvent res) {
                    res.conversationId().ifPresent(id -> state.conversationId = id);
                    state.resultEvent = res;
                    res.usage().ifPresent(u -> state.usage = u);
                } else if (parsed instanceof IgnoredLineEvent ignored) {
                    if (ignored.malformedJson()) {
                        state.malformedCount++;
                        state.lastMalformedDiagnostic = ignored.redactedDiagnostic();
                    }
                }
            }
        } catch (IOException ex) {
            state.ioError = secretRedactor.redact(ex.getMessage());
        }
        return state;
    }

    private AgentOutcome resolveOutcome(int exitCode, StreamParseState parsed, String redactedStderr) {
        ResultEvent result = parsed.resultEvent;
        if (result != null) {
            if (result.isCancelled()) {
                return new AgentOutcome.Cancelled("agy CLI reported cancellation");
            }
            if (!result.isSuccess() || exitCode != 0) {
                String errorText = result.error()
                        .orElseGet(() -> redactedStderr.isBlank()
                                ? "agy CLI failed with status=" + result.status() + " exitCode=" + exitCode
                                : redactedStderr);
                return new AgentOutcome.Failure(
                        "CLI_EXECUTION_FAILED",
                        secretRedactor.redact(errorText),
                        true);
            }
            String responseText = !result.response().isEmpty()
                    ? result.response()
                    : parsed.streamedText.toString();
            String safeSummary = buildSummary(responseText, result.conversationId());
            return new AgentOutcome.Success(
                    safeSummary,
                    responseText,
                    parsed.usage != null ? parsed.usage : TokenUsage.zero());
        }

        if (exitCode != 0) {
            String msg = redactedStderr.isBlank()
                    ? "agy CLI exited with non-zero exit code " + exitCode
                    : "agy CLI exited with code " + exitCode + ": " + redactedStderr;
            return new AgentOutcome.Failure("CLI_NONZERO_EXIT", msg, true);
        }

        if (parsed.malformedCount > 0 || parsed.ioError != null) {
            String detail = parsed.ioError != null
                    ? parsed.ioError
                    : parsed.lastMalformedDiagnostic;
            return new AgentOutcome.Failure(
                    "MALFORMED_OUTPUT",
                    "agy CLI stream contained invalid NDJSON and no terminal result: " + detail,
                    true);
        }

        return new AgentOutcome.Failure(
                "MISSING_RESULT",
                "agy CLI exited 0 without emitting a terminal result event",
                true);
    }

    private static String buildSummary(String responseText, Optional<String> convId) {
        String trimmed = responseText == null ? "" : responseText.trim();
        if (!trimmed.isBlank()) {
            String singleLine = trimmed.replaceAll("\\s+", " ");
            return singleLine.length() > 180 ? singleLine.substring(0, 177) + "..." : singleLine;
        }
        return convId.map(id -> "Completed agy turn (conversation " + id + ")")
                .orElse("Completed agy turn");
    }

    private static boolean awaitProcessWithCancelPolling(
            Process process, Duration timeout, CliExecutionHandle handle) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (true) {
            if (handle.cancelRequested.get()) {
                return false;
            }
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
            if (remainingMs <= 0) {
                return false;
            }
            long waitSliceMs = Math.min(remainingMs, 50L);
            if (process.waitFor(waitSliceMs, TimeUnit.MILLISECONDS)) {
                return true;
            }
        }
    }

    private static void completeWithOutcome(
            CliExecutionHandle handle, AgentEventListener listener, AgentOutcome outcome) {
        if (handle.completed.compareAndSet(false, true)) {
            safeNotify(() -> listener.onCompleted(outcome));
            handle.future.complete(outcome);
        }
    }

    private static void safeNotify(Runnable runnable) {
        try {
            runnable.run();
        } catch (RuntimeException ex) {
            log.debug("AgentEventListener callback failed: {}", ex.getMessage());
        }
    }

    static void destroyProcessTree(Process process) {
        if (process == null) {
            return;
        }
        ProcessHandle root = process.toHandle();
        List<ProcessHandle> descendants = root.descendants().toList();
        for (ProcessHandle child : descendants) {
            child.destroy();
        }
        process.destroy();
        try {
            if (!process.waitFor(DESTROY_GRACE_PERIOD.toMillis(), TimeUnit.MILLISECONDS)) {
                for (ProcessHandle child : root.descendants().toList()) {
                    child.destroyForcibly();
                }
                process.destroyForcibly();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static void deleteTempPromptSafely(Path tempPromptFile) {
        if (tempPromptFile == null) {
            return;
        }
        try {
            Files.deleteIfExists(tempPromptFile);
        } catch (IOException ignored) {
            // Best-effort cleanup of temporary prompt staging file.
        }
    }

    private static void joinSafely(Thread thread, long timeoutMs) {
        if (thread == null) {
            return;
        }
        try {
            thread.join(timeoutMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static String drainStreamBounded(InputStream input, int maxBytes) {
        byte[] buffer = new byte[4096];
        StringBuilder out = new StringBuilder();
        int totalRead = 0;
        boolean truncated = false;
        try (InputStream stream = input) {
            int n;
            while ((n = stream.read(buffer)) != -1) {
                if (totalRead < maxBytes) {
                    int allowed = Math.min(n, maxBytes - totalRead);
                    out.append(new String(buffer, 0, allowed, StandardCharsets.UTF_8));
                    totalRead += allowed;
                    if (allowed < n) {
                        truncated = true;
                    }
                } else {
                    truncated = true;
                }
            }
        } catch (IOException ignored) {
            // Best-effort stream draining on process termination.
        }
        if (truncated) {
            out.append("...[truncated]");
        }
        return out.toString();
    }

    static String resolveDefaultExecutable() {
        String userHome = System.getProperty("user.home", "");
        if (!userHome.isBlank()) {
            Path candidate = IS_WINDOWS
                    ? Path.of(userHome, ".gemini", "bin", "agy.exe")
                    : Path.of(userHome, ".gemini", "bin", "agy");
            if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS) && Files.isRegularFile(candidate)) {
                return candidate.toString();
            }
        }
        return IS_WINDOWS ? "agy.exe" : "agy";
    }

    private record PromptDispatchSpec(String cliPromptValue, Path tempPromptFile) {
    }

    private static final class StreamParseState {
        String conversationId;
        final StringBuilder streamedText = new StringBuilder();
        ResultEvent resultEvent;
        TokenUsage usage;
        int malformedCount;
        String lastMalformedDiagnostic;
        String ioError;
    }

    private static final class CliExecutionHandle implements ExecutionHandle {

        private final String handleId;
        private final TaskId taskId;
        private final CompletableFuture<AgentOutcome> future = new CompletableFuture<>();
        private final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        private final AtomicBoolean completed = new AtomicBoolean(false);
        private final AtomicReference<Process> processRef = new AtomicReference<>();

        private CliExecutionHandle(String handleId, TaskId taskId) {
            this.handleId = handleId;
            this.taskId = taskId;
        }

        void attachProcess(Process process) {
            processRef.set(process);
            if (cancelRequested.get()) {
                destroyProcessTree(process);
            }
        }

        @Override
        public String handleId() {
            return handleId;
        }

        @Override
        public TaskId taskId() {
            return taskId;
        }

        @Override
        public AgentOutcome awaitCompletion() {
            try {
                return future.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                requestCancel();
                return new AgentOutcome.Cancelled("Interrupted awaiting CLI completion");
            } catch (ExecutionException ex) {
                throw new IllegalStateException("Unexpected CLI execution failure", ex.getCause());
            }
        }

        void requestCancel() {
            if (cancelRequested.compareAndSet(false, true)) {
                Process active = processRef.get();
                if (active != null) {
                    destroyProcessTree(active);
                }
            }
        }

        @Override
        public boolean isDone() {
            return future.isDone();
        }
    }
}
