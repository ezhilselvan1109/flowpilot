package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AuditEventRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Evaluates workflow approval rules across {@code MANUAL}, {@code AUTOMATIC}, {@code HYBRID}, and
 * {@code RESPECT_TASK_EXECUTION_MODE} modes, solicits interactive approval when required, persists
 * immutable {@link TaskExecutionRepository.ApprovalRecord} and {@link AuditEventRepository.AuditEventRecord}
 * entries for every decision (including auto-approval), and supports prompt modification (DOC-301, TASK-044).
 */
public class ApprovalManager {

    private static final SecretRedactor SECRET_REDACTOR = new SecretRedactor();

    private final TaskExecutionRepository taskExecutionRepository;
    private final AuditEventRepository auditEventRepository;
    private final ApprovalChannel approvalChannel;
    private final Clock clock;

    public ApprovalManager(
            TaskExecutionRepository taskExecutionRepository,
            AuditEventRepository auditEventRepository,
            ApprovalChannel approvalChannel,
            Clock clock
    ) {
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.auditEventRepository = Objects.requireNonNull(
                auditEventRepository, "auditEventRepository must not be null");
        this.approvalChannel = Objects.requireNonNull(approvalChannel, "approvalChannel must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Outcome returned to {@link DefaultWorkflowEngine} after approval evaluation/collection.
     */
    public record ApprovalOutcome(
            boolean approved,
            boolean requiredHumanApproval,
            RenderedPrompt effectivePrompt,
            String decisionTag,
            String reason
    ) {
    }

    /**
     * Evaluates whether {@code task} requires human approval under {@code workflow}'s {@link ApprovalPolicy}
     * and {@link ExecutionStrategy}.
     */
    public boolean requiresHumanApproval(TaskDefinition task, WorkflowDefinition workflow) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");

        ApprovalPolicy policy = workflow.approvalPolicy();
        if (policy.requireApprovalForAllTasks()) {
            return true;
        }

        ExecutionMode effectiveMode = resolveEffectiveExecutionMode(task, workflow);
        return switch (policy.mode()) {
            case MANUAL -> true;
            case AUTOMATIC -> matchesRequireApprovalCondition(policy, task, effectiveMode);
            case HYBRID -> evaluateHybridApprovalRequired(policy, task, effectiveMode);
            case RESPECT_TASK_EXECUTION_MODE -> switch (effectiveMode) {
                case MANUAL -> true;
                case AUTOMATIC -> matchesRequireApprovalCondition(policy, task, effectiveMode);
                case HYBRID -> evaluateHybridApprovalRequired(policy, task, effectiveMode);
            };
        };
    }

    /**
     * Resolves an approval decision (either automatic or interactive via {@link ApprovalChannel}),
     * invokes optional lifecycle callbacks around interactive waiting, and persists both an
     * {@link TaskExecutionRepository.ApprovalRecord} and an {@link AuditEventRepository.AuditEventRecord}.
     */
    public ApprovalOutcome resolveApproval(
            RunId runId,
            WorkflowDefinition workflow,
            TaskDefinition task,
            RenderedPrompt prompt,
            Runnable beforeInteractiveWait
    ) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(workflow, "workflow must not be null");
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(prompt, "prompt must not be null");

        ApprovalPolicy policy = workflow.approvalPolicy();
        Instant now = clock.instant();

        if (!requiresHumanApproval(task, workflow)) {
            String tag = policy.autoApproveAuditTag().orElse("AUTO_APPROVED");
            String reason = "Auto-approved under workflow mode " + policy.mode()
                    + " and task mode " + resolveEffectiveExecutionMode(task, workflow);
            persistApprovalAndAudit(runId, task, tag, "workflow-policy", reason, now);
            return new ApprovalOutcome(true, false, prompt, tag, reason);
        }

        if (beforeInteractiveWait != null) {
            beforeInteractiveWait.run();
        }

        String gateReason = buildGateReason(policy, task, workflow);
        ApprovalRequest request = new ApprovalRequest(
                runId,
                task,
                prompt,
                policy.showRenderedPromptPreview(),
                policy.allowPromptEditing(),
                gateReason,
                clock.instant()
        );

        ApprovalDecision decision = approvalChannel.requestApproval(request);
        if (decision == null) {
            throw new ConfigurationException(
                    "ApprovalChannel returned null decision for task " + task.id().value());
        }

        if (decision.action() == ApprovalAction.MODIFY_PROMPT && !policy.allowPromptEditing()) {
            String rejectedMsg = "Prompt modification is disallowed by approval_policy.allow_prompt_editing=false";
            persistApprovalAndAudit(runId, task, "REJECTED", decision.decidedBy(), rejectedMsg, decision.decidedAt());
            throw new ConfigurationException(rejectedMsg);
        }

        return switch (decision.action()) {
            case APPROVE -> {
                String comment = decision.comment().orElse("Approved by " + decision.decidedBy());
                persistApprovalAndAudit(
                        runId, task, "APPROVED", decision.decidedBy(), comment, decision.decidedAt());
                yield new ApprovalOutcome(true, true, prompt, "APPROVED", comment);
            }
            case MODIFY_PROMPT -> {
                String updatedContent = decision.modifiedPromptContent().orElseThrow();
                RenderedPrompt updatedPrompt = new RenderedPrompt(
                        prompt.promptId() + "-modified",
                        prompt.taskId(),
                        prompt.attemptNumber(),
                        updatedContent,
                        sha256Hex(updatedContent),
                        estimateTokens(updatedContent),
                        clock.instant()
                );
                String comment = decision.comment().orElse("Prompt modified and approved by " + decision.decidedBy());
                persistApprovalAndAudit(
                        runId, task, "MODIFIED_AND_APPROVED", decision.decidedBy(), comment, decision.decidedAt());
                yield new ApprovalOutcome(true, true, updatedPrompt, "MODIFIED_AND_APPROVED", comment);
            }
            case REJECT -> {
                String reason = decision.comment().orElse("Rejected by " + decision.decidedBy());
                persistApprovalAndAudit(
                        runId, task, "REJECTED", decision.decidedBy(), reason, decision.decidedAt());
                yield new ApprovalOutcome(false, true, prompt, "REJECTED", reason);
            }
        };
    }

