# Non-Functional Requirements

**Document ID:** DOC-102  
**Version:** 1.1.0  

---

## Purpose

This document defines measurable quality attributes for FLOWPILOT, including performance, reliability, security, extensibility, testability, observability, and portability.

## Scope

Applies to the Java 21 runtime, SQLite persistence layer, adapter boundaries, CLI responsiveness, and long-running autonomous executions.

---

## Quality Attributes

| ID | Category | Requirement | Target Metric |
| :--- | :--- | :--- | :--- |
| **NFR-001** | **Performance** | CLI startup and read-only `status` / `validate` command response latency | `< 500 ms` (warm JVM) / `< 1.5 s` (cold start) |
| **NFR-002** | **Reliability & Durability** | Zero committed state loss across sudden process termination using SQLite WAL mode | `0` committed state loss; `100%` checkpoint recovery |
| **NFR-003** | **Idempotency** | Duplicate submission protection and safe re-runs | `0` duplicate agent invocations for the same idempotency key |
| **NFR-004** | **Extensibility** | Add a new `AgentAdapter` without modifying core `WorkflowEngine` | `1` SPI implementation registered via `ServiceLoader` / DI |
| **NFR-005** | **Portability** | Cross-platform execution on Windows, Linux, and macOS using Java 21 LTS | OS-independent path handling (`java.nio.file.Path`) |
| **NFR-006** | **Security** | Secret redaction, path-traversal prevention, and command allowlist/denylist enforcement | `0` plaintext secrets in logs or SQLite DB |
| **NFR-007** | **Auditability** | Immutable audit records for every prompt, approval, agent exit status, and verification result | `100%` events persisted in `audit_events` |
| **NFR-008** | **Testability** | Full core workflow testing offline without live LLM calls or network access | `>= 85%` line coverage via `MockAgentAdapter` |
| **NFR-009** | **Observability** | Structured JSON/text logs with `runId` and `taskId` MDC correlation identifiers | `runId` and `taskId` present in all run log lines |
| **NFR-010** | **Maintainability** | Strict modular boundaries and clean package separation | `0` circular module dependencies |
| **NFR-011** | **Scalability (Task DAG)** | Fast parsing and topological validation for large task graphs | `>= 500` tasks DAG validation in `< 200 ms` |
| **NFR-012** | **Fault Isolation** | Process failures in the optional Python SDK bridge or IDE adapter must not crash the core JVM | Out-of-process failures contained as `AdapterException` |

---

## Acceptance Criteria

- Every NFR defines a concrete, measurable target metric.
- The [Testing Strategy](../07-testing/01-TESTING-STRATEGY.md) and [Security Architecture](../02-architecture/06-SECURITY-ARCHITECTURE.md) define verification checks covering these attributes.

---

## Related Documents

- [Functional Requirements](01-FUNCTIONAL-REQUIREMENTS.md)
- [Security Architecture](../02-architecture/06-SECURITY-ARCHITECTURE.md)
- [Testing Strategy](../07-testing/01-TESTING-STRATEGY.md)
