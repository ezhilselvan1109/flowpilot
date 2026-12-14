package dev.flowpilot.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class DomainModelsTest {

    private static final Instant NOW = Instant.parse("2026-12-14T03:40:00Z");

    @ParameterizedTest
    @ValueSource(strings = {"TASK-000", "TASK-012", "TASK-999", "TASK-1000", "TASK-9999"})
    void validTaskIdShouldConstructAndPreserveValue(String rawId) {
        TaskId taskId = new TaskId(rawId);

        assertThat(taskId.value()).isEqualTo(rawId);
        assertThat(taskId).isEqualTo(new TaskId(rawId));
        assertThat(taskId.hashCode()).isEqualTo(new TaskId(rawId).hashCode());
        assertThat(taskId.toString()).contains(rawId);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "TASK-1", "TASK-12", "TASK-12345", "task-012", "BUG-012", "TASK_012"})
    void invalidTaskIdShouldThrowIllegalArgumentException(String rawId) {
        assertThatThrownBy(() -> new TaskId(rawId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid TaskId");
    }

    @ParameterizedTest
    @ValueSource(strings = {"r1", "run-001", "RUN-20261214.01", "550e8400-e29b-41d4-a716-446655440000"})
    void validRunIdShouldConstructAndSupportUuidGeneration(String rawId) {
        RunId runId = new RunId(rawId);
        RunId generated = RunId.generate();

        assertThat(runId.value()).isEqualTo(rawId);
        assertThat(generated.value()).isNotBlank();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "run 1", "run:1", "../escape", "dir/run", "dir\\run", "-bad", ".hidden"})
    void invalidRunIdShouldThrowIllegalArgumentException(String rawId) {
        assertThatThrownBy(() -> new RunId(rawId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid RunId");
    }

    @Test
    void taskStatusAndEnumsShouldMatchExpectedLifecycleContract() {
        assertThat(ExecutionMode.values())
                .containsExactly(ExecutionMode.MANUAL, ExecutionMode.AUTOMATIC, ExecutionMode.HYBRID);
        assertThat(Priority.values())
                .containsExactly(Priority.LOW, Priority.MEDIUM, Priority.HIGH, Priority.CRITICAL);
        assertThat(TaskStatus.values()).hasSize(13);
        assertThat(TaskStatus.COMPLETED.isTerminal()).isTrue();
        assertThat(TaskStatus.STOPPED.isTerminal()).isTrue();
        assertThat(TaskStatus.SKIPPED.isTerminal()).isTrue();
        assertThat(TaskStatus.RUNNING.isTerminal()).isFalse();
        assertThat(TaskStatus.VERIFYING.isTerminal()).isFalse();
    }

    @Test
    void taskDefinitionShouldDefensivelyCopyCollectionsAndEnforceImmutability() {
        List<TaskId> deps = new ArrayList<>(List.of(new TaskId("TASK-011")));
        List<String> expectedFiles = new ArrayList<>(List.of("pom.xml"));
        List<String> criteria = new ArrayList<>(List.of("Unit tests pass"));
        List<String> commands = new ArrayList<>(List.of("mvn -pl flowpilot-domain test"));
        Map<String, String> metadata = new HashMap<>();
        metadata.put("owner", "architect");

        TaskDefinition definition = new TaskDefinition(
                new TaskId("TASK-012"),
                "Core Domain Models",
                "PHASE-01",
                Priority.HIGH,
                deps,
                ExecutionMode.AUTOMATIC,
                2,
                300,
                "Implement immutable domain types",
                expectedFiles,
                criteria,
                commands,
                metadata
        );

        deps.add(new TaskId("TASK-099"));
        expectedFiles.add("extra.txt");
        criteria.add("extra");
        commands.add("echo extra");
        metadata.put("owner", "mutated");

        assertThat(definition.dependencies()).containsExactly(new TaskId("TASK-011"));
        assertThat(definition.expectedFiles()).containsExactly("pom.xml");
        assertThat(definition.acceptanceCriteria()).containsExactly("Unit tests pass");
        assertThat(definition.verificationCommands()).containsExactly("mvn -pl flowpilot-domain test");
        assertThat(definition.metadata()).containsEntry("owner", "architect");

        assertThatThrownBy(() -> definition.dependencies().add(new TaskId("TASK-013")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.expectedFiles().add("other.java"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> definition.metadata().put("k", "v"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void taskDefinitionShouldRejectNegativeMaxRetriesInvalidTimeoutsSelfDependenciesAndNulls() {
        TaskId id = new TaskId("TASK-012");

        assertThatThrownBy(() -> new TaskDefinition(
                id, "Title", "PHASE-01", Priority.HIGH, List.of(), ExecutionMode.AUTOMATIC,
                -1, 300, "Objective", List.of(), List.of(), List.of(), Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxRetries");

        assertThatThrownBy(() -> new TaskDefinition(
                id, "Title", "PHASE-01", Priority.HIGH, List.of(), ExecutionMode.AUTOMATIC,
                0, 0, "Objective", List.of(), List.of(), List.of(), Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeoutSeconds");

        assertThatThrownBy(() -> new TaskDefinition(
                id, "Title", "PHASE-01", Priority.HIGH, List.of(id), ExecutionMode.AUTOMATIC,
                0, 60, "Objective", List.of(), List.of(), List.of(), Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("depend on itself");

        assertThatThrownBy(() -> new TaskDefinition(
                null, "Title", "PHASE-01", Priority.HIGH, List.of(), ExecutionMode.AUTOMATIC,
                1, 60, "Objective", List.of(), List.of(), List.of(), Map.of()
        )).isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> new TaskDefinition(
                id, " ", "PHASE-01", Priority.HIGH, List.of(), ExecutionMode.AUTOMATIC,
                1, 60, "Objective", List.of(), List.of(), List.of(), Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("title");

        assertThatThrownBy(() -> new TaskDefinition(
                id, "Title", "PHASE-01", Priority.HIGH, List.of(), ExecutionMode.AUTOMATIC,
                1, 60, "Objective", List.of(" "), List.of(), List.of(), Map.of()
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expectedFiles[0]");
    }

    @Test
    void renderedPromptShouldValidateFieldsAndRejectInvalidValues() {
        TaskId taskId = new TaskId("TASK-012");
        RenderedPrompt prompt = new RenderedPrompt(
                "prompt-1",
                taskId,
                1,
                "Implement domain records",
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                42,
                NOW
        );

        assertThat(prompt.taskId()).isEqualTo(taskId);
        assertThat(prompt.attemptNumber()).isEqualTo(1);
        assertThat(prompt.estimatedTokens()).isEqualTo(42);

        assertThatThrownBy(() -> new RenderedPrompt(
                "prompt-1", taskId, 0, "content", "hash", 10, NOW
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new RenderedPrompt(
                "prompt-1", taskId, 1, "content", "hash", -1, NOW
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new RenderedPrompt(
                "prompt-1", taskId, 1, "content", "hash", 10, null
        )).isInstanceOf(NullPointerException.class);
    }

    @Test
    void agentOutcomeSealedHierarchyShouldSupportExhaustivePatternMatchingAndValidateInputs() {
        assertThat(AgentOutcome.class.isSealed()).isTrue();
        assertThat(AgentOutcome.class.getPermittedSubclasses())
                .containsExactlyInAnyOrder(
                        AgentOutcome.Success.class,
                        AgentOutcome.Failure.class,
                        AgentOutcome.Cancelled.class
                );

        TokenUsage usage = new TokenUsage(120, 80);
        assertThat(usage.totalTokens()).isEqualTo(200);
        assertThat(TokenUsage.zero()).isEqualTo(new TokenUsage(0, 0, 0));

        List<AgentOutcome> outcomes = List.of(
                new AgentOutcome.Success("Done", "raw output", usage),
                new AgentOutcome.Failure("TIMEOUT", "Agent timed out", true),
                new AgentOutcome.Cancelled("User stopped run")
        );

        List<String> formatted = outcomes.stream()
                .map(outcome -> switch (outcome) {
                    case AgentOutcome.Success s -> "OK:" + s.usage().totalTokens();
                    case AgentOutcome.Failure f -> "FAIL:" + f.errorCode() + ":" + f.retryable();
                    case AgentOutcome.Cancelled c -> "CANCEL:" + c.reason();
                })
                .toList();

        assertThat(formatted).containsExactly("OK:200", "FAIL:TIMEOUT:true", "CANCEL:User stopped run");

        assertThatThrownBy(() -> new TokenUsage(-1, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentOutcome.Success(" ", "raw", TokenUsage.zero()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentOutcome.Success("Done", "raw", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AgentOutcome.Failure("", "msg", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentOutcome.Cancelled(" "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void verificationReportShouldEnforceConsistencyAndImmutability() {
        TaskId taskId = new TaskId("TASK-012");
        CheckResult passCheck = CheckResult.pass("compile", "Compilation succeeded");
        CheckResult failCheck = CheckResult.fail("tests", "1 test failed");

        List<CheckResult> mutableChecks = new ArrayList<>(List.of(passCheck, failCheck));
        VerificationReport failedReport = VerificationReport.fromChecks(taskId, 1, mutableChecks, NOW);
        mutableChecks.clear();

        assertThat(failedReport.passed()).isFalse();
        assertThat(failedReport.checks()).containsExactly(passCheck, failCheck);
        assertThatThrownBy(() -> failedReport.checks().add(passCheck))
                .isInstanceOf(UnsupportedOperationException.class);

        VerificationReport passedReport = VerificationReport.fromChecks(
                taskId, 2, List.of(passCheck), NOW);
        assertThat(passedReport.passed()).isTrue();

        VerificationReport emptyReport = VerificationReport.fromChecks(
                taskId, 1, List.of(), NOW);
        assertThat(emptyReport.passed()).isFalse();

        assertThatThrownBy(() -> new VerificationReport(
                taskId, 1, true, List.of(passCheck, failCheck), NOW
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("checks failed");

        assertThatThrownBy(() -> new VerificationReport(
                taskId, 0, true, List.of(passCheck), NOW
        )).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new CheckResult("check", true, "ok", -5L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
