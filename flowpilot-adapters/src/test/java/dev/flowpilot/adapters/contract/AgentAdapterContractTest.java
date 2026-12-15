package dev.flowpilot.adapters.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.adapters.antigravity.cli.AntigravityCliAdapter;
import dev.flowpilot.adapters.antigravity.cli.StreamJsonParser;
import dev.flowpilot.adapters.antigravity.ide.AntigravityIdeUiAdapter;
import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.adapters.pythonbridge.PythonSdkBridgeAdapter;
import dev.flowpilot.domain.exception.AdapterUnavailableException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import dev.flowpilot.engine.router.CapabilityRequirements;
import dev.flowpilot.engine.router.DefaultAgentRouter;
import dev.flowpilot.engine.router.RoutingPolicy;
import java.io.IOException;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reusable {@link AgentAdapter} behavioral compliance contract suite verifying uniform health checks,
 * capability metadata, streaming event ordering, failure/secret redaction, deterministic timeouts,
 * latch-synchronized cancellation, and experimental adapter isolation completely offline (TASK-091, NFR-004).
 */
class AgentAdapterContractTest {

    private static final Instant T0 = Instant.parse("2026-12-14T20:25:00Z");

    /**
     * Reusable abstract contract base class verifiable against any non-experimental {@link AgentAdapter}.
     */
    abstract static class AbstractAgentAdapterContract {

        protected abstract String expectedAdapterId();

        protected abstract AgentAdapter createHealthyAdapter(Path tempDir) throws Exception;

        protected abstract AgentAdapter createUnavailableAdapter(Path tempDir) throws Exception;

        protected abstract String successPromptText();

        protected abstract AgentAdapter createFailingWithSecretAdapter(Path tempDir, String secretToken)
                throws Exception;

        protected abstract String failurePromptText();

        protected abstract AgentAdapter createTimeoutAdapter(Path tempDir) throws Exception;

        protected abstract String timeoutPromptText();

        protected abstract AgentAdapter createCancellableAdapter(Path tempDir) throws Exception;

        protected abstract String cancellablePromptText();

        @Test
        void healthCheckReportsValidHealthyAndUnavailableStatesWithoutThrowing(@TempDir Path tempDir)
                throws Exception {
            AgentAdapter healthyAdapter = createHealthyAdapter(tempDir);
            assertThat(healthyAdapter.adapterId()).isEqualTo(expectedAdapterId());

            HealthStatus healthy = healthyAdapter.checkHealth();
            assertThat(healthy).isNotNull();
            assertThat(healthy.healthy()).isTrue();
            assertThat(healthy.summary()).isNotBlank();
            assertThat(healthy.checkedAt()).isNotNull();

            AgentAdapter unavailableAdapter = createUnavailableAdapter(tempDir);
            assertThat(unavailableAdapter.adapterId()).isEqualTo(expectedAdapterId());

            HealthStatus unhealthy = unavailableAdapter.checkHealth();
            assertThat(unhealthy).isNotNull();
            assertThat(unhealthy.healthy()).isFalse();
            assertThat(unhealthy.summary()).isNotBlank();
            assertThat(unhealthy.checkedAt()).isNotNull();

            Path ws = Files.createDirectories(tempDir.resolve("unhealthy-ws"));
            RecordingListener listener = new RecordingListener();
            ExecutionHandle handle = unavailableAdapter.submit(
                    newRequest(ws, "TASK-091", "Check unavailable", Duration.ofSeconds(5)), listener);
            AgentOutcome outcome = handle.awaitCompletion();
            assertThat(handle.isDone()).isTrue();
            assertThat(outcome).isInstanceOf(AgentOutcome.Failure.class);
            assertThat(listener.completedCount.get()).isEqualTo(1);
            assertThat(listener.completedOutcome.get()).isEqualTo(outcome);
        }

