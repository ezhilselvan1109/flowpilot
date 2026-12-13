# Testing Strategy

**Document ID:** DOC-701  
**Version:** 1.1.0  

---

## Purpose

This document defines the multi-layer testing strategy, test categories, offline simulation practices, and CI quality gates ensuring FLOWPILOT's reliability across all modules.

## Scope

Applies to all Java unit, integration, contract, performance, security, and E2E tests as well as Python SDK bridge tests.

---

## 1. Test Pyramid

```mermaid
flowchart TB
    E2E["E2E & Crash Recovery Tests (MockAgent + Temp SQLite)"]
    Contract["AgentAdapter Contract Tests & IPC Bridge Tests"]
    Integration["SQLite Persistence, DAG & Verification Integration Tests"]
    Unit["Unit Tests (Domain, State Machine, Prompt, Security, Parser)"]
    Unit --> Integration --> Contract --> E2E
```

## 2. Test Categories and Targets

| Category | Tools | Scope and Target Quality |
| :--- | :--- | :--- |
| **Unit Tests** | JUnit 5, AssertJ, Mockito | State transitions, DAG cycles, token budget trimming, secret redaction (`>= 85%` coverage) |
| **SQLite Integration** | Temp-dir SQLite JDBC | Schema migrations, WAL concurrency, `UNIQUE` idempotency constraint, transaction rollback |
| **Adapter Contract Tests** | Shared `AgentAdapterContractTest` | `MockAgentAdapter`, `AntigravityCliAdapter` (stub scripts), `PythonSdkBridgeAdapter` (echo worker) |
| **Golden Prompt Tests** | Snapshot Markdown assertions | `PromptEngine` deterministic SHA-256 hash and section ordering |
| **Chaos / Crash Recovery** | Simulated mid-task interruption | `COMPLETED` task skipping, stale lease recovery, zero duplicate submissions |
| **Security Tests** | Negative policy fixtures | Denylist command blocking, `../` path traversal rejection, API key redaction |

## 3. Quality Gates

- `mvn verify` (unit + integration + Checkstyle/Spotless) must exit with code `0`.
- Live AI API calls are prohibited in default CI unit/integration runs (`MockAgentAdapter` and local process stubs only); live `agy` smoke verification runs only in an explicit manual profile (`-Plive-smoke`).

---

## Related Documents

- [Non-Functional Requirements](../01-requirements/02-NON-FUNCTIONAL-REQUIREMENTS.md)
- [Coding Standards](../06-development/02-CODING-STANDARDS.md)
- [Verification and Recovery Specification](../03-workflow/03-VERIFICATION-AND-RECOVERY-SPEC.md)
