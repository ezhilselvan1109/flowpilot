# Source Specification Analysis and Gap Report

**Document ID:** DOC-002  
**Version:** 1.1.0

## Purpose

Record the source inputs used to establish the FLOWPILOT documentation baseline, preserve confirmed decisions, and identify information that requires further verification.

## Source Inputs

The project brief identifies two source documents:
1. `Complete-Project-Specification.txt`
2. `Sequential AI Workflow Framework.txt`

Availability across inspected channels:
- **Supplied in project conversation:** Referenced by filename in the initial prompt; raw `.txt` file contents were not attached in this session.
- **Available as local/project attachments:** Not found in `D:\learning\flowpilot`, `D:\`, or `%USERPROFILE%`.
- **Committed to the Git repository:** Not present on `dev`, `main`, or in repository Git history.
- **Actually inspected during source parity analysis:** Neither file could be accessed (`0` of `2` inspected); see [Source Specification Parity Report](SOURCE-SPECIFICATION-PARITY-REPORT.md).

Consequently, `GAP-01` remains `BLOCKED` until the maintainer supplies both source `.txt` files for direct comparison against current repository requirements and architecture.

## Confirmed Decisions Preserved

- Product: reusable framework, Agent Skills, and workflow system.
- Language: Java 21 LTS.
- Build tool: Maven.
- Configuration: YAML and JSON.
- Documentation: English Markdown.
- Initial database: SQLite.
- Architecture: modular and adapter-based.
- Antigravity integration: CLI/SDK approach plus a separate experimental IDE UI automation adapter.
- Optional Python SDK bridge: a separate process boundary, not an in-process Java SDK.
- Execution modes: `MANUAL`, `AUTOMATIC`, and `HYBRID`.
- Primary interface: CLI; dashboard deferred.
- Task completion: independent verification must pass before the next task is eligible.

## Gaps and Verification Items

| ID | Item | Status | Follow-up |
|---|---|---|---|
| GAP-01 | Confirm all detailed requirements from both source `.txt` specifications match repository requirements | BLOCKED | Supply both `.txt` files and complete [Source Specification Parity Report](SOURCE-SPECIFICATION-PARITY-REPORT.md) |
| GAP-02 | Verify Antigravity CLI installation, exact flags, output schema, streaming, cancellation, and session support in the target environment | UNVERIFIED | TASK-061 |
| GAP-03 | Verify whether the IDE exposes a supported external automation/extension interface | UNVERIFIED | TASK-064 |
| GAP-04 | Select and validate Python bridge IPC contract | PROPOSED | TASK-063 and ADR-011 |
| GAP-05 | Finalize persistence migration strategy | PROPOSED | ADR-003 |
| GAP-06 | Define security and authentication requirements for any future remote dashboard | DEFERRED | Before dashboard implementation |

## Analysis Rules

- Do not invent source requirements.
- Do not silently discard conflicting requirements.
- Preserve user-confirmed decisions.
- Record unresolved decisions in ADRs.
- Distinguish official documentation, local runtime verification, assumptions, and proposals.
- Update the traceability matrix when a requirement is added or changed.

## Related Documents

- [Project Overview](00-PROJECT-OVERVIEW.md)
- [Phase 00 Completion Report](PHASE-00-COMPLETION-REPORT.md)
- [Requirements Traceability Matrix](../01-requirements/05-TRACEABILITY-MATRIX.md)
