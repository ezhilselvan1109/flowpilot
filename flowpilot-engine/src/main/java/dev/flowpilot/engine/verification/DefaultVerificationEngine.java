package dev.flowpilot.engine.verification;

import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.Verifier;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Composite {@link VerificationEngine} executing all registered {@link Verifier} components
 * (typically {@link FileExistsVerifier} followed by {@link CommandVerifier}), enforcing secret
 * redaction on all failure details, and producing an aggregate {@link VerificationReport}
 * marked passed only when at least one check executed and all checks succeeded
 * (DOC-303, ADR-009, TASK-072).
 */
public class DefaultVerificationEngine implements VerificationEngine {

    private final List<Verifier> verifiers;
    private final boolean requireIndependentVerification;
    private final SecretRedactor secretRedactor;
    private final Clock clock;

    /**
     * Creates a default composite engine combining {@link FileExistsVerifier} and {@link CommandVerifier}
     * using {@link CommandPolicy#defaults()}.
     */
    public DefaultVerificationEngine() {
        this(
                List.of(new FileExistsVerifier(), new CommandVerifier()),
                true,
                new SecretRedactor(),
                Clock.systemUTC()
        );
    }

    /**
     * Creates a composite verification engine configured from {@link ProjectConfig} and explicit timeout.
     */
    public static DefaultVerificationEngine fromProjectConfig(
            ProjectConfig config, Duration commandTimeout, Clock clock) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(commandTimeout, "commandTimeout must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        SecretRedactor redactor = new SecretRedactor();
        List<Verifier> verifiers = List.of(
                new FileExistsVerifier(),
                new CommandVerifier(
                        CommandPolicy.fromProjectConfig(config),
                        redactor,
                        commandTimeout,
                        CommandVerifier.DEFAULT_MAX_OUTPUT_BYTES)
        );
        return new DefaultVerificationEngine(
                verifiers,
                config.verification().requireIndependentVerification(),
                redactor,
                clock
        );
    }

    public DefaultVerificationEngine(List<Verifier> verifiers, Clock clock) {
        this(verifiers, true, new SecretRedactor(), clock);
    }

    public DefaultVerificationEngine(
            List<Verifier> verifiers,
            boolean requireIndependentVerification,
            SecretRedactor secretRedactor,
            Clock clock
    ) {
        this.verifiers = List.copyOf(Objects.requireNonNull(verifiers, "verifiers must not be null"));
        this.requireIndependentVerification = requireIndependentVerification;
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public VerificationReport verify(TaskDefinition task, int attemptNumber, Path workspaceRoot) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");

        List<CheckResult> aggregated = new ArrayList<>();
        if (verifiers.isEmpty()) {
            if (requireIndependentVerification) {
                aggregated.add(CheckResult.fail(
                        "independent-verifier-required",
                        "No Verifier configured while independent verification is required"));
            } else {
                aggregated.add(CheckResult.pass(
                        "verification-bypassed-by-policy",
                        "Independent verification disabled by policy"));
            }
            return VerificationReport.fromChecks(task.id(), attemptNumber, aggregated, clock.instant());
        }

        for (Verifier verifier : verifiers) {
            try {
                List<CheckResult> results = verifier.verify(task, workspaceRoot);
                if (results == null || results.isEmpty()) {
                    aggregated.add(CheckResult.fail(
                            verifier.verifierName(),
                            "Verifier returned no CheckResult entries"));
                } else {
                    for (CheckResult result : results) {
                        aggregated.add(redactCheck(result));
                    }
                }
            } catch (RuntimeException ex) {
                String msg = ex.getMessage() != null && !ex.getMessage().isBlank()
                        ? ex.getMessage()
                        : ex.getClass().getSimpleName();
                aggregated.add(CheckResult.fail(
                        verifier.verifierName(),
                        secretRedactor.redact("Verifier threw " + ex.getClass().getSimpleName() + ": " + msg)));
            }
        }

        return VerificationReport.fromChecks(task.id(), attemptNumber, aggregated, clock.instant());
    }

    private CheckResult redactCheck(CheckResult raw) {
        String safeName = secretRedactor.redact(raw.checkName());
        String safeDetails = secretRedactor.redact(raw.details());
        if (safeName.equals(raw.checkName()) && safeDetails.equals(raw.details())) {
            return raw;
        }
        return new CheckResult(safeName, raw.passed(), safeDetails, raw.durationMillis());
    }
}
