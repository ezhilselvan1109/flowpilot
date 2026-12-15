---
id: TASK-033
title: Markdown and YAML Frontmatter TaskParser
phase: PHASE-03
priority: HIGH
status: COMPLETED
dependencies: ["TASK-012"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `TaskParser` in `flowpilot-workspace` to parse `tasks/phase-XX/TASK-XXX.md` YAML frontmatter and all 11 Markdown sections into `TaskDefinition`.

# Scope
Markdown task file parsing and structural validation.

# Instructions
1. Split YAML frontmatter (`--- ... ---`) and Markdown body cleanly.
2. Parse `id`, `title`, `phase`, `priority`, `status`, `dependencies`, `execution_mode`, `max_retries`.
3. Extract `# Objective`, `# Scope`, `# Expected Files`, `# Acceptance Criteria`, `# Verification Commands`, etc.
4. Reject tasks missing required frontmatter fields or empty `# Verification Commands`.

# Technical Requirements
- Support bullet items (`- \`cmd\`` or `- cmd`) cleanly when parsing `Expected Files` and `Verification Commands`.

# Constraints
- Preserve order of verification commands and instructions.

# Expected Files
- `flowpilot-workspace/src/main/java/dev/flowpilot/workspace/task/TaskParser.java`
- `flowpilot-workspace/src/test/java/dev/flowpilot/workspace/task/TaskParserTest.java`

# Acceptance Criteria
- Successfully parses this repository's `tasks/` files as a test fixture.

# Verification Commands
- `mvn -pl flowpilot-workspace test -Dtest=TaskParserTest`

# Failure Conditions
- Parser fails on valid task files or accepts malformed frontmatter silently.

# Completion Requirements
- Tests pass with exit code `0`.

# Next Task
- `TASK-034`
