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

### 3.1 Maintainer Quality & Platform Policies (`RW-04`, `2026-12-15`)

#### Checkstyle / Spotless Waiver for `v1.0.0`
- **Decision:** Explicitly **WAIVE** automated Checkstyle and Spotless enforcement for `v1.0.0`.
- **Scope:** Applies to Maven build/verify quality gates on `v1.0.0` only; does **not** waive `maven-enforcer-plugin` (`3.5.0`), Java 21 compilation, unit/integration/contract/E2E tests, security tests (`SecurityPolicyEnforcer`, `SecurityFilter`, `SecretRedactor`, symlink containment), ESLint/TypeScript/Vitest/Playwright frontend checks, `python-bridge` `unittest`, or required CI workflows.
- **Rationale:** Parent [`pom.xml`](../../pom.xml) only declares `maven-checkstyle-plugin` (`3.6.0`) inside `<pluginManagement>` with no `<execution>` binding or custom `checkstyle.xml`, and Spotless is absent. Introducing an arbitrary ruleset and reformatting the entire Java codebase immediately prior to `v1.0.0` would introduce unnecessary diff noise without a pre-approved baseline ruleset.
- **Technical Impact & Limitations:** Enforced build validation relies on `maven-enforcer-plugin` (`RequireJavaVersion`, `RequireMavenVersion`, `BanDuplicatePomDependencyVersions`) and manual code compliance against [`DOC-602`](../06-development/02-CODING-STANDARDS.md). No claim is made that Checkstyle or Spotless formatting checks passed.
- **Future Considerations:** Temporary for `v1.0.0`; adding automated enforcement in `v1.1.0+` requires an explicitly approved `checkstyle.xml` / Spotless profile aligned with `DOC-602` and CI execution binding.

#### Windows Unprivileged Symlink Test Skips & Linux CI Coverage
- **Decision:** **ACCEPT** the `7` OS-conditional `Assumptions` skips when running Maven on unprivileged Windows environments, relying on Linux CI (`ubuntu-latest`) for execution coverage of filesystem symbolic-link containment tests.
- **Scope & Exact Skipped Tests (Unprivileged Windows):**
  1. `DocumentManagerTest.shouldRejectExternalAndDanglingSymlinksWhenOsPermitsSymbolicLinks` (`flowpilot-workspace`)
  2. `ProjectManagerTest.shouldEnforceSymlinkContainmentForConfiguredPathsAndProjectYaml` (`flowpilot-workspace`)
  3. `TaskGraphTest.shouldRejectExternalSymlinksDuringTaskDiscoveryWhenOsPermitsSymlinks` (`flowpilot-workspace`)
  4. `TaskParserTest.shouldRejectSymlinkedTaskFilesOutsideWorkspaceWhenOsPermitsSymlinks` (`flowpilot-workspace`)
  5. `SecurityPolicyEnforcerTest.rejectsSymlinkEscapeWhenSupportedByOperatingSystem` (`flowpilot-engine`)
  6. `FileExistsVerifierTest.enforcesRealFilesystemSymlinkEscapeRejectionWhenSupportedByOs` (`flowpilot-engine`)
  7. `ServerConfigAndRegistryTest.rejectsSymlinkedWorkspaceRootWhenOsPermitsSymlinks` (`flowpilot-server`, `-Pdashboard`)
- **Rationale:** Standard non-elevated Windows user tokens without `SeCreateSymbolicLinkPrivilege` (or Windows Developer Mode) receive `FileSystemException`/`SecurityException` from `Files.createSymbolicLink`. The tests intentionally use JUnit `Assumptions` to skip cleanly when the OS refuses symlink creation rather than silently passing or omitting symlink assertions.
- **Technical Impact, Validation & Limitations:** All `7` tests remain active and unmodified wherever OS symlink privileges exist. Local unprivileged Windows runs report `6` skipped tests in `mvn clean verify` (`7` with `-Pdashboard`). [`.github/workflows/dashboard-ci.yml`](../../.github/workflows/dashboard-ci.yml) runs `mvn -B -ntp -Pdashboard clean package` on `ubuntu-latest` followed by a Surefire XML gate asserting all `7` symlink test cases executed and passed with zero skips. Branch integration (`ui` -> `dev`, `RW-05`) is additionally required before `.github/workflows/ci.yml` reflects Linux coverage on `dev`.
- **Future Considerations:** Windows developers needing local symlink execution should enable Windows Developer Mode or `SeCreateSymbolicLinkPrivilege`.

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
