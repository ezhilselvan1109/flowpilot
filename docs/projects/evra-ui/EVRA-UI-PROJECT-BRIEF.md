# EVRA UI Documentation Foundation — FlowPilot Project Brief

You are working in the EVRA UI repository. This is a documentation-first engineering project for a cross-platform component library. Follow the approved architecture and the repository task files exactly. Do not implement library source code in the documentation foundation phase.

## Project identity and decisions

- Product: EVRA UI.
- Source language: TypeScript.
- Consumer languages: JavaScript and TypeScript.
- Repository: pnpm + Turborepo monorepo.
- Platforms: React web, Next.js, React Native, Expo.
- Architecture: hybrid headless foundation + styled components.
- Platform rule: share contracts, tokens, theme model, platform-independent logic; keep DOM/web and React Native implementations separate.
- Web styling: CSS Modules + CSS Variables.
- Native styling: React Native StyleSheet.
- Themes: common design system, separate web/native provider adapters.
- Planned component catalogue: 50 canonical categories, from the attached UI Component Categories source. Preserve its exact category and component naming when that source is present. If not present in the execution workspace, mark the catalogue input as missing and do not invent category entries.
- Project repository branch: dev/create-document.
- FlowPilot orchestration repository branch: dev.

## FlowPilot execution policy

FlowPilot's own project uses Java 21/Maven. That is specific to FlowPilot and MUST NOT be copied as EVRA UI's toolchain. For EVRA UI, use TypeScript, pnpm, Turborepo, React, Next.js, React Native, Expo, CSS Modules, CSS Variables and StyleSheet as appropriate.

Follow the attached project workflow configuration and task conventions:
- Strict Markdown documentation with YAML frontmatter on task documents.
- Sequential dependency DAG; never start a task until its dependencies are completed and independently verified.
- Documentation-only foundation tasks must not create implementation source files or package configurations.
- Every task has explicit scope, expected files, acceptance criteria and verification commands.
- Report only observed validation outputs.
- Never fabricate or silently fill missing source details.
- Record architectural choices and unresolved questions as ADRs.
- Maintain requirement-to-document-to-task-to-verification traceability.
- English documentation with stable IDs, versions, and links.
- Use MANUAL approval for architectural decisions and critical gates; hybrid/automatic mode only for low-risk bounded documentation tasks when explicitly configured.
- Do not mark work complete based only on agent claims; independent verification must pass.

## Architecture documents to produce

Create the EVRA UI docs tree in docs/:
00-overview/
  00-PROJECT-OVERVIEW.md
  01-PRODUCT-SCOPE-AND-GOALS.md
  02-SOURCE-INPUT-REGISTER.md
  03-GLOSSARY.md
01-requirements/
  01-FUNCTIONAL-REQUIREMENTS.md
  02-NON-FUNCTIONAL-REQUIREMENTS.md
  03-PLATFORM-COMPATIBILITY-REQUIREMENTS.md
  04-ACCESSIBILITY-REQUIREMENTS.md
  05-USER-STORIES-AND-USE-CASES.md
  06-REQUIREMENTS-TRACEABILITY-MATRIX.md
02-architecture/
  01-SYSTEM-ARCHITECTURE.md
  02-MONOREPO-AND-PACKAGE-ARCHITECTURE.md
  03-PLATFORM-BOUNDARIES.md
  04-COMPONENT-ARCHITECTURE.md
  05-THEME-AND-TOKEN-ARCHITECTURE.md
  06-STYLING-ARCHITECTURE.md
  07-PUBLIC-API-AND-EXPORTS.md
  08-BUILD-AND-DISTRIBUTION.md
  09-TESTING-ARCHITECTURE.md
  ADR/README.md
  ADR/ADR-001-hybrid-component-architecture.md
  ADR/ADR-002-cross-platform-package-strategy.md
  ADR/ADR-003-styling-strategy.md
  ADR/ADR-004-design-token-and-theme-model.md
  ADR/ADR-005-component-specification-first.md
03-component-catalogue/
  00-CATEGORY-INDEX.md
  one file per each canonical category (after inspecting the supplied UI Component Categories.txt)
04-component-specifications/
  COMPONENT-SPECIFICATION-TEMPLATE.md
  one specification per component, generated only after category catalogue is validated
05-foundation/
  01-FOUNDATION-RESPONSIBILITIES.md
  02-SHARED-TYPES-AND-CONTRACTS.md
  03-DESIGN-TOKEN-SPECIFICATION.md
  04-THEME-CONTRACT.md
  05-UTILITY-CONTRACTS.md
06-engineering-process/
  01-COMPONENT-DEVELOPMENT-LIFECYCLE.md
  02-COMPONENT-ACCEPTANCE-CRITERIA.md
  03-CODING-STANDARDS.md
  04-TESTING-STANDARDS.md
  05-DOCUMENTATION-STANDARDS.md
  06-RELEASE-AND-VERSIONING.md
  07-CONTRIBUTION-GUIDE.md
07-planning/
  01-MILESTONES-AND-ROADMAP.md
  02-IMPLEMENTATION-DEPENDENCY-ORDER.md
  03-INITIAL-FOUNDATION-BACKLOG.md
08-audit/
  DOCUMENTATION-COMPLETION-REPORT.md
  DOCUMENTATION-SIGN-OFF-REPORT.md

