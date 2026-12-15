package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Evaluates deterministic {@code skip_if}, {@code on_success}, {@code on_failure}, and
 * {@code on_timeout} transition rules against task metadata, workflow policy, and runtime context
 * without invoking any dynamic scripting engine (DOC-301, TASK-043).
 */
public class TransitionEvaluator {

    public static final String KEY_SKIP_IF = "skip_if";
    public static final String KEY_ON_SUCCESS = "on_success";
    public static final String KEY_ON_FAILURE = "on_failure";
    public static final String KEY_ON_TIMEOUT = "on_timeout";

    /**
     * Evaluates whether {@code task} should be skipped while still in {@link TaskStatus#PENDING}.
     *
     * @param task    candidate task definition
     * @param context current run context
     * @return {@code SKIP_TASK} if {@code skip_if} evaluates to true, otherwise {@code PROCEED}
     */
    public TransitionDecision evaluateSkipCondition(TaskDefinition task, TransitionContext context) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(context, "context must not be null");

        String expr = task.metadata().get(KEY_SKIP_IF);
        if (expr == null || expr.isBlank()) {
            return TransitionDecision.proceed("No skip_if condition configured");
        }
        boolean shouldSkip = evaluateBooleanExpression(expr.trim(), task, context);
        if (shouldSkip) {
            return TransitionDecision.skipTask("skip_if condition satisfied: " + expr.trim());
        }
        return TransitionDecision.proceed("skip_if condition evaluated false: " + expr.trim());
    }

    /**
     * Evaluates transition action after a task achieves verified completion.
     */
    public TransitionDecision evaluateOnSuccess(
            TaskDefinition task, Set<TaskId> selectableTaskIds, TransitionContext context) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(selectableTaskIds, "selectableTaskIds must not be null");
        Objects.requireNonNull(context, "context must not be null");

        String directive = task.metadata().get(KEY_ON_SUCCESS);
        if (directive == null || directive.isBlank()) {
            return TransitionDecision.proceed("Default on_success progression");
        }
        return parseDirective(directive, selectableTaskIds, KEY_ON_SUCCESS);
    }

    /**
     * Evaluates transition action after a non-timeout task execution or verification failure.
     */
    public TransitionDecision evaluateOnFailure(
            TaskDefinition task,
            WorkflowDefinition workflow,
            int attemptNumber,
            int effectiveMaxRetries,
            boolean errorRetryable,
            String errorCode,
            String failureMessage,
            Set<TaskId> selectableTaskIds
    ) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(selectableTaskIds, "selectableTaskIds must not be null");

        String directive = task.metadata().get(KEY_ON_FAILURE);
        int retriesUsed = Math.max(0, attemptNumber - 1);
        boolean nonRetryablePolicyMatch = matchesNonRetryableError(
                workflow.retryPolicy(), errorCode, failureMessage);

        if (directive != null && !directive.isBlank()) {
            String normalized = directive.trim().toUpperCase(Locale.ROOT);
            if ("RETRY".equals(normalized)) {
                if (errorRetryable && !nonRetryablePolicyMatch && retriesUsed < effectiveMaxRetries) {
                    return TransitionDecision.retryTask("on_failure directive triggered retry");
                }
                return TransitionDecision.pauseForIntervention(
                        "Retries exhausted or error non-retryable after on_failure=RETRY");
            }
            if ("PAUSE".equals(normalized) || "PAUSE_FOR_INTERVENTION".equals(normalized)) {
                return TransitionDecision.pauseForIntervention("on_failure directive paused task for intervention");
            }
            if ("FAIL".equals(normalized) || "STOP".equals(normalized) || "HALT".equals(normalized)) {
                return TransitionDecision.haltWorkflow("on_failure directive halted workflow");
            }
            if ("CONTINUE".equals(normalized) || "PROCEED".equals(normalized)) {
                return TransitionDecision.proceed("on_failure directive allowed workflow continuation");
            }
            return parseDirective(directive, selectableTaskIds, KEY_ON_FAILURE);
        }

        if (errorRetryable && !nonRetryablePolicyMatch && retriesUsed < effectiveMaxRetries) {
            return TransitionDecision.retryTask(
                    "Scheduling retry " + (retriesUsed + 1) + " of " + effectiveMaxRetries);
        }

        String exhaustedPolicy = workflow.failureHandling().onRetriesExhausted().orElse("");
        if ("PAUSE_FOR_INTERVENTION".equalsIgnoreCase(exhaustedPolicy)) {
            return TransitionDecision.pauseForIntervention("Retries exhausted; pausing for operator intervention");
        }
        return TransitionDecision.haltWorkflow(
                failureMessage != null && !failureMessage.isBlank()
                        ? failureMessage
                        : "Task failure could not be recovered");
    }

    /**
     * Evaluates transition action when a task execution exceeds its configured timeout.
     */
    public TransitionDecision evaluateOnTimeout(
            TaskDefinition task,
            WorkflowDefinition workflow,
            int attemptNumber,
            int effectiveMaxRetries,
            Set<TaskId> selectableTaskIds
    ) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(selectableTaskIds, "selectableTaskIds must not be null");

        String taskOverride = task.metadata().get(KEY_ON_TIMEOUT);
        int retriesUsed = Math.max(0, attemptNumber - 1);

        if (taskOverride != null && !taskOverride.isBlank()) {
            String normalized = taskOverride.trim().toUpperCase(Locale.ROOT);
            if ("CANCEL_AND_RETRY".equals(normalized) || "RETRY".equals(normalized)) {
                return evaluateTimeoutRetryEligibility(retriesUsed, effectiveMaxRetries);
            }
            if ("PAUSE_FOR_INTERVENTION".equals(normalized) || "PAUSE".equals(normalized)) {
                return TransitionDecision.pauseForIntervention("Task on_timeout requested pause for intervention");
            }
            if ("HALT".equals(normalized) || "FAIL".equals(normalized) || "STOP".equals(normalized)) {
                return TransitionDecision.haltWorkflow("Task on_timeout halted workflow");
            }
            return parseDirective(taskOverride, selectableTaskIds, KEY_ON_TIMEOUT);
        }

        return switch (workflow.timeoutPolicy().onTimeout()) {
            case CANCEL_AND_RETRY -> evaluateTimeoutRetryEligibility(retriesUsed, effectiveMaxRetries);
            case PAUSE_FOR_INTERVENTION -> TransitionDecision.pauseForIntervention(
                    "Timeout policy configured PAUSE_FOR_INTERVENTION");
        };
    }

    private static TransitionDecision evaluateTimeoutRetryEligibility(int retriesUsed, int effectiveMaxRetries) {
        if (retriesUsed < effectiveMaxRetries) {
            return TransitionDecision.retryTask(
                    "Timeout triggered CANCEL_AND_RETRY (" + (retriesUsed + 1) + "/" + effectiveMaxRetries + ")");
        }
        return TransitionDecision.pauseForIntervention("Timeout retry budget exhausted");
    }

    private static TransitionDecision parseDirective(
            String rawDirective, Set<TaskId> selectableTaskIds, String fieldName) {
        String trimmed = rawDirective.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if ("PROCEED".equals(upper) || "CONTINUE".equals(upper) || "NEXT".equals(upper)) {
            return TransitionDecision.proceed(fieldName + " -> " + upper);
        }
        if ("SKIP_REMAINING".equals(upper)) {
            return TransitionDecision.skipRemaining(fieldName + " -> SKIP_REMAINING");
        }
        if ("HALT".equals(upper) || "STOP".equals(upper) || "FAIL".equals(upper)) {
            return TransitionDecision.haltWorkflow(fieldName + " -> " + upper);
        }
        if ("PAUSE".equals(upper) || "PAUSE_FOR_INTERVENTION".equals(upper)) {
            return TransitionDecision.pauseForIntervention(fieldName + " -> PAUSE_FOR_INTERVENTION");
        }
        if (upper.startsWith("JUMP_TO:")) {
            String targetIdRaw = trimmed.substring("JUMP_TO:".length()).trim();
            TaskId targetId;
            try {
                targetId = new TaskId(targetIdRaw);
            } catch (IllegalArgumentException ex) {
                throw new ConfigurationException(
                        "Invalid target task ID in " + fieldName + ": " + rawDirective, ex);
            }
            if (!selectableTaskIds.contains(targetId)) {
                throw new ConfigurationException(
                        "Unknown jump target task ID in " + fieldName + ": " + targetId.value());
            }
            return TransitionDecision.jumpToTask(targetId, fieldName + " -> JUMP_TO:" + targetId.value());
        }
        throw new ConfigurationException("Unsupported transition directive in " + fieldName + ": " + rawDirective);
    }

    private boolean evaluateBooleanExpression(String expr, TaskDefinition task, TransitionContext context) {
        if ("true".equalsIgnoreCase(expr) || "always".equalsIgnoreCase(expr)) {
            return true;
        }
        if ("false".equalsIgnoreCase(expr) || "never".equalsIgnoreCase(expr)) {
            return false;
        }
        if ("any_failed".equalsIgnoreCase(expr) || "previous_failed".equalsIgnoreCase(expr)) {
            return context.taskStatuses().values().stream()
                    .anyMatch(s -> s == TaskStatus.FAILED || s == TaskStatus.PAUSED_FOR_INTERVENTION);
        }
        if (expr.startsWith("!")) {
            String inner = expr.substring(1).trim();
            if (inner.isBlank()) {
                throw new ConfigurationException("Invalid negated skip_if expression: " + expr);
            }
            return !evaluateBooleanExpression(inner, task, context);
        }
        if (expr.startsWith("file_exists:")) {
            String relPath = expr.substring("file_exists:".length()).trim();
            return safeWorkspaceFileExists(context.workspaceRoot(), relPath);
        }
        if (expr.startsWith("dependency_skipped:")) {
            String rawId = expr.substring("dependency_skipped:".length()).trim();
            try {
                TaskId id = new TaskId(rawId);
                return context.taskStatuses().get(id) == TaskStatus.SKIPPED;
            } catch (IllegalArgumentException ex) {
                throw new ConfigurationException("Invalid task ID in skip_if expression: " + expr, ex);
            }
        }
        int eqIdx = expr.indexOf("==");
        if (eqIdx > 0) {
            String lhs = expr.substring(0, eqIdx).trim();
            String rhs = unquote(expr.substring(eqIdx + 2).trim());
            return rhs.equals(resolveVariable(lhs, task, context));
        }
        int neqIdx = expr.indexOf("!=");
        if (neqIdx > 0) {
            String lhs = expr.substring(0, neqIdx).trim();
            String rhs = unquote(expr.substring(neqIdx + 2).trim());
            return !rhs.equals(resolveVariable(lhs, task, context));
        }
        if (isSimpleIdentifier(expr)) {
            String val = resolveVariable(expr, task, context);
            return "true".equalsIgnoreCase(val);
        }
        throw new ConfigurationException("Invalid skip_if expression syntax: " + expr);
    }

    private static String resolveVariable(String key, TaskDefinition task, TransitionContext context) {
        if ("task.phase".equals(key) || "phase".equals(key)) {
            return task.phase();
        }
        if ("task.priority".equals(key) || "priority".equals(key)) {
            return task.priority().name();
        }
        if ("task.id".equals(key)) {
            return task.id().value();
        }
        Map<String, Object> vars = context.runtimeVariables();
        if (vars.containsKey(key)) {
            Object v = vars.get(key);
            return v != null ? v.toString() : "";
        }
        String meta = task.metadata().get(key);
        return meta != null ? meta : "";
    }

    private static boolean safeWorkspaceFileExists(Path workspaceRoot, String relativePath) {
        if (relativePath.isBlank() || relativePath.startsWith("/") || relativePath.startsWith("\\")) {
            throw new ConfigurationException("file_exists path must be workspace-relative: " + relativePath);
        }
        try {
            Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
            Path resolved = normalizedRoot.resolve(relativePath).normalize();
            if (!resolved.startsWith(normalizedRoot) || resolved.equals(normalizedRoot)) {
                throw new ConfigurationException("file_exists path escapes workspace root: " + relativePath);
            }
            if (Files.isSymbolicLink(resolved) && !Files.exists(resolved)) {
                return false;
            }
            if (!Files.exists(resolved, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }
            return Files.isRegularFile(resolved.toRealPath())
                    && resolved.toRealPath().startsWith(normalizedRoot.toRealPath());
        } catch (InvalidPathException ex) {
            throw new ConfigurationException("Invalid path in file_exists expression: " + relativePath, ex);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ConfigurationException("Failed inspecting file_exists path: " + relativePath, ex);
        }
    }

    private static boolean matchesNonRetryableError(
            RetryPolicy retryPolicy, String errorCode, String failureMessage) {
        if (retryPolicy.nonRetryableErrors().isEmpty()) {
            return false;
        }
        for (String marker : retryPolicy.nonRetryableErrors()) {
            if (errorCode != null && errorCode.equalsIgnoreCase(marker)) {
                return true;
            }
            if (failureMessage != null && failureMessage.toUpperCase(Locale.ROOT)
                    .contains(marker.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static boolean isSimpleIdentifier(String value) {
        if (value.isBlank()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (!Character.isLetterOrDigit(ch) && ch != '_' && ch != '.' && ch != '-') {
                return false;
            }
        }
        return true;
    }
}