        @Test
        void capabilitiesFollowSpiContractAndIntegrateWithAgentRouter(@TempDir Path tempDir) throws Exception {
            AgentAdapter adapter = createHealthyAdapter(tempDir);
            AdapterCapabilities caps = adapter.capabilities();
            assertThat(caps).isNotNull();
            assertThat(caps.experimental()).isFalse();

            DefaultAgentRouter router = new DefaultAgentRouter(List.of(adapter));
            RoutingPolicy policy = new RoutingPolicy(expectedAdapterId(), List.of(), false);
            CapabilityRequirements satisfied = new CapabilityRequirements(
                    caps.supportsStreaming(),
                    caps.supportsCancellation(),
                    caps.supportsSessionResume(),
                    caps.supportsSandbox(),
                    caps.supportsStructuredJson());

            AgentAdapter selected = router.selectAdapter(policy, satisfied);
            assertThat(selected).isSameAs(adapter);

            if (!caps.supportsStructuredJson()) {
                assertThatThrownBy(() -> router.selectAdapter(
                        policy, new CapabilityRequirements(false, false, false, false, true)))
                        .isInstanceOf(AdapterUnavailableException.class);
            }
        }

        @Test
        void streamsValidEventsBeforeTerminalCompletionAndMatchesHandleOutcome(@TempDir Path tempDir)
                throws Exception {
            AgentAdapter adapter = createHealthyAdapter(tempDir);
            Path ws = Files.createDirectories(tempDir.resolve("stream-ws"));
            RecordingListener listener = new RecordingListener();

            ExecutionHandle handle = adapter.submit(
                    newRequest(ws, "TASK-091", successPromptText(), Duration.ofSeconds(15)),
                    listener);
            AgentOutcome outcome = handle.awaitCompletion();

            assertThat(handle.isDone()).isTrue();
            assertThat(outcome).isInstanceOf(AgentOutcome.Success.class);
            AgentOutcome.Success success = (AgentOutcome.Success) outcome;
            assertThat(success.summary()).isNotBlank();
            assertThat(success.rawOutput()).isNotBlank();
            assertThat(success.usage()).isNotNull();

            assertThat(listener.completedCount.get()).isEqualTo(1);
            assertThat(listener.completedOutcome.get()).isEqualTo(outcome);
            assertThat(listener.events).isNotEmpty();
            assertThat(listener.events.getLast()).isEqualTo("completed");
            assertThat(listener.events.stream().filter(e -> !e.equals("completed")).toList())
                    .as("Streaming adapters must emit at least one delta/tool event before completed")
                    .isNotEmpty();
        }

        @Test
        void reportsFailuresCleanlyWithoutExposingSensitiveTokens(@TempDir Path tempDir) throws Exception {
            String secretToken = "sk-contractSecretToken987654";
            AgentAdapter adapter = createFailingWithSecretAdapter(tempDir, secretToken);
            Path ws = Files.createDirectories(tempDir.resolve("error-ws"));
            RecordingListener listener = new RecordingListener();

            ExecutionHandle handle = adapter.submit(
                    newRequest(ws, "TASK-091", failurePromptText(), Duration.ofSeconds(15)),
                    listener);
            AgentOutcome outcome = handle.awaitCompletion();

            assertThat(handle.isDone()).isTrue();
            assertThat(outcome).isInstanceOf(AgentOutcome.Failure.class);
            AgentOutcome.Failure failure = (AgentOutcome.Failure) outcome;
            assertThat(failure.errorCode()).isNotBlank();
            assertThat(failure.message()).isNotBlank();
            assertThat(failure.message()).doesNotContain(secretToken);
            assertThat(listener.completedCount.get()).isEqualTo(1);
            assertThat(listener.completedOutcome.get()).isEqualTo(outcome);
        }

        @Test
        void enforcesRequestTimeoutDeterministically(@TempDir Path tempDir) throws Exception {
            AgentAdapter adapter = createTimeoutAdapter(tempDir);
            Path ws = Files.createDirectories(tempDir.resolve("timeout-ws"));
            RecordingListener listener = new RecordingListener();

            ExecutionHandle handle = adapter.submit(
                    newRequest(ws, "TASK-091", timeoutPromptText(), Duration.ofMillis(350)),
                    listener);
            AgentOutcome outcome = handle.awaitCompletion();

            assertThat(handle.isDone()).isTrue();
            assertThat(outcome).isInstanceOf(AgentOutcome.Failure.class);
            AgentOutcome.Failure failure = (AgentOutcome.Failure) outcome;
            assertThat(failure.errorCode()).endsWith("TIMEOUT");
            assertThat(failure.retryable()).isTrue();
            assertThat(listener.completedCount.get()).isEqualTo(1);
            assertThat(listener.completedOutcome.get()).isEqualTo(outcome);
        }

