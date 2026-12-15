# ADR-002: Modular Adapter-Based Architecture

**Document ID:** ADR-002  
**Version:** 1.1.0  
**Status:** ACCEPTED (User Confirmed)

---

## Purpose and Scope

Define how FLOWPILOT's 16 logical components are separated into clean module boundaries.

## Context

Mixing workflow orchestration, prompt engineering, persistence, verification, and AI agent integrations inside a single monolithic package makes testing difficult and couples the core engine to specific AI vendors.

## Decision

Adopt a Ports-and-Adapters (Hexagonal) architecture across seven Maven modules (`flowpilot-domain`, `flowpilot-persistence`, `flowpilot-workspace`, `flowpilot-prompt`, `flowpilot-engine`, `flowpilot-adapters`, `flowpilot-cli`), separating all 16 components behind explicit interfaces.

## Alternatives

1. **Single-Module Monolith:** Simpler initial setup, but prone to accidental cyclic coupling and dependency leaks.
2. **Distributed Microservices:** Introduces unnecessary network and operational overhead for a local developer CLI tool.

## Advantages

- `flowpilot-engine` can be tested 100% offline using `MockAgentAdapter` without live AI API calls.
- New agent adapters or a future Dashboard API can be added without modifying core engine logic.

## Disadvantages

- Multiple `pom.xml` files and boundary DTO mappings add modest boilerplate.

## Consequences

- `flowpilot-domain` must remain free of third-party runtime framework dependencies.

## Related Documents

- [System Architecture](../01-SYSTEM-ARCHITECTURE.md)
- [Component Architecture](../02-COMPONENT-ARCHITECTURE.md)
