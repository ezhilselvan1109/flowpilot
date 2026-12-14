package dev.flowpilot.domain.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.model.VerificationReport;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SpiContractsTest {

    private static final Instant T0 = Instant.parse("2026-12-14T04:00:00Z");

    @Test
    void adapterCapabilitiesShouldExposeAllConfiguredFlags() {
        AdapterCapabilities caps = new AdapterCapabilities(true, true, false, true, true, false);

        assertThat(caps.supportsStreaming()).isTrue();
        assertThat(caps.supportsCancellation()).isTrue();
        assertThat(caps.supportsSessionResume()).isFalse();
        assertThat(caps.supportsSandbox()).isTrue();
        assertThat(caps.supportsStructuredJson()).isTrue();
        assertThat(caps.experimental()).isFalse();
    }

    @Test
    void healthStatusShouldValidateInputsAndExposeDiagnosticSummary() {
        HealthStatus ok = HealthStatus.healthy("agy binary available");
        HealthStatus down = new HealthStatus(false, "CLI missing", T0);

        assertThat(ok.healthy()).isTrue();
        assertThat(ok.summary()).isEqualTo("agy binary available");
        assertThat(ok.checkedAt()).isNotNull();

        assertThat(down.healthy()).isFalse();
        assertThat(down.summary()).isEqualTo("CLI missing");
        assertThat(down.checkedAt()).isEqualTo(T0);

        assertThatThrownBy(() -> HealthStatus.unhealthy("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new HealthStatus(true, null, T0))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new HealthStatus(true, "ok", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void executionRequestShouldValidateRequiredComponentsAndOptionalFields() {
        TaskId taskId = new TaskId("TASK-013");
        RenderedPrompt prompt = new RenderedPrompt(
                "p-1", taskId, 1, "Implement SPI", "sha256-deadbeef", 120, T0);
        Path root = Path.of("workspace");

        ExecutionRequest valid = new ExecutionRequest(
                "run-1", taskId, "run-1:TASK-013:1", prompt, root,
                Duration.ofMinutes(5), true, null, "gemini-2.5-pro");

        assertThat(valid.runId()).isEqualTo("run-1");
        assertThat(valid.taskId()).isEqualTo(taskId);
        assertThat(valid.optionalSessionId()).isEmpty();
        assertThat(valid.optionalModelOverride()).contains("gemini-2.5-pro");

        assertThatThrownBy(() -> new ExecutionRequest(
                " ", taskId, "k", prompt, root, Duration.ofSeconds(10), true, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExecutionRequest(
                "run-1", null, "k", prompt, root, Duration.ofSeconds(10), true, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ExecutionRequest(
                "run-1", taskId, "k", prompt, root, Duration.ZERO, true, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout");
        assertThatThrownBy(() -> new ExecutionRequest(
                "run-1", taskId, "k", prompt, root, Duration.ofSeconds(-5), true, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void agentAdapterSpiContractShouldWorkEndToEndWithStubImplementation() {
        List<String> events = new ArrayList<>();
        AgentEventListener listener = new AgentEventListener() {
            @Override
            public void onTextDelta(String delta) {
                events.add("text:" + delta);
            }

            @Override
            public void onThoughtDelta(String delta) {
                events.add("thought:" + delta);
            }

            @Override
            public void onToolCall(String toolName, String summary) {
                events.add("tool:" + toolName + ":" + summary);
            }

            @Override
            public void onCompleted(AgentOutcome outcome) {
                events.add("completed:" + outcome.getClass().getSimpleName());
            }
        };

        AgentAdapter stubAdapter = new AgentAdapter() {
            private boolean cancelled;

            @Override
            public String adapterId() {
                return "stub-adapter";
            }

            @Override
            public AdapterCapabilities capabilities() {
                return new AdapterCapabilities(true, true, false, true, false, false);
            }

            @Override
            public HealthStatus checkHealth() {
                return HealthStatus.healthy("Ready");
            }

            @Override
            public ExecutionHandle submit(ExecutionRequest request, AgentEventListener eventListener) {
                eventListener.onThoughtDelta("Planning");
                eventListener.onToolCall("read_file", "TASK-013.md");
                eventListener.onTextDelta("Implemented SPI");
                AgentOutcome outcome = cancelled
                        ? new AgentOutcome.Cancelled("Cancelled")
                        : new AgentOutcome.Success("Complete", "raw", new TokenUsage(10, 20));
                eventListener.onCompleted(outcome);
                return new ExecutionHandle() {
                    @Override
                    public String handleId() {
                        return "handle-1";
                    }

                    @Override
                    public TaskId taskId() {
                        return request.taskId();
                    }

                    @Override
                    public AgentOutcome awaitCompletion() {
                        return outcome;
                    }

                    @Override
                    public boolean isDone() {
                        return true;
                    }
                };
            }

            @Override
            public void cancel(ExecutionHandle handle) {
                cancelled = true;
            }
        };

        TaskId taskId = new TaskId("TASK-013");
        RenderedPrompt prompt = new RenderedPrompt("p-1", taskId, 1, "Prompt", "hash", 10, T0);
        ExecutionRequest request = new ExecutionRequest(
                "run-1", taskId, "run-1:TASK-013:1", prompt, Path.of("."), Duration.ofSeconds(30),
                true, "sess-1", null);

        assertThat(stubAdapter.checkHealth().healthy()).isTrue();
        ExecutionHandle handle = stubAdapter.submit(request, listener);
        assertThat(handle.isDone()).isTrue();
        assertThat(handle.awaitCompletion()).isInstanceOf(AgentOutcome.Success.class);
        assertThat(events).containsExactly(
                "thought:Planning",
                "tool:read_file:TASK-013.md",
                "text:Implemented SPI",
                "completed:Success");
    }

    @Test
    void verifierSpiShouldReuseExistingCheckResultModelCleanly() {
        Verifier fileVerifier = new Verifier() {
            @Override
            public String verifierName() {
                return "expected-files";
            }

            @Override
            public List<CheckResult> verify(TaskDefinition task, Path workspaceRoot) {
                return task.expectedFiles().stream()
                        .map(file -> CheckResult.pass(verifierName() + ":" + file,
                                "Verified inside " + workspaceRoot))
                        .toList();
            }
        };

        TaskDefinition task = new TaskDefinition(
                new TaskId("TASK-013"), "SPI", "PHASE-01", Priority.HIGH, List.of(new TaskId("TASK-012")),
                ExecutionMode.AUTOMATIC, 2, 120, "Create SPI",
                List.of("Verifier.java"), List.of("Compiles"), List.of("mvn test"), Map.of());

        List<CheckResult> checks = fileVerifier.verify(task, Path.of("workspace"));
        VerificationReport report = VerificationReport.fromChecks(task.id(), 1, checks, T0);

        assertThat(report.passed()).isTrue();
        assertThat(report.checks()).hasSize(1);
        assertThat(report.checks().get(0).checkName()).isEqualTo("expected-files:Verifier.java");
    }

    @Test
    void repositorySpiContractsShouldSupportInMemoryImplementationsAndEnforceInvariants() {
        InMemoryRunRepository runRepo = new InMemoryRunRepository();
        InMemoryTaskExecutionRepository taskRepo = new InMemoryTaskExecutionRepository();
        InMemoryAuditEventRepository auditRepo = new InMemoryAuditEventRepository();

        RunId runId = new RunId("run-001");
        TaskId taskId = new TaskId("TASK-013");

        RunRepository.RunRecord run = new RunRepository.RunRecord(
                runId, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.of(taskId), Optional.empty(), Optional.empty(), T0, T0, Optional.empty());
        runRepo.save(run);
        assertThat(runRepo.tryAcquireLease(runId, "pid-1", T0, T0.plusSeconds(60), false)).isTrue();
        assertThat(runRepo.tryAcquireLease(runId, "pid-2", T0.plusSeconds(5), T0.plusSeconds(65), false)).isFalse();
        assertThat(runRepo.findById(runId)).isPresent();
        assertThat(runRepo.findAll()).hasSize(1);

        TaskExecutionRepository.TaskRecord taskRecord = new TaskExecutionRepository.TaskRecord(
                runId, taskId, "PHASE-01", TaskStatus.SUBMITTED, 1, 2, Optional.empty(), T0);
        taskRepo.saveTaskExecution(taskRecord);
        assertThat(taskRepo.findTaskExecution(runId, taskId)).contains(taskRecord);

        TaskExecutionRepository.AttemptRecord attempt = new TaskExecutionRepository.AttemptRecord(
                "att-1", runId, taskId, 1, "run-001:TASK-013:1", "mock",
                "sha256-abc", Optional.of("Prompt..."), Optional.empty(), 0, T0, Optional.empty());
        taskRepo.registerAttempt(attempt);
        assertThatThrownBy(() -> taskRepo.registerAttempt(attempt))
                .isInstanceOf(DuplicateSubmissionException.class);

        taskRepo.completeAttempt("att-1", new AgentOutcome.Success("OK", "done", new TokenUsage(5, 10)),
                T0.plusSeconds(2));
        assertThat(taskRepo.findAttempts(runId, taskId))
                .singleElement()
                .satisfies(updated -> {
                    assertThat(updated.agentStatus()).contains("SUCCESS");
                    assertThat(updated.tokenTotal()).isEqualTo(15);
                });

        VerificationReport report = VerificationReport.fromChecks(
                taskId, 1, List.of(CheckResult.pass("compile", "OK")), T0.plusSeconds(3));
        taskRepo.saveVerificationReport("rep-1", "att-1", report);
        assertThat(taskRepo.findVerificationReports(runId, taskId)).containsExactly(report);

        TaskExecutionRepository.ApprovalRecord approval = new TaskExecutionRepository.ApprovalRecord(
                "app-1", runId, taskId, "AUTO_APPROVED", "policy", Optional.empty(), T0);
        taskRepo.saveApprovalDecision(approval);
        assertThat(taskRepo.findApprovalsByRun(runId)).containsExactly(approval);

        AuditEventRepository.AuditEventRecord event = AuditEventRepository.AuditEventRecord.of(
                runId, Optional.of(taskId), "TASK_SUBMITTED", "{\"attempt\":1}", T0);
        auditRepo.append(event);
        assertThat(auditRepo.findByRunId(runId)).hasSize(1);
        assertThat(auditRepo.findByRunIdAndTaskId(runId, taskId)).hasSize(1);
    }

    private static final class InMemoryRunRepository implements RunRepository {
        private final Map<RunId, RunRecord> runs = new HashMap<>();

        @Override
        public void save(RunRecord run) {
            runs.put(run.runId(), run);
        }

        @Override
        public Optional<RunRecord> findById(RunId runId) {
            return Optional.ofNullable(runs.get(runId));
        }

        @Override
        public Optional<RunRecord> findLatest() {
            return runs.values().stream().findFirst();
        }

        @Override
        public List<RunRecord> findAll() {
            return List.copyOf(runs.values());
        }

        @Override
        public void updateStatus(
                RunId runId,
                String status,
                Optional<TaskId> currentTaskId,
                Instant updatedAt,
                Optional<Instant> completedAt
        ) {
            RunRecord current = runs.get(runId);
            if (current != null) {
                runs.put(runId, new RunRecord(
                        current.runId(), current.projectId(), current.workflowId(),
                        current.executionMode(), status, currentTaskId,
                        current.leaseOwner(), current.leaseExpiresAt(),
                        current.startedAt(), updatedAt, completedAt));
            }
        }

        @Override
        public boolean tryAcquireLease(
                RunId runId,
                String leaseOwner,
                Instant now,
                Instant expiresAt,
                boolean forceClaim
        ) {
            RunRecord current = runs.get(runId);
            if (current == null) {
                return false;
            }
            boolean activeOtherLease = current.leaseOwner().isPresent()
                    && !current.leaseOwner().get().equals(leaseOwner)
                    && current.leaseExpiresAt().map(exp -> exp.isAfter(now)).orElse(false);
            if (activeOtherLease && !forceClaim) {
                return false;
            }
            runs.put(runId, new RunRecord(
                    current.runId(), current.projectId(), current.workflowId(),
                    current.executionMode(), current.status(), current.currentTaskId(),
                    Optional.of(leaseOwner), Optional.of(expiresAt),
                    current.startedAt(), now, current.completedAt()));
            return true;
        }

        @Override
        public void releaseLease(RunId runId, String leaseOwner) {
            RunRecord current = runs.get(runId);
            if (current != null && current.leaseOwner().map(leaseOwner::equals).orElse(false)) {
                runs.put(runId, new RunRecord(
                        current.runId(), current.projectId(), current.workflowId(),
                        current.executionMode(), current.status(), current.currentTaskId(),
                        Optional.empty(), Optional.empty(),
                        current.startedAt(), Instant.now(), current.completedAt()));
            }
        }
    }

    private static final class InMemoryTaskExecutionRepository implements TaskExecutionRepository {
        private final Map<String, TaskRecord> tasks = new HashMap<>();
        private final Map<String, AttemptRecord> attempts = new HashMap<>();
        private final Set<String> idempotencyKeys = new HashSet<>();
        private final List<VerificationReport> reports = new ArrayList<>();
        private final List<ApprovalRecord> approvals = new ArrayList<>();

        @Override
        public void saveTaskExecution(TaskRecord taskExecution) {
            tasks.put(taskExecution.runId().value() + ":" + taskExecution.taskId().value(), taskExecution);
        }

        @Override
        public Optional<TaskRecord> findTaskExecution(RunId runId, TaskId taskId) {
            return Optional.ofNullable(tasks.get(runId.value() + ":" + taskId.value()));
        }

        @Override
        public List<TaskRecord> findTaskExecutionsByRun(RunId runId) {
            return tasks.values().stream()
                    .filter(record -> record.runId().equals(runId))
                    .toList();
        }

        @Override
        public void registerAttempt(AttemptRecord attempt) {
            if (!idempotencyKeys.add(attempt.idempotencyKey())) {
                throw new DuplicateSubmissionException("Duplicate key: " + attempt.idempotencyKey());
            }
            attempts.put(attempt.attemptId(), attempt);
        }

        @Override
        public void completeAttempt(String attemptId, AgentOutcome outcome, Instant finishedAt) {
            AttemptRecord existing = attempts.get(attemptId);
            if (existing != null) {
                String status = switch (outcome) {
                    case AgentOutcome.Success ignored -> "SUCCESS";
                    case AgentOutcome.Failure ignored -> "FAILURE";
                    case AgentOutcome.Cancelled ignored -> "CANCELLED";
                };
                int totalTokens = outcome instanceof AgentOutcome.Success success
                        ? success.usage().totalTokens()
                        : existing.tokenTotal();
                attempts.put(attemptId, new AttemptRecord(
                        existing.attemptId(), existing.runId(), existing.taskId(),
                        existing.attemptNumber(), existing.idempotencyKey(),
                        existing.adapterId(), existing.promptHash(), existing.promptPreview(),
                        Optional.of(status), totalTokens, existing.startedAt(), Optional.of(finishedAt)));
            }
        }

        @Override
        public List<AttemptRecord> findAttempts(RunId runId, TaskId taskId) {
            return attempts.values().stream()
                    .filter(record -> record.runId().equals(runId) && record.taskId().equals(taskId))
                    .toList();
        }

        @Override
        public void saveVerificationReport(String reportId, String attemptId, VerificationReport report) {
            reports.add(report);
        }

        @Override
        public List<VerificationReport> findVerificationReports(RunId runId, TaskId taskId) {
            return reports.stream()
                    .filter(report -> report.taskId().equals(taskId))
                    .toList();
        }

        @Override
        public void saveApprovalDecision(ApprovalRecord approval) {
            approvals.add(approval);
        }

        @Override
        public List<ApprovalRecord> findApprovalsByRun(RunId runId) {
            return approvals.stream()
                    .filter(record -> record.runId().equals(runId))
                    .toList();
        }
    }

    private static final class InMemoryAuditEventRepository implements AuditEventRepository {
        private final List<AuditEventRecord> events = new ArrayList<>();

        @Override
        public void append(AuditEventRecord event) {
            events.add(new AuditEventRecord(
                    Optional.of((long) events.size() + 1),
                    event.runId(),
                    event.taskId(),
                    event.eventType(),
                    event.payloadJson(),
                    event.createdAt()));
        }

        @Override
        public List<AuditEventRecord> findByRunId(RunId runId) {
            return events.stream()
                    .filter(event -> event.runId().equals(runId))
                    .toList();
        }

        @Override
        public List<AuditEventRecord> findByRunIdAndTaskId(RunId runId, TaskId taskId) {
            return events.stream()
                    .filter(event -> event.runId().equals(runId)
                            && event.taskId().map(taskId::equals).orElse(false))
                    .toList();
        }
    }
}