        @Test
        void propagatesCancellationDeterministicallyViaLatchWithoutLeakingBackgroundWork(@TempDir Path tempDir)
                throws Exception {
            AgentAdapter adapter = createCancellableAdapter(tempDir);
            Path ws = Files.createDirectories(tempDir.resolve("cancel-ws"));
            CountDownLatch startedLatch = new CountDownLatch(1);
            RecordingListener listener = new RecordingListener(startedLatch);

            ExecutionHandle handle = adapter.submit(
                    newRequest(ws, "TASK-091", cancellablePromptText(), Duration.ofSeconds(30)),
                    listener);

            assertThat(startedLatch.await(15, TimeUnit.SECONDS))
                    .as("Adapter must emit initial progress event deterministically before cancellation")
                    .isTrue();

            adapter.cancel(handle);
            // Calling cancel repeatedly or with null must remain safe and idempotent.
            adapter.cancel(handle);
            adapter.cancel(null);

            AgentOutcome outcome = handle.awaitCompletion();
            assertThat(handle.isDone()).isTrue();
            assertThat(outcome).isInstanceOf(AgentOutcome.Cancelled.class);
            assertThat(listener.completedCount.get()).isEqualTo(1);
            assertThat(listener.completedOutcome.get()).isEqualTo(outcome);
        }
    }

    @Nested
    class MockAgentAdapterContract extends AbstractAgentAdapterContract {

        @Override
        protected String expectedAdapterId() {
            return "mock";
        }

        @Override
        protected AgentAdapter createHealthyAdapter(Path tempDir) {
            return new MockAgentAdapter()
                    .scriptTask(new TaskId("TASK-091"), MockAgentAdapter.ScriptedBehavior.success("MOCK_OK"));
        }

        @Override
        protected AgentAdapter createUnavailableAdapter(Path tempDir) {
            return new MockAgentAdapter(
                    "mock",
                    new AdapterCapabilities(true, true, true, true, true, false),
                    HealthStatus.unhealthy("Mock maintenance mode"))
                    .withDefaultBehavior(MockAgentAdapter.ScriptedBehavior.failure(
                            "ADAPTER_UNAVAILABLE", "Mock adapter marked unhealthy", true));
        }

        @Override
        protected String successPromptText() {
            return "Run mock turn";
        }

        @Override
        protected AgentAdapter createFailingWithSecretAdapter(Path tempDir, String secretToken) {
            SecretRedactor redactor = new SecretRedactor();
            String redactedMsg = redactor.redact("Simulated failure with token " + secretToken);
            return new MockAgentAdapter()
                    .scriptTask(new TaskId("TASK-091"),
                            MockAgentAdapter.ScriptedBehavior.failure("MOCK_FAILED", redactedMsg, true));
        }

        @Override
        protected String failurePromptText() {
            return "Fail mock turn";
        }

        @Override
        protected AgentAdapter createTimeoutAdapter(Path tempDir) {
            return new MockAgentAdapter()
                    .scriptTask(new TaskId("TASK-091"), MockAgentAdapter.ScriptedBehavior.timeout());
        }

        @Override
        protected String timeoutPromptText() {
            return "Timeout mock turn";
        }

        @Override
        protected AgentAdapter createCancellableAdapter(Path tempDir) {
            return new MockAgentAdapter()
                    .scriptTask(new TaskId("TASK-091"), MockAgentAdapter.ScriptedBehavior.awaitCancel());
        }

        @Override
        protected String cancellablePromptText() {
            return "Cancel mock turn";
        }
    }

    @Nested
    class AntigravityCliAdapterContract extends AbstractAgentAdapterContract {

        @Override
        protected String expectedAdapterId() {
            return AntigravityCliAdapter.ADAPTER_ID;
        }

        @Override
        protected AgentAdapter createHealthyAdapter(Path tempDir) throws Exception {
            Path classesDir = ensureFakeCliCompiled(tempDir);
            return new AntigravityCliAdapter(
                    fakeCliCommand(classesDir, "STREAM_SUCCESS", ""),
                    new StreamJsonParser(),
                    new SecretRedactor(),
                    AntigravityCliAdapter.DEFAULT_MAX_INLINE_PROMPT_CHARS,
                    Clock.fixed(T0, ZoneOffset.UTC));
        }

