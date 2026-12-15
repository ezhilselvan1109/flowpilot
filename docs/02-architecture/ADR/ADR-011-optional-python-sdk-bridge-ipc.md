# ADR-011: Optional Python SDK Bridge IPC Boundary

**Document ID:** ADR-011  
**Version:** 1.2.0  
**Status:** ACCEPTED (IPC v1 Contract Verified; Live `google-antigravity` SDK Runtime Optional)

---

## Purpose and Scope

Define the inter-process communication (IPC) boundary enabling Java 21 core modules to interact optionally with the `google-antigravity` Python SDK.

## Context

The official `google-antigravity` SDK is distributed in Python (`pip install google-antigravity`) and relies on platform-specific compiled runtime binaries. Java 21 cannot invoke Python async SDK classes (`Agent`, `Conversation`, `ChatResponse`) directly in-process via standard JNI/GraalPy without fragile native bindings.

## Decision

`PythonSdkBridgeAdapter` in Java spawns an optional dedicated Python child process (`python -m flowpilot_sdk_bridge.worker`) communicating over **stdin/stdout Newline-Delimited JSON (NDJSON)** (`start_turn`, `cancel`, `delta`, `completed`, `error`). Zero network or loopback TCP ports are opened.

## Alternatives

1. **Local Loopback HTTP/gRPC Daemon:** Introduces port allocation conflicts, daemon lifecycle management, and local authentication complexity.
2. **GraalPy / Jython In-Process:** Incompatible with the compiled binary runtime wheel shipped by `google-antigravity`.

## Advantages

- Zero open TCP ports; process lifecycle is cleanly managed via Java `ProcessHandle`.
- Preserves Python SDK streaming (`response.thoughts`, `response.tool_calls`), `ChatResponse.cancel()`, `save_dir` session resume, and `UsageMetadata` telemetry.
- Core FLOWPILOT builds and CLI execution remain fully functional when Python or `google-antigravity` is not installed.

## Disadvantages & Remaining Verification Gaps

- Requires Python 3.10+ and `pip install google-antigravity` when this optional adapter is enabled for live model inference.
- `PythonSdkBridgeAdapterTest` verifies the NDJSON IPC v1 contract, cancellation, and worker-crash handling against the real `flowpilot_sdk_bridge.worker --mock` Python worker (and pure-Java fallback), whereas live `google.antigravity.Agent` calls remain unverified at runtime on hosts without `google-antigravity` installed.

## Consequences

- NDJSON IPC v1 (`start_turn`, `cancel`, `delta`, `completed`, `error`) is finalized and regression-tested in `TASK-063`.

## Related Documents

- [Antigravity CLI and SDK Integration](../../04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [ADR-007](ADR-007-antigravity-integration-strategy.md)
