# ADR-011: Optional Python SDK Bridge IPC Boundary

**Document ID:** ADR-011  
**Version:** 1.1.0  
**Status:** PROPOSED (Open Decision — To be finalized in Phase 06)

---

## Purpose and Scope

Define the inter-process communication (IPC) boundary enabling Java 21 core modules to interact optionally with the `google-antigravity` Python SDK.

## Context

The official `google-antigravity` SDK is distributed in Python (`pip install google-antigravity`) and relies on platform-specific compiled runtime binaries. Java 21 cannot invoke Python async SDK classes (`Agent`, `Conversation`, `ChatResponse`) directly in-process via standard JNI/GraalPy without fragile native bindings.

## Decision (Proposed)

`PythonSdkBridgeAdapter` in Java will spawn a dedicated Python child process (`python -m flowpilot_sdk_bridge`) communicating over **stdin/stdout Newline-Delimited JSON (NDJSON)** (`start_turn`, `cancel`, `delta`, `completed`, `error`). No network ports are opened.

## Alternatives

1. **Local Loopback HTTP/gRPC Daemon:** Introduces port allocation conflicts, daemon lifecycle management, and local authentication complexity.
2. **GraalPy / Jython In-Process:** Incompatible with the compiled binary runtime wheel shipped by `google-antigravity`.

## Advantages

- Zero open TCP ports; process lifecycle is cleanly managed via Java `ProcessHandle`.
- Preserves Python SDK streaming (`response.thoughts`, `response.tool_calls`), `ChatResponse.cancel()`, and `UsageMetadata` telemetry.

## Disadvantages

- Requires Python 3.10+ and `google-antigravity` installed when this optional adapter is enabled.

## Consequences

- The NDJSON IPC v1 schema will be finalized and validated with an echo-worker contract test in `TASK-063`.

## Related Documents

- [Antigravity CLI and SDK Integration](../../04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [ADR-007](ADR-007-antigravity-integration-strategy.md)
