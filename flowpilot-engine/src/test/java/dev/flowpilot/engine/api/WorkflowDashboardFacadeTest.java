package dev.flowpilot.engine.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.exception.IllegalStateTransitionException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.engine.api.WorkflowDashboardFacade.ApprovalActionResultDto;
import dev.flowpilot.engine.api.WorkflowDashboardFacade.ControlActionResultDto;
import dev.flowpilot.engine.api.WorkflowDashboardFacade.RunDetailDto;
import dev.flowpilot.engine.api.WorkflowDashboardFacade.RunSummaryDto;
import dev.flowpilot.engine.api.WorkflowDashboardFacade.TaskDagDto;
import dev.flowpilot.engine.workflow.ApprovalChannel;
import dev.flowpilot.engine.workflow.ApprovalDecision;
import dev.flowpilot.engine.workflow.ApprovalManager;
import dev.flowpilot.engine.workflow.DefaultWorkflowEngine;
import dev.flowpilot.engine.workflow.WorkflowDefinition;
import dev.flowpilot.engine.workflow.WorkflowEngine;
import dev.flowpilot.engine.workflow.WorkflowResumeRequest;
import dev.flowpilot.engine.workflow.WorkflowRunRequest;
import dev.flowpilot.engine.workflow.WorkflowRunResult;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteAuditEventRepository;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import dev.flowpilot.persistence.state.ExecutionStateManager;
import dev.flowpilot.persistence.state.LeaseAndIdempotencyService;
import dev.flowpilot.workspace.task.TaskGraph;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit and contract verification tests for {@link WorkflowDashboardFacade} and OpenAPI 3.1
 * contract specification (ADR-012, TASK-103).
 */
class WorkflowDashboardFacadeTest {

