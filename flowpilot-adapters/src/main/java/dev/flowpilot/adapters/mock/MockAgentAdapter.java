package dev.flowpilot.adapters.mock;

import dev.flowpilot.domain.exception.AdapterException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Deterministic, network-free {@link AgentAdapter} for unit and full-pipeline engine simulations
 * supporting scripted success, failure, timeout, cancellation, file generation, and streaming
 * {@link AgentEventListener} callbacks (DOC-401, TASK-055).
 */
public class MockAgentAdapter implements AgentAdapter {

    private static final AdapterCapabilities FULL_MOCK_CAPABILITIES = new AdapterCapabilities(
            true, true, true, true, true, false);

    private final String adapterId;
    private final AdapterCapabilities capabilities;
    private final HealthStatus healthStatus;
    private final ConcurrentHashMap<TaskId, Queue<ScriptedBehavior>> scriptedSequences = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, MockExecutionHandle> activeHandles = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<ExecutionRequest> recordedRequests = new CopyOnWriteArrayList<>();
    private volatile ScriptedBehavior defaultBehavior = ScriptedBehavior.success("Completed deterministically");

    /**
     * Creates a healthy {@code MockAgentAdapter} identified as {@code "mock"} supporting all core capabilities.
     */
    public MockAgentAdapter() {
        this("mock", FULL_MOCK_CAPABILITIES, HealthStatus.healthy("MockAgentAdapter ready"));
    }

    /**
     * Creates a configurable {@code MockAgentAdapter} with custom ID, capabilities, and health snapshot.
     */
    public MockAgentAdapter(String adapterId, AdapterCapabilities capabilities, HealthStatus healthStatus) {
        if (adapterId == null || adapterId.isBlank()) {
            throw new IllegalArgumentException("adapterId must not be null or blank");
        }
        this.adapterId = adapterId.trim();
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.healthStatus = Objects.requireNonNull(healthStatus, "healthStatus must not be null");
    }

    /**
     * Sets the default behavior returned for any task without a scripted per-task entry.
     */
    public MockAgentAdapter withDefaultBehavior(ScriptedBehavior behavior) {
        this.defaultBehavior = Objects.requireNonNull(behavior, "behavior must not be null");
        return this;
    }

