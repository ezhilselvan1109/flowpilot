# Development Guidelines

**Document ID:** DOC-601  
**Version:** 1.1.0  

---

## Purpose

This document establishes project-wide development rules for FLOWPILOT, including Java 21 / Maven dependency management, Git branching, Conventional Commits, Definition of Ready (DoR), Definition of Done (DoD), traceability, and the permanent English-only documentation policy.

## Scope

Applies to all phases (`PHASE-00` through `PHASE-10`) and all contributors or AI coding agents.

---

## 1. Global English Documentation Policy

**All human-readable FLOWPILOT documentation must be written in English.**

This policy applies permanently to:
- Project overviews, requirements, architecture specifications, and ADRs
- Task definitions (`tasks/phase-XX/*.md`)
- Agent Skills (`skills/*/SKILL.md`)
- Workflow YAML descriptions and inline comments
- Templates, examples, generated prompts, completion reports, and contributor guides

Technical identifiers (Java packages, class/interface names, CLI commands, YAML/JSON keys, DB columns, `TASK-XXX`, `DOC-XXX`, enum constants) must retain their exact spelling. Future documentation generation must never emit non-English human-readable prose.

## 2. Environment and Dependency Management

- **JDK:** Java 21 LTS (`<maven.compiler.release>21</maven.compiler.release>`).
- **Build Tool:** Apache Maven 3.9+ (Maven Wrapper `mvnw` recommended).
- **Dependency Policy:**
  - `flowpilot-domain` must declare **zero** third-party runtime dependencies (Java 21 stdlib only).
  - All dependency versions must be centrally managed in the parent `pom.xml` `<dependencyManagement>` block.
  - Approved core libraries: Picocli, Jackson (`jackson-databind`, `jackson-dataformat-yaml`), `xerial/sqlite-jdbc`, SLF4J + Logback, JUnit 5, AssertJ, Mockito.

## 3. Git Branching and Commit Conventions

- `main`: Protected release branch; direct pushes forbidden.
- `dev`: Active integration branch.
- Feature branches: `feat/TASK-XXX-short-slug` -> review -> `dev`.
- Commit format: `<type>(<scope>): <summary> [TASK-XXX]` (Conventional Commits).

## 4. Definition of Ready (DoR) and Definition of Done (DoD)

| Gate | Mandatory Criteria |
| :--- | :--- |
| **DoR** | Task Markdown has valid YAML frontmatter; all dependencies are `COMPLETED`; required ADRs are accepted or flagged |
| **DoD** | Implementation complete; unit/integration tests pass (`mvn verify`); style checks pass; docs and traceability updated |

## 5. End-to-End Traceability

Every PR and commit must reference its `TASK-XXX` ID, which links back to functional/non-functional requirements (`FR-XXX` / `NFR-XXX`) in [Requirements Traceability Matrix](../01-requirements/05-TRACEABILITY-MATRIX.md).

---

## Related Documents

- [Coding Standards](02-CODING-STANDARDS.md)
- [Development Phases and Implementation Plan](03-DEVELOPMENT-PHASES-AND-PLAN.md)
- [Contributing Guidelines](../../CONTRIBUTING.md)
