package dev.flowpilot.server.sse;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.engine.workflow.ExecutionEvent;
import dev.flowpilot.engine.workflow.ExecutionEventListener;
import dev.flowpilot.server.dto.DashboardDtos.DashboardSseEvent;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thread-safe SSE event hub bridging {@link ExecutionEventListener} and {@link AgentEventListener}
 * notifications into a bounded ring buffer with {@code Last-Event-ID} replay, secret redaction,
 * periodic heartbeats, and automatic disconnected-client cleanup (DOC-207).
 */
public final class ExecutionEventHub implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ExecutionEventHub.class);

    private final int ringCapacity;
    private final ObjectMapper objectMapper;
    private final SecretRedactor redactor;
    private final Clock clock;
    private final AtomicLong sequenceGenerator = new AtomicLong(0L);
    private final Deque<StoredEvent> ringBuffer = new ArrayDeque<>();
    private final Object bufferLock = new Object();
    private final CopyOnWriteArrayList<SseSubscriber> subscribers = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService heartbeatExecutor;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public ExecutionEventHub(
            int ringCapacity,
            Duration heartbeatInterval,
            ObjectMapper objectMapper,
            SecretRedactor redactor,
            Clock clock
    ) {
        if (ringCapacity < 16) {
            throw new IllegalArgumentException("ringCapacity must be >= 16: " + ringCapacity);
        }
        this.ringCapacity = ringCapacity;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.redactor = Objects.requireNonNull(redactor, "redactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        Objects.requireNonNull(heartbeatInterval, "heartbeatInterval must not be null");

        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "flowpilot-sse-heartbeat");
            t.setDaemon(true);
            return t;
        });
        long periodMillis = Math.max(50L, heartbeatInterval.toMillis());
        this.heartbeatExecutor.scheduleAtFixedRate(
                this::publishHeartbeat, periodMillis, periodMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Returns an {@link ExecutionEventListener} publishing redacted domain events for {@code projectId}.
     */
    public ExecutionEventListener asExecutionListener(String projectId) {
        return event -> publishExecutionEvent(projectId, event);
    }

    /**
     * Returns an {@link AgentEventListener} publishing redacted incremental progress logs without exposing
     * private prompts or environment variables.
     */
    public AgentEventListener asAgentListener(String projectId, RunId runId, TaskId taskId) {
        String runIdVal = runId != null ? runId.value() : null;
        String taskIdVal = taskId != null ? taskId.value() : null;
        return new AgentEventListener() {
            @Override
            public void onTextDelta(String delta) {
                if (delta != null && !delta.isBlank()) {
                    publishLogLine(projectId, runIdVal, taskIdVal, "Agent output chunk received ("
                            + delta.length() + " chars)");
                }
            }

            @Override
            public void onThoughtDelta(String delta) {
                if (delta != null && !delta.isBlank()) {
                    publishLogLine(projectId, runIdVal, taskIdVal, "Agent reasoning update ("
                            + delta.length() + " chars)");
                }
            }

            @Override
            public void onToolCall(String toolName, String summary) {
                String safeTool = redactor.redact(toolName != null ? toolName : "tool");
                String safeSummary = redactor.redact(summary != null ? summary : "");
                String msg = safeSummary.isBlank() ? "Tool invoked: " + safeTool : safeTool + ": " + safeSummary;
                publishLogLine(projectId, runIdVal, taskIdVal, msg);
            }

            @Override
            public void onCompleted(AgentOutcome outcome) {
                if (outcome instanceof AgentOutcome.Failure f) {
                    publishLogLine(projectId, runIdVal, taskIdVal,
                            "Agent failure [" + redactor.redact(f.errorCode()) + "]: "
                                    + redactor.redact(f.message()));
                } else if (outcome instanceof AgentOutcome.Cancelled c) {
                    publishLogLine(projectId, runIdVal, taskIdVal,
                            "Agent execution cancelled: " + redactor.redact(c.reason()));
                } else if (outcome instanceof AgentOutcome.Success) {
                    publishLogLine(projectId, runIdVal, taskIdVal, "Agent execution completed cleanly");
                }
            }
        };
    }

    /**
     * Publishes a workflow {@link ExecutionEvent} to the bounded ring buffer and active SSE subscribers.
     */
    public DashboardSseEvent publishExecutionEvent(String projectId, ExecutionEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return publish(
                event.type().name(),
                projectId,
                event.runId().value(),
                event.taskId().map(TaskId::value).orElse(null),
                event.fromStatus().map(TaskStatus::name).orElse(null),
                event.toStatus().map(TaskStatus::name).orElse(null),
                event.message(),
                event.occurredAt().toString(),
                true
        );
    }

    /**
     * Publishes a redacted {@code LOG_LINE} event to both the ring buffer and SSE subscribers.
     */
    public DashboardSseEvent publishLogLine(String projectId, String runId, String taskId, String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        return publish(
                "LOG_LINE",
                projectId,
                runId,
                taskId,
                null,
                null,
                message,
                clock.instant().toString(),
                true
        );
    }

    /**
     * Publishes a keep-alive {@code HEARTBEAT} frame directly to connected SSE subscribers.
     */
    public void publishHeartbeat() {
        if (closed.get() || subscribers.isEmpty()) {
            return;
        }
        DashboardSseEvent heartbeat = new DashboardSseEvent(
                String.valueOf(sequenceGenerator.incrementAndGet()),
                "HEARTBEAT",
                null,
                null,
                null,
                null,
                null,
                "keepalive",
                clock.instant().toString()
        );
        broadcastFrame(heartbeat);
    }

    /**
     * Registers an SSE subscriber, replays bounded events matching {@code projectId}/{@code executionId}
     * after {@code lastEventId}, and returns the subscription handle.
     */
    public SseSubscriber subscribe(
            String projectId,
            String executionId,
            Optional<Long> lastEventId,
            OutputStream outputStream,
            Runnable onDisconnect
    ) throws IOException {
        Objects.requireNonNull(outputStream, "outputStream must not be null");
        if (closed.get()) {
            throw new IOException("ExecutionEventHub is closed");
        }
        SseSubscriber subscriber = new SseSubscriber(projectId, executionId, outputStream, onDisconnect);
        List<StoredEvent> replay = new ArrayList<>();
        if (lastEventId.isPresent()) {
            long threshold = lastEventId.get();
            synchronized (bufferLock) {
                for (StoredEvent stored : ringBuffer) {
                    if (stored.sequence() > threshold && subscriber.matches(stored.event())) {
                        replay.add(stored);
                    }
                }
            }
        }

        for (StoredEvent item : replay) {
            subscriber.sendFrame(serializeSseFrame(item.event()));
        }
        subscribers.add(subscriber);
        return subscriber;
    }

    /**
     * Returns bounded in-memory log/event snapshots for a given {@code executionId} strictly after {@code afterSequence}.
     */
    public List<StoredEvent> recentEventsForExecution(String executionId, long afterSequence, int limit) {
        if (executionId == null || executionId.isBlank() || limit <= 0) {
            return List.of();
        }
        List<StoredEvent> matches = new ArrayList<>();
        synchronized (bufferLock) {
            for (StoredEvent stored : ringBuffer) {
                if (stored.sequence() > afterSequence && executionId.equals(stored.event().runId())) {
                    matches.add(stored);
                    if (matches.size() >= limit) {
                        break;
                    }
                }
            }
        }
        return List.copyOf(matches);
    }

    public int subscriberCount() {
        return subscribers.size();
    }

    public int bufferedEventCount() {
        synchronized (bufferLock) {
            return ringBuffer.size();
        }
    }

    public void unsubscribe(SseSubscriber subscriber) {
        if (subscriber != null) {
            subscribers.remove(subscriber);
            subscriber.markClosed();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        heartbeatExecutor.shutdownNow();
        for (SseSubscriber subscriber : subscribers) {
            subscriber.markClosed();
        }
        subscribers.clear();
    }

    private DashboardSseEvent publish(
            String eventType,
            String projectId,
            String runId,
            String taskId,
            String fromStatus,
            String toStatus,
            String rawMessage,
            String timestamp,
            boolean recordInBuffer
    ) {
        if (closed.get()) {
            return null;
        }
        long seq = sequenceGenerator.incrementAndGet();
        String safeMessage = redactor.redact(rawMessage != null ? rawMessage : "");
        DashboardSseEvent dto = new DashboardSseEvent(
                String.valueOf(seq),
                eventType,
                projectId,
                runId,
                taskId,
                fromStatus,
                toStatus,
                safeMessage,
                timestamp
        );
        if (recordInBuffer) {
            synchronized (bufferLock) {
                if (ringBuffer.size() >= ringCapacity) {
                    ringBuffer.removeFirst();
                }
                ringBuffer.addLast(new StoredEvent(seq, dto));
            }
        }
        broadcastFrame(dto);
        return dto;
    }

    private void broadcastFrame(DashboardSseEvent event) {
        if (subscribers.isEmpty()) {
            return;
        }
        byte[] frame;
        try {
            frame = serializeSseFrame(event);
        } catch (JsonProcessingException ex) {
            log.warn("Failed serializing SSE event {}: {}", event.eventType(), ex.getMessage());
            return;
        }
        for (SseSubscriber subscriber : subscribers) {
            if (!subscriber.matches(event)) {
                continue;
            }
            try {
                subscriber.sendFrame(frame);
            } catch (IOException ex) {
                subscribers.remove(subscriber);
                subscriber.markClosed();
            }
        }
    }

    private byte[] serializeSseFrame(DashboardSseEvent event) throws JsonProcessingException {
        String json = objectMapper.writeValueAsString(event);
        String frame = "id: " + event.eventId() + "\n"
                + "event: " + event.eventType() + "\n"
                + "data: " + json + "\n\n";
        return frame.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Ring-buffered event wrapper paired with monotonic numeric sequence ID.
     */
    public record StoredEvent(long sequence, DashboardSseEvent event) {
    }

    /**
     * Thread-safe connected SSE stream handle with automatic disconnect callback.
     */
    public static final class SseSubscriber {

        private final String projectIdFilter;
        private final String executionIdFilter;
        private final OutputStream outputStream;
        private final Runnable onDisconnect;
        private final Object writeLock = new Object();
        private final AtomicBoolean closed = new AtomicBoolean(false);

        SseSubscriber(
                String projectIdFilter,
                String executionIdFilter,
                OutputStream outputStream,
                Runnable onDisconnect
        ) {
            this.projectIdFilter = projectIdFilter != null && !projectIdFilter.isBlank() ? projectIdFilter : null;
            this.executionIdFilter =
                    executionIdFilter != null && !executionIdFilter.isBlank() ? executionIdFilter : null;
            this.outputStream = outputStream;
            this.onDisconnect = onDisconnect;
        }

        boolean matches(DashboardSseEvent event) {
            if ("HEARTBEAT".equals(event.eventType())) {
                return true;
            }
            if (projectIdFilter != null && !projectIdFilter.equals(event.projectId())) {
                return false;
            }
            if (executionIdFilter != null && !executionIdFilter.equals(event.runId())) {
                return false;
            }
            return true;
        }

        void sendFrame(byte[] frame) throws IOException {
            if (closed.get()) {
                throw new IOException("Subscriber stream already closed");
            }
            synchronized (writeLock) {
                if (closed.get()) {
                    throw new IOException("Subscriber stream already closed");
                }
                outputStream.write(frame);
                outputStream.flush();
            }
        }

        public boolean isClosed() {
            return closed.get();
        }

        public void markClosed() {
            if (closed.compareAndSet(false, true)) {
                try {
                    outputStream.close();
                } catch (IOException ignored) {
                    // Best-effort cleanup of disconnected socket output stream.
                }
                if (onDisconnect != null) {
                    onDisconnect.run();
                }
            }
        }
    }
}
