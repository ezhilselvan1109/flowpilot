package dev.flowpilot.adapters.mock;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MockAgentAdapterTest {

    private static final Instant T0 = Instant.parse("2026-12-14T15:00:00Z");

    @Test
    void streamsEventsAndReturnsScriptedSuccessAndFailureOutcomes(@TempDir Path tempDir) {
        MockAgentAdapter adapter = new MockAgentAdapter()
                .scriptTask(new TaskId("TASK-001"), MockAgentAdapter.ScriptedBehavior.success("Implemented module"))
                .scriptTask(new TaskId("TASK-002"), MockAgentAdapter.ScriptedBehavior.failure("BUILD_ERR", "Compile failed", true));

        assertThat(adapter.checkHealth().healthy()).isTrue();
        assertThat(adapter.capabilities().supportsStreaming()).isTrue();

        RecordingListener l1 = new RecordingListener();
        ExecutionHandle h1 = adapter.submit(request("TASK-001", tempDir, Duration.ofSeconds(5)), l1);
        AgentOutcome o1 = h1.awaitCompletion();

        assertThat(o1).isInstanceOf(AgentOutcome.Success.class);
        assertThat(h1.isDone()).isTrue();
        assertThat(l1.events).containsExactly(
                "thought:Analyzing task requirements",
                "text:Implemented module",
                "completed:Success");

        RecordingListener l2 = new RecordingListener();
        AgentOutcome o2 = adapter.submit(request("TASK-002", tempDir, Duration.ofSeconds(5)), l2).awaitCompletion();
        assertThat(o2).isInstanceOf(AgentOutcome.Failure.class)
                .satisfies(f -> {
                    AgentOutcome.Failure failure = (AgentOutcome.Failure) f;
                    assertThat(failure.errorCode()).isEqualTo("BUILD_ERR");
                    assertThat(failure.retryable()).isTrue();
                });
        assertThat(l2.events).containsExactly("text:Error: Compile failed", "completed:Failure");
    }

    @Test
    void supportsWorkspaceFileGenerationAndRejectsPathEscape(@TempDir Path tempDir) throws Exception {
        TaskId genTask = new TaskId("TASK-010");
        TaskId escapeTask = new TaskId("TASK-011");

        MockAgentAdapter adapter = new MockAgentAdapter()
                .scriptTask(genTask, MockAgentAdapter.ScriptedBehavior.generateFiles(
                        "Generated files",
                        Map.of("src/generated/Hello.txt", "UTF-8 hello \u2713")))
                .scriptTask(escapeTask, MockAgentAdapter.ScriptedBehavior.generateFiles(
                        "Should fail escape",
                        Map.of("../outside.txt", "blocked")));

        RecordingListener genListener = new RecordingListener();
        AgentOutcome okOutcome = adapter.submit(request("TASK-010", tempDir, Duration.ofSeconds(5)), genListener)
                .awaitCompletion();

        assertThat(okOutcome).isInstanceOf(AgentOutcome.Success.class);
        assertThat(Files.readString(tempDir.resolve("src/generated/Hello.txt"), StandardCharsets.UTF_8))
                .isEqualTo("UTF-8 hello \u2713");
        assertThat(genListener.events).contains("tool:write_file:src/generated/Hello.txt");

        RecordingListener escapeListener = new RecordingListener();
        AgentOutcome failOutcome = adapter.submit(request("TASK-011", tempDir, Duration.ofSeconds(5)), escapeListener)
                .awaitCompletion();

        assertThat(failOutcome).isInstanceOf(AgentOutcome.Failure.class)
                .satisfies(f -> assertThat(((AgentOutcome.Failure) f).errorCode()).isEqualTo("WORKSPACE_ESCAPE"));
        assertThat(Files.exists(tempDir.resolve("../outside.txt").normalize())).isFalse();
    }

    @Test
    void respectsRequestTimeoutAndCooperativeCancellation(@TempDir Path tempDir) {
        TaskId timeoutTask = new TaskId("TASK-020");
        TaskId cancelTask = new TaskId("TASK-021");

        MockAgentAdapter adapter = new MockAgentAdapter()
                .scriptTask(timeoutTask, MockAgentAdapter.ScriptedBehavior.timeout())
                .scriptTask(cancelTask, MockAgentAdapter.ScriptedBehavior.awaitCancel());

        RecordingListener timeoutListener = new RecordingListener();
        ExecutionHandle timeoutHandle = adapter.submit(
                request("TASK-020", tempDir, Duration.ofMillis(35)), timeoutListener);
        AgentOutcome timeoutOutcome = timeoutHandle.awaitCompletion();

        assertThat(timeoutOutcome).isInstanceOf(AgentOutcome.Failure.class)
                .satisfies(f -> {
                    AgentOutcome.Failure failure = (AgentOutcome.Failure) f;
                    assertThat(failure.errorCode()).isEqualTo("TIMEOUT");
                    assertThat(failure.retryable()).isTrue();
                });

        RecordingListener cancelListener = new RecordingListener();
        ExecutionHandle cancelHandle = adapter.submit(
                request("TASK-021", tempDir, Duration.ofSeconds(10)), cancelListener);
        assertThat(cancelHandle.isDone()).isFalse();

        adapter.cancel(cancelHandle);
        AgentOutcome cancelOutcome = cancelHandle.awaitCompletion();
        assertThat(cancelOutcome).isInstanceOf(AgentOutcome.Cancelled.class);
        assertThat(cancelListener.events).contains("completed:Cancelled");
    }

    private static ExecutionRequest request(String taskIdRaw, Path workspaceRoot, Duration timeout) {
        TaskId taskId = new TaskId(taskIdRaw);
        RenderedPrompt prompt = new RenderedPrompt(
                "prompt-" + taskIdRaw, taskId, 1, "Execute " + taskIdRaw, "a".repeat(64), 10, T0);
        return new ExecutionRequest(
                "run-mock-test",
                taskId,
                "run-mock-test:" + taskIdRaw + ":1",
                prompt,
                workspaceRoot,
                timeout,
                true,
                null,
                null
        );
    }

    private static final class RecordingListener implements AgentEventListener {
        final List<String> events = new CopyOnWriteArrayList<>();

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
    }
}