    private static final Instant T0 = Instant.parse("2026-12-14T21:20:00Z");
    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    @Test
    void readsRedactedImmutableDtosSerializesToJsonAndBuildsTaskDag(@TempDir Path tempDir) throws Exception {
        Path dbFile = tempDir.resolve(".flowpilot").resolve("state.db");
        SqliteConnectionManager cm = new SqliteConnectionManager(dbFile);
        new MigrationRunner(cm).migrate();
        TransactionManager tm = new TransactionManager(cm);

        SecretRedactor redactor = new SecretRedactor();
        SqliteRunRepository runRepo = new SqliteRunRepository(tm);
        SqliteTaskExecutionRepository taskRepo = new SqliteTaskExecutionRepository(tm);
        SqliteAuditEventRepository auditRepo = new SqliteAuditEventRepository(tm, redactor);
        ExecutionStateManager stateManager = new ExecutionStateManager(tm, taskRepo, auditRepo);
        LeaseAndIdempotencyService leaseService = new LeaseAndIdempotencyService(
                tm, runRepo, taskRepo, Clock.fixed(T0, ZoneOffset.UTC));

        RunId runId = new RunId("run-dash-01");
        TaskId t1 = new TaskId("TASK-001");
        TaskId t2 = new TaskId("TASK-002");

        runRepo.save(new RunRepository.RunRecord(
                runId,
                "proj-api",
                "WF-HYBRID-001",
                ExecutionMode.HYBRID,
                "PAUSED",
                Optional.of(t2),
                Optional.of("worker sk-secretOwnerToken123456"),
                Optional.of(T0.plusSeconds(600)),
                T0,
                T0.plusSeconds(10),
                Optional.empty()
        ));

        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t1, "PHASE-01", TaskStatus.COMPLETED, 1, 2, Optional.empty(), T0.plusSeconds(5)));
        TaskExecutionRepository.AttemptRecord a1 =
                leaseService.registerAttemptIdempotently(runId, t1, 1, "mock", "hash-t1");
        taskRepo.completeAttempt(a1.attemptId(), new AgentOutcome.Success("Done", "Done", new TokenUsage(120, 30)),
                T0.plusSeconds(5));

        taskRepo.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, t2, "PHASE-01", TaskStatus.WAITING_FOR_APPROVAL, 0, 2,
                Optional.of("Failed auth Bearer mySecretBearerToken999"), T0.plusSeconds(10)));

        auditRepo.append(AuditEventRepository.AuditEventRecord.of(
                runId, Optional.of(t2), "TEST_EVENT",
                "{\"secret\":\"ghp_auditSecretToken987654321\"}", T0.plusSeconds(10)));

        TaskGraph graph = TaskGraph.of(List.of(
                taskDef(t1, List.of()),
                taskDef(t2, List.of(t1))
        ));

        ApprovalManager approvalManager = new ApprovalManager(
                taskRepo, auditRepo, req -> ApprovalDecision.approve("tester", "ok", T0),
                Clock.fixed(T0, ZoneOffset.UTC));
        StubWorkflowEngine stubEngine = new StubWorkflowEngine(runRepo);
        WorkflowDashboardFacade facade = new WorkflowDashboardFacade(
                runRepo,
                taskRepo,
                auditRepo,
                stubEngine,
                approvalManager,
                ignored -> graph,
                ignored -> Optional.empty(),
                redactor,
                Clock.fixed(T0.plusSeconds(20), ZoneOffset.UTC));

        // 1. listRuns returns immutable, redacted snapshot
        List<RunSummaryDto> runs = facade.listRuns();
        assertThat(runs).hasSize(1);
        RunSummaryDto summary = runs.getFirst();
        assertThat(summary.runId()).isEqualTo("run-dash-01");
        assertThat(summary.completedTasks()).isEqualTo(1);
        assertThat(summary.pausedOrWaitingTasks()).isEqualTo(1);
        assertThat(summary.leaseOwner()).contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("sk-secretOwnerToken123456");
        assertThatThrownBy(() -> runs.add(summary)).isInstanceOf(UnsupportedOperationException.class);

        // 2. getRunDetails exposes redacted errors/audits and serializes cleanly via ObjectMapper
        RunDetailDto details = facade.getRunDetails(runId);
        assertThat(details.totalTokens()).isEqualTo(150L);
        assertThat(details.tasks()).hasSize(2);
        assertThat(details.tasks().get(1).lastError())
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("mySecretBearerToken999");
        assertThat(details.auditEvents().getFirst().payloadJson())
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("ghp_auditSecretToken987654321");
        assertThatThrownBy(() -> details.tasks().clear()).isInstanceOf(UnsupportedOperationException.class);

        String detailsJson = JSON_MAPPER.writeValueAsString(details);
        JsonNode parsedDetails = JSON_MAPPER.readTree(detailsJson);
        assertThat(parsedDetails.path("run").path("runId").asText()).isEqualTo("run-dash-01");
        assertThat(parsedDetails.path("totalTokens").asLong()).isEqualTo(150L);

        // 3. getTaskDag merges TaskGraph dependencies with persisted statuses and serializes cleanly
        TaskDagDto dag = facade.getTaskDag(runId);
        assertThat(dag.topologicalOrder()).containsExactly("TASK-001", "TASK-002");
        assertThat(dag.edges()).containsExactly(new WorkflowDashboardFacade.TaskDagEdgeDto("TASK-001", "TASK-002"));
        assertThat(dag.nodes().get(0).status()).isEqualTo("COMPLETED");
        assertThat(dag.nodes().get(1).status()).isEqualTo("WAITING_FOR_APPROVAL");
        assertThat(dag.nodes().get(1).dependencies()).containsExactly("TASK-001");
        assertThatThrownBy(() -> dag.edges().clear()).isInstanceOf(UnsupportedOperationException.class);

        String dagJson = JSON_MAPPER.writeValueAsString(dag);
        assertThat(JSON_MAPPER.readTree(dagJson).path("topologicalOrder").get(1).asText()).isEqualTo("TASK-002");

        // 4. Control methods: submitApproval (redacted), pause (success & conflict), resume delegation
        ApprovalActionResultDto approved = facade.submitApproval(
                runId, t2, true, "lead-op", "Approved with AIzaFakeGoogleApiKey1234567");
        assertThat(approved.decision()).isEqualTo("PRE_APPROVED");
        assertThat(approved.comment()).contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("AIzaFakeGoogleApiKey1234567");
        assertThat(taskRepo.findApprovalsByRun(runId)).hasSize(1);

        stubEngine.nextPauseResult = true;
        ControlActionResultDto paused = facade.pause(runId);
        assertThat(paused.accepted()).isTrue();
        assertThat(paused.action()).isEqualTo("PAUSE");
        assertThat(JSON_MAPPER.readTree(JSON_MAPPER.writeValueAsString(paused)).path("accepted").asBoolean())
                .isTrue();

        stubEngine.nextPauseResult = false;
        assertThatThrownBy(() -> facade.pause(runId))
                .isInstanceOf(IllegalStateTransitionException.class);

        WorkflowDefinition dummyWf = new dev.flowpilot.engine.workflow.WorkflowParser()
                .parse(Files.exists(Path.of("workflows/hybrid.yaml"))
                        ? Path.of("workflows/hybrid.yaml")
                        : Path.of("../workflows/hybrid.yaml"));
        WorkflowDashboardFacade fullResumeFacade = new WorkflowDashboardFacade(
                runRepo, taskRepo, auditRepo, stubEngine, approvalManager,
                ignored -> graph,
                ignored -> Optional.of(new WorkflowDashboardFacade.ResumeTarget(dummyWf, graph, tempDir)),
                redactor, Clock.fixed(T0.plusSeconds(30), ZoneOffset.UTC));
        ApprovalActionResultDto rejected = facade.submitApproval(
                runId, t2, false, "sec-op", "Hold due to Bearer myTokenSecret12345");
        assertThat(rejected.decision()).isEqualTo("REJECTED");
        assertThat(rejected.comment()).contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("myTokenSecret12345");

        ControlActionResultDto resumed = fullResumeFacade.resume(
                runId, "dash-op", true, false, "Fix applied sk-noteSecretToken123456");
        assertThat(resumed.resultingStatus()).isEqualTo("COMPLETED");
        assertThat(stubEngine.lastResumeRequest.get().forceClaim()).isTrue();
        assertThat(stubEngine.lastResumeRequest.get().remediationNote().orElse(""))
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("sk-noteSecretToken123456");

        // 5. Missing run & unknown task validation
        RunId missingRun = new RunId("run-does-not-exist");
        assertThatThrownBy(() -> facade.getRunDetails(missingRun)).isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> facade.getTaskDag(missingRun)).isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> facade.pause(missingRun)).isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> facade.submitApproval(missingRun, t1, true, "op", "note"))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> facade.submitApproval(runId, new TaskId("TASK-999"), true, "op", "note"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void openApiContractYamlIsValidAndDocumentsAllRequiredOperationsAndSecurity() throws Exception {
        Path direct = Path.of("docs/09-release/dashboard-openapi-contract.yaml");
        Path contractPath = Files.exists(direct)
                ? direct
                : Path.of("../docs/09-release/dashboard-openapi-contract.yaml");
        assertThat(contractPath).exists();

        YAMLMapper yamlMapper = new YAMLMapper();
        JsonNode root = yamlMapper.readTree(Files.readString(contractPath));

        assertThat(root.path("openapi").asText()).isEqualTo("3.1.0");
        assertThat(root.path("info").path("version").asText()).isEqualTo("0.2.0-contract");
        assertThat(root.path("servers").get(0).path("url").asText()).isEqualTo("http://127.0.0.1:8080/api/v1");

        assertThat(root.path("paths").fieldNames()).toIterable().containsExactlyInAnyOrder(
                "/projects",
                "/projects/{projectId}",
                "/projects/{projectId}/settings",
                "/tasks",
                "/tasks/{taskId}",
                "/workflows",
                "/executions",
                "/executions/{executionId}",
                "/executions/{executionId}/dag",
                "/executions/{executionId}/logs",
                "/executions/{executionId}/pause",
                "/executions/{executionId}/resume",
                "/executions/{executionId}/cancel",
                "/approvals",
                "/approvals/{approvalId}/approve",
                "/approvals/{approvalId}/reject",
                "/agents",
                "/events");

        JsonNode bearerAuth = root.path("components").path("securitySchemes").path("bearerAuth");
        assertThat(bearerAuth.path("type").asText()).isEqualTo("http");
        assertThat(bearerAuth.path("scheme").asText()).isEqualTo("bearer");

        JsonNode schemas = root.path("components").path("schemas");
        assertThat(schemas.fieldNames()).toIterable().contains(
                "ProjectSummary",
                "ProjectDetail",
                "UpdateProjectSettingsRequest",
                "TaskSummary",
                "TaskDetail",
                "WorkflowCatalog",
                "RunSummary",
                "RunDetail",
                "TaskDag",
                "ExecutionLogsPage",
                "StartExecutionRequest",
                "ResumeRequest",
                "ControlActionResult",
                "ApprovalQueue",
                "ApprovalDecisionInput",
                "ApprovalActionResult",
                "AgentAdapterStatus",
                "DashboardSseEvent",
                "ErrorResponse");

        // Verify domain enum alignment against OpenAPI schemas
        List<String> expectedTaskStatuses = java.util.Arrays.stream(TaskStatus.values()).map(Enum::name).toList();
        assertThat(schemas.path("TaskStatusEnum").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrderElementsOf(expectedTaskStatuses);

        List<String> expectedModes = java.util.Arrays.stream(ExecutionMode.values()).map(Enum::name).toList();
        assertThat(schemas.path("ExecutionModeEnum").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrderElementsOf(expectedModes);

        List<String> expectedPriorities = java.util.Arrays.stream(Priority.values()).map(Enum::name).toList();
        assertThat(schemas.path("PriorityEnum").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrderElementsOf(expectedPriorities);

        List<String> expectedEventTypes = new java.util.ArrayList<>(
                java.util.Arrays.stream(dev.flowpilot.engine.workflow.ExecutionEventType.values())
                        .map(Enum::name)
                        .toList());
        expectedEventTypes.add("LOG_LINE");
        expectedEventTypes.add("HEARTBEAT");
        assertThat(schemas.path("DashboardSseEvent").path("properties").path("eventType").path("enum"))
                .extracting(JsonNode::asText)
                .containsExactlyInAnyOrderElementsOf(expectedEventTypes);

        // Verify every local JSON Pointer $ref in paths & components resolves cleanly
        assertAllRefsResolve(root, root);
    }

    private static void assertAllRefsResolve(JsonNode root, JsonNode current) {
        if (current.isObject()) {
            JsonNode refNode = current.get("$ref");
            if (refNode != null && refNode.isTextual()) {
                String ref = refNode.asText();
                assertThat(ref).startsWith("#/");
                JsonNode target = root;
                for (String segment : ref.substring(2).split("/")) {
                    target = target.path(segment);
                    assertThat(target.isMissingNode())
                            .withFailMessage("Dangling OpenAPI $ref: %s", ref)
                            .isFalse();
                }
            }
            current.fields().forEachRemaining(entry -> assertAllRefsResolve(root, entry.getValue()));
        } else if (current.isArray()) {
            for (JsonNode item : current) {
                assertAllRefsResolve(root, item);
            }
        }
    }

    private static TaskDefinition taskDef(TaskId id, List<TaskId> deps) {
        return new TaskDefinition(
                id,
                "Task " + id.value(),
                "PHASE-01",
                Priority.HIGH,
                deps,
                ExecutionMode.HYBRID,
                2,
                300,
                "Objective for " + id.value(),
                List.of("out.txt"),
                List.of("Accepted"),
                List.of("java -version"),
                Map.of());
    }

    private static final class StubWorkflowEngine implements WorkflowEngine {

        private final RunRepository runRepository;
        private boolean nextPauseResult = true;
        private final AtomicReference<WorkflowResumeRequest> lastResumeRequest = new AtomicReference<>();

        StubWorkflowEngine(RunRepository runRepository) {
            this.runRepository = runRepository;
        }

        @Override
        public WorkflowRunResult execute(WorkflowRunRequest request) {
            throw new UnsupportedOperationException("Not used in facade test");
        }

        @Override
        public boolean pause(RunId runId) {
            if (!nextPauseResult) {
                return false;
            }
            runRepository.updateStatus(runId, "PAUSED", Optional.empty(), T0.plusSeconds(15), Optional.empty());
            return true;
        }

        @Override
        public boolean stop(RunId runId) {
            return false;
        }

        @Override
        public WorkflowRunResult resume(WorkflowResumeRequest request) {
            lastResumeRequest.set(request);
            return new WorkflowRunResult(
                    request.runId(),
                    "COMPLETED",
                    List.of(),
                    2,
                    0,
                    0,
                    Optional.empty(),
                    Optional.empty(),
                    T0,
                    T0.plusSeconds(30));
        }
    }
}
