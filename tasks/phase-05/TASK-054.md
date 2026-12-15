---
id: TASK-054
title: AgentRouter and Capability Selection Policy
phase: PHASE-05
priority: HIGH
status: COMPLETED
dependencies: ["TASK-013", "TASK-042"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `AgentRouter` in `flowpilot-engine` to select healthy `AgentAdapter` instances based on routing policy, required capabilities, and fallback order.

# Scope
Adapter registration, health checks, capability matching, and experimental opt-in enforcement.

# Instructions
1. Register `AgentAdapter` implementations via constructor / `ServiceLoader`.
2. Filter adapters by `AdapterCapabilities` and block `experimental == true` unless explicitly enabled.
3. Support ordered fallback (`preferred_adapter` -> `fallback_adapters`).
4. Write unit tests for healthy selection, fallback, and no-healthy-adapter error.

# Technical Requirements
- Throw `AdapterUnavailableException` with clear diagnostic details when none match.

# Constraints
- Never silently invoke an experimental adapter when `allow_experimental_adapters` is `false`.

# Expected Files
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/router/AgentRouter.java`
- `flowpilot-engine/src/main/java/dev/flowpilot/engine/router/DefaultAgentRouter.java`
- `flowpilot-engine/src/test/java/dev/flowpilot/engine/router/AgentRouterTest.java`

# Acceptance Criteria
- Routing and fallback policy tests pass cleanly.

# Verification Commands
- `mvn -pl flowpilot-engine test -Dtest=AgentRouterTest`

# Failure Conditions
- Experimental adapter selected without opt-in or NPE when adapter list empty.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-055`, `TASK-061`, `TASK-063`, `TASK-064`
