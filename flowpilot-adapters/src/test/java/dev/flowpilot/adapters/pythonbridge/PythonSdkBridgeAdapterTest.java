package dev.flowpilot.adapters.pythonbridge;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PythonSdkBridgeAdapterTest {

    private static final Instant T0 = Instant.parse("2026-12-14T19:50:00Z");

    @Test
    void remainsOptionalAndReportsUnhealthyCleanlyWhenPythonOrSdkIsUnavailable(@TempDir Path tempDir) {
        PythonSdkBridgeAdapter missingExeAdapter = new PythonSdkBridgeAdapter(
                List.of("nonexistent-python-xyz-312", "-m", "flowpilot_sdk_bridge.worker"),
                resolveBridgeRoot(),
                false,
                new ObjectMapper(),
                new SecretRedactor(),
                Clock.fixed(T0, ZoneOffset.UTC));

        HealthStatus missingHealth = missingExeAdapter.checkHealth();
        assertThat(missingHealth.healthy()).isFalse();
        assertThat(missingHealth.summary()).contains("Python interpreter unavailable");

        AgentOutcome submitOutcome = missingExeAdapter
                .submit(request(tempDir, "Hello", null), new RecordingListener())
                .awaitCompletion();
        assertThat(submitOutcome).isInstanceOf(AgentOutcome.Failure.class);
        assertThat(((AgentOutcome.Failure) submitOutcome).errorCode()).isEqualTo("BRIDGE_IPC_ERROR");

        // Standard default adapter checks for optional google.antigravity package cleanly
        PythonSdkBridgeAdapter defaultAdapter = new PythonSdkBridgeAdapter();
        HealthStatus defaultHealth = defaultAdapter.checkHealth();
        assertThat(defaultHealth.summary()).isNotBlank();
    }

    @Test
    void streamsTurnsCancelsCleanlyAndHandlesWorkerCrashesWithPythonMockWorker(@TempDir Path tempDir)
            throws Exception {
        Assumptions.assumeTrue(isPythonAvailable(), "Python interpreter not available on PATH");
        Path bridgeRoot = resolveBridgeRoot();
        Path ws = Files.createDirectories(tempDir.resolve("py-ws"));

        PythonSdkBridgeAdapter adapter = new PythonSdkBridgeAdapter(
                List.of("python", "-m", "flowpilot_sdk_bridge.worker", "--mock"),
                bridgeRoot,
                true,
                new ObjectMapper(),
                new SecretRedactor(),
                Clock.fixed(T0, ZoneOffset.UTC));

        assertThat(adapter.checkHealth().healthy()).isTrue();

        // 1. Streaming thought + tool + text deltas and UsageMetadata completion
        RecordingListener listener = new RecordingListener();
        AgentOutcome successOutcome = adapter.submit(
                request(ws, "Build module", "session-save-01"),
                listener).awaitCompletion();

        assertThat(successOutcome).isInstanceOf(AgentOutcome.Success.class);
        AgentOutcome.Success success = (AgentOutcome.Success) successOutcome;
        assertThat(success.rawOutput()).isEqualTo("ECHO:Build module");
        assertThat(success.usage().inputTokens()).isGreaterThan(0);
        assertThat(success.usage().outputTokens()).isGreaterThan(0);
        assertThat(listener.thoughtDeltas).contains("Processing mock SDK turn");
        assertThat(listener.toolCalls).contains("mock_tool:workspace checked");
        assertThat(listener.textDeltas).containsExactly("ECHO:Build module");
        assertThat(listener.completed.get()).isEqualTo(successOutcome);

        // 2. Cancellation interrupts active long-running mock turn cleanly
        ExecutionHandle sleepHandle = adapter.submit(
                request(ws, "__SLEEP__", null), new RecordingListener());
        Thread.sleep(250);
        adapter.cancel(sleepHandle);
        AgentOutcome cancelOutcome = sleepHandle.awaitCompletion();
        assertThat(cancelOutcome).isInstanceOf(AgentOutcome.Cancelled.class);

        // 3. Sudden worker crash / broken pipe reports failure and redacts secrets from stderr
        AgentOutcome crashOutcome = adapter.submit(
                request(ws, "__CRASH__", null), new RecordingListener()).awaitCompletion();
        assertThat(crashOutcome).isInstanceOf(AgentOutcome.Failure.class);
        AgentOutcome.Failure failure = (AgentOutcome.Failure) crashOutcome;
        assertThat(failure.errorCode()).isEqualTo("BRIDGE_WORKER_CRASHED");
        assertThat(failure.message())
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("sk-bridgeCrashSecret123456");

        // 4. Non-mock worker without google-antigravity SDK fails cleanly with SDK_NOT_INSTALLED (no crash)
        if (!isGoogleAntigravityInstalled()) {
            PythonSdkBridgeAdapter liveAdapter = new PythonSdkBridgeAdapter(
                    List.of("python", "-m", "flowpilot_sdk_bridge.worker"),
                    bridgeRoot,
                    false,
                    new ObjectMapper(),
                    new SecretRedactor(),
                    Clock.fixed(T0, ZoneOffset.UTC));
            assertThat(liveAdapter.checkHealth().healthy()).isFalse();
            AgentOutcome missingSdkOutcome = liveAdapter.submit(
                    request(ws, "Check live SDK", null), new RecordingListener()).awaitCompletion();
            assertThat(missingSdkOutcome).isInstanceOf(AgentOutcome.Failure.class);
            assertThat(((AgentOutcome.Failure) missingSdkOutcome).errorCode()).isEqualTo("SDK_NOT_INSTALLED");
        }
    }

    @Test
    void serviceLoaderDiscoversPythonSdkBridgeAdapter() {
        List<AgentAdapter> adapters = ServiceLoader.load(AgentAdapter.class).stream()
                .map(ServiceLoader.Provider::get)
                .toList();
        assertThat(adapters)
                .extracting(AgentAdapter::adapterId)
                .contains(PythonSdkBridgeAdapter.ADAPTER_ID);
    }

    private static Path resolveBridgeRoot() {
        Path direct = Path.of("python-bridge").toAbsolutePath().normalize();
        if (Files.exists(direct, LinkOption.NOFOLLOW_LINKS)) {
            return direct;
        }
        return Path.of("..", "python-bridge").toAbsolutePath().normalize();
    }

    private static boolean isPythonAvailable() {
        try {
            Process p = new ProcessBuilder("python", "--version").start();
            return p.waitFor() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static boolean isGoogleAntigravityInstalled() {
        try {
            Process p = new ProcessBuilder("python", "-c", "import google.antigravity").start();
            return p.waitFor() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static ExecutionRequest request(Path ws, String promptText, String sessionId) {
        try {
            String hex = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(promptText.getBytes(StandardCharsets.UTF_8)));
            RenderedPrompt prompt = new RenderedPrompt(
                    "prompt-063", new TaskId("TASK-063"), 1, promptText, hex, Math.max(1, promptText.length()), T0);
            return new ExecutionRequest(
                    "run-py-63",
                    new TaskId("TASK-063"),
                    "run-py-63:TASK-063:1",
                    prompt,
                    ws,
                    Duration.ofSeconds(15),
                    true,
                    sessionId,
                    null);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static final class RecordingListener implements AgentEventListener {

        final List<String> textDeltas = new CopyOnWriteArrayList<>();
        final List<String> thoughtDeltas = new CopyOnWriteArrayList<>();
        final List<String> toolCalls = new CopyOnWriteArrayList<>();
        final AtomicReference<AgentOutcome> completed = new AtomicReference<>();

        @Override
        public void onTextDelta(String delta) {
            textDeltas.add(delta);
        }

        @Override
        public void onThoughtDelta(String delta) {
            thoughtDeltas.add(delta);
        }

        @Override
        public void onToolCall(String toolName, String summary) {
            toolCalls.add(toolName + ":" + summary);
        }

        @Override
        public void onCompleted(AgentOutcome outcome) {
            completed.set(outcome);
        }
    }
}
