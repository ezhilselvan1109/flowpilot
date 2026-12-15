package dev.flowpilot.adapters.antigravity.ide;

import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AdapterCapabilities;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Guarded experimental {@link AgentAdapter} prototype for Antigravity IDE UI automation
 * (DOC-403, TASK-064).
 *
 * <p>Empirical inspection of {@code Antigravity IDE 1.107.0} ({@code antigravity-ide --help},
 * {@code chat --help}) confirmed there is no officially supported synchronous result-retrieval,
 * structured output, or turn-cancellation IPC API for external automation. This adapter strictly
 * advertises {@code experimental = true}, relies solely on safe non-GUI version probing in
 * {@link #checkHealth()}, never launches uncontrolled GUI windows or brittle OS input hacks,
 * and fails fast with redacted diagnostics whenever automation preconditions are unmet.
 */
public class AntigravityIdeUiAdapter implements AgentAdapter {

    public static final String ADAPTER_ID = "antigravity-ide-ui";
    private static final int MAX_PROBE_BYTES = 16 * 1024;
    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(5);
    private static final boolean IS_WINDOWS = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .contains("win");

    private static final AdapterCapabilities CAPABILITIES = new AdapterCapabilities(
            false,
            false,
            false,
            false,
            false,
            true
    );

    private final List<String> ideCommandPrefix;
    private final boolean officialUiBridgeAvailable;
    private final SecretRedactor secretRedactor;
    private final Clock clock;

    /**
     * Zero-argument constructor for {@link java.util.ServiceLoader} SPI discovery.
     * Defaults {@code officialUiBridgeAvailable = false} because Antigravity IDE 1.107.0 does
     * not expose an official programmatic UI automation completion/cancellation API (DOC-403).
     */
    public AntigravityIdeUiAdapter() {
        this(
                List.of(resolveDefaultIdeExecutable()),
                false,
                new SecretRedactor(),
                Clock.systemUTC()
        );
    }

    /**
     * Creates an {@code AntigravityIdeUiAdapter} with explicit CLI command tokens and bridge flag
     * for deterministic gating and precondition tests.
     */
    public AntigravityIdeUiAdapter(
            List<String> ideCommandPrefix,
            boolean officialUiBridgeAvailable,
            SecretRedactor secretRedactor,
            Clock clock
    ) {
        Objects.requireNonNull(ideCommandPrefix, "ideCommandPrefix must not be null");
        if (ideCommandPrefix.isEmpty() || ideCommandPrefix.stream().anyMatch(s -> s == null || s.isBlank())) {
            throw new IllegalArgumentException("ideCommandPrefix must contain at least one non-blank token");
        }
        this.ideCommandPrefix = List.copyOf(ideCommandPrefix);
        this.officialUiBridgeAvailable = officialUiBridgeAvailable;
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public String adapterId() {
        return ADAPTER_ID;
    }

    @Override
    public AdapterCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public HealthStatus checkHealth() {
        ProbeResult versionProbe = runVersionProbe();
        if (!versionProbe.ok()) {
            return new HealthStatus(
                    false,
                    "Antigravity IDE CLI unavailable: " + versionProbe.summary(),
                    clock.instant());
        }
        if (!officialUiBridgeAvailable) {
            return new HealthStatus(
                    false,
                    "Antigravity IDE CLI detected (" + versionProbe.summary()
                            + "), but official UI turn-completion and cancellation IPC is unavailable (DOC-403)",
                    clock.instant());
        }
        return new HealthStatus(
                true,
                "Experimental Antigravity IDE bridge ready (" + versionProbe.summary() + ")",
                clock.instant());
    }

    @Override
    public ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(listener, "listener must not be null");

        String handleId = "ide-ui-" + UUID.randomUUID();
        ProbeResult versionProbe = runVersionProbe();
        AgentOutcome outcome;
        if (!versionProbe.ok()) {
            outcome = new AgentOutcome.Failure(
                    "IDE_PRECONDITIONS_UNMET",
                    "Antigravity IDE UI adapter preconditions unmet: " + versionProbe.summary(),
                    false);
        } else {
            outcome = new AgentOutcome.Failure(
                    "IDE_UI_AUTOMATION_UNSUPPORTED",
                    "Antigravity IDE CLI detected (" + versionProbe.summary()
                            + "), but automated UI prompt submission/result capture is disabled without "
                            + "an official programmatic completion/cancellation IPC API (DOC-403)",
                    false);
        }

        try {
            listener.onCompleted(outcome);
        } catch (RuntimeException ignored) {
            // Listener failures must not mask fail-fast handle completion.
        }
        return new CompletedFailFastHandle(handleId, request.taskId(), outcome);
    }

    @Override
    public void cancel(ExecutionHandle handle) {
        // Guarded fail-fast prototype never spawns detached GUI automation processes.
    }

    static String resolveDefaultIdeExecutable() {
        if (IS_WINDOWS) {
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.isBlank()) {
                Path candidate = Path.of(localAppData, "Programs", "Antigravity IDE", "bin", "antigravity-ide.cmd");
                if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS) && Files.isRegularFile(candidate)) {
                    return candidate.toString();
                }
            }
            String userHome = System.getProperty("user.home", "");
            if (!userHome.isBlank()) {
                Path candidate = Path.of(
                        userHome, "AppData", "Local", "Programs", "Antigravity IDE", "bin", "antigravity-ide.cmd");
                if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS) && Files.isRegularFile(candidate)) {
                    return candidate.toString();
                }
            }
        }
        return "antigravity-ide";
    }

    private ProbeResult runVersionProbe() {
        List<String> command = wrapForPlatform(ideCommandPrefix, "--version");
        Process process = null;
        try {
            process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(PROBE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new ProbeResult(false, "version probe timed out after " + PROBE_TIMEOUT.toMillis() + " ms");
            }
            String output = secretRedactor.redact(readBounded(process.getInputStream(), MAX_PROBE_BYTES).trim());
            if (process.exitValue() == 0) {
                String firstLine = output.lines().findFirst().orElse("ok").trim();
                return new ProbeResult(true, firstLine.isEmpty() ? "ok" : firstLine);
            }
            return new ProbeResult(
                    false, output.isBlank() ? "exit code " + process.exitValue() : output.replaceAll("\\s+", " "));
        } catch (IOException ex) {
            String msg = ex.getMessage() != null && !ex.getMessage().isBlank()
                    ? ex.getMessage()
                    : ex.getClass().getSimpleName();
            return new ProbeResult(false, secretRedactor.redact(msg));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return new ProbeResult(false, "interrupted");
        }
    }

    private static List<String> wrapForPlatform(List<String> prefix, String flag) {
        String exe = prefix.getFirst().toLowerCase(Locale.ROOT);
        List<String> args = new ArrayList<>();
        if (IS_WINDOWS && (exe.endsWith(".cmd") || exe.endsWith(".bat"))) {
            args.add("cmd.exe");
            args.add("/c");
        }
        args.addAll(prefix);
        args.add(flag);
        return args;
    }

    private static String readBounded(InputStream input, int maxBytes) throws IOException {
        byte[] buffer = new byte[1024];
        StringBuilder out = new StringBuilder();
        int readTotal = 0;
        try (InputStream stream = input) {
            int n;
            while ((n = stream.read(buffer)) != -1) {
                int allowed = Math.min(n, maxBytes - readTotal);
                if (allowed > 0) {
                    out.append(new String(buffer, 0, allowed, StandardCharsets.UTF_8));
                    readTotal += allowed;
                }
            }
        }
        return out.toString();
    }

    private record ProbeResult(boolean ok, String summary) {
    }

    private record CompletedFailFastHandle(
            String handleId,
            TaskId taskId,
            AgentOutcome outcome
    ) implements ExecutionHandle {

        @Override
        public AgentOutcome awaitCompletion() {
            return outcome;
        }

        @Override
        public boolean isDone() {
            return true;
        }
    }
}
