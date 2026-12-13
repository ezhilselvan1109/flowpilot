# Agent Skills Architecture

**Document ID:** DOC-502  
**Version:** 1.1.0  

---

## Purpose

This document defines the architecture of FLOWPILOT's reusable **Agent Skills (`skills/*/SKILL.md`)**, clarifies how they differ from Java application modules, and explains how they follow Antigravity's skill discovery and progressive disclosure conventions.

## Scope

Applies to all 8 Agent Skills under `skills/` and workspace skill customization layouts.

---

## 1. Key Distinction: Agent Skills vs. Java Modules

| Dimension | Java Application Modules (`src/`) | Agent Skills (`skills/*/SKILL.md`) |
| :--- | :--- | :--- |
| **What is it?** | Compiled Java 21 runtime code (`WorkflowEngine`, `VerificationEngine`) | Reusable Markdown procedural runbooks guiding AI coding agents |
| **Who executes it?** | FLOWPILOT CLI / JVM runtime | AI Coding Agent (Antigravity CLI / IDE / SDK) |
| **Portability** | Distributed as Maven JAR artifacts | Copyable or mountable into any software project regardless of language |

## 2. Skill Directory Convention

```text
skills/<skill-name>/
├── SKILL.md          # Required YAML frontmatter (name, description) + structured sections
├── references/       # Optional detailed reference docs (progressive disclosure)
├── scripts/          # Optional helper validation scripts
└── examples/         # Optional sample inputs and outputs
```

## 3. Initial Eight Reusable Skills

1. `project-planning` — Transform specifications into architecture boundaries, ADRs, and phase roadmaps.
2. `document-generation` — Author standardized, implementation-ready English technical documentation and ADRs.
3. `task-planning` — Decompose phases and specs into small, dependency-aware `TASK-XXX.md` files.
4. `prompt-generation` — Assemble deterministic, context-bounded execution and retry prompts.
5. `task-execution` — Execute a single scoped task cleanly within workspace boundaries.
6. `task-verification` — Independently verify expected files, commands, and constraints before completion.
7. `error-recovery` — Diagnose verification/agent failures, manage retries, or escalate to intervention.
8. `final-review` — Audit phase or release completeness, traceability, links, security, and test evidence.

---

## Related Documents

- [Prompt Engineering Architecture](01-PROMPT-ENGINEERING-ARCHITECTURE.md)
- [Component Architecture](../02-architecture/02-COMPONENT-ARCHITECTURE.md)
