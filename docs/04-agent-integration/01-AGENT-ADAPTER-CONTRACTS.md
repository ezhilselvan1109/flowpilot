# Agent Adapter Contracts

**Document ID:** DOC-401  
**Version:** 1.1.0  

---

## Purpose

This document defines the Java `AgentAdapter` Service Provider Interface (SPI) and `AgentRouter` selection contracts that decouple FLOWPILOT's core workflow engine from specific AI coding agent providers.

## Scope

Applies to `flowpilot-domain` (`dev.flowpilot.domain.spi`) and `flowpilot-adapters`.

---

## 1. Core Java Adapter Contracts

```java
package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.*;
import java.nio.file.Path;
import java.time.Duration;

public interface AgentAdapter {
    String adapterId();
    AdapterCapabilities capabilities();
    HealthStatus checkHealth();
    ExecutionHandle submit(ExecutionRequest request, AgentEventListener listener);
    void cancel(ExecutionHandle handle);
}

public record AdapterCapabilities(
    boolean supportsStreaming,
    boolean supportsCancellation,
    boolean supportsSessionResume,
    boolean supportsSandbox,
    boolean supportsStructuredJson,
    boolean experimental
) {}

public record ExecutionRequest(
    String runId,
    TaskId taskId,
    String idempotencyKey,
    RenderedPrompt prompt,
    Path workspaceRoot,
    Duration timeout,
    boolean sandboxEnabled,
    String sessionId,
    String modelOverride
) {}

public interface ExecutionHandle {
    String handleId();
    TaskId taskId();
    AgentOutcome awaitCompletion();
    boolean isDone();
}

public interface AgentEventListener {
    void onTextDelta(String delta);
    void onThoughtDelta(String delta);
    void onToolCall(String toolName, String summary);
    void onCompleted(AgentOutcome outcome);
}
```

---

## 2. `AgentRouter` Selection Rules

1. If `preferred_adapter` is set in `workflow.yaml` or `project.yaml`, `AgentRouter` evaluates `checkHealth().healthy() == true` first.
2. Adapters that do not satisfy required capabilities (`requiresSandbox`, `requiresStreaming`) are filtered out.
3. Adapters advertising `experimental == true` (such as `AntigravityIdeUiAdapter`) are never selected unless `allow_experimental_adapters: true` is explicitly configured.

---

## Related Documents

- [Antigravity CLI and SDK Integration](02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [Antigravity IDE UI Automation](03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)
- [ADR-006: Agent Adapter Abstraction](../02-architecture/ADR/ADR-006-agent-adapter-abstraction.md)
