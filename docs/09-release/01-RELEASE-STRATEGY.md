# Release Strategy

**Document ID:** DOC-901  
**Version:** 1.1.0  

---

## Purpose

This document defines Semantic Versioning rules, milestone versioning, distribution artifacts, and the release readiness gate for FLOWPILOT.

## Scope

Applies to `v0.1.0-alpha` through `v1.0.0` and subsequent releases.

---

## 1. Semantic Versioning (`MAJOR.MINOR.PATCH`)

- `0.x.y` (Pre-1.0 Milestones):
  - `0.1.0-phase00` / `0.2.0`: Documentation and Governance Foundation.
  - `0.5.0-alpha`: Core Engine + Persistence + Prompt Engine + Mock Adapter.
  - `0.8.0-beta`: Antigravity CLI Adapter + Verification + Full CLI.
  - `1.0.0`: Production-ready CLI with full E2E testing and security hardening.
- `MAJOR`: Breaking changes to `AgentAdapter` SPI or workflow/task YAML schemas.
- `MINOR`: New adapters, new CLI options, and backward-compatible features.
- `PATCH`: Bug fixes, documentation updates, and security patches.

## 2. Distribution Artifacts

1. **Executable Shaded JAR (`flowpilot-cli-<version>.jar`):** Cross-platform execution on Java 21+.
2. **OS Launcher Wrappers (`bin/flowpilot`, `bin/flowpilot.cmd`):** Packaged in GitHub Release archives.
3. **Maven Artifacts:** `dev.flowpilot:flowpilot-domain` and `flowpilot-engine` for library embedding.
4. **Skills Bundle (`skills/`):** Portable Agent Skills archive.

## 3. Release Readiness Gate

- `mvn clean verify` passes `100%` with zero skipped assertions.
- All Phase 00–10 tasks (`TASK-001` through `TASK-104`) reach `COMPLETED`.
- `CHANGELOG.md` and `README.md` are synchronized.
- SHA-256 checksums and signed Git tag (`v1.0.0`) are verified before publishing.

---

## Related Documents

- [Changelog](../../CHANGELOG.md)
- [Development Phases and Implementation Plan](../06-development/03-DEVELOPMENT-PHASES-AND-PLAN.md)
- [Testing Strategy](../07-testing/01-TESTING-STRATEGY.md)
