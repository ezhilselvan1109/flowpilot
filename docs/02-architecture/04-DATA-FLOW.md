# Data Flow Architecture

**Document ID:** DOC-204  
**Version:** 1.1.0  

---

## Purpose

This document describes how project specifications, task definitions, prompts, agent responses, verification results, and checkpoints flow through FLOWPILOT during execution and error recovery.

## Scope

Covers configuration loading, the orchestration loop, the verification feedback loop, and the SQLite audit pipeline.

---

## 1. End-to-End Orchestration Data Flow

```mermaid
flowchart TD
    A[".flowpilot/project.yaml + workflows/*.yaml"] --> B["ProjectManager & WorkflowParser"]
    C["tasks/phase-XX/*.md"] --> D["TaskManager (Markdown + Frontmatter -> DAG)"]
    B --> E["WorkflowEngine"]
    D --> E
    E --> F{"ApprovalManager (Mode Check)"}
    F -->|Approved / Auto| G["PromptEngine"]
    D --> G
    H[".flowpilot/rules/ & templates/"] --> G
    I[("SQLite Checkpoint & Prior Results")] --> G
    G --> J["RenderedPrompt + IdempotencyKey"]
    J --> K["AgentRouter -> Selected AgentAdapter"]
    K --> L["AI Coding Agent Execution"]
    L --> M["Workspace Changes"]
    M --> N["VerificationEngine"]
    N -->|PASS| O["Mark COMPLETED + Save Checkpoint"]
    N -->|FAIL| P["RetryAndRecoveryEngine"]
    P -->|Retry Allowed| G
    P -->|Retries Exhausted| Q["PAUSED_FOR_INTERVENTION"]
```

---

## 2. Error-Context Feedback Flow (Retry Loop)

When a task fails during the `VERIFYING` stage:
1. `VerificationEngine` captures the failing command, exit code, and a redacted, line-bounded summary of `stderr`/`stdout` into `FailureDetails`.
2. `ExecutionStateManager` persists this failure record in SQLite (`verification_reports` and `task_executions.last_error`).
3. On the subsequent `RETRYING -> RUNNING` cycle, `PromptEngine` injects `FailureDetails` into the `## Previous Verification Failure` section of the next prompt sent to the AI agent.

---

## Related Documents

- [System Architecture](01-SYSTEM-ARCHITECTURE.md)
- [Workflow Engine Specification](../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Prompt Engineering Architecture](../05-prompt-engineering/01-PROMPT-ENGINEERING-ARCHITECTURE.md)
