# FLOWPILOT — Sequential AI Task Orchestration Framework

**Document ID:** DOC-000  
**Version:** 0.2.0  
**Status:** Phase 00 — Governance and Documentation Foundation

## Purpose

FLOWPILOT is a reusable, document-driven framework for orchestrating software development tasks through AI coding agents. Developers describe a project through specifications, architecture documents, Markdown task definitions, and workflow configuration. FLOWPILOT resolves task dependencies, generates prompts, submits them to an AI agent, independently verifies the resulting work, persists execution state, and proceeds to the next eligible task.

The objective is to eliminate repetitive manual prompt submission while retaining control, traceability, and reliable completion gates.

## Problem and Solution

Large AI-assisted software projects require developers to repeatedly collect context, prepare prompts, submit them, inspect results, and decide what to do next. This process is error-prone and difficult to resume after failures.

FLOWPILOT addresses this through:
1. Document-driven project and task definitions.
2. Dependency-aware sequential execution.
3. Deterministic prompt generation from task specifications and project rules.
4. Pluggable AI-agent adapters.
5. Independent verification of files, commands, and acceptance criteria.
6. Retry, pause, resume, checkpoint, and duplicate-submission protection.

```mermaid
flowchart LR
    Docs["Project Documents"] --> Tasks["Markdown Tasks / DAG"]
    Tasks --> Engine["Workflow Engine"]
    Engine --> Prompt["Prompt Engine"]
    Prompt --> Router["Agent Router"]
    Router --> Agent["AI Coding Agent"]
    Agent --> Verify["Independent Verification"]
    Verify -->|PASS| Next["Next Eligible Task"]
    Verify -->|FAIL| Recovery["Retry / Human Intervention"]
    Recovery --> Engine
```

## Confirmed Technology Decisions

| Area | Decision |
|---|---|
| Product | Reusable framework + Agent Skills + workflow system |
| Language | Java 21 LTS |
| Build | Maven |
| Configuration | YAML and JSON |
| Documentation | English Markdown |
| Initial persistence | SQLite |
| Architecture | Modular and adapter-based |
| Antigravity integration | CLI/SDK adapter and experimental IDE UI adapter |
| Optional bridge | Separate Python SDK bridge process |
| Execution modes | MANUAL, AUTOMATIC, HYBRID |
| Primary interface | CLI |
| Future interface | Dashboard, after the core CLI is stable |

## Scope and Current Repository State

Phase 00 establishes requirements, architecture, ADRs, workflow definitions, task definitions, Agent Skills, governance rules, and validation guidance. It does not implement the Java application.

The repository currently contains the documentation foundation and a 47-task plan spanning Phase 00 through Phase 10. The implementation status must be determined from task state and verified artifacts, not inferred from the presence of planning documents.

## Repository Structure

```text
flowpilot/
├── README.md
├── CONTRIBUTING.md
├── CHANGELOG.md
├── docs/
│   ├── 00-overview/
│   ├── 01-requirements/
│   ├── 02-architecture/ADR/
│   ├── 03-workflow/
│   ├── 04-agent-integration/
│   ├── 05-prompt-engineering/
│   ├── 06-development/
│   ├── 07-testing/
│   ├── 08-operations/
│   └── 09-release/
├── .flowpilot/
│   ├── project.yaml
│   ├── workflow.yaml
│   ├── rules/
│   └── templates/
├── tasks/phase-00 ... tasks/phase-10/
├── workflows/
├── skills/
└── examples/
```

## Documentation Index

- [Project Overview](docs/00-overview/00-PROJECT-OVERVIEW.md)
- [Source Specification Analysis](docs/00-overview/01-SOURCE-SPEC-ANALYSIS.md)
- [Glossary](docs/00-overview/02-GLOSSARY.md)
- [Phase 00 Completion Report](docs/00-overview/PHASE-00-COMPLETION-REPORT.md)
- [Functional Requirements](docs/01-requirements/01-FUNCTIONAL-REQUIREMENTS.md)
- [System Architecture](docs/02-architecture/01-SYSTEM-ARCHITECTURE.md)
- [Workflow Engine Specification](docs/03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Agent Adapter Contracts](docs/04-agent-integration/01-AGENT-ADAPTER-CONTRACTS.md)
- [Prompt Engineering Architecture](docs/05-prompt-engineering/01-PROMPT-ENGINEERING-ARCHITECTURE.md)
- [Development Plan](docs/06-development/03-DEVELOPMENT-PHASES-AND-PLAN.md)
- [Testing Strategy](docs/07-testing/01-TESTING-STRATEGY.md)
- [Release Strategy](docs/09-release/01-RELEASE-STRATEGY.md)
- [Contributing Guidelines](CONTRIBUTING.md)

## Language Policy

All human-readable repository documentation, task descriptions, Agent Skill instructions, examples, comments intended for maintainers, and generated reports must be written in English. Technical identifiers, code, CLI commands, schemas, and protocol field names must retain their exact spelling. Do not translate identifiers or alter executable configuration semantics.

## Current Limitations

Antigravity CLI flags, SDK behavior, external IDE UI automation, and session-control capabilities must be verified against official documentation and the actual installed runtime before implementation. Unverified capabilities must remain explicitly marked UNVERIFIED. No adapter may be treated as production-ready merely because its design document exists.

## Getting Started

1. Review the project overview, requirements, architecture, ADRs, and Phase 00 report.
2. Validate task definitions and workflow dependencies.
3. Confirm unresolved technical decisions and environment-specific integration assumptions.
4. Start Phase 01 only after Phase 00 has been reviewed and approved.

See [CONTRIBUTING.md](CONTRIBUTING.md) for documentation, task, testing, and Git conventions.
