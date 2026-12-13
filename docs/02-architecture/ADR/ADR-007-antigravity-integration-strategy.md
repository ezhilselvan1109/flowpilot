# ADR-007: Antigravity Integration Strategy (CLI/SDK + Experimental IDE UI)

**Document ID:** ADR-007  
**Version:** 1.1.0  
**Status:** ACCEPTED (With Unverified Runtime Tasks)

---

## Purpose and Scope

Determine how FLOWPILOT integrates with the Google Antigravity platform across CLI, Python SDK, and IDE UI surfaces.

## Context

Antigravity exposes three integration surfaces: `agy` CLI (headless `-p` / `--output-format stream-json`), `google-antigravity` Python SDK (`Agent`, `LocalAgentConfig`), and `Antigravity IDE` (VS Code-based Electron application). Local environment inspection confirmed `Antigravity IDE` is installed, whereas `agy` CLI is not currently on `PATH` (`UNVERIFIED` locally), and no public external UI automation API is documented for the IDE sidebar chat.

## Decision

1. **Primary Production Adapter:** `AntigravityCliAdapter` (`agy` headless CLI) serves as the default production adapter.
2. **Secondary Programmatic Adapter:** `PythonSdkBridgeAdapter` (Optional Python SDK Bridge over IPC) supports fine-grained hooks and token telemetry.
3. **Experimental Adapter:** `AntigravityIdeUiAdapter` remains feature-flagged (`experimental: true`, disabled by default) pending the Phase 06 feasibility spike (`TASK-064`).

## Alternatives

1. **IDE UI Automation Only:** Fragile across IDE updates and unusable in headless CI environments.
2. **CLI Only (No SDK/IDE):** Forfeits programmatic `ChatResponse.cancel()` and custom Python lifecycle hooks.

## Advantages

- Headless CLI and Python SDK provide deterministic programmatic control.
- Isolating the experimental IDE adapter prevents UI fragility from impacting core reliability.

## Disadvantages

- Live CLI integration cannot be runtime-tested until `agy` is installed and verified in `TASK-061`.

## Consequences

- Every unverified CLI flag or IDE UI mechanism must remain tagged `UNVERIFIED` until proven empirically.

## Related Documents

- [Antigravity CLI and SDK Integration](../../04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [Antigravity IDE UI Automation](../../04-agent-integration/03-ANTIGRAVITY-IDE-UI-AUTOMATION.md)
- [ADR-011](ADR-011-optional-python-sdk-bridge-ipc.md)