        @Override
        protected AgentAdapter createUnavailableAdapter(Path tempDir) {
            return new AntigravityCliAdapter(
                    List.of("nonexistent-agy-contract-cli-xyz"),
                    new StreamJsonParser(),
                    new SecretRedactor(),
                    AntigravityCliAdapter.DEFAULT_MAX_INLINE_PROMPT_CHARS,
                    Clock.fixed(T0, ZoneOffset.UTC));
        }

        @Override
        protected String successPromptText() {
            return "Reply PONG";
        }

        @Override
        protected AgentAdapter createFailingWithSecretAdapter(Path tempDir, String secretToken) throws Exception {
            Path classesDir = ensureFakeCliCompiled(tempDir);
            return new AntigravityCliAdapter(
                    fakeCliCommand(classesDir, "ERROR_SECRET", secretToken),
                    new StreamJsonParser(),
                    new SecretRedactor(),
                    AntigravityCliAdapter.DEFAULT_MAX_INLINE_PROMPT_CHARS,
                    Clock.fixed(T0, ZoneOffset.UTC));
        }

        @Override
        protected String failurePromptText() {
            return "Fail CLI turn";
        }

        @Override
        protected AgentAdapter createTimeoutAdapter(Path tempDir) throws Exception {
            Path classesDir = ensureFakeCliCompiled(tempDir);
            return new AntigravityCliAdapter(
                    fakeCliCommand(classesDir, "SLEEP_FOREVER", ""),
                    new StreamJsonParser(),
                    new SecretRedactor(),
                    AntigravityCliAdapter.DEFAULT_MAX_INLINE_PROMPT_CHARS,
                    Clock.fixed(T0, ZoneOffset.UTC));
        }

        @Override
        protected String timeoutPromptText() {
            return "Timeout CLI turn";
        }

        @Override
        protected AgentAdapter createCancellableAdapter(Path tempDir) throws Exception {
            return createTimeoutAdapter(tempDir);
        }

        @Override
        protected String cancellablePromptText() {
            return "Cancel CLI turn";
        }

        @Test
        void isolatesThrowingStreamingCallbacksWithoutBreakingOutcome(@TempDir Path tempDir) throws Exception {
            AgentAdapter adapter = createHealthyAdapter(tempDir);
            Path ws = Files.createDirectories(tempDir.resolve("cli-callback-err-ws"));
            AtomicBoolean completedCalled = new AtomicBoolean(false);
            AgentEventListener hostileListener = new AgentEventListener() {
                @Override
                public void onTextDelta(String delta) {
                    throw new IllegalStateException("Hostile text callback error");
                }

                @Override
                public void onThoughtDelta(String delta) {
                    throw new IllegalStateException("Hostile thought callback error");
                }

                @Override
                public void onToolCall(String toolName, String summary) {
                    throw new IllegalStateException("Hostile tool callback error");
                }

                @Override
                public void onCompleted(AgentOutcome outcome) {
                    completedCalled.set(true);
                    throw new IllegalStateException("Hostile completion callback error");
                }
            };

            AgentOutcome outcome = adapter.submit(
                    newRequest(ws, "TASK-091", successPromptText(), Duration.ofSeconds(10)),
                    hostileListener).awaitCompletion();
            assertThat(completedCalled.get()).isTrue();
            assertThat(outcome).isInstanceOf(AgentOutcome.Success.class);
        }
    }

    @Nested
    class PythonSdkBridgeAdapterContract extends AbstractAgentAdapterContract {

        @Override
        protected String expectedAdapterId() {
            return PythonSdkBridgeAdapter.ADAPTER_ID;
        }

        @Override
        protected AgentAdapter createHealthyAdapter(Path tempDir) {
            Assumptions.assumeTrue(isPythonAvailable(), "Python interpreter not available");
            return new PythonSdkBridgeAdapter(
                    List.of("python", "-m", "flowpilot_sdk_bridge.worker", "--mock"),
                    resolveBridgeRoot(),
                    true,
                    new ObjectMapper(),
                    new SecretRedactor(),
                    Clock.fixed(T0, ZoneOffset.UTC));
        }

