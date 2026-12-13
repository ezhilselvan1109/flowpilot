# டொமைன் மாதிரிகள் (Domain Models)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Domain Models மற்றும் Java 21 ஒப்பந்தங்கள்  
**ஆவண எண் (Document ID):** DOC-203  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

`flowpilot-domain` module-இல் வரையறுக்கப்பட வேண்டிய முக்கிய Java 21 `record`, `enum`, மற்றும் `sealed interface` மாதிரிகளையும் அவற்றுக்கிடையேயான உறவுகளையும் துல்லியமாக வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Workflow, Task, Prompt, Agent Execution, Verification, Approval மற்றும் Audit ஆகிய அனைத்து core domain entities-களுக்கும் பொருந்தும்.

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

## 3. நிலை மாற்ற விதிகள் (Domain Invariants)

1. `TaskDefinition.maxRetries` மதிப்பு எதிர்மறையாக (`< 0`) இருக்கக் கூடாது.
2. `TaskStatus.COMPLETED` என்பது `VerificationReport.passed() == true` என உறுதிப்படுத்தப்பட்ட பின் மட்டுமே அனுமதிக்கப்படும்.
3. ஒவ்வொரு `ExecutionAttempt`-க்கும் தனித்துவமான `idempotencyKey` (`runId + ":" + taskId + ":" + attemptNumber`) இருக்கும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கூறு கட்டிடக்கலை](02-COMPONENT-ARCHITECTURE.md)
- [Task Lifecycle விவரக்குறிப்பு](../03-workflow/02-TASK-LIFECYCLE-SPEC.md)
- [தரவுத்தள வடிவமைப்பு](05-DATABASE-DESIGN.md)
