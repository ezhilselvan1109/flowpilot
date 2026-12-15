package dev.flowpilot.engine.router;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.AdapterUnavailableException;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AgentRouterTest {

    @Test
    void selectsPreferredHealthyCapableAdapterWithoutProbingFallbacksUnnecessarily() {
        AtomicInteger fallbackHealthChecks = new AtomicInteger();
        AgentAdapter preferred = stubAdapter(
                "antigravity-cli",
                new AdapterCapabilities(true, true, false, true, true, false),
                () -> HealthStatus.healthy("agy ready"));
        AgentAdapter fallback = stubAdapter(
                "python-sdk-bridge",
                new AdapterCapabilities(true, true, true, true, true, false),
                () -> {
                    fallbackHealthChecks.incrementAndGet();
                    return HealthStatus.healthy("sdk ready");
                });

        DefaultAgentRouter router = new DefaultAgentRouter(List.of(fallback, preferred));
        RoutingPolicy policy = new RoutingPolicy("antigravity-cli", List.of("python-sdk-bridge"), false);

        AgentAdapter selected = router.selectAdapter(
                policy, new CapabilityRequirements(true, true, false, true, false));

        assertThat(selected.adapterId()).isEqualTo("antigravity-cli");
        assertThat(fallbackHealthChecks.get()).isZero();
    }

    @Test
    void fallsBackInDeclaredOrderWhenPreferredIsUnhealthyMissingCapabilityOrThrowsHealthProbe() {
        AgentAdapter brokenPreferred = stubAdapter(
                "antigravity-cli",
                new AdapterCapabilities(true, true, false, true, true, false),
                () -> {
                    throw new IllegalStateException("agy binary crashed");
                });
        AgentAdapter nonSandboxFallback = stubAdapter(
                "no-sandbox-adapter",
                new AdapterCapabilities(true, true, false, false, false, false),
                () -> HealthStatus.healthy("ready"));
        AgentAdapter unhealthyFallback = stubAdapter(
                "unhealthy-fallback",
                new AdapterCapabilities(true, true, false, true, false, false),
                () -> HealthStatus.unhealthy("daemon offline"));
        AgentAdapter healthyEligible = stubAdapter(
                "python-sdk-bridge",
                new AdapterCapabilities(true, true, true, true, true, false),
                () -> HealthStatus.healthy("healthy"));

        DefaultAgentRouter router = new DefaultAgentRouter(
                List.of(brokenPreferred, nonSandboxFallback, unhealthyFallback, healthyEligible));
        RoutingPolicy policy = new RoutingPolicy(
                "antigravity-cli",
                List.of("no-sandbox-adapter", "unhealthy-fallback", "python-sdk-bridge"),
                false);

        AgentAdapter selected = router.selectAdapter(
                policy, new CapabilityRequirements(false, true, false, true, false));

        assertThat(selected.adapterId()).isEqualTo("python-sdk-bridge");
    }

    @Test
    void blocksExperimentalAdaptersUnlessExplicitlyEnabled() {
        AgentAdapter experimentalPreferred = stubAdapter(
                "ide-ui-experimental",
                new AdapterCapabilities(false, false, false, false, false, true),
                () -> HealthStatus.healthy("ui ready"));
        AgentAdapter stableFallback = stubAdapter(
                "stable-cli",
                new AdapterCapabilities(true, true, false, true, true, false),
                () -> HealthStatus.healthy("cli ready"));

        DefaultAgentRouter onlyExperimentalRouter = new DefaultAgentRouter(List.of(experimentalPreferred));
        RoutingPolicy disabledExperimentalPolicy = new RoutingPolicy(
                "ide-ui-experimental", List.of(), false);

        assertThatThrownBy(() -> onlyExperimentalRouter.selectAdapter(
                disabledExperimentalPolicy, CapabilityRequirements.none()))
                .isInstanceOf(AdapterUnavailableException.class)
                .hasMessageContaining("experimental adapter disabled");

        DefaultAgentRouter combinedRouter = new DefaultAgentRouter(
                List.of(experimentalPreferred, stableFallback));
        RoutingPolicy fallbackWhenExpDisabled = new RoutingPolicy(
                "ide-ui-experimental", List.of("stable-cli"), false);
        assertThat(combinedRouter.selectAdapter(fallbackWhenExpDisabled, CapabilityRequirements.none()).adapterId())
                .isEqualTo("stable-cli");

        RoutingPolicy enabledExperimentalPolicy = new RoutingPolicy(
                "ide-ui-experimental", List.of("stable-cli"), true);
        assertThat(combinedRouter.selectAdapter(enabledExperimentalPolicy, CapabilityRequirements.none()).adapterId())
                .isEqualTo("ide-ui-experimental");
    }

    @Test
    void handlesEmptyRegistryMissingAdaptersDuplicateIdsAndUnmatchedCapabilitiesSafely() {
        DefaultAgentRouter emptyRouter = new DefaultAgentRouter(List.of());
        RoutingPolicy policy = new RoutingPolicy("antigravity-cli", List.of("mock"), false);

        assertThatThrownBy(() -> emptyRouter.selectAdapter(policy, CapabilityRequirements.none()))
                .isInstanceOf(AdapterUnavailableException.class)
                .hasMessageContaining("No AgentAdapter instances registered");

        AgentAdapter partialAdapter = stubAdapter(
                "mock",
                new AdapterCapabilities(false, true, false, false, false, false),
                () -> HealthStatus.healthy("ok"));
        DefaultAgentRouter router = new DefaultAgentRouter(List.of(partialAdapter));

        assertThatThrownBy(() -> router.selectAdapter(
                policy, new CapabilityRequirements(true, false, false, true, true)))
                .isInstanceOf(AdapterUnavailableException.class)
                .hasMessageContaining("antigravity-cli: not registered")
                .hasMessageContaining("mock: missing capabilities [supportsStreaming, supportsSandbox, supportsStructuredJson]");

        assertThatThrownBy(() -> new DefaultAgentRouter(List.of(partialAdapter, partialAdapter)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Duplicate AgentAdapter");

        // Explicit ServiceLoader factory executes cleanly without throwing NPE when no SPI file exists
        DefaultAgentRouter loaderRouter = DefaultAgentRouter.fromServiceLoader(getClass().getClassLoader());
        assertThat(loaderRouter.registeredAdapterIds()).isEmpty();
    }

    private static AgentAdapter stubAdapter(
            String id,
            AdapterCapabilities capabilities,
            java.util.function.Supplier<HealthStatus> healthSupplier
    ) {
        return new AgentAdapter() {
            @Override
            public String adapterId() {
                return id;
            }

            @Override
            public AdapterCapabilities capabilities() {
                return capabilities;
            }

            @Override
            public HealthStatus checkHealth() {
                return healthSupplier.get();
            }

            @Override
            public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
                throw new UnsupportedOperationException("Not invoked in routing unit test");
            }

            @Override
            public void cancel(ExecutionHandle handle) {
            }
        };
    }
}
