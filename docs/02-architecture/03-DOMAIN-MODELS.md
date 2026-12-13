# Domain Models

**Document ID:** DOC-203  
**Version:** 1.1.0  

---

## Purpose

This document defines the core Java 21 `record`, `enum`, and `sealed interface` domain models inside `flowpilot-domain` along with their entity relationships and invariants.

## Scope

Applies to Workflow, Task, Prompt, Agent Execution, Verification, Approval, and Audit domain entities.

---

## 1. Entity Relationship Diagram

```mermaid
erDiagram
    PROJECT ||--o{ WORKFLOW_RUN : "executes"
    WORKFLOW_DEFINITION ||--o{ WORKFLOW_RUN : "configures"
    TASK_DEFINITION ||--o{ TASK_EXECUTION : "instantiates"
    WORKFLOW_RUN ||--o{ TASK_EXECUTION : "contains"
    TASK_EXECUTION ||--o{ EXECUTION_ATTEMPT : "tracks"
    EXECUTION_ATTEMPT ||--o| RENDERED_PROMPT : "uses"
    EXECUTION_ATTEMPT ||--o| AGENT_RESULT : "receives"
    EXECUTION_ATTEMPT ||--o| VERIFICATION_REPORT : "validated_by"
    WORKFLOW_RUN ||--o{ AUDIT_EVENT : "records"
```

---

## 2. Core Java 21 Domain Definitions (Design Contract)

```java
package dev.flowpilot.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public enum ExecutionMode {
    MANUAL, AUTOMATIC, HYBRID
}

public enum TaskStatus {
    PENDING,
    READY,
    WAITING_FOR_APPROVAL,
    SUBMITTED,
    RUNNING,
    VERIFYING,
    COMPLETED,
    FAILED,
    RETRYING,
    PAUSED_FOR_INTERVENTION,
    PAUSED,
    STOPPED,
    SKIPPED
}

public enum Priority {
    LOW, MEDIUM, HIGH, CRITICAL
}

public record TaskId(String value) {
    public TaskId {
        if (value == null || !value.matches("TASK-\\d{3,4}")) {
            throw new IllegalArgumentException("Invalid TaskId: " + value);
        }
    }
}

public record TaskDefinition(
    TaskId id,
    String title,
    String phase,
    Priority priority,
    List<TaskId> dependencies,
    ExecutionMode executionMode,
    int maxRetries,
    int timeoutSeconds,
    String objective,
    List<String> expectedFiles,
    List<String> acceptanceCriteria,
    List<String> verificationCommands,
    Map<String, String> metadata
) {}

public record RenderedPrompt(
    String promptId,
    TaskId taskId,
    int attemptNumber,
    String content,
    String sha256Hash,
    int estimatedTokens,
    Instant createdAt
) {}

public sealed interface AgentOutcome permits AgentOutcome.Success, AgentOutcome.Failure, AgentOutcome.Cancelled {
    record Success(String summary, String rawOutput, TokenUsage usage) implements AgentOutcome {}
    record Failure(String errorCode, String message, boolean retryable) implements AgentOutcome {}
    record Cancelled(String reason) implements AgentOutcome {}
}

public record VerificationReport(
    TaskId taskId,
    int attemptNumber,
    boolean passed,
    List<CheckResult> checks,
    Instant verifiedAt
) {}
```

---

## 3. Domain Invariants

1. `TaskDefinition.maxRetries` must not be negative (`< 0`).
2. `TaskStatus.COMPLETED` is permitted only after `VerificationReport.passed() == true` is recorded.
3. Every `ExecutionAttempt` carries a unique `idempotencyKey` (`runId + ":" + taskId + ":" + attemptNumber`).

---

## Related Documents

- [Component Architecture](02-COMPONENT-ARCHITECTURE.md)
- [Task Lifecycle Specification](../03-workflow/02-TASK-LIFECYCLE-SPEC.md)
- [Database Design](05-DATABASE-DESIGN.md)
