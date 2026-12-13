# FLOWPILOT Workspace Rule — Security Policy

**Document ID:** RULE-003  
**Version:** 1.1.0  

---

## Purpose and Scope

Mandatory security boundaries governing autonomous agent execution and `VerificationEngine` shell command evaluation.

## Rules

1. Never read or write files outside the canonical workspace root (`../` traversal and external system paths are blocked).
2. Never hardcode API keys, tokens, or passwords in source files, SQLite records, prompts, or logs; apply `SecretRedactor` at all logging and persistence boundaries.
3. Commands matching the denylist (`rm -rf /`, `git push --force`, `curl * | sh`, disk formatting) must always be rejected.
4. Keep sandbox mode enabled by default (`--sandbox`); never use `--dangerously-skip-permissions` unless explicitly authorized by user configuration.

## Related Documents

- [Security Architecture](../../docs/02-architecture/06-SECURITY-ARCHITECTURE.md)