    /**
     * Scripts one or more ordered behaviors consumed sequentially across attempts for {@code taskId}.
     * When queued entries are exhausted, the last scripted entry repeats (or default if empty).
     */
    public MockAgentAdapter scriptTask(TaskId taskId, ScriptedBehavior... behaviors) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(behaviors, "behaviors must not be null");
        if (behaviors.length == 0) {
            throw new IllegalArgumentException("At least one ScriptedBehavior must be supplied");
        }
        Queue<ScriptedBehavior> queue = new ArrayDeque<>(List.of(behaviors));
        scriptedSequences.put(taskId, queue);
        return this;
    }

    /**
     * Returns an immutable snapshot of all {@link ExecutionRequest} payloads submitted to this adapter.
     */
    public List<ExecutionRequest> recordedRequests() {
        return List.copyOf(recordedRequests);
    }

    @Override
    public String adapterId() {
        return adapterId;
    }

    @Override
    public AdapterCapabilities capabilities() {
        return capabilities;
    }

    @Override
    public HealthStatus checkHealth() {
        return healthStatus;
    }

    @Override
    public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(listener, "listener must not be null");

        recordedRequests.add(request);
        ScriptedBehavior behavior = nextBehavior(request.taskId());
        String handleId = "mock-" + request.taskId().value() + "-" + UUID.randomUUID();
        MockExecutionHandle handle = new MockExecutionHandle(handleId, request.taskId(), listener);
        activeHandles.put(handleId, handle);

        executeBehavior(request, behavior, handle);
        return handle;
    }

    @Override
    public void cancel(ExecutionHandle handle) {
        if (handle == null) {
            return;
        }
        MockExecutionHandle mockHandle = activeHandles.get(handle.handleId());
        if (mockHandle != null) {
            mockHandle.requestCancel("Cancelled via MockAgentAdapter.cancel()");
        }
    }

    private ScriptedBehavior nextBehavior(TaskId taskId) {
        Queue<ScriptedBehavior> queue = scriptedSequences.get(taskId);
        if (queue == null) {
            return defaultBehavior;
        }
        synchronized (queue) {
            if (queue.isEmpty()) {
                return defaultBehavior;
            }
            if (queue.size() == 1) {
                return queue.peek();
            }
            return queue.poll();
        }
    }

    private void executeBehavior(
            ExecutionRequest request,
            ScriptedBehavior behavior,
            MockExecutionHandle handle
    ) {
        AgentEventListener listener = handle.listener();
        switch (behavior.type()) {
            case SUCCESS -> {
                emitStreamEvents(listener, behavior);
                handle.completeOnce(new AgentOutcome.Success(
                        behavior.message(), behavior.rawOutput(), behavior.tokenUsage()));
            }
            case FAILURE -> {
                emitStreamEvents(listener, behavior);
                handle.completeOnce(new AgentOutcome.Failure(
                        behavior.errorCode(), behavior.message(), behavior.retryable()));
            }
            case FILE_GENERATION -> {
                try {
                    writeWorkspaceFiles(request.workspaceRoot(), behavior.filesToWrite(), listener);
                    emitStreamEvents(listener, behavior);
                    handle.completeOnce(new AgentOutcome.Success(
                            behavior.message(), behavior.rawOutput(), behavior.tokenUsage()));
                } catch (AdapterException ex) {
                    String err = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                    handle.completeOnce(new AgentOutcome.Failure(ex.getErrorCode(), err, ex.isRetryable()));
                } catch (RuntimeException ex) {
                    String err = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                    handle.completeOnce(new AgentOutcome.Failure("FILE_WRITE_ERROR", err, false));
                }
            }
            case CANCELLATION -> {
                emitStreamEvents(listener, behavior);
                if (behavior.awaitExternalCancel()) {
                    startWaitingTask(handle, request, true);
                } else {
                    handle.requestCancel(behavior.message());
                }
            }
            case TIMEOUT -> {
                emitStreamEvents(listener, behavior);
                startWaitingTask(handle, request, false);
            }
        }
    }

    private void startWaitingTask(
            MockExecutionHandle handle,
            ExecutionRequest request,
            boolean waitIndefinitelyUntilCancel
    ) {
        long timeoutNanos = Math.max(1L, request.timeout().toNanos());
        Thread.ofVirtual()
                .name("mock-agent-" + handle.taskId().value())
                .start(() -> {
                    try {
                        if (waitIndefinitelyUntilCancel) {
                            handle.cancelLatch().await();
                            handle.completeOnce(new AgentOutcome.Cancelled("Execution cancelled"));
                        } else {
                            boolean cancelled = handle.cancelLatch().await(timeoutNanos, TimeUnit.NANOSECONDS);
                            if (cancelled || handle.isCancelled()) {
                                handle.completeOnce(new AgentOutcome.Cancelled("Execution cancelled before timeout"));
                            } else {
                                handle.completeOnce(new AgentOutcome.Failure(
                                        "TIMEOUT",
                                        "Mock execution exceeded request timeout of " + request.timeout().toMillis() + " ms",
                                        true));
                            }
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        handle.completeOnce(new AgentOutcome.Cancelled("Mock worker interrupted"));
                    }
                });
    }

    private static void writeWorkspaceFiles(
            Path workspaceRoot,
            Map<String, String> filesToWrite,
            AgentEventListener listener
    ) {
        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        for (Map.Entry<String, String> entry : filesToWrite.entrySet()) {
            String rawRelative = entry.getKey();
            if (rawRelative == null || rawRelative.isBlank()) {
                throw new AdapterException("ADAPTER_INVALID_FILE_PATH", "Generated file path must not be blank", false, null);
            }
            Path candidate = Path.of(rawRelative);
            if (candidate.isAbsolute() || rawRelative.startsWith("/") || rawRelative.startsWith("\\")) {
                throw new AdapterException(
                        "WORKSPACE_ESCAPE", "Generated file path must be relative: " + rawRelative, false, null);
            }
            Path resolved = normalizedRoot.resolve(candidate).normalize();
            if (!resolved.startsWith(normalizedRoot) || resolved.equals(normalizedRoot)) {
                throw new AdapterException(
                        "WORKSPACE_ESCAPE", "Generated file escapes workspaceRoot: " + rawRelative, false, null);
            }
            try {
                Path parent = resolved.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(resolved, entry.getValue(), StandardCharsets.UTF_8);
                listener.onToolCall("write_file", rawRelative);
            } catch (IOException ex) {
                throw new AdapterException(
                        "FILE_WRITE_ERROR", "Failed writing mock output file: " + rawRelative, false, ex);
            }
        }
    }

    private static void emitStreamEvents(AgentEventListener listener, ScriptedBehavior behavior) {
        for (String thought : behavior.thoughtChunks()) {
            listener.onThoughtDelta(thought);
        }
        for (Map.Entry<String, String> tool : behavior.toolCalls().entrySet()) {
            listener.onToolCall(tool.getKey(), tool.getValue());
        }
        for (String text : behavior.textChunks()) {
            listener.onTextDelta(text);
        }
    }

    /**
     * Supported scripted execution outcomes for {@link MockAgentAdapter}.
     */
    public enum OutcomeType {
        SUCCESS,
        FAILURE,
        TIMEOUT,
        CANCELLATION,
        FILE_GENERATION
    }

    /**
     * Immutable behavior script attached to a task or adapter default.
     */
    public record ScriptedBehavior(
            OutcomeType type,
            String errorCode,
            String message,
            String rawOutput,
            boolean retryable,
            TokenUsage tokenUsage,
            Map<String, String> filesToWrite,
            List<String> thoughtChunks,
            List<String> textChunks,
            Map<String, String> toolCalls,
            boolean awaitExternalCancel
    ) {

        public ScriptedBehavior {
            Objects.requireNonNull(type, "type must not be null");
            Objects.requireNonNull(errorCode, "errorCode must not be null");
            Objects.requireNonNull(message, "message must not be null");
            Objects.requireNonNull(rawOutput, "rawOutput must not be null");
            Objects.requireNonNull(tokenUsage, "tokenUsage must not be null");
            filesToWrite = Map.copyOf(Objects.requireNonNull(filesToWrite, "filesToWrite must not be null"));
            thoughtChunks = List.copyOf(Objects.requireNonNull(thoughtChunks, "thoughtChunks must not be null"));
            textChunks = List.copyOf(Objects.requireNonNull(textChunks, "textChunks must not be null"));
            toolCalls = Map.copyOf(Objects.requireNonNull(toolCalls, "toolCalls must not be null"));
        }

        public static ScriptedBehavior success(String summary) {
            return new ScriptedBehavior(
                    OutcomeType.SUCCESS,
                    "",
                    summary,
                    summary,
                    false,
                    new TokenUsage(100, 50),
                    Map.of(),
                    List.of("Analyzing task requirements"),
                    List.of(summary),
                    Map.of(),
                    false
            );
        }

        public static ScriptedBehavior failure(String errorCode, String message, boolean retryable) {
            return new ScriptedBehavior(
                    OutcomeType.FAILURE,
                    errorCode,
                    message,
                    message,
                    retryable,
                    TokenUsage.zero(),
                    Map.of(),
                    List.of(),
                    List.of("Error: " + message),
                    Map.of(),
                    false
            );
        }

        public static ScriptedBehavior timeout() {
            return new ScriptedBehavior(
                    OutcomeType.TIMEOUT,
                    "TIMEOUT",
                    "Simulating timeout",
                    "",
                    true,
                    TokenUsage.zero(),
                    Map.of(),
                    List.of("Waiting past timeout deadline"),
                    List.of(),
                    Map.of(),
                    false
            );
        }

        public static ScriptedBehavior awaitCancel() {
            return new ScriptedBehavior(
                    OutcomeType.CANCELLATION,
                    "CANCELLED",
                    "Awaiting external cancellation",
                    "",
                    false,
                    TokenUsage.zero(),
                    Map.of(),
                    List.of("Running interruptible work"),
                    List.of(),
                    Map.of(),
                    true
            );
        }

        public static ScriptedBehavior immediateCancel(String reason) {
            return new ScriptedBehavior(
                    OutcomeType.CANCELLATION,
                    "CANCELLED",
                    reason,
                    "",
                    false,
                    TokenUsage.zero(),
                    Map.of(),
                    List.of(),
                    List.of(),
                    Map.of(),
                    false
            );
        }

        public static ScriptedBehavior generateFiles(String summary, Map<String, String> files) {
            return new ScriptedBehavior(
                    OutcomeType.FILE_GENERATION,
                    "",
                    summary,
                    summary,
                    false,
                    new TokenUsage(150, 80),
                    files,
                    List.of("Preparing generated files"),
                    List.of(summary),
                    Map.of(),
                    false
            );
        }
    }

    private final class MockExecutionHandle implements ExecutionHandle {

        private final String handleId;
        private final TaskId taskId;
        private final AgentEventListener listener;
        private final CompletableFuture<AgentOutcome> future = new CompletableFuture<>();
        private final AtomicBoolean completionNotified = new AtomicBoolean(false);
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final CountDownLatch cancelLatch = new CountDownLatch(1);

        MockExecutionHandle(String handleId, TaskId taskId, AgentEventListener listener) {
            this.handleId = handleId;
            this.taskId = taskId;
            this.listener = listener;
        }

        AgentEventListener listener() {
            return listener;
        }

        CountDownLatch cancelLatch() {
            return cancelLatch;
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        void requestCancel(String reason) {
            cancelled.set(true);
            cancelLatch.countDown();
            completeOnce(new AgentOutcome.Cancelled(reason));
        }

        void completeOnce(AgentOutcome outcome) {
            if (completionNotified.compareAndSet(false, true)) {
                try {
                    listener.onCompleted(outcome);
                } finally {
                    future.complete(outcome);
                    activeHandles.remove(handleId, this);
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
                return future.join();
            } catch (CompletionException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw ex;
            }
        }

        @Override
        public boolean isDone() {
            return future.isDone();
        }
    }
}
