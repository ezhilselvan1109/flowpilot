# முகவர் தகவி ஒப்பந்தங்கள் (Agent Adapter Contracts)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT AgentAdapter SPI & AgentRouter Contracts  
**ஆவண எண் (Document ID):** DOC-401  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT core engine-உடன் எந்த AI coding agent-ம் (Antigravity CLI, Python SDK Bridge, Experimental IDE UI, அல்லது எதிர்கால providers) ஒரே நிலையான Java இடைமுகத்தின் வழியாகத் தொடர்பு கொள்ளும் `AgentAdapter` SPI ஒப்பந்தத்தை வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`flowpilot-domain` (`dev.flowpilot.domain.spi`) மற்றும் `flowpilot-adapters` ஆகியவற்றிற்குப் பொருந்தும்.

---

## 1. Core Java Adapter Contracts

```java
package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Flow;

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

## 2. AgentRouter Selection Rules

1. பயனர் `workflow.yaml` அல்லது `project.yaml`-இல் `preferred_adapter` கொடுத்திருந்தால் முதலில் அது health check (`checkHealth().healthy() == true`) மூலம் சரிபார்க்கப்படும்.
2. தேவையான capabilities (`requiresSandbox`, `requiresStreaming`) பொருந்தாத adapters வடிகட்டப்படும்.
3. `experimental == true` கொண்ட adapters (`AntigravityIdeUiAdapter`) explicit opt-in config (`allow_experimental_adapters: true`) இல்லாமல் தேர்ந்தெடுக்கப்படாது.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Antigravity CLI & SDK Integration](02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [Antigravity IDE UI Automation](03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)
- [ADR-006: Agent Adapter Abstraction](../02-architecture/ADR/ADR-006-agent-adapter-abstraction.md)