        @Override
        protected AgentAdapter createUnavailableAdapter(Path tempDir) {
            return new PythonSdkBridgeAdapter(
                    List.of("nonexistent-python-contract-xyz", "-m", "flowpilot_sdk_bridge.worker"),
                    resolveBridgeRoot(),
                    false,
                    new ObjectMapper(),
                    new SecretRedactor(),
                    Clock.fixed(T0, ZoneOffset.UTC));
        }

        @Override
        protected String successPromptText() {
            return "Contract echo";
        }

        @Override
        protected AgentAdapter createFailingWithSecretAdapter(Path tempDir, String secretToken) {
            Assumptions.assumeTrue(isPythonAvailable(), "Python interpreter not available");
            // Mock worker __CRASH__ prints hardcoded stderr secret sk-bridgeCrashSecret123456 and exits 42;
            // verify both default worker secret and caller assertion are absent after redaction.
            return new PythonSdkBridgeAdapter(
                    List.of("python", "-m", "flowpilot_sdk_bridge.worker", "--mock"),
                    resolveBridgeRoot(),
                    true,
                    new ObjectMapper(),
                    new SecretRedactor(),
                    Clock.fixed(T0, ZoneOffset.UTC));
        }

        @Override
        protected String failurePromptText() {
            return "__CRASH__";
        }

        @Override
        protected AgentAdapter createTimeoutAdapter(Path tempDir) {
            return createHealthyAdapter(tempDir);
        }

        @Override
        protected String timeoutPromptText() {
            return "__SLEEP__";
        }

        @Override
        protected AgentAdapter createCancellableAdapter(Path tempDir) {
            return createHealthyAdapter(tempDir);
        }

        @Override
        protected String cancellablePromptText() {
            return "__SLEEP__";
        }

        @Test
        void redactsWorkerCrashStderrSecretAndIsolatesHostileCallbacks(@TempDir Path tempDir) throws IOException {
            AgentAdapter adapter = createHealthyAdapter(tempDir);
            Path ws = Files.createDirectories(tempDir.resolve("py-hostile-ws"));
            AtomicBoolean completedCalled = new AtomicBoolean(false);
            AgentEventListener hostileListener = new AgentEventListener() {
                @Override
                public void onTextDelta(String delta) {
                    throw new IllegalStateException("Hostile text callback");
                }

                @Override
                public void onThoughtDelta(String delta) {
                    throw new IllegalStateException("Hostile thought callback");
                }

                @Override
                public void onToolCall(String toolName, String summary) {
                    throw new IllegalStateException("Hostile tool callback");
                }

                @Override
                public void onCompleted(AgentOutcome outcome) {
                    completedCalled.set(true);
                    throw new IllegalStateException("Hostile completed callback");
                }
            };

            AgentOutcome okOutcome = adapter.submit(
                    newRequest(ws, "TASK-091", "Callback check", Duration.ofSeconds(15)),
                    hostileListener).awaitCompletion();
            assertThat(completedCalled.get()).isTrue();
            assertThat(okOutcome).isInstanceOf(AgentOutcome.Success.class);

            AgentOutcome crashOutcome = adapter.submit(
                    newRequest(ws, "TASK-091", "__CRASH__", Duration.ofSeconds(15)),
                    new RecordingListener()).awaitCompletion();
            assertThat(crashOutcome).isInstanceOf(AgentOutcome.Failure.class);
            AgentOutcome.Failure crashFailure = (AgentOutcome.Failure) crashOutcome;
            assertThat(crashFailure.errorCode()).isEqualTo("BRIDGE_WORKER_CRASHED");
            assertThat(crashFailure.message())
                    .contains(SecretRedactor.REDACTION_MARKER)
                    .doesNotContain("sk-bridgeCrashSecret123456");
        }
    }

    @Nested
    class ExperimentalIdeUiAdapterContract {

