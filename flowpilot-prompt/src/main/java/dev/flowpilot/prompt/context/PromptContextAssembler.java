package dev.flowpilot.prompt.context;

import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.workspace.document.DocumentRecord;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Deterministically assembles structured, secret-redacted prompt context from a {@link TaskDefinition},
 * active project rules, completed direct upstream dependencies, and retry failure diagnostics
 * (DOC-501, TASK-052).
 *
 * <p>All assembled text is normalized to LF ({@code \n}) line endings and passed through {@link SecretRedactor}.
 * Raw environment variables are never read or injected.
 */
public class PromptContextAssembler {

    public static final int MAX_FAILURE_LOG_LINES = 80;
    private static final Pattern WINDOWS_DRIVE_ABSOLUTE = Pattern.compile("^[A-Za-z]:/.*");

    private final SecretRedactor secretRedactor;

    /**
     * Creates a {@code PromptContextAssembler} using a default {@link SecretRedactor}.
     */
    public PromptContextAssembler() {
        this(new SecretRedactor());
    }

    /**
     * Creates a {@code PromptContextAssembler} using the supplied {@link SecretRedactor}.
     */
    public PromptContextAssembler(SecretRedactor secretRedactor) {
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
    }

    /**
     * Assembles deterministic, redacted prompt context for {@code request}.
     */
    public AssembledPromptContext assemble(PromptContextRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        TaskDefinition task = request.task();

        String normalizedWorkspaceRoot = normalizeAndRedact(normalizeWorkspaceRootPath(request.workspaceRoot()));

        String objective = buildObjectiveSection(task);
        String scope = resolveMetadataOrDefault(
                task, "scope", "Refer to Objective and Expected Files for scope.");
        String instructions = resolveMetadataOrDefault(
                task, "instructions", "Implement the task strictly following objective, constraints, and rules.");
        String technicalRequirements = resolveMetadataOrDefault(
                task, "technical_requirements", "Follow Java 21 LTS, Maven module boundaries, and project coding rules.");
        String constraints = buildConstraintsSection(task);

        List<String> ruleEntries = formatActiveRules(request.activeRules());
        List<String> depEntries = formatDirectCompletedDependencies(task, request.completedDependencies());
        String retryDetails = buildRetryDiagnostics(request);

        String expectedFiles = formatBullets(task.expectedFiles(), "No explicit expected files listed.");
        String verificationCommands = formatCommandBullets(task.verificationCommands());

        return new AssembledPromptContext(
                request.runId(),
                task.id(),
                request.attemptNumber(),
                request.maxAttempts(),
                normalizedWorkspaceRoot,
                objective,
                scope,
                instructions,
                technicalRequirements,
                constraints,
                ruleEntries,
                depEntries,
                retryDetails,
                expectedFiles,
                verificationCommands
        );
    }

    private String buildObjectiveSection(TaskDefinition task) {
        StringBuilder sb = new StringBuilder();
        sb.append("**Title:** ").append(normalizeAndRedact(task.title())).append("\n");
        sb.append("**Phase:** ").append(normalizeAndRedact(task.phase()))
                .append(" | **Priority:** ").append(task.priority().name())
                .append(" | **Mode:** ").append(task.executionMode().name()).append("\n\n");
        sb.append(normalizeAndRedact(task.objective()));
        return sb.toString();
    }

    private String buildConstraintsSection(TaskDefinition task) {
        StringBuilder sb = new StringBuilder();
        String explicitConstraints = task.metadata().get("constraints");
        if (explicitConstraints != null && !explicitConstraints.isBlank()) {
            sb.append(normalizeAndRedact(explicitConstraints.trim()));
        } else {
            sb.append("- Do not bypass independent verification or alter unrelated files.");
        }

        if (!task.acceptanceCriteria().isEmpty()) {
            sb.append("\n\n#### Acceptance Criteria\n");
            sb.append(formatBullets(task.acceptanceCriteria(), ""));
        }

        String failureConditions = task.metadata().get("failure_conditions");
        if (failureConditions != null && !failureConditions.isBlank()) {
            sb.append("\n\n#### Failure Conditions\n");
            sb.append(normalizeAndRedact(failureConditions.trim()));
        }
        return sb.toString();
    }

    private List<String> formatActiveRules(List<DocumentRecord> activeRules) {
        List<String> entries = new ArrayList<>(activeRules.size());
        for (DocumentRecord rule : activeRules) {
            String block = "### Rule: `" + normalizeAndRedact(rule.relativePath()) + "` (sha256: `"
                    + rule.sha256Checksum().substring(0, 12) + "`)\n"
                    + normalizeAndRedact(rule.content().trim());
            entries.add(block);
        }
        return List.copyOf(entries);
    }

