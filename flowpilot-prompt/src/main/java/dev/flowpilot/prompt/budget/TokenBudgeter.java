package dev.flowpilot.prompt.budget;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.prompt.context.AssembledPromptContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Deterministic token estimator and priority-ordered prompt trimmer (DOC-501, TASK-053).
 *
 * <p><strong>Token Estimation Limitation:</strong> {@link #estimateTokens(String)} uses a
 * deterministic UTF-8 code-point heuristic ({@code ceil(codePoints / 4.0)} after normalizing line
 * endings to {@code \n}). It does not invoke a model-specific BPE tokenizer, so token counts are
 * reproducible approximations intended for deterministic budget enforcement rather than exact
 * provider billing reconciliation.
 */
public class TokenBudgeter {

    private static final double CHARS_PER_TOKEN_APPROX = 4.0;
    private static final String TRIMMED_MARKER = "[trimmed for token budget]";

    /**
     * Deterministically estimates token count of normalized UTF-8 text using ~4 code points per token.
     *
     * @param text prompt text (may be empty)
     * @return non-negative estimated token count ({@code 0} for empty text)
     */
    public int estimateTokens(String text) {
        Objects.requireNonNull(text, "text must not be null");
        String normalized = normalizeLineEndings(text);
        if (normalized.isEmpty()) {
            return 0;
        }
        int codePoints = normalized.codePointCount(0, normalized.length());
        return Math.max(1, (int) Math.ceil(codePoints / CHARS_PER_TOKEN_APPROX));
    }

    /**
     * Normalizes CRLF ({@code \r\n}) and lone CR ({@code \r}) line endings to LF ({@code \n}).
     */
    public static String normalizeLineEndings(String text) {
        Objects.requireNonNull(text, "text must not be null");
        return text.replace("\r\n", "\n").replace("\r", "\n");
    }

    /**
     * Trims lower-priority sections strictly in {@code P3 -> P2 -> P1} order until the rendered
     * prompt fits within {@code maxPromptTokens}. P0 sections ({@code taskObjective},
     * {@code taskConstraints}, {@code verificationCommands}) are never truncated or removed.
     *
     * @param context         initial redacted context
     * @param renderer        function rendering a candidate context into final prompt text
     * @param maxPromptTokens positive hard token budget
     * @return context guaranteed to render within {@code maxPromptTokens}
     * @throws ConfigurationException if mandatory P0 content alone exceeds {@code maxPromptTokens}
     */
    public AssembledPromptContext fitWithinBudget(
            AssembledPromptContext context,
            Function<AssembledPromptContext, String> renderer,
            int maxPromptTokens
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(renderer, "renderer must not be null");
        if (maxPromptTokens <= 0) {
            throw new ConfigurationException("maxPromptTokens must be > 0, got: " + maxPromptTokens);
        }

        if (estimateTokens(renderer.apply(context)) <= maxPromptTokens) {
            return context;
        }

        // Tier P3: drop older dependency summaries first (from oldest index 0 upward)
        AssembledPromptContext candidate = trimP3Dependencies(context, renderer, maxPromptTokens);
        if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
            return candidate;
        }

        // Tier P2: trim/drop active rules excerpts
        candidate = trimP2Rules(candidate, renderer, maxPromptTokens);
        if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
            return candidate;
        }

        // Tier P1: shrink task scope, technical requirements, expected files, instructions, retry logs
        candidate = trimP1TaskDetails(candidate, renderer, maxPromptTokens);
        int finalTokens = estimateTokens(renderer.apply(candidate));
        if (finalTokens > maxPromptTokens) {
            throw new ConfigurationException(
                    "Mandatory P0 prompt content alone requires " + finalTokens
                            + " estimated tokens, exceeding max_prompt_tokens=" + maxPromptTokens);
        }
        return candidate;
    }

    private AssembledPromptContext trimP3Dependencies(
            AssembledPromptContext context,
            Function<AssembledPromptContext, String> renderer,
            int maxPromptTokens
    ) {
        List<String> deps = context.dependencySummaryEntries();
        if (deps.isEmpty()) {
            return context;
        }
        for (int drop = 1; drop < deps.size(); drop++) {
            List<String> remaining = new ArrayList<>(deps.size() - drop + 1);
            remaining.add("- [... omitted " + drop + " older dependency summary(ies) for token budget ...]");
            remaining.addAll(deps.subList(drop, deps.size()));
            AssembledPromptContext candidate = withDependencies(context, remaining);
            if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
                return candidate;
            }
        }
        return withDependencies(context, List.of());
    }

    private AssembledPromptContext trimP2Rules(
            AssembledPromptContext context,
            Function<AssembledPromptContext, String> renderer,
            int maxPromptTokens
    ) {
        List<String> rules = context.activeRuleEntries();
        if (rules.isEmpty()) {
            return context;
        }
        for (int keep = rules.size() - 1; keep >= 0; keep--) {
            List<String> subset = keep == 0 ? List.of() : rules.subList(0, keep);
            AssembledPromptContext candidate = withRules(context, subset);
            if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
                return candidate;
            }
        }
        return withRules(context, List.of());
    }

    private AssembledPromptContext trimP1TaskDetails(
            AssembledPromptContext context,
            Function<AssembledPromptContext, String> renderer,
            int maxPromptTokens
    ) {
        // Trim P1 sections progressively from least critical to most critical, never touching P0
        AssembledPromptContext candidate = context;

        AssembledPromptContext baseForExpected = candidate;
        candidate = withExpectedFiles(candidate, shortenTextToFit(
                candidate.expectedFiles(),
                s -> renderer.apply(withExpectedFiles(baseForExpected, s)),
                maxPromptTokens,
                TRIMMED_MARKER));
        if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
            return candidate;
        }

        AssembledPromptContext baseForScope = candidate;
        candidate = withScope(candidate, shortenTextToFit(
                candidate.taskScope(),
                s -> renderer.apply(withScope(baseForScope, s)),
                maxPromptTokens,
                TRIMMED_MARKER));
        if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
            return candidate;
        }

        AssembledPromptContext baseForTech = candidate;
        candidate = withTechnicalRequirements(candidate, shortenTextToFit(
                candidate.taskTechnicalRequirements(),
                s -> renderer.apply(withTechnicalRequirements(baseForTech, s)),
                maxPromptTokens,
                TRIMMED_MARKER));
        if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
            return candidate;
        }

        AssembledPromptContext baseForInst = candidate;
        candidate = withInstructions(candidate, shortenTextToFit(
                candidate.taskInstructions(),
                s -> renderer.apply(withInstructions(baseForInst, s)),
                maxPromptTokens,
                TRIMMED_MARKER));
        if (estimateTokens(renderer.apply(candidate)) <= maxPromptTokens) {
            return candidate;
        }

        if (!candidate.retryFailureDetails().isBlank()) {
            AssembledPromptContext baseForRetry = candidate;
            candidate = withRetryDetails(candidate, shortenTextToFit(
                    candidate.retryFailureDetails(),
                    s -> renderer.apply(withRetryDetails(baseForRetry, s)),
                    maxPromptTokens,
                    ""));
        }
        return candidate;
    }

    private String shortenTextToFit(
            String original,
            Function<String, String> renderWithValue,
            int maxPromptTokens,
            String minimalFallback
    ) {
        if (original.equals(minimalFallback)) {
            return minimalFallback;
        }
        int high = original.length();
        int low = 0;
        String best = minimalFallback;
        String suffix = minimalFallback.isEmpty() ? "" : "\n... " + minimalFallback;

        // Check if minimal fallback fits first; if not, return minimal fallback so next P1 field can trim
        if (estimateTokens(renderWithValue.apply(minimalFallback)) > maxPromptTokens) {
            return minimalFallback;
        }

        while (low <= high) {
            int mid = (low + high) >>> 1;
            String truncated = mid == 0
                    ? minimalFallback
                    : original.substring(0, mid) + suffix;
            if (estimateTokens(renderWithValue.apply(truncated)) <= maxPromptTokens) {
                best = truncated;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return best;
    }

    private static AssembledPromptContext withDependencies(AssembledPromptContext c, List<String> deps) {
        return new AssembledPromptContext(
                c.runId(), c.taskId(), c.attemptNumber(), c.maxAttempts(), c.workspaceRoot(),
                c.taskObjective(), c.taskScope(), c.taskInstructions(), c.taskTechnicalRequirements(),
                c.taskConstraints(), c.activeRuleEntries(), deps, c.retryFailureDetails(),
                c.expectedFiles(), c.verificationCommands());
    }

    private static AssembledPromptContext withRules(AssembledPromptContext c, List<String> rules) {
        return new AssembledPromptContext(
                c.runId(), c.taskId(), c.attemptNumber(), c.maxAttempts(), c.workspaceRoot(),
                c.taskObjective(), c.taskScope(), c.taskInstructions(), c.taskTechnicalRequirements(),
                c.taskConstraints(), rules, c.dependencySummaryEntries(), c.retryFailureDetails(),
                c.expectedFiles(), c.verificationCommands());
    }

    private static AssembledPromptContext withExpectedFiles(AssembledPromptContext c, String expectedFiles) {
        return new AssembledPromptContext(
                c.runId(), c.taskId(), c.attemptNumber(), c.maxAttempts(), c.workspaceRoot(),
                c.taskObjective(), c.taskScope(), c.taskInstructions(), c.taskTechnicalRequirements(),
                c.taskConstraints(), c.activeRuleEntries(), c.dependencySummaryEntries(),
                c.retryFailureDetails(), expectedFiles, c.verificationCommands());
    }

    private static AssembledPromptContext withScope(AssembledPromptContext c, String scope) {
        return new AssembledPromptContext(
                c.runId(), c.taskId(), c.attemptNumber(), c.maxAttempts(), c.workspaceRoot(),
                c.taskObjective(), scope, c.taskInstructions(), c.taskTechnicalRequirements(),
                c.taskConstraints(), c.activeRuleEntries(), c.dependencySummaryEntries(),
                c.retryFailureDetails(), c.expectedFiles(), c.verificationCommands());
    }

    private static AssembledPromptContext withTechnicalRequirements(AssembledPromptContext c, String techReq) {
        return new AssembledPromptContext(
                c.runId(), c.taskId(), c.attemptNumber(), c.maxAttempts(), c.workspaceRoot(),
                c.taskObjective(), c.taskScope(), c.taskInstructions(), techReq,
                c.taskConstraints(), c.activeRuleEntries(), c.dependencySummaryEntries(),
                c.retryFailureDetails(), c.expectedFiles(), c.verificationCommands());
    }

    private static AssembledPromptContext withInstructions(AssembledPromptContext c, String instructions) {
        return new AssembledPromptContext(
                c.runId(), c.taskId(), c.attemptNumber(), c.maxAttempts(), c.workspaceRoot(),
                c.taskObjective(), c.taskScope(), instructions, c.taskTechnicalRequirements(),
                c.taskConstraints(), c.activeRuleEntries(), c.dependencySummaryEntries(),
                c.retryFailureDetails(), c.expectedFiles(), c.verificationCommands());
    }

    private static AssembledPromptContext withRetryDetails(AssembledPromptContext c, String retryDetails) {
        return new AssembledPromptContext(
                c.runId(), c.taskId(), c.attemptNumber(), c.maxAttempts(), c.workspaceRoot(),
                c.taskObjective(), c.taskScope(), c.taskInstructions(), c.taskTechnicalRequirements(),
                c.taskConstraints(), c.activeRuleEntries(), c.dependencySummaryEntries(),
                retryDetails, c.expectedFiles(), c.verificationCommands());
    }
}
