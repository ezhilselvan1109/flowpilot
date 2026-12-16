# EVRA UI Documentation Task Execution — FlowPilot Project File

**Project:** EVRA UI  
**Repository:** https://github.com/ezhilselvan1109/evra-ui  
**Target branch:** dev/create-document  
**Orchestrator:** FLOWPILOT  
**FlowPilot branch:** dev  
**Project brief:** docs/projects/evra-ui/EVRA-UI-PROJECT-BRIEF.md

## Project Configuration

The EVRA UI workspace will be a separate repository. Do not modify the FlowPilot core framework or overwrite its own .flowpilot configuration to adapt it to EVRA UI.

Use the following EVRA-specific project configuration when initializing a FlowPilot workspace pointed at the EVRA UI checkout:

```yaml
project:
  id: evra-ui
  name: EVRA UI — Cross-platform Component Library
  version: 0.1.0
  language: typescript
  primary_doc_language: en

paths:
  docs_dir: docs
  tasks_dir: tasks
  workflows_dir: workflows
  rules_dir: .flowpilot/rules
  templates_dir: .flowpilot/templates

defaults:
  workflow: workflows/sequential.yaml
  execution_mode: MANUAL
  sandbox_enabled: true
  max_retries: 2
  task_timeout_seconds: 900

verification:
  require_independent_verification: true
```

This is an EVRA workspace configuration proposal, not a replacement for FlowPilot's checked-in Java project configuration.

## Workflow

- Use strictly sequential DAG execution, max parallel tasks = 1.
- Phase 00–06 are documentation and planning only.
- Do not create source code or package configuration until documentation sign-off.
- Require manual approval for project scope, architecture decisions, taxonomy finalization and sign-off.
- Independent verification is mandatory for every task.
- A task can be completed only when every expected artifact exists and every verification command exits 0.
- Do not generate all component specifications in one task. Each component specification is a bounded, independently reviewable task.

## Task Phases

### Phase 00 — Project intake and source baseline
TASK-EVRA-001: Inspect source documents and repository state.
TASK-EVRA-002: Register inputs, decisions, assumptions and gaps.
TASK-EVRA-003: Document project overview, purpose, goals, scope and non-goals.
TASK-EVRA-004: Create EVRA UI glossary and terminology conventions.
TASK-EVRA-005: Phase 00 audit and approval.

### Phase 01 — Requirements
TASK-EVRA-011: Functional requirements.
TASK-EVRA-012: Non-functional requirements.
TASK-EVRA-013: Web, Next.js, React Native and Expo compatibility requirements.
TASK-EVRA-014: Accessibility and interaction requirements.
TASK-EVRA-015: User stories and use cases.
TASK-EVRA-016: Requirements traceability matrix.
TASK-EVRA-017: Phase 01 verification and sign-off.

### Phase 02 — Architecture
TASK-EVRA-021: System architecture and runtime boundaries.
TASK-EVRA-022: Monorepo and package architecture.
TASK-EVRA-023: Platform separation and adapter strategy.
TASK-EVRA-024: Hybrid component architecture.
TASK-EVRA-025: Theme and design token architecture.
TASK-EVRA-026: Styling architecture.
TASK-EVRA-027: Public API and export strategy.
TASK-EVRA-028: Build and distribution architecture.
TASK-EVRA-029: Testing architecture.
TASK-EVRA-030: Architecture Decision Records and architecture consistency audit.

### Phase 03 — Component taxonomy and specification framework
TASK-EVRA-031: Inspect and extract all categories from source UI Component Categories.txt.
TASK-EVRA-032: Normalize canonical component names and assign exactly one category per component.
TASK-EVRA-033: Build category index and catalogue documents.
TASK-EVRA-034: Create component specification template.
TASK-EVRA-035: Define component dependency and implementation priority model.
TASK-EVRA-036: Validate taxonomy against source and approve catalogue.
Then create one task per individual component specification. Task IDs should be unique and stable; define a clear convention, such as TASK-EVRA-COMP-<SLUG>. Each component task depends on taxonomy approval and its prerequisite specifications where needed.

### Phase 04 — Foundation contracts
TASK-EVRA-041: Foundation responsibilities and boundary definitions.
TASK-EVRA-042: Shared types and platform-specific contracts.
TASK-EVRA-043: Design token taxonomy and approved token specification.
TASK-EVRA-044: Theme model and provider contract.
TASK-EVRA-045: Shared utility contracts.
TASK-EVRA-046: Web CSS variable and CSS Module contracts.
TASK-EVRA-047: Native StyleSheet mapping contract.

### Phase 05 — Engineering process
TASK-EVRA-051: Component development lifecycle and status model.
TASK-EVRA-052: Component acceptance criteria and definition of done.
TASK-EVRA-053: TypeScript and coding standards.
TASK-EVRA-054: Testing standards.
TASK-EVRA-055: Documentation standards.
TASK-EVRA-056: Versioning and release policy.
TASK-EVRA-057: Contribution workflow.

### Phase 06 — Roadmap and sign-off
TASK-EVRA-061: Milestones and roadmap.
TASK-EVRA-062: Implementation dependency ordering.
TASK-EVRA-063: Generate detailed component implementation task backlog.
TASK-EVRA-064: Validate documentation links, document metadata, taxonomy, references, task DAG and completion requirements.
TASK-EVRA-065: Produce documentation completion report.
TASK-EVRA-066: Maintainer review and sign-off. Do not start implementation tasks before this gate is explicitly approved.

## Task File Convention

Use the FlowPilot task format: YAML frontmatter plus Objective, Scope, Instructions, Technical Requirements, Constraints, Expected Files, Acceptance Criteria, Verification Commands, Failure Conditions, Completion Requirements and Next Task.

Metadata fields:
- id
- title
- phase
- priority
- status
- dependencies
- execution_mode
- max_retries

Statuses should follow the FlowPilot schema. Do not invent unsupported status values.

## Phase 00 immediate task

Start with TASK-EVRA-001 and TASK-EVRA-002 only. Audit the actual EVRA UI target branch and all supplied source files. Important: the dev/create-document branch currently contains only README.md and LICENSE; preserve this finding until rechecked.

The project source includes:
- Creating a UI Library.txt (multiple supplied uploads; identify the final/latest version and relevant architecture decisions)
- UI Component Categories.txt (authoritative taxonomy input)

If source attachments are not mounted or accessible in the execution workspace, stop taxonomy extraction, record the missing input and request that it be placed in the EVRA UI repository or FlowPilot workspace. Do not fabricate the catalogue.

## Output required before further execution

Return:
1. Audited source inventory.
2. Audited target branch repository state.
3. Confirmed architectural decisions.
4. Conflicts and open questions.
5. Proposed Phase 00–06 task DAG.
6. Approval gate for the maintainer.

Do not begin implementing the library.
