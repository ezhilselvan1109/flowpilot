package dev.flowpilot.server.execution;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.adapters.mock.MockAgentAdapter.ScriptedBehavior;
import dev.flowpilot.engine.workflow.ExecutionEvent;
import dev.flowpilot.engine.workflow.ExecutionEventType;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.server.FlowpilotServer;
import dev.flowpilot.server.config.ServerConfig;
import dev.flowpilot.server.http.FlowpilotServerSecurityAndRestTest;
import dev.flowpilot.server.sse.ExecutionEventHub;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Integration tests verifying asynchronous execution, execution inspection, HITL approvals and
 * resume flow, cooperative pause/cancel, secret redaction, and SSE streaming/replay/heartbeat/
 * ring-buffer eviction on {@link FlowpilotServer} (DOC-207).
 */
class FlowpilotServerExecutionApprovalSseTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CONTROL_TOKEN = "ctrl-exec-token-1234567890";
    private static final String ORIGIN = "http://127.0.0.1:5173";

    @Test
    void executesWorkflowAsyncQueriesDetailDagLogsAndStreamsSseWithReplayHeartbeatAndRedaction(
            @TempDir Path tempDir
    ) throws Exception {
        Path ws = FlowpilotServerSecurityAndRestTest.initSampleWorkspace(tempDir.resolve("exec-ws"), "alpha");
        MockAgentAdapter mock = new MockAgentAdapter();
        mock.scriptTask(
                new TaskId("TASK-001"),
                ScriptedBehavior.generateFiles(
                        "Created TASK-001 output without exposing sk-secretPayload111222",
                        Map.of("out-1.txt", "artifact-1")));
        mock.scriptTask(
                new TaskId("TASK-002"),
                ScriptedBehavior.generateFiles(
                        "Created TASK-002 deliverable",
                        Map.of("out-2.txt", "artifact-2")));

        ServerConfig config = new ServerConfig(
                "127.0.0.1",
                0,
                CONTROL_TOKEN,
                Optional.empty(),
                false,
                Set.of(ORIGIN),
                65536,
                64,
                Duration.ofMillis(120),
                List.of(new ServerConfig.ProjectRegistration("alpha", ws)));

        try (FlowpilotServer server = FlowpilotServer.create(
                config, new ProjectManager(), List.of(mock), new SecretRedactor(), Clock.systemUTC())
                .start(new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))) {

            HttpClient http = HttpClient.newHttpClient();
            String base = server.baseUrl();

            // Subscribe to live SSE before starting execution
            SseCollector collector = openSseCollector(http, base + "/events?projectId=alpha", null);
            try {
                HttpResponse<String> startResp = FlowpilotServerSecurityAndRestTest.postJson(
                        http,
                        base + "/executions",
                        CONTROL_TOKEN,
                        ORIGIN,
                        """
                        {
                          "projectId": "alpha",
                          "workflowPath": "workflows/hybrid.yaml",
                          "executionMode": "AUTOMATIC",
                          "adapterId": "mock",
                          "ownerId": "dashboard-tester"
                        }
                        """);
                assertThat(startResp.statusCode()).as("startResp body: %s", startResp.body()).isEqualTo(202);
                JsonNode startJson = JSON.readTree(startResp.body());
                String runId = startJson.path("runId").asText();
                assertThat(startJson.path("accepted").asBoolean()).isTrue();
                assertThat(startJson.path("resultingStatus").asText()).isEqualTo("RUNNING");

                awaitUntil(() -> {
                    HttpResponse<String> r = FlowpilotServerSecurityAndRestTest.get(
                            http, base + "/executions/" + runId, CONTROL_TOKEN, null);
                    return r.statusCode() == 200
                            && "COMPLETED".equals(JSON.readTree(r.body()).path("run").path("status").asText());
                }, Duration.ofSeconds(15));

                assertThat(Files.readString(ws.resolve("out-1.txt"))).isEqualTo("artifact-1");
                assertThat(Files.readString(ws.resolve("out-2.txt"))).isEqualTo("artifact-2");

                HttpResponse<String> listResp = FlowpilotServerSecurityAndRestTest.get(
                        http, base + "/executions?projectId=alpha", CONTROL_TOKEN, null);
                assertThat(listResp.statusCode()).isEqualTo(200);
                assertThat(JSON.readTree(listResp.body()))
                        .anySatisfy(node -> assertThat(node.path("runId").asText()).isEqualTo(runId));

                HttpResponse<String> detailResp = FlowpilotServerSecurityAndRestTest.get(
                        http, base + "/executions/" + runId, CONTROL_TOKEN, null);
                assertThat(detailResp.statusCode()).isEqualTo(200);
                JsonNode detail = JSON.readTree(detailResp.body());
                assertThat(detail.path("tasks")).hasSize(2);
                assertThat(detail.path("verificationReports")).isNotEmpty();

                HttpResponse<String> dagResp = FlowpilotServerSecurityAndRestTest.get(
                        http, base + "/executions/" + runId + "/dag", CONTROL_TOKEN, null);
                assertThat(dagResp.statusCode()).isEqualTo(200);
                JsonNode dag = JSON.readTree(dagResp.body());
                assertThat(dag.path("topologicalOrder").get(0).asText()).isEqualTo("TASK-001");
                assertThat(dag.path("topologicalOrder").get(1).asText()).isEqualTo("TASK-002");

                HttpResponse<String> logsResp = FlowpilotServerSecurityAndRestTest.get(
                        http, base + "/executions/" + runId + "/logs", CONTROL_TOKEN, null);
                assertThat(logsResp.statusCode()).isEqualTo(200);
                assertThat(logsResp.body()).doesNotContain("sk-secretPayload111222");
                assertThat(logsResp.body()).doesNotContain("sk-taskSecretToken987654");

                // Wait for execution SSE events and at least one periodic heartbeat
                awaitUntil(() -> collector.events().stream().anyMatch(e -> "RUN_COMPLETED".equals(e.type()))
                        && collector.events().stream().anyMatch(e -> "HEARTBEAT".equals(e.type())),
                        Duration.ofSeconds(10));

                assertThat(collector.events())
                        .allSatisfy(evt -> assertThat(evt.dataJson()).doesNotContain("sk-secretPayload111222"));

                // Invalid state transition on completed run returns 409 CONFLICT
                HttpResponse<String> pauseCompleted = FlowpilotServerSecurityAndRestTest.postEmpty(
                        http, base + "/executions/" + runId + "/pause", CONTROL_TOKEN, ORIGIN);
                assertThat(pauseCompleted.statusCode()).isEqualTo(409);

                // Disconnect first SSE client and reconnect with Last-Event-ID replay
                long replayFrom = Long.parseLong(
                        collector.events().stream()
                                .filter(e -> !"HEARTBEAT".equals(e.type()))
                                .findFirst()
                                .orElseThrow()
                                .id());
                collector.close();

                SseCollector replayCollector = openSseCollector(
                        http, base + "/events?projectId=alpha", Long.toString(replayFrom));
                try {
                    awaitUntil(() -> replayCollector.events().stream()
                            .anyMatch(e -> "RUN_COMPLETED".equals(e.type())), Duration.ofSeconds(5));
                    assertThat(replayCollector.events())
                            .filteredOn(e -> !"HEARTBEAT".equals(e.type()))
                            .allSatisfy(e -> assertThat(Long.parseLong(e.id())).isGreaterThan(replayFrom));
                } finally {
                    replayCollector.close();
                }
            } finally {
                collector.close();
            }
        }
    }

    @Test
    void supportsHybridApprovalRejectApproveExplicitResumeWorkflow(@TempDir Path tempDir) throws Exception {
        Path ws = FlowpilotServerSecurityAndRestTest.initSampleWorkspace(tempDir.resolve("hybrid-ws"), "alpha");
        MockAgentAdapter mock = new MockAgentAdapter();
        mock.scriptTask(
                new TaskId("TASK-001"),
                ScriptedBehavior.generateFiles("Step 1 done", Map.of("out-1.txt", "step-1")));
        mock.scriptTask(
                new TaskId("TASK-002"),
                ScriptedBehavior.generateFiles("Step 2 done after HITL", Map.of("out-2.txt", "step-2")));

        ServerConfig config = ServerConfig.forProjects(
                "127.0.0.1",
                0,
                CONTROL_TOKEN,
                Optional.empty(),
                List.of(new ServerConfig.ProjectRegistration("alpha", ws)),
                Duration.ofSeconds(15));

        try (FlowpilotServer server = FlowpilotServer.create(
                config, new ProjectManager(), List.of(mock), new SecretRedactor(), Clock.systemUTC())
                .start(new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))) {

            HttpClient http = HttpClient.newHttpClient();
            String base = server.baseUrl();

            // Hybrid mode: TASK-001 (AUTOMATIC) runs, then TASK-002 (MANUAL) waits for approval
            HttpResponse<String> startResp = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {
                      "projectId": "alpha",
                      "workflowPath": "workflows/hybrid.yaml",
                      "executionMode": "HYBRID",
                      "adapterId": "mock",
                      "ownerId": "hitl-operator"
                    }
                    """);
            assertThat(startResp.statusCode()).isEqualTo(202);
            String runId = JSON.readTree(startResp.body()).path("runId").asText();

            awaitUntil(() -> {
                HttpResponse<String> r = FlowpilotServerSecurityAndRestTest.get(
                        http, base + "/executions/" + runId, CONTROL_TOKEN, null);
                String status = JSON.readTree(r.body()).path("run").path("status").asText();
                return r.statusCode() == 200
                        && ("PAUSED_FOR_INTERVENTION".equals(status) || "WAITING_FOR_APPROVAL".equals(status));
            }, Duration.ofSeconds(15));

            assertThat(Files.exists(ws.resolve("out-2.txt"))).isFalse();

            HttpResponse<String> approvalsResp = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/approvals?projectId=alpha&executionId=" + runId, CONTROL_TOKEN, null);
            assertThat(approvalsResp.statusCode()).isEqualTo(200);
            JsonNode queue = JSON.readTree(approvalsResp.body());
            assertThat(queue.path("pendingApprovals")).hasSize(1);
            String approvalId = queue.path("pendingApprovals").get(0).path("approvalId").asText();
            assertThat(approvalId).isEqualTo(runId + ":TASK-002");

            // Explicit rejection preserves operator gating and does not auto-resume
            HttpResponse<String> rejectResp = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/approvals/" + approvalId + "/reject",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {
                      "decidedBy": "reviewer-a",
                      "comment": "Hold until checklist check"
                    }
                    """);
            assertThat(rejectResp.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(rejectResp.body()).path("decision").asText()).isEqualTo("REJECTED");
            assertThat(Files.exists(ws.resolve("out-2.txt"))).isFalse();

            // Explicit approval records PRE_APPROVED without auto-starting execution
            HttpResponse<String> approveResp = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/approvals/" + approvalId + "/approve",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {
                      "decidedBy": "reviewer-a",
                      "comment": "Approved for resume"
                    }
                    """);
            assertThat(approveResp.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(approveResp.body()).path("decision").asText()).isEqualTo("PRE_APPROVED");
            assertThat(Files.exists(ws.resolve("out-2.txt"))).isFalse();

            // Explicit resume completes TASK-002 and finishes the run
            HttpResponse<String> resumeResp = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions/" + runId + "/resume",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {
                      "ownerId": "hitl-operator",
                      "forceClaim": false,
                      "resetRetries": false
                    }
                    """);
            assertThat(resumeResp.statusCode()).isEqualTo(202);

            awaitUntil(() -> {
                HttpResponse<String> r = FlowpilotServerSecurityAndRestTest.get(
                        http, base + "/executions/" + runId, CONTROL_TOKEN, null);
                return r.statusCode() == 200
                        && "COMPLETED".equals(JSON.readTree(r.body()).path("run").path("status").asText());
            }, Duration.ofSeconds(15));
            assertThat(Files.readString(ws.resolve("out-2.txt"))).isEqualTo("step-2");

            // History includes both approval decisions and pending queue is now empty
            HttpResponse<String> afterQueue = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/approvals?projectId=alpha&executionId=" + runId, CONTROL_TOKEN, null);
            assertThat(afterQueue.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(afterQueue.body()).path("pendingApprovals")).isEmpty();
            assertThat(JSON.readTree(afterQueue.body()).path("history").size()).isGreaterThanOrEqualTo(3);
        }
    }

    @Test
    void rejectsConcurrentDuplicateRunCancelsBlockedRunAndMasksFailures(@TempDir Path tempDir) throws Exception {
        Path ws = FlowpilotServerSecurityAndRestTest.initSampleWorkspace(tempDir.resolve("ctrl-ws"), "alpha");
        MockAgentAdapter mock = new MockAgentAdapter();
        mock.scriptTask(new TaskId("TASK-001"), ScriptedBehavior.awaitCancel());

        ServerConfig config = ServerConfig.forProjects(
                "127.0.0.1",
                0,
                CONTROL_TOKEN,
                Optional.empty(),
                List.of(new ServerConfig.ProjectRegistration("alpha", ws)),
                Duration.ofSeconds(15));

        try (FlowpilotServer server = FlowpilotServer.create(
                config, new ProjectManager(), List.of(mock), new SecretRedactor(), Clock.systemUTC())
                .start(new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))) {

            HttpClient http = HttpClient.newHttpClient();
            String base = server.baseUrl();

            HttpResponse<String> first = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {
                      "projectId": "alpha",
                      "workflowPath": "workflows/hybrid.yaml",
                      "executionMode": "AUTOMATIC",
                      "adapterId": "mock",
                      "ownerId": "op-1"
                    }
                    """);
            assertThat(first.statusCode()).isEqualTo(202);
            String runId = JSON.readTree(first.body()).path("runId").asText();

            // Wait until TASK-001 is actively dispatched inside MockAgentAdapter
            awaitUntil(() -> !mock.recordedRequests().isEmpty(), Duration.ofSeconds(10));

            // Concurrent run submission for the same active project returns 409 CONFLICT
            HttpResponse<String> duplicate = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {
                      "projectId": "alpha",
                      "workflowPath": "workflows/hybrid.yaml",
                      "executionMode": "AUTOMATIC",
                      "adapterId": "mock",
                      "ownerId": "op-2"
                    }
                    """);
            assertThat(duplicate.statusCode()).isEqualTo(409);

            // Cooperative cancellation persists STOPPED before returning 200
            HttpResponse<String> cancelResp = FlowpilotServerSecurityAndRestTest.postEmpty(
                    http, base + "/executions/" + runId + "/cancel", CONTROL_TOKEN, ORIGIN);
            assertThat(cancelResp.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(cancelResp.body()).path("resultingStatus").asText()).isEqualTo("STOPPED");

            // Resuming a terminal STOPPED run is rejected with 409
            HttpResponse<String> resumeStopped = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions/" + runId + "/resume",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {"ownerId": "op-1"}
                    """);
            assertThat(resumeStopped.statusCode()).isEqualTo(409);

            // Start a failing run and confirm secret redaction in run errors/logs
            mock.scriptTask(
                    new TaskId("TASK-001"),
                    ScriptedBehavior.failure("ERR_MOCK", "Crash with sk-failToken99887766", false));
            HttpResponse<String> failStart = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions",
                    CONTROL_TOKEN,
                    ORIGIN,
                    """
                    {
                      "projectId": "alpha",
                      "workflowPath": "workflows/hybrid.yaml",
                      "executionMode": "AUTOMATIC",
                      "adapterId": "mock",
                      "ownerId": "op-1"
                    }
                    """);
            assertThat(failStart.statusCode()).isEqualTo(202);
            String failRunId = JSON.readTree(failStart.body()).path("runId").asText();

            awaitUntil(() -> {
                HttpResponse<String> r = FlowpilotServerSecurityAndRestTest.get(
                        http, base + "/executions/" + failRunId, CONTROL_TOKEN, null);
                String status = JSON.readTree(r.body()).path("run").path("status").asText();
                return r.statusCode() == 200 && !"RUNNING".equals(status);
            }, Duration.ofSeconds(15));

            HttpResponse<String> failLogs = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions/" + failRunId + "/logs", CONTROL_TOKEN, null);
            assertThat(failLogs.statusCode()).isEqualTo(200);
            assertThat(failLogs.body()).doesNotContain("sk-failToken99887766");
        }
    }

    @Test
    void enforcesBoundedSseRingBufferEviction() {
        try (ExecutionEventHub hub = new ExecutionEventHub(
                16,
                Duration.ofSeconds(15),
                new ObjectMapper(),
                new SecretRedactor(),
                Clock.fixed(Instant.parse("2026-12-15T03:05:00Z"), ZoneOffset.UTC))) {

            RunId runId = RunId.generate();
            for (int i = 1; i <= 25; i++) {
                hub.publishExecutionEvent(
                        "alpha",
                        ExecutionEvent.runEvent(
                                ExecutionEventType.RUN_RESUMED,
                                runId,
                                "evt-" + i + " sk-leakRingBuffer123",
                                Instant.parse("2026-12-15T03:05:00Z")));
            }

            assertThat(hub.bufferedEventCount()).isEqualTo(16);
            List<ExecutionEventHub.StoredEvent> replayedFromZero =
                    hub.recentEventsForExecution(runId.value(), 0L, 100);
            assertThat(replayedFromZero).hasSize(16);
            assertThat(replayedFromZero.getFirst().sequence()).isEqualTo(10L);
            assertThat(replayedFromZero.getLast().sequence()).isEqualTo(25L);
            assertThat(replayedFromZero.getLast().event().message()).doesNotContain("sk-leakRingBuffer123");
        }
    }

    private static SseCollector openSseCollector(HttpClient http, String url, String lastEventId)
            throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + CONTROL_TOKEN)
                .header("Accept", "text/event-stream")
                .GET();
        if (lastEventId != null) {
            req.header("Last-Event-ID", lastEventId);
        }
        HttpResponse<InputStream> response = http.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        return new SseCollector(response.body());
    }

    private static void awaitUntil(CheckedBooleanSupplier condition, Duration timeout) throws Exception {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(40);
        }
        throw new AssertionError("Condition not met within " + timeout);
    }

    @FunctionalInterface
    private interface CheckedBooleanSupplier {
        boolean getAsBoolean() throws Exception;
    }

    private record ReceivedSseEvent(String id, String type, String dataJson) {
    }

    private static final class SseCollector implements AutoCloseable {
        private final InputStream stream;
        private final ExecutorService readerExecutor = Executors.newSingleThreadExecutor();
        private final List<ReceivedSseEvent> events = new CopyOnWriteArrayList<>();
        private final Future<?> readerTask;

        SseCollector(InputStream stream) {
            this.stream = stream;
            this.readerTask = readerExecutor.submit(this::readLoop);
        }

        List<ReceivedSseEvent> events() {
            return events;
        }

        private void readLoop() {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String currentId = null;
                String currentType = null;
                StringBuilder currentData = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (currentId != null || currentType != null || !currentData.isEmpty()) {
                            events.add(new ReceivedSseEvent(currentId, currentType, currentData.toString()));
                            currentId = null;
                            currentType = null;
                            currentData.setLength(0);
                        }
                    } else if (line.startsWith("id:")) {
                        currentId = line.substring(3).trim();
                    } else if (line.startsWith("event:")) {
                        currentType = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        if (!currentData.isEmpty()) {
                            currentData.append('\n');
                        }
                        currentData.append(line.substring(5).trim());
                    }
                }
            } catch (Exception ignored) {
                // Expected when test closes stream cleanly.
            }
        }

        @Override
        public void close() {
            try {
                stream.close();
            } catch (Exception ignored) {
            }
            readerTask.cancel(true);
            readerExecutor.shutdownNow();
        }
    }
}
