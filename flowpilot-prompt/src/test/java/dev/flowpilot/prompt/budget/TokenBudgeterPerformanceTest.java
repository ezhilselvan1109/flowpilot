package dev.flowpilot.prompt.budget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.prompt.DefaultPromptEngine;
import dev.flowpilot.prompt.context.DependencySummary;
import dev.flowpilot.prompt.context.PromptContextRequest;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.document.DocumentRecord;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Automated performance and determinism benchmark for {@link TokenBudgeter} and
 * {@link DefaultPromptEngine} under large rule, dependency, and retry diagnostic payloads (TASK-093).
 */
class TokenBudgeterPerformanceTest {

    private static final Instant T0 = Instant.parse("2026-12-14T20:20:00Z");
    private static final int MAX_PROMPT_TOKENS = 1_500;
    private static final double RENDER_SLA_MS = 1_500.0;

    private static final String BENCHMARK_TEMPLATE = """
            # Task Execution Prompt
            Run: {{run_id}} | Task: {{task_id}} (Attempt {{attempt_number}}/{{max_attempts}})
            Workspace: {{workspace_root}}

            ## Objective
            {{task_objective}}

            ## Constraints
            {{task_constraints}}

            ## Verification Commands
            {{verification_commands}}

            ## Scope
            {{task_scope}}

            ## Technical Requirements
            {{task_technical_requirements}}

            ## Instructions
            {{task_instructions}}

            ## Expected Files
            {{expected_files}}

            ## Active Rules
            {{active_rules}}

            ## Prior Context and Failures
            {{prior_context_and_failures}}
            """;

    @Test
    void largePayloadTokenBudgetTrimmingIsFastDeterministicAndPreservesP0(@TempDir Path tempDir) {
        DefaultPromptEngine engine = new DefaultPromptEngine(new DocumentManager(), Clock.fixed(T0, ZoneOffset.UTC));

        List<TaskId> depIds = new ArrayList<>();
        List<DependencySummary> depSummaries = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            TaskId depId = new TaskId(String.format("TASK-%03d", i));
            depIds.add(depId);
            depSummaries.add(new DependencySummary(
                    depId,
                    "Upstream Stage " + i,
                    ("Completed module deliverable " + i + " with full regression test verification. ").repeat(6)));
        }

        List<DocumentRecord> largeRules = List.of(
                ruleRecord(".flowpilot/rules/rule-01.md", "Enforce UTF-8 and immutable models. ".repeat(220)),
                ruleRecord(".flowpilot/rules/rule-02.md", "Redact API keys and enforce containment. ".repeat(220)),
                ruleRecord(".flowpilot/rules/rule-03.md", "Never skip independent command verification. ".repeat(220))
        );

        String p0Objective = "P0-MANDATORY-OBJECTIVE: Build crash-safe SQLite checkpoint recovery handler.";
        String p0Constraint = "P0-MANDATORY-CONSTRAINT: Never weaken lease ownership checks.";
        String p0VerifyCmd = "mvn -pl flowpilot-engine verify";

        TaskDefinition largeTask = new TaskDefinition(
                new TaskId("TASK-093"),
                "Large Context Budget Benchmark Task",
                "PHASE-09",
                Priority.CRITICAL,
                depIds,
                ExecutionMode.HYBRID,
                2,
                600,
                p0Objective,
                List.of("target/out-1.md", "target/out-2.md", "target/out-3.md"),
                List.of("All checks pass cleanly"),
                List.of(p0VerifyCmd),
                Map.of(
                        "constraints", p0Constraint,
                        "scope", "P1-SCOPE: " + "Detailed architecture component boundaries. ".repeat(80),
                        "technical_requirements", "P1-TECH: " + "Java 21 LTS records and sealed outcomes. ".repeat(80),
                        "instructions", "P1-INSTRUCTIONS: " + "Step-by-step execution specification. ".repeat(80)
                )
        );

        String bloatedDiagnostics = "ERROR step failure trace sk-benchmarkSecretToken123456\n".repeat(180);
        VerificationReport failedReport = VerificationReport.fromChecks(
                new TaskId("TASK-093"),
                1,
                List.of(new CheckResult(
                        "COMMAND_VERIFY",
                        false,
                        "Build exited 1 with redacted token sk-benchmarkSecretToken123456\n" + bloatedDiagnostics)),
                T0);

        PromptContextRequest request = new PromptContextRequest(
                new RunId("run-bench-093"),
                largeTask,
                2,
                3,
                tempDir,
                largeRules,
                depSummaries,
                Optional.of(failedReport),
                Optional.of(bloatedDiagnostics)
        );

        // Warm-up iterations
        RenderedPrompt warmPrompt = null;
        for (int i = 0; i < 3; i++) {
            warmPrompt = engine.renderWithTemplate(BENCHMARK_TEMPLATE, request, MAX_PROMPT_TOKENS);
        }
        assertThat(warmPrompt).isNotNull();

        String baselineHash = warmPrompt.sha256Hash();
        String baselineContent = warmPrompt.content();

        // Measured benchmark runs after warm-up (kept < 10s total runtime)
        int iterations = 6;
        long[] durationsNs = new long[iterations];
        for (int i = 0; i < iterations; i++) {
            long startNs = System.nanoTime();
            RenderedPrompt rendered = engine.renderWithTemplate(BENCHMARK_TEMPLATE, request, MAX_PROMPT_TOKENS);
            durationsNs[i] = System.nanoTime() - startNs;

            assertThat(rendered.estimatedTokens()).isLessThanOrEqualTo(MAX_PROMPT_TOKENS);
            assertThat(rendered.sha256Hash()).isEqualTo(baselineHash);
            assertThat(rendered.content()).isEqualTo(baselineContent);
        }

        // Verify P0 preservation, P3/P2 trimming, and secret redaction
        assertThat(baselineContent)
                .contains(p0Objective)
                .contains(p0Constraint)
                .contains(p0VerifyCmd)
                .contains("***REDACTED***")
                .doesNotContain("sk-benchmarkSecretToken123456");
        assertThat(baselineContent).doesNotContain("Upstream Stage 1 ");

        Arrays.sort(durationsNs);
        double minMs = durationsNs[0] / 1_000_000.0;
        double medianMs = ((durationsNs[iterations / 2 - 1] + durationsNs[iterations / 2]) / 2.0) / 1_000_000.0;
        double maxMs = durationsNs[iterations - 1] / 1_000_000.0;

        System.out.printf(
                "BENCHMARK TokenBudgeter+PromptEngine (budget=%d tokens): min=%.2f ms, median=%.2f ms, max=%.2f ms%n",
                MAX_PROMPT_TOKENS, minMs, medianMs, maxMs);

        assertThat(medianMs)
                .as("Median large-payload TokenBudgeter render latency should be well under %.0f ms", RENDER_SLA_MS)
                .isLessThan(RENDER_SLA_MS);
    }

    private static DocumentRecord ruleRecord(String relativePath, String content) {
        try {
            String hex = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
            return new DocumentRecord(
                    relativePath,
                    DocumentRecord.DocumentCategory.RULE,
                    content,
                    hex,
                    content.getBytes(StandardCharsets.UTF_8).length);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
