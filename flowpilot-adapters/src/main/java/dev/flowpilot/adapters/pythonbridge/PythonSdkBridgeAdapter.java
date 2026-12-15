package dev.flowpilot.adapters.pythonbridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Optional {@link AgentAdapter} communicating with an out-of-process Python worker
 * ({@code python -m flowpilot_sdk_bridge.worker}) over stdin/stdout Newline-Delimited JSON (NDJSON)
 * without opening any network ports (DOC-402, ADR-011, TASK-063).
 *
 * <p>Core FLOWPILOT execution and CLI commands operate cleanly without Python or {@code google-antigravity}
 * installed; {@link #checkHealth()} reports unavailability cleanly when prerequisites are absent.
 */
public class PythonSdkBridgeAdapter implements AgentAdapter {

    public static final String ADAPTER_ID = "python-sdk-bridge";
    public static final int DEFAULT_MAX_STDERR_BYTES = 32 * 1024;
    private static final Duration HEALTH_CHECK_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(2);
    private static final AdapterCapabilities CAPABILITIES = new AdapterCapabilities(
            true,
            true,
            true,
            true,
            true,
            false
    );

    private static final Logger log = LoggerFactory.getLogger(PythonSdkBridgeAdapter.class);

    private final List<String> workerCommandPrefix;
    private final Path pythonModuleRoot;
    private final boolean mockWorkerHealth;
    private final ObjectMapper objectMapper;
    private final SecretRedactor secretRedactor;
    private final Clock clock;

    /**
     * Zero-argument constructor for {@link java.util.ServiceLoader} SPI discovery.
     */
    public PythonSdkBridgeAdapter() {
        this(
                List.of(resolveDefaultPythonExecutable(), "-m", "flowpilot_sdk_bridge.worker"),
                resolveDefaultBridgeRoot(),
                false,
                new ObjectMapper(),
                new SecretRedactor(),
                Clock.systemUTC()
        );
    }

    /**
     * Creates a {@code PythonSdkBridgeAdapter} with explicit worker launch command and Python module root
     * (used in production custom environments or deterministic mock-worker tests).
     */
    public PythonSdkBridgeAdapter(
            List<String> workerCommandPrefix,
            Path pythonModuleRoot,
            boolean mockWorkerHealth,
            ObjectMapper objectMapper,
            SecretRedactor secretRedactor,
            Clock clock
    ) {
        Objects.requireNonNull(workerCommandPrefix, "workerCommandPrefix must not be null");
        if (workerCommandPrefix.isEmpty() || workerCommandPrefix.stream().anyMatch(s -> s == null || s.isBlank())) {
            throw new IllegalArgumentException("workerCommandPrefix must contain at least one non-blank token");
        }
        this.workerCommandPrefix = List.copyOf(workerCommandPrefix);
        this.pythonModuleRoot = pythonModuleRoot != null ? pythonModuleRoot.toAbsolutePath().normalize() : null;
        this.mockWorkerHealth = mockWorkerHealth;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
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
        String pythonExe = workerCommandPrefix.getFirst();
        HealthResult versionCheck = runQuickProbe(List.of(pythonExe, "--version"));
        if (!versionCheck.ok()) {
            return new HealthStatus(
                    false,
                    "Python interpreter unavailable (" + pythonExe + "): " + versionCheck.summary(),
                    clock.instant());
        }
        if (mockWorkerHealth) {
            return new HealthStatus(
                    true,
                    "Python bridge mock worker ready (" + versionCheck.summary() + ")",
                    clock.instant());
        }
        HealthResult sdkCheck = runQuickProbe(
                List.of(pythonExe, "-c", "import google.antigravity, flowpilot_sdk_bridge; print('ok')"));
        if (!sdkCheck.ok()) {
            return new HealthStatus(
                    false,
                    "Optional Python SDK prerequisites missing (" + sdkCheck.summary() + ")",
                    clock.instant());
        }
        return new HealthStatus(
                true,
                "Python SDK bridge ready (" + versionCheck.summary() + ")",
                clock.instant());
    }

    @Override
    public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(listener, "listener must not be null");

        String requestId = "py-" + request.taskId().value() + "-" + UUID.randomUUID().toString().substring(0, 8);
        BridgeExecutionHandle handle = new BridgeExecutionHandle(requestId, request.taskId());

        Thread.ofVirtual().name("flowpilot-" + requestId).start(() -> runBridgeTurn(request, listener, handle));
        return handle;
    }

    @Override
    public void cancel(ExecutionHandle handle) {
        if (handle instanceof BridgeExecutionHandle bridgeHandle) {
            bridgeHandle.requestCancel(objectMapper);
        }
    }

    private void runBridgeTurn(
            ExecutionRequest request,
            AgentEventListener listener,
            BridgeExecutionHandle handle
    ) {
        Process process = null;
        try {
            Path realWorkspace = request.workspaceRoot().toAbsolutePath().normalize().toRealPath();
            ProcessBuilder pb = new ProcessBuilder(workerCommandPrefix);
            pb.directory(realWorkspace.toFile());
            if (pythonModuleRoot != null) {
                String existingPyPath = pb.environment().getOrDefault("PYTHONPATH", "");
                String merged = existingPyPath.isBlank()
                        ? pythonModuleRoot.toString()
                        : pythonModuleRoot + java.io.File.pathSeparator + existingPyPath;
                pb.environment().put("PYTHONPATH", merged);
            }

            process = pb.start();
            BufferedWriter stdinWriter = new BufferedWriter(
                    new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            handle.attachProcess(process, stdinWriter);

            StringBuilder stderrBuffer = new StringBuilder();
            Process activeProcess = process;
            AtomicBoolean stdoutSawTerminal = new AtomicBoolean(false);
            AtomicReference<AgentOutcome> outcomeRef = new AtomicReference<>();

            Thread stdoutThread = Thread.ofVirtual().name("pybridge-out-" + handle.handleId()).start(() -> {
                readWorkerStdout(
                        activeProcess.getInputStream(), handle, listener, stdoutSawTerminal, outcomeRef);
            });
            Thread stderrThread = Thread.ofVirtual().name("pybridge-err-" + handle.handleId()).start(() -> {
                stderrBuffer.append(drainBounded(activeProcess.getErrorStream(), DEFAULT_MAX_STDERR_BYTES));
            });

            if (handle.cancelRequested.get()) {
                destroyProcessTree(process);
                completeWithOutcome(
                        handle, listener, new AgentOutcome.Cancelled("Cancelled before worker start_turn"));
                return;
            }

            Path saveDir = realWorkspace.resolve(".flowpilot").resolve("python-sessions");
            Files.createDirectories(saveDir);

            ObjectNode startTurn = objectMapper.createObjectNode();
            startTurn.put("type", "start_turn");
            startTurn.put("requestId", handle.handleId());
            startTurn.put("prompt", request.prompt().content());
            startTurn.put("workspaceRoot", realWorkspace.toString());
            startTurn.put("sandboxEnabled", request.sandboxEnabled());
            startTurn.put("saveDir", saveDir.toString());
            request.optionalSessionId().ifPresent(s -> startTurn.put("conversationId", s));
            request.optionalModelOverride().ifPresent(m -> startTurn.put("model", m));

            synchronized (handle.stdinLock) {
                stdinWriter.write(objectMapper.writeValueAsString(startTurn));
                stdinWriter.newLine();
                stdinWriter.flush();
                // Single-turn worker completes cleanly when stdin EOF follows unless cancelled early.
            }

            boolean finished = awaitCompletionOrTimeout(process, outcomeRef, request.timeout(), handle);
            if (!finished) {
                handle.sendCancelIfOpen(objectMapper);
                destroyProcessTree(process);
                joinSafely(stdoutThread, 1500);
                joinSafely(stderrThread, 1000);
                if (handle.cancelRequested.get()) {
                    completeWithOutcome(
                            handle, listener, new AgentOutcome.Cancelled("Cancelled Python SDK bridge turn"));
                } else {
                    String redactedErr = secretRedactor.redact(stderrBuffer.toString().trim());
                    String msg = "Python SDK bridge timed out after " + request.timeout().toMillis() + " ms"
                            + (redactedErr.isBlank() ? "" : "; stderr: " + redactedErr);
                    completeWithOutcome(
                            handle, listener, new AgentOutcome.Failure("BRIDGE_TIMEOUT", msg, true));
                }
                return;
            }

            handle.closeStdinSafely();
            process.waitFor(SHUTDOWN_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            joinSafely(stdoutThread, 1500);
            joinSafely(stderrThread, 1500);
            if (process.isAlive()) {
                destroyProcessTree(process);
            }

            if (outcomeRef.get() != null) {
                completeWithOutcome(handle, listener, outcomeRef.get());
                return;
            }

            if (handle.cancelRequested.get()) {
                completeWithOutcome(
                        handle, listener, new AgentOutcome.Cancelled("Cancelled Python SDK bridge turn"));
                return;
            }

            int exitCode = process.isAlive() ? -1 : process.exitValue();
            String redactedErr = secretRedactor.redact(stderrBuffer.toString().trim());
            String crashMsg = "Python bridge worker exited unexpectedly (code=" + exitCode + ")"
                    + (redactedErr.isBlank() ? "" : ": " + redactedErr);
            completeWithOutcome(
                    handle,
                    listener,
                    new AgentOutcome.Failure("BRIDGE_WORKER_CRASHED", crashMsg, true));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) {
                destroyProcessTree(process);
            }
            completeWithOutcome(
                    handle, listener, new AgentOutcome.Cancelled("Interrupted awaiting Python SDK bridge"));
        } catch (IOException | RuntimeException ex) {
            if (process != null) {
                destroyProcessTree(process);
            }
            String msg = secretRedactor.redact(
                    ex.getMessage() != null && !ex.getMessage().isBlank()
                            ? ex.getMessage()
                            : ex.getClass().getSimpleName());
            completeWithOutcome(
                    handle,
                    listener,
                    new AgentOutcome.Failure("BRIDGE_IPC_ERROR", "Python SDK bridge error: " + msg, true));
        }
    }

    private void readWorkerStdout(
            InputStream stdout,
            BridgeExecutionHandle handle,
            AgentEventListener listener,
            AtomicBoolean sawTerminal,
            AtomicReference<AgentOutcome> outcomeRef
    ) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stdout, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node;
                try {
                    node = objectMapper.readTree(line);
                } catch (IOException ex) {
                    log.debug("Ignored non-JSON stdout line from Python worker: {}", secretRedactor.redact(line));
                    continue;
                }

                String type = node.path("type").asText("");
                switch (type) {
                    case "delta" -> handleDelta(node, listener);
                    case "completed" -> {
                        String responseText = node.path("response").asText("");
                        String convId = node.path("conversationId").asText("");
                        TokenUsage usage = parseUsage(node.path("usage"));
                        String summary = responseText.isBlank()
                                ? ("Completed Python SDK turn" + (convId.isBlank() ? "" : " (" + convId + ")"))
                                : summarizeText(responseText);
                        outcomeRef.compareAndSet(null, new AgentOutcome.Success(summary, responseText, usage));
                        sawTerminal.set(true);
                        handle.closeStdinSafely();
                        return;
                    }
                    case "error" -> {
                        String code = node.path("code").asText("WORKER_ERROR");
                        String msg = secretRedactor.redact(node.path("message").asText("Python worker failed"));
                        boolean retryable = node.path("retryable").asBoolean(true);
                        if ("CANCELLED".equalsIgnoreCase(code)) {
                            outcomeRef.compareAndSet(null, new AgentOutcome.Cancelled(msg));
                        } else {
                            outcomeRef.compareAndSet(null, new AgentOutcome.Failure(code, msg, retryable));
                        }
                        sawTerminal.set(true);
                        handle.closeStdinSafely();
                        return;
                    }
                    default -> log.debug("Ignored unknown IPC message type '{}'", type);
                }
            }
        } catch (IOException ignored) {
            // Broken pipe / EOF on crash handled cleanly by runBridgeTurn outcome check.
        }
    }

    private void handleDelta(JsonNode node, AgentEventListener listener) {
        String kind = node.path("kind").asText("");
        String payload = node.path("payload").asText("");
        switch (kind) {
            case "thought" -> safeNotify(() -> listener.onThoughtDelta(payload));
            case "text" -> safeNotify(() -> listener.onTextDelta(payload));
            case "tool" -> {
                String toolName = node.path("toolName").asText("tool");
                safeNotify(() -> listener.onToolCall(toolName, secretRedactor.redact(payload)));
            }
            default -> {
            }
        }
    }

    private static TokenUsage parseUsage(JsonNode usageNode) {
        if (usageNode == null || !usageNode.isObject()) {
            return TokenUsage.zero();
        }
        int input = usageNode.has("inputTokens")
                ? usageNode.path("inputTokens").asInt(0)
                : usageNode.path("input_tokens").asInt(0);
        int output = usageNode.has("outputTokens")
                ? usageNode.path("outputTokens").asInt(0)
                : usageNode.path("output_tokens").asInt(0);
        int total = usageNode.has("totalTokens")
                ? usageNode.path("totalTokens").asInt(input + output)
                : usageNode.path("total_tokens").asInt(input + output);
        return new TokenUsage(Math.max(0, input), Math.max(0, output), Math.max(0, total));
    }

    private HealthResult runQuickProbe(List<String> command) {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        if (pythonModuleRoot != null) {
            String existingPyPath = pb.environment().getOrDefault("PYTHONPATH", "");
            pb.environment().put("PYTHONPATH",
                    existingPyPath.isBlank()
                            ? pythonModuleRoot.toString()
                            : pythonModuleRoot + java.io.File.pathSeparator + existingPyPath);
        }
        try {
            Process proc = pb.start();
            proc.getOutputStream().close();
            String output = drainBounded(proc.getInputStream(), 4096).trim();
            boolean finished = proc.waitFor(HEALTH_CHECK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                destroyProcessTree(proc);
                return new HealthResult(false, "probe timed out");
            }
            String safeOutput = secretRedactor.redact(output);
            if (proc.exitValue() == 0) {
                return new HealthResult(true, safeOutput.isBlank() ? "ok" : safeOutput);
            }
            return new HealthResult(false, safeOutput.isBlank() ? "exit code " + proc.exitValue() : safeOutput);
        } catch (IOException ex) {
            return new HealthResult(false, secretRedactor.redact(ex.getMessage()));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new HealthResult(false, "interrupted");
        }
    }

    private static boolean awaitCompletionOrTimeout(
            Process process,
            AtomicReference<AgentOutcome> outcomeRef,
            Duration timeout,
            BridgeExecutionHandle handle
    ) throws InterruptedException {
        long deadlineNanos = System.nanoTime() + timeout.toNanos();
        while (true) {
            if (outcomeRef.get() != null) {
                return true;
            }
            if (handle.cancelRequested.get()) {
                return false;
            }
            if (!process.isAlive()) {
                // Give stdout reader a brief moment to consume final buffered line before reporting crash
                long waitMs = 150L;
                long end = System.currentTimeMillis() + waitMs;
                while (outcomeRef.get() == null && System.currentTimeMillis() < end) {
                    Thread.sleep(10L);
                }
                return true;
            }
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
            if (remainingMs <= 0) {
                return false;
            }
            Thread.sleep(Math.min(25L, remainingMs));
        }
    }

    private static void completeWithOutcome(
            BridgeExecutionHandle handle, AgentEventListener listener, AgentOutcome outcome) {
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

    private static String summarizeText(String text) {
        String singleLine = text.replaceAll("\\s+", " ").trim();
        return singleLine.length() > 180 ? singleLine.substring(0, 177) + "..." : singleLine;
    }

    private static void destroyProcessTree(Process process) {
        if (process == null) {
            return;
        }
        ProcessHandle root = process.toHandle();
        for (ProcessHandle child : root.descendants().toList()) {
            child.destroy();
        }
        process.destroy();
        try {
            if (!process.waitFor(SHUTDOWN_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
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

    private static void joinSafely(Thread thread, long millis) {
        if (thread == null) {
            return;
        }
        try {
            thread.join(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static String drainBounded(InputStream input, int maxBytes) {
        byte[] buf = new byte[4096];
        StringBuilder out = new StringBuilder();
        int readTotal = 0;
        boolean truncated = false;
        try (InputStream stream = input) {
            int n;
            while ((n = stream.read(buf)) != -1) {
                if (readTotal < maxBytes) {
                    int allowed = Math.min(n, maxBytes - readTotal);
                    out.append(new String(buf, 0, allowed, StandardCharsets.UTF_8));
                    readTotal += allowed;
                    if (allowed < n) {
                        truncated = true;
                    }
                } else {
                    truncated = true;
                }
            }
        } catch (IOException ignored) {
            // Best-effort stderr drain.
        }
        if (truncated) {
            out.append("...[truncated]");
        }
        return out.toString();
    }

    static String resolveDefaultPythonExecutable() {
        return "python";
    }

    static Path resolveDefaultBridgeRoot() {
        Path direct = Path.of("python-bridge").toAbsolutePath().normalize();
        if (Files.exists(direct, LinkOption.NOFOLLOW_LINKS)) {
            return direct;
        }
        Path parent = Path.of("..", "python-bridge").toAbsolutePath().normalize();
        if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            return parent;
        }
        return direct;
    }

    private record HealthResult(boolean ok, String summary) {
    }

    private static final class BridgeExecutionHandle implements ExecutionHandle {

        private final String handleId;
        private final TaskId taskId;
        private final CompletableFuture<AgentOutcome> future = new CompletableFuture<>();
        private final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        private final AtomicBoolean completed = new AtomicBoolean(false);
        private final AtomicReference<Process> processRef = new AtomicReference<>();
        private final AtomicReference<BufferedWriter> stdinRef = new AtomicReference<>();
        private final Object stdinLock = new Object();

        private BridgeExecutionHandle(String handleId, TaskId taskId) {
            this.handleId = handleId;
            this.taskId = taskId;
        }

        void attachProcess(Process process, BufferedWriter stdinWriter) {
            processRef.set(process);
            stdinRef.set(stdinWriter);
        }

        void requestCancel(ObjectMapper objectMapper) {
            if (cancelRequested.compareAndSet(false, true)) {
                sendCancelIfOpen(objectMapper);
                Process active = processRef.get();
                if (active != null) {
                    destroyProcessTree(active);
                }
            }
        }

        void sendCancelIfOpen(ObjectMapper objectMapper) {
            BufferedWriter writer = stdinRef.get();
            if (writer == null) {
                return;
            }
            try {
                ObjectNode cancelMsg = objectMapper.createObjectNode();
                cancelMsg.put("type", "cancel");
                cancelMsg.put("requestId", handleId);
                synchronized (stdinLock) {
                    writer.write(objectMapper.writeValueAsString(cancelMsg));
                    writer.newLine();
                    writer.flush();
                }
            } catch (IOException ignored) {
                // Broken pipe when worker already exited.
            }
        }

        void closeStdinSafely() {
            BufferedWriter writer = stdinRef.getAndSet(null);
            if (writer != null) {
                try {
                    synchronized (stdinLock) {
                        writer.close();
                    }
                } catch (IOException ignored) {
                    // Already closed.
                }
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
                cancelRequested.set(true);
                return new AgentOutcome.Cancelled("Interrupted awaiting Python SDK bridge");
            } catch (ExecutionException ex) {
                throw new IllegalStateException("Unexpected Python SDK bridge failure", ex.getCause());
            }
        }

        @Override
        public boolean isDone() {
            return future.isDone();
        }
    }
}
