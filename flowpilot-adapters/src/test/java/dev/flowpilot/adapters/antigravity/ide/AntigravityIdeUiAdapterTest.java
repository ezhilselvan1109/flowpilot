package dev.flowpilot.adapters.antigravity.ide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.AdapterUnavailableException;
import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import dev.flowpilot.engine.router.CapabilityRequirements;
import dev.flowpilot.engine.router.DefaultAgentRouter;
import dev.flowpilot.engine.router.RoutingPolicy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AntigravityIdeUiAdapterTest {

    private static final Instant T0 = Instant.parse("2026-12-14T20:00:00Z");

    @Test
    void advertisesExperimentalFlagAndFailsFastWithRedactedDiagnostics(@TempDir Path tempDir) {
        AntigravityIdeUiAdapter missingIdeAdapter = new AntigravityIdeUiAdapter(
                List.of("nonexistent-antigravity-ide sk-probeSecret123456"),
                false,
                new SecretRedactor(),
                Clock.fixed(T0, ZoneOffset.UTC));

        assertThat(missingIdeAdapter.adapterId()).isEqualTo("antigravity-ide-ui");
        assertThat(missingIdeAdapter.capabilities().experimental()).isTrue();
        assertThat(missingIdeAdapter.capabilities().supportsStreaming()).isFalse();
        assertThat(missingIdeAdapter.capabilities().supportsCancellation()).isFalse();
        assertThat(missingIdeAdapter.capabilities().supportsSandbox()).isFalse();

        HealthStatus missingHealth = missingIdeAdapter.checkHealth();
        assertThat(missingHealth.healthy()).isFalse();
        assertThat(missingHealth.summary()).contains("Antigravity IDE CLI unavailable");
        assertThat(missingHealth.summary()).doesNotContain("sk-probeSecret123456");

        AtomicReference<AgentOutcome> callbackOutcome = new AtomicReference<>();
        ExecutionHandle handle = missingIdeAdapter.submit(
                request(tempDir), new CaptureOutcomeListener(callbackOutcome));
        assertThat(handle.isDone()).isTrue();
        AgentOutcome outcome = handle.awaitCompletion();
        assertThat(outcome).isInstanceOf(AgentOutcome.Failure.class);
        AgentOutcome.Failure failure = (AgentOutcome.Failure) outcome;
        assertThat(failure.errorCode()).isEqualTo("IDE_PRECONDITIONS_UNMET");
        assertThat(failure.retryable()).isFalse();
        assertThat(failure.message()).doesNotContain("sk-probeSecret123456");
        assertThat(callbackOutcome.get()).isEqualTo(outcome);

        missingIdeAdapter.cancel(handle);
        missingIdeAdapter.cancel(null);

        AntigravityIdeUiAdapter detectedCliNoBridge = new AntigravityIdeUiAdapter(
                List.of(javaExecutable()),
                false,
                new SecretRedactor(),
                Clock.fixed(T0, ZoneOffset.UTC));
        HealthStatus detectedHealth = detectedCliNoBridge.checkHealth();
        assertThat(detectedHealth.healthy()).isFalse();
        assertThat(detectedHealth.summary()).contains("official UI turn-completion and cancellation IPC is unavailable");

        AgentOutcome unsupportedOutcome = detectedCliNoBridge
                .submit(request(tempDir), new CaptureOutcomeListener(new AtomicReference<>()))
                .awaitCompletion();
        assertThat(unsupportedOutcome).isInstanceOf(AgentOutcome.Failure.class);
        assertThat(((AgentOutcome.Failure) unsupportedOutcome).errorCode())
                .isEqualTo("IDE_UI_AUTOMATION_UNSUPPORTED");
    }

    @Test
    void agentRouterBlocksExperimentalIdeAdapterUnlessExplicitlyAllowed() {
        AntigravityIdeUiAdapter experimentalAdapter = new AntigravityIdeUiAdapter(
                List.of(javaExecutable()),
                true,
                new SecretRedactor(),
                Clock.fixed(T0, ZoneOffset.UTC));

        assertThat(experimentalAdapter.checkHealth().healthy()).isTrue();

        DefaultAgentRouter router = new DefaultAgentRouter(List.of(experimentalAdapter));
        RoutingPolicy defaultDisabledPolicy = new RoutingPolicy(
                AntigravityIdeUiAdapter.ADAPTER_ID,
                List.of(),
                false);

        assertThatThrownBy(() -> router.selectAdapter(defaultDisabledPolicy, CapabilityRequirements.none()))
                .isInstanceOf(AdapterUnavailableException.class)
                .hasMessageContaining("experimental adapter disabled (allow_experimental_adapters=false)");

        RoutingPolicy explicitOptInPolicy = new RoutingPolicy(
                AntigravityIdeUiAdapter.ADAPTER_ID,
                List.of(),
                true);

        AgentAdapter selected = router.selectAdapter(explicitOptInPolicy, CapabilityRequirements.none());
        assertThat(selected).isSameAs(experimentalAdapter);

        CapabilityRequirements requireCancellation = new CapabilityRequirements(false, true, false, false, false);
        assertThatThrownBy(() -> router.selectAdapter(explicitOptInPolicy, requireCancellation))
                .isInstanceOf(AdapterUnavailableException.class)
                .hasMessageContaining("missing capabilities [supportsCancellation]");
    }

    @Test
    void serviceLoaderDiscoversAntigravityIdeUiAdapterWithExperimentalDefault() {
        List<AgentAdapter> adapters = ServiceLoader.load(AgentAdapter.class).stream()
                .map(ServiceLoader.Provider::get)
                .toList();
        AgentAdapter discovered = adapters.stream()
                .filter(a -> AntigravityIdeUiAdapter.ADAPTER_ID.equals(a.adapterId()))
                .findFirst()
                .orElseThrow();
        assertThat(discovered.capabilities().experimental()).isTrue();
    }

    private static String javaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java").toString();
    }

    private static ExecutionRequest request(Path ws) {
        try {
            String hex = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest("IDE test".getBytes(StandardCharsets.UTF_8)));
            RenderedPrompt prompt = new RenderedPrompt(
                    "prompt-064", new TaskId("TASK-064"), 1, "IDE test", hex, 8, T0);
            return new ExecutionRequest(
                    "run-064",
                    new TaskId("TASK-064"),
                    "run-064:TASK-064:1",
                    prompt,
                    ws,
                    Duration.ofSeconds(10),
                    false,
                    null,
                    null);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record CaptureOutcomeListener(AtomicReference<AgentOutcome> ref) implements AgentEventListener {
        @Override
        public void onTextDelta(String delta) {
        }

        @Override
        public void onThoughtDelta(String delta) {
        }

        @Override
        public void onToolCall(String toolName, String summary) {
        }

        @Override
        public void onCompleted(AgentOutcome outcome) {
            ref.set(outcome);
        }
    }
}