        @Test
        void advertisesExperimentalFlagEnforcesRouterGatingAndFailsFastOffline(@TempDir Path tempDir) {
            String probeSecret = "sk-ideContractSecret123456";
            AntigravityIdeUiAdapter unavailableIde = new AntigravityIdeUiAdapter(
                    List.of("nonexistent-ide-contract-xyz " + probeSecret),
                    false,
                    new SecretRedactor(),
                    Clock.fixed(T0, ZoneOffset.UTC));

            assertThat(unavailableIde.adapterId()).isEqualTo(AntigravityIdeUiAdapter.ADAPTER_ID);
            AdapterCapabilities caps = unavailableIde.capabilities();
            assertThat(caps).isNotNull();
            assertThat(caps.experimental()).isTrue();
            assertThat(caps.supportsStreaming()).isFalse();
            assertThat(caps.supportsCancellation()).isFalse();

            HealthStatus health = unavailableIde.checkHealth();
            assertThat(health).isNotNull();
            assertThat(health.healthy()).isFalse();
            assertThat(health.summary()).doesNotContain(probeSecret);

            RecordingListener listener = new RecordingListener();
            ExecutionHandle handle = unavailableIde.submit(
                    newRequest(tempDir, "TASK-091", "Do not open GUI", Duration.ofSeconds(5)),
                    listener);
            assertThat(handle.isDone()).isTrue();
            AgentOutcome outcome = handle.awaitCompletion();
            assertThat(outcome).isInstanceOf(AgentOutcome.Failure.class);
            AgentOutcome.Failure failure = (AgentOutcome.Failure) outcome;
            assertThat(failure.errorCode()).isEqualTo("IDE_PRECONDITIONS_UNMET");
            assertThat(failure.message()).doesNotContain(probeSecret);
            assertThat(listener.completedCount.get()).isEqualTo(1);
            assertThat(listener.completedOutcome.get()).isEqualTo(outcome);

            unavailableIde.cancel(handle);
            unavailableIde.cancel(null);

            AntigravityIdeUiAdapter bridgeStub = new AntigravityIdeUiAdapter(
                    List.of(javaExecutable()),
                    true,
                    new SecretRedactor(),
                    Clock.fixed(T0, ZoneOffset.UTC));
            assertThat(bridgeStub.checkHealth().healthy()).isTrue();

            DefaultAgentRouter router = new DefaultAgentRouter(List.of(bridgeStub));
            RoutingPolicy defaultPolicy = new RoutingPolicy(
                    AntigravityIdeUiAdapter.ADAPTER_ID, List.of(), false);
            assertThatThrownBy(() -> router.selectAdapter(defaultPolicy, CapabilityRequirements.none()))
                    .isInstanceOf(AdapterUnavailableException.class)
                    .hasMessageContaining("experimental adapter disabled");

            RoutingPolicy explicitOptIn = new RoutingPolicy(
                    AntigravityIdeUiAdapter.ADAPTER_ID, List.of(), true);
            assertThat(router.selectAdapter(explicitOptIn, CapabilityRequirements.none()))
                    .isSameAs(bridgeStub);
        }
    }