Use document IDs EVRA-DOC-xxx, ADR-xxx, EVRA-FR-xxx, EVRA-NFR-xxx, EVRA-TASK-xxx and EVRA-COMP-xxx. Every technical document must include Document ID, Version, Status, Purpose, Scope, Content, Acceptance Criteria, and Related Documents where appropriate.

## Required task phase sequence

PHASE-00 — source and project baseline:
- Inventory all supplied source documents and repository state.
- Extract only supported project identity, architectural decisions, constraints and component taxonomy.
- Record inaccessible or ambiguous inputs in a gap register.
- Establish project overview, scope, glossary, and source input register.

PHASE-01 — requirements:
- Functional requirements.
- Non-functional requirements.
- Web/native/Next.js/Expo compatibility.
- Accessibility and interaction requirements.
- User stories, use cases, traceability matrix.

PHASE-02 — system architecture:
- Architecture overview and diagrams.
- Monorepo/package responsibility and dependency graph.
- Platform boundaries and adapters.
- Component architecture and hybrid behavior/presentation split.
- Theme, tokens, styling, API, build and testing architecture.
- ADRs and decision log.

PHASE-03 — component taxonomy and specifications:
- Parse source category document exactly.
- Build canonical category inventory.
- Deduplicate component ownership without losing aliases or source terminology.
- Define specification template.
- Specify components one at a time in dependency/priority order.
- Do not assume every component needs a headless primitive; classify as styled-only, headless+styled, or styled-with-basic-behavior based on behavior complexity.
- Record web/native availability and platform differences.

PHASE-04 — foundation contracts:
- Core/shared types and platform-neutral utilities.
- Token taxonomy and token values only where decisions are approved.
- Theme contract, color schemes and provider responsibilities.
- Web CSS variable contract and native StyleSheet mapping.
- Shared contracts must not import React DOM or React Native.

PHASE-05 — engineering process:
- Component lifecycle, acceptance gates, coding, testing, documentation, release and contribution standards.
- Each component moves through planned -> specified -> designed -> implemented-web/native -> tested -> documented -> stable, with explicit status definitions.

PHASE-06 — planning and task generation:
- Milestones and implementation dependency order.
- Detailed sequential tasks with explicit file scope and commands.
- A task DAG validated for missing dependencies and cycles.
- A documentation completion and sign-off report before implementation begins.

## Component specification standard

Every component specification should include:
1. Identity: name, canonical category, description, purpose, use cases, non-goals.
2. Platform availability: web, Next.js, React Native, Expo; platform differences.
3. Layer classification: styled-only, headless+styled, styled with basic behavior.
4. Composition: root/subcomponents, composition examples, dependencies.
5. API: TypeScript props, defaults, callbacks/events, slots/render props where appropriate.
6. State: controlled/uncontrolled model and transition rules.
7. Variants, sizes, semantic colors, responsive props if applicable.
8. States: default, hover, focus-visible, pressed, selected, disabled, loading, invalid, read-only as relevant.
9. Behavior and keyboard interactions.
10. Accessibility: semantic elements/roles, accessible name, ARIA/native accessibility, focus management.
11. Styling: theme tokens, CSS Modules/CSS variables, native StyleSheet, customization hooks.
12. Testing: unit, interaction, accessibility, visual, SSR/Next.js, native checks as relevant.
13. Dependencies and implementation order.
14. Acceptance criteria and definition of done.
15. Examples for web and native where supported.
16. Open questions and ADR references.

Do not invent props for every component. Specify props based on semantics, platform conventions, and researched references. Mark proposed API choices as PROPOSED until approved. Avoid imposing a universal prop on components when it does not make semantic sense.

## Documentation quality requirements

- Keep concise but sufficiently detailed engineering documents.
- Use Mermaid diagrams for architecture and dependency flow where useful.
- Use tables for requirement IDs, API properties, support matrices, and decisions.
- Use relative Markdown links and validate them.
- Use stable naming, exact package names, and consistent terminology.
- Include examples in TypeScript/TSX; use JavaScript usage examples when illustrating consumer experience.
- Distinguish APPROVED, PROPOSED, DEFERRED and UNVERIFIED decisions.
- Don't describe future functionality as implemented.
- Include references to source files and external library patterns, but do not copy source code wholesale.
- Compare reference projects by architectural concern: MUI (theme/styled API), Radix UI (headless primitives/accessibility), Base UI (unstyled behavior/composition), Tamagui (cross-platform strategy). Clearly label observations vs EVRA decisions.

## Initial implementation guardrail

This work is documentation and planning only. Do not create:
- package.json, pnpm-workspace.yaml, turbo.json, tsconfig files
- packages/* source files
- apps/* application source
- component TSX/CSS implementation
- generated registry implementation

Those belong to later approved implementation tasks.

## Completion gate

Before implementation starts, verify:
- All source inputs are registered; missing sources are explicitly logged.
- Architecture decisions are documented and status-labelled.
- Component categories match the source file exactly.
- Every component has exactly one canonical category.
- All requirements map to design documents and planned tasks.
- Each specification meets the template.
- Internal links resolve.
- Task DAG has no missing IDs or cycles.
- Documentation-only phase contains no library implementation source/config files.
- Documentation completion and maintainer sign-off reports record actual checks.

Do not begin creating files immediately. First perform a concise source/repository audit and return the proposed documentation structure, discrepancies, gaps, and phase plan for maintainer approval.