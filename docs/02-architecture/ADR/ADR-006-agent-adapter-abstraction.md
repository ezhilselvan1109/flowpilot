# ADR-006: `AgentAdapter` SPI and `AgentRouter` Abstraction

**Document ID:** ADR-006  
**Version:** 1.1.0  
**Status:** ACCEPTED

---

## Purpose and Scope

Define the abstraction boundary decoupling FLOWPILOT's core orchestration engine from specific AI coding agent implementations.

## Context

FLOWPILOT initially targets Antigravity CLI, the Python SDK bridge, and an experimental IDE UI adapter, while remaining open to future AI coding agents and local runtimes.

## Decision

Define the `AgentAdapter` Service Provider Interface (SPI) inside `flowpilot-domain` and introduce `AgentRouter` to select healthy adapters based on `AdapterCapabilities` (`supportsStreaming`, `supportsCancellation`, `supportsSessionResume`, `supportsSandbox`, `experimental`).

## Alternatives

1. **Direct `ProcessBuilder` CLI Calls Inside `WorkflowEngine`:** Tightly couples orchestration logic to one CLI binary and makes unit testing brittle.

## Advantages

- Allows seamless swapping between `MockAgentAdapter`, `AntigravityCliAdapter`, `PythonSdkBridgeAdapter`, and future providers without changing core engine code.

## Disadvantages

- Core engine can rely only on shared SPI capabilities and must inspect `AdapterCapabilities` for optional features.

## Consequences

- Every `AgentAdapter` implementation must pass the shared `AgentAdapterContractTest` suite (`DOC-701`).

## Related Documents

- [Agent Adapter Contracts](../../04-agent-integration/01-AGENT-ADAPTER-CONTRACTS.md)
- [ADR-007](ADR-007-antigravity-integration-strategy.md)
