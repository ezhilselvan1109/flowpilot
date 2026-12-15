---
id: TASK-064
title: Antigravity IDE UI Automation Investigation Spike and Experimental Adapter
phase: PHASE-06
priority: LOW
status: COMPLETED
dependencies: ["TASK-054"]
execution_mode: MANUAL
max_retries: 1
---

# Objective
Investigate officially supported or safe mechanisms to interact with `Antigravity IDE` UI (`DOC-403`), document findings, and implement a guarded experimental `AntigravityIdeUiAdapter` stub/prototype.

# Scope
Feasibility spike for `Antigravity IDE`, updating `DOC-403`, and implementing `experimental = true` adapter boundary.

# Instructions
1. Inspect `Antigravity IDE` CLI arguments (`antigravity-ide --help`) and extension/IPC capabilities without bypassing security boundaries.
2. Document verified vs unfeasible UI automation options in `DOC-403`.
3. Implement `AntigravityIdeUiAdapter` returning `AdapterCapabilities(..., experimental = true)` and failing fast with clear diagnostics if preconditions are unmet.
4. Test capability gating in `AgentRouter`.

# Technical Requirements
- Must advertise `experimental = true` in `AdapterCapabilities`.

# Constraints
- Never bypass OS/app security controls or fabricate UI selectors.

# Expected Files
- `docs/04-agent-integration/03-ANTIGRAVITY-IDE-UI-AUTOMATION.md`
- `flowpilot-adapters/src/main/java/dev/flowpilot/adapters/antigravity/ide/AntigravityIdeUiAdapter.java`
- `flowpilot-adapters/src/test/java/dev/flowpilot/adapters/antigravity/ide/AntigravityIdeUiAdapterTest.java`

# Acceptance Criteria
- Findings clearly documented; experimental flag enforced by `AgentRouter`.

# Verification Commands
- `mvn -pl flowpilot-adapters test -Dtest=AntigravityIdeUiAdapterTest`

# Failure Conditions
- Experimental adapter enabled by default or brittle OS UI hacks shipped without opt-in guard.

# Completion Requirements
- Tests pass and `DOC-403` updated.

# Next Task
- `TASK-091`