    private static Path ensureFakeCliCompiled(Path tempDir) throws IOException {
        Path outDir = tempDir.resolve("fake-contract-classes");
        if (Files.isDirectory(outDir)) {
            return outDir;
        }
        Files.createDirectories(outDir);
        Path src = tempDir.resolve("FakeContractAgyCli.java");
        String code = """
                public class FakeContractAgyCli {
                    public static void main(String[] args) throws Exception {
                        if (args.length > 0 && "--version".equals(args[args.length - 1])) {
                            System.out.println("1.5.30-contract-stub");
                            return;
                        }
                        String mode = args[0];
                        String arg1 = args.length > 1 ? args[1] : "";
                        switch (mode) {
                            case "STREAM_SUCCESS" -> {
                                System.out.println("{\\"event\\":\\"init\\",\\"conversation_id\\":\\"conv-c91\\"}");
                                System.out.println("{\\"event\\":\\"step_update\\",\\"step_update\\":{\\"step_index\\":1,\\"state\\":\\"ACTIVE\\",\\"step_type\\":\\"thought\\",\\"thought_delta\\":\\"Planning contract step\\"}}");
                                System.out.println("{\\"event\\":\\"step_update\\",\\"step_update\\":{\\"step_index\\":2,\\"state\\":\\"COMPLETED\\",\\"step_type\\":\\"text\\",\\"text_delta\\":\\"CONTRACT_OK\\"}}");
                                System.out.println("{\\"event\\":\\"result\\",\\"result\\":{\\"conversation_id\\":\\"conv-c91\\",\\"status\\":\\"SUCCESS\\",\\"response\\":\\"CONTRACT_OK\\",\\"usage\\":{\\"input_tokens\\":12,\\"output_tokens\\":6,\\"total_tokens\\":18}}}");
                            }
                            case "ERROR_SECRET" -> {
                                System.err.println("cli error token " + arg1);
                                System.out.println("{\\"event\\":\\"result\\",\\"result\\":{\\"conversation_id\\":\\"conv-err\\",\\"status\\":\\"ERROR\\",\\"response\\":\\"\\",\\"error\\":\\"Rejected " + arg1 + "\\",\\"usage\\":{\\"input_tokens\\":0,\\"output_tokens\\":0,\\"total_tokens\\":0}}}");
                                System.exit(1);
                            }
                            case "SLEEP_FOREVER" -> {
                                System.out.println("{\\"event\\":\\"step_update\\",\\"step_update\\":{\\"step_index\\":1,\\"state\\":\\"ACTIVE\\",\\"step_type\\":\\"thought\\",\\"thought_delta\\":\\"Running cancellable stub\\"}}");
                                System.out.flush();
                                Thread.sleep(60_000);
                            }
                            default -> throw new IllegalArgumentException("Unsupported stub mode: " + mode);
                        }
                    }
                }
                """;
        Files.writeString(src, code, StandardCharsets.UTF_8);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).isNotNull();
        int rc = compiler.run(null, null, null, "-d", outDir.toString(), src.toString());
        assertThat(rc).isZero();
        return outDir;
    }

    private static List<String> fakeCliCommand(Path classesDir, String mode, String arg1) {
        String safeArg = (arg1 == null || arg1.isBlank()) ? "NONE" : arg1;
        return List.of(javaExecutable(), "-cp", classesDir.toString(), "FakeContractAgyCli", mode, safeArg);
    }

    private static String javaExecutable() {
        return Path.of(
                System.getProperty("java.home"),
                "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java").toString();
    }

    private static boolean isPythonAvailable() {
        try {
            Process p = new ProcessBuilder("python", "--version").start();
            return p.waitFor() == 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static Path resolveBridgeRoot() {
        Path direct = Path.of("python-bridge").toAbsolutePath().normalize();
        if (Files.exists(direct, LinkOption.NOFOLLOW_LINKS)) {
            return direct;
        }
        return Path.of("..", "python-bridge").toAbsolutePath().normalize();
    }

    private static ExecutionRequest newRequest(Path ws, String taskIdRaw, String promptText, Duration timeout) {
        try {
            String hex = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(promptText.getBytes(StandardCharsets.UTF_8)));
            TaskId taskId = new TaskId(taskIdRaw);
            RenderedPrompt prompt = new RenderedPrompt(
                    "prompt-" + taskIdRaw, taskId, 1, promptText, hex, Math.max(1, promptText.length() / 4), T0);
            return new ExecutionRequest(
                    "run-contract-091",
                    taskId,
                    "run-contract-091:" + taskIdRaw + ":1",
                    prompt,
                    ws,
                    timeout,
                    true,
                    null,
                    null);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static final class RecordingListener implements AgentEventListener {

        private final List<String> events = new CopyOnWriteArrayList<>();
        private final AtomicInteger completedCount = new AtomicInteger(0);
        private final AtomicReference<AgentOutcome> completedOutcome = new AtomicReference<>();
        private final CountDownLatch firstDeltaLatch;

        RecordingListener() {
            this(null);
        }

        RecordingListener(CountDownLatch firstDeltaLatch) {
            this.firstDeltaLatch = firstDeltaLatch;
        }

        @Override
        public void onTextDelta(String delta) {
            events.add("text:" + delta);
            signalFirstDelta();
        }

        @Override
        public void onThoughtDelta(String delta) {
            events.add("thought:" + delta);
            signalFirstDelta();
        }

        @Override
        public void onToolCall(String toolName, String summary) {
            events.add("tool:" + toolName);
            signalFirstDelta();
        }

        @Override
        public void onCompleted(AgentOutcome outcome) {
            events.add("completed");
            completedCount.incrementAndGet();
            completedOutcome.set(outcome);
        }

        private void signalFirstDelta() {
            if (firstDeltaLatch != null) {
                firstDeltaLatch.countDown();
            }
        }
    }
}