    private ExecutionMode resolveEffectiveExecutionMode(TaskDefinition task, WorkflowDefinition workflow) {
        if (workflow.executionStrategy().overrideTaskExecutionMode()
                && workflow.executionStrategy().forcedMode().isPresent()) {
            return workflow.executionStrategy().forcedMode().get();
        }
        return task.executionMode() != null
                ? task.executionMode()
                : workflow.approvalPolicy().defaultIfUnspecified().orElse(ExecutionMode.MANUAL);
    }

    private static boolean evaluateHybridApprovalRequired(
            ApprovalPolicy policy, TaskDefinition task, ExecutionMode effectiveMode) {
        if (matchesRequireApprovalCondition(policy, task, effectiveMode)) {
            return true;
        }
        if (policy.autoApproveWhen().isPresent()) {
            ApprovalPolicy.AutoApproveCondition autoCond = policy.autoApproveWhen().get();
            boolean modeMatches = autoCond.executionModeIs().isEmpty()
                    || autoCond.executionModeIs().contains(effectiveMode);
            boolean priorityAllowed = autoCond.priorityNotIn().isEmpty()
                    || !autoCond.priorityNotIn().contains(task.priority());
            return !(modeMatches && priorityAllowed);
        }
        if (effectiveMode == ExecutionMode.MANUAL) {
            return true;
        }
        if (effectiveMode == ExecutionMode.AUTOMATIC) {
            return false;
        }
        return task.priority() == Priority.HIGH || task.priority() == Priority.CRITICAL;
    }

    private static boolean matchesRequireApprovalCondition(
            ApprovalPolicy policy, TaskDefinition task, ExecutionMode effectiveMode) {
        if (policy.requireApprovalWhen().isEmpty()) {
            return false;
        }
        ApprovalPolicy.RequireApprovalCondition cond = policy.requireApprovalWhen().get();
        return cond.executionModeIs().contains(effectiveMode)
                || cond.priorityIn().contains(task.priority())
                || cond.phaseIn().contains(task.phase());
    }

    private String buildGateReason(ApprovalPolicy policy, TaskDefinition task, WorkflowDefinition workflow) {
        return "Approval required under policy mode " + policy.mode()
                + " (task mode=" + resolveEffectiveExecutionMode(task, workflow)
                + ", priority=" + task.priority()
                + ", phase=" + task.phase() + ")";
    }

    private void persistApprovalAndAudit(
            RunId runId,
            TaskDefinition task,
            String decisionTag,
            String decidedBy,
            String comment,
            Instant decidedAt
    ) {
        String redactedComment = SECRET_REDACTOR.redact(comment);
        taskExecutionRepository.saveApprovalDecision(new TaskExecutionRepository.ApprovalRecord(
                UUID.randomUUID().toString(),
                runId,
                task.id(),
                decisionTag,
                decidedBy,
                Optional.of(redactedComment),
                decidedAt
        ));
        String safeJson = "{\"decision\":\"" + escapeJson(decisionTag)
                + "\",\"decidedBy\":\"" + escapeJson(decidedBy)
                + "\",\"comment\":\"" + escapeJson(redactedComment) + "\"}";
        auditEventRepository.append(AuditEventRepository.AuditEventRecord.of(
                runId,
                Optional.of(task.id()),
                "APPROVAL_DECIDED",
                safeJson,
                decidedAt
        ));
    }

    private static String sha256Hex(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private static int estimateTokens(String content) {
        return Math.max(1, (content.length() + 3) / 4);
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
