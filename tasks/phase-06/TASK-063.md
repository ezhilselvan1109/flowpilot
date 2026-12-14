---
id: TASK-063
title: Optional Python SDK Bridge IPC Worker and Java Adapter
phase: PHASE-06
priority: MEDIUM
status: COMPLETED
dependencies: ["TASK-054"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement the optional out-of-process `PythonSdkBridgeAdapter` (Java) and `flowpilot_sdk_bridge` (Python) communicating via stdin/stdout NDJSON IPC (`ADR-011`).

# Scope
IPC protocol v1, Java `PythonSdkBridgeAdapter`, Python worker wrapping `google-antigravity` SDK (`Agent`, `LocalAgentConfig`, `ChatResponse.cancel()`), and mock-worker tests.

# Instructions
1. Define NDJSON IPC message schema (`start_turn`, `cancel`, `delta`, `completed`, `error`).
2. Implement `PythonSdkBridgeAdapter` managing the Python child process and health check (`python --version` + `google.antigravity` import check).
3. Implement `flowpilot_sdk_bridge` Python module supporting `save_dir` session resume and `UsageMetadata` reporting.
4. Test Java-to-Python IPC round-trip using a mock echo mode without requiring live Gemini API keys.

# Technical Requirements
- Finalize `ADR-011` status to `ACCEPTED` upon test completion.

# Constraints
- Must remain strictly optional; core build and `AntigravityCliAdapter` must work without Python installed.

# Expected Files
- `flowpilot-adapters/src/main/java/dev/flowpilot/adapters/pythonbridge/PythonSdkBridgeAdapter.java`
- `python-bridge/flowpilot_sdk_bridge/__init__.py`
- `python-bridge/flowpilot_sdk_bridge/worker.py`
- `flowpilot-adapters/src/test/java/dev/flowpilot/adapters/pythonbridge/PythonSdkBridgeAdapterTest.java`

# Acceptance Criteria
- IPC streaming, cancellation, and worker-crash handling tests pass using mock Python worker.

# Verification Commands
- `mvn -pl flowpilot-adapters test -Dtest=PythonSdkBridgeAdapterTest`

# Failure Conditions
- Open unauthenticated TCP ports or unhandled broken-pipe crash.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-091`