    private List<String> formatDirectCompletedDependencies(
            TaskDefinition task, List<DependencySummary> suppliedSummaries) {
        if (task.dependencies().isEmpty() || suppliedSummaries.isEmpty()) {
            return List.of();
        }
        Map<TaskId, DependencySummary> byId = new LinkedHashMap<>();
        for (DependencySummary summary : suppliedSummaries) {
            byId.putIfAbsent(summary.taskId(), summary);
        }
        // Preserve deterministic dependency order from TaskDefinition.dependencies()
        List<String> result = new ArrayList<>();
        for (TaskId depId : task.dependencies()) {
            DependencySummary summary = byId.get(depId);
            if (summary != null) {
                result.add("- **" + depId.value() + " (" + normalizeAndRedact(summary.title()) + "):** "
                        + normalizeAndRedact(summary.summary()));
            }
        }
        return List.copyOf(result);
    }

    private String buildRetryDiagnostics(PromptContextRequest request) {
        if (request.attemptNumber() <= 1) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (request.previousVerificationReport().isPresent()) {
            VerificationReport report = request.previousVerificationReport().get();
            long failedCount = report.checks().stream().filter(c -> !c.passed()).count();
            sb.append("Previous verification for attempt ")
                    .append(report.attemptNumber())
                    .append(" FAILED (")
                    .append(failedCount)
                    .append(" failed check(s)):\n");
            for (CheckResult check : report.checks()) {
                if (!check.passed()) {
                    sb.append("- [FAIL] `")
                            .append(normalizeAndRedact(check.checkName()))
                            .append("`: ")
                            .append(normalizeAndRedact(capLastLines(check.details(), MAX_FAILURE_LOG_LINES)))
                            .append("\n");
                }
            }
        }

        if (request.previousFailureLog().isPresent() && !request.previousFailureLog().get().isBlank()) {
            if (!sb.isEmpty()) {
                sb.append("\n");
            }
            sb.append("Recent Failure Output (capped at last ")
                    .append(MAX_FAILURE_LOG_LINES)
                    .append(" lines):\n```text\n")
                    .append(normalizeAndRedact(capLastLines(request.previousFailureLog().get(), MAX_FAILURE_LOG_LINES)))
                    .append("\n```");
        }

        if (sb.isEmpty()) {
            sb.append("Retrying after previous attempt failure (no additional diagnostic log provided).");
        }
        return sb.toString().trim();
    }

    private String resolveMetadataOrDefault(TaskDefinition task, String key, String fallback) {
        String value = task.metadata().get(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return normalizeAndRedact(value.trim());
    }

    private String formatBullets(List<String> items, String emptyFallback) {
        if (items.isEmpty()) {
            return emptyFallback;
        }
        List<String> formatted = new ArrayList<>(items.size());
        for (String item : items) {
            formatted.add("- " + normalizeAndRedact(item));
        }
        return String.join("\n", formatted);
    }

    private String formatCommandBullets(List<String> commands) {
        if (commands.isEmpty()) {
            return "- No explicit verification commands specified.";
        }
        List<String> formatted = new ArrayList<>(commands.size());
        for (String cmd : commands) {
            formatted.add("- `" + normalizeAndRedact(cmd) + "`");
        }
        return String.join("\n", formatted);
    }

    private String normalizeAndRedact(String raw) {
        String normalized = raw.replace("\r\n", "\n").replace("\r", "\n");
        return secretRedactor.redact(normalized);
    }

    /**
     * Normalizes a {@link Path} into deterministic forward-slash text without misinterpreting a
     * Windows drive-letter absolute path as relative on POSIX or a Unix absolute path as
     * drive-relative on Windows.
     */
    static String normalizeWorkspaceRootPath(Path workspaceRoot) {
        String slashRaw = workspaceRoot.toString().replace('\\', '/');
        if (WINDOWS_DRIVE_ABSOLUTE.matcher(slashRaw).matches()) {
            String drivePrefix = slashRaw.substring(0, 2);
            String collapsed = collapseAbsoluteSegments(slashRaw.substring(2));
            return drivePrefix + "/" + collapsed;
        }
        if (slashRaw.startsWith("//")) {
            return "//" + collapseAbsoluteSegments(slashRaw.substring(2));
        }
        if (slashRaw.startsWith("/")) {
            return "/" + collapseAbsoluteSegments(slashRaw.substring(1));
        }
        return workspaceRoot.toAbsolutePath().normalize().toString().replace('\\', '/');
    }

    private static String collapseAbsoluteSegments(String remainder) {
        List<String> stack = new ArrayList<>();
        for (String segment : remainder.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (!stack.isEmpty()) {
                    stack.removeLast();
                }
            } else {
                stack.add(segment);
            }
        }
        return String.join("/", stack);
    }

    static String capLastLines(String rawText, int maxLines) {
        if (rawText == null || rawText.isEmpty()) {
            return "";
        }
        String normalized = rawText.replace("\r\n", "\n").replace("\r", "\n");
        List<String> lines = new ArrayList<>(List.of(normalized.split("\n", -1)));
        // Drop single trailing empty split if input ended with a newline
        if (lines.size() > 1 && lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        if (lines.size() <= maxLines) {
            return String.join("\n", lines);
        }
        int omitted = lines.size() - maxLines;
        List<String> tail = lines.subList(omitted, lines.size());
        return "[... truncated " + omitted + " earlier line(s); showing last " + maxLines + " lines ...]\n"
                + String.join("\n", tail);
    }
}
