---
id: TASK-014
title: Structured SLF4J Logging and SecretRedactor Foundation
phase: PHASE-01
priority: HIGH
status: COMPLETED
dependencies: ["TASK-012"]
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Implement `SecretRedactor` utility and Logback structured logging configuration with `runId`/`taskId` MDC correlation.

# Scope
`SecretRedactor` in `flowpilot-domain` (or shared utility) and `logback.xml` in `flowpilot-cli`.

# Instructions
1. Implement regex-based `SecretRedactor` masking API keys (`AIza...`, `sk-...`, `ghp_...`, `Bearer ...`, password key-value pairs).
2. Configure Logback console + JSONL file appenders with MDC fields.
3. Add thorough unit tests for redaction edge cases.

# Technical Requirements
- Redacted output replaces sensitive tokens with `***REDACTED***`.

# Constraints
- Must never mutate or corrupt non-secret Java stack traces or file paths.

# Expected Files
- `flowpilot-domain/src/main/java/dev/flowpilot/domain/security/SecretRedactor.java`
- `flowpilot-domain/src/test/java/dev/flowpilot/domain/security/SecretRedactorTest.java`
- `flowpilot-cli/src/main/resources/logback.xml`

# Acceptance Criteria
- Secret redaction tests pass for all supported token patterns.

# Verification Commands
- `mvn -pl flowpilot-domain test -Dtest=SecretRedactorTest`

# Failure Conditions
- Any sample secret leaks unmasked in test assertions.

# Completion Requirements
- Redaction tests pass with exit code `0`.

# Next Task
- `TASK-015`, `TASK-083`
