# Testing Strategy

**Document ID:** DOC-701  
**Version:** 1.2.0  
**Last Updated:** 2026-12-14  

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

- `mvn verify` (unit + integration + E2E + packaging checks) must exit with code `0`.
- Live AI API calls are prohibited in default CI unit/integration runs (`MockAgentAdapter` and local process stubs only); live `agy` smoke verification runs only in an explicit manual profile (`-Plive-smoke`).

---

## 4. Measured Performance Benchmarks (`TASK-093`)

Measured on Windows (Java `21.0.7`, Apache Maven `3.9.16`) via `mvn -pl flowpilot-workspace,flowpilot-prompt -am test -Dtest=*PerformanceTest -Dsurefire.failIfNoSpecifiedTests=false` after JIT warm-up:

| Benchmark | Workload | Observed Measurements | SLA / Target & Notes |
| :--- | :--- | :--- | :--- |
| **`TaskGraphPerformanceTest` — In-memory DAG (`N=500`)** | 500 synthetic tasks, parallel lanes + cross-links | `min=5.84 ms`, `median=9.75 ms`, `max=13.31 ms` | **PASS** (`NFR-011`: `< 200 ms` after warm-up) |
| **`TaskGraphPerformanceTest` — Markdown parse + DAG (`N=500`)** | 500 raw Markdown/YAML task payloads (`TaskParser` + `TaskGraph`) | `min=53.31 ms`, `median=66.43 ms`, `max=83.77 ms` | **PASS** (`< 200 ms` after warm-up) |
| **`TaskGraphPerformanceTest` — Linear scaling (`N=2000`, `4x`)** | 2,000 synthetic tasks in Kahn's topological sort | `min=23.29 ms`, `median=25.29 ms`, `max=33.24 ms` | **PASS** (`2.59x` ratio for `4x` scale; linear `O(V + E)` confirmed) |
| **`TaskGraphPerformanceTest` — Full disk + containment (`N=500`)** | Temp workspace discovery + segment-by-segment symlink containment + YAML parse | `2726.69 ms` (post-warmup Windows NTFS run; class elapsed `11.09 s`) | Filesystem realpath checks dominate Windows NTFS latency; in-memory DAG & parser remain `< 100 ms` |
| **`TokenBudgeterPerformanceTest` — Adversarial heavy trim** | 25 dependency summaries + 3 large rule docs + 180-line redacted failure log (`1,500`-token hard cap) | `min=582.34 ms`, `median=612.34 ms`, `max=624.85 ms` (class elapsed `6.493 s`) | **PASS** (`P0` preserved, `P3/P2` trimmed, secrets redacted, deterministic SHA-256 hash) |

---

## Related Documents

- [Non-Functional Requirements](../01-requirements/02-NON-FUNCTIONAL-REQUIREMENTS.md)
- [Coding Standards](../06-development/02-CODING-STANDARDS.md)
- [Verification and Recovery Specification](../03-workflow/03-VERIFICATION-AND-RECOVERY-SPEC.md)
