---
id: TASK-061
title: Antigravity CLI (agy) Runtime Verification Spike
phase: PHASE-06
priority: HIGH
status: COMPLETED
dependencies: ["TASK-054"]
execution_mode: MANUAL
max_retries: 1
---

# Objective
Verify the locally installed `agy` CLI binary, exact flags (`-p`, `--output-format stream-json`, `--conversation`, `--sandbox`), stdin prompt streaming behavior, and actual NDJSON event schema (`DOC-402` UNVERIFIED items).

# Scope
Empirical CLI probing and updating `docs/04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md` with verified schemas.

# Instructions
1. Verify `agy --version` and `agy --help` in the target environment.
2. Test headless `-p` with `--output-format json` and `--output-format stream-json`.
3. Capture exact JSON field names for status, response text, usage metadata, conversation ID, and errors.
4. Update `DOC-402` replacing `UNVERIFIED` markers with verified schemas or documented workarounds.

# Technical Requirements
- Record exact `agy` version tested.

# Constraints
- Never bypass authentication or safety prompts; document any auth prerequisites clearly.

# Expected Files
- `docs/04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md`
- `flowpilot-adapters/src/test/resources/fixtures/agy-stream-sample.ndjson`

# Acceptance Criteria
- Exact `agy` CLI flags and NDJSON fixture captured and verified.

# Verification Commands
- `python -c "import pathlib; assert pathlib.Path('flowpilot-adapters/src/test/resources/fixtures/agy-stream-sample.ndjson').exists()"`

# Failure Conditions
- `agy` binary missing or undocumented breaking flag behavior.

# Completion Requirements
- Fixture captured and `DOC-402` updated with verified findings.

# Next Task
- `TASK-062`
