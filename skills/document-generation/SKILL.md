---
name: document-generation
description: >-
  Use this skill to generate standardized, implementation-ready technical documentation, Architecture Decision Records (ADRs), and workflow/design specs with consistent metadata, diagrams, and cross-references.
---

# Documentation Generation Skill

## 1. Skill Name
`document-generation`

## 2. Description
A reusable Agent Skill for authoring standardized, implementation-ready English technical documentation, Architecture Decision Records (ADRs), and system specifications with consistent metadata, diagrams, and validated cross-references.

## 3. When to Use
- When authoring Requirements, Architecture, Database Design, Security, API Contracts, or ADR documents.
- When synchronizing documentation after adding or updating modules.

## 4. When Not to Use
- Do not substitute documentation updates for required code implementation tasks (use `task-execution`).

## 5. Required Input
- Target document type (`Requirement`, `Architecture`, `ADR`, `Runbook`).
- Technical identifiers, schemas, and verified reference facts.
- Global language policy (English prose for all human-readable content).

## 6. Execution Procedure
1. Read the matching template (e.g., `.flowpilot/templates/adr-template.md`).
2. Populate Title, Document ID, Version, Purpose, and Scope headers.
3. Author detailed, implementation-ready specifications (interfaces, schemas, state transitions) with Mermaid diagrams where appropriate.
4. Mark any unverified external CLI flags, SDK behaviors, or UI selectors explicitly as `UNVERIFIED`.
5. Verify all relative links in `Related Documents` resolve to existing files.

## 7. Expected Output
- Complete, placeholder-free English Markdown document with valid Mermaid syntax.

## 8. Validation Rules
- No empty placeholder sections (`TBD`, `TODO`).
- All human-readable prose must be written in English; technical identifiers remain untouched.
- Every ADR must contain Context, Decision, Alternatives, Advantages, Disadvantages, Consequences, and Status.

## 9. Failure Handling
- When technical details cannot be verified from official docs or workspace files, mark them `UNVERIFIED` and log an investigation task rather than guessing.

## 10. Example Usage
```text
Use the `document-generation` skill to author ADR-003 for SQLite WAL persistence in docs/02-architecture/ADR/ADR-003-sqlite-persistence.md.
```
