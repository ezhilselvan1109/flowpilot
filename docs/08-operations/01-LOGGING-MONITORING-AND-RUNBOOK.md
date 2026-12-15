# Operations, Logging, Monitoring, and Runbook

**Document ID:** DOC-801  
**Version:** 1.2.0  

---

## Purpose

This document defines FLOWPILOT's logging architecture, audit trails, SQLite backup/recovery procedures, and operational troubleshooting runbook.

## Scope

Applies to `.flowpilot/logs/`, `.flowpilot/state.db`, and CLI runtime troubleshooting.

---

## 1. Logging and Audit Architecture

- **Console Log:** Human-readable concise progress output (`INFO`/`WARN`/`ERROR`).
- **Structured File Log (`.flowpilot/logs/flowpilot.jsonl`):** JSON lines (rolled under `.flowpilot/logs/archive/flowpilot.%d{yyyy-MM-dd}.%i.jsonl.gz`) containing `timestamp`, `level`, `loggerName`, `mdc` (`runId`, `taskId`), `message`, `formattedMessage`, and redacted content (`SecretRedactor`).
- **Immutable Audit Trail:** The SQLite `audit_events` table records every state transition, approval decision, agent invocation, and verification outcome.

## 2. Troubleshooting Runbook

| Symptom | Root Cause | Resolution |
| :--- | :--- | :--- |
| **`LeaseConflictException`** | A prior CLI process terminated unexpectedly leaving a stale run lease | Confirm no active process is running, then execute `flowpilot resume --run <runId> --force-claim` |
| **`PAUSED_FOR_INTERVENTION`** | `max_retries` exhausted or a non-retryable security/config error occurred | Inspect `flowpilot status --run <runId> --json`, fix the underlying issue, and run `flowpilot resume --run <runId> [--reset-retries]` |
| **`agy binary not found`** | `agy` CLI is not installed or missing from `PATH` | Install `agy` and verify `PATH`, or switch to `--adapter python-sdk-bridge` / `mock` |
| **SQLite `SQLITE_BUSY`** | An external process holds a long lock on `.flowpilot/state.db` | Ensure read-only tools use WAL mode and verify `busy_timeout=5000` |

## 3. SQLite Backup and Recovery

Before critical runs or manual DB inspection, create a hot backup safely:
```text
sqlite3 .flowpilot/state.db ".backup '.flowpilot/state.db.bak'"
```

---

## Related Documents

- [Database Design](../02-architecture/05-DATABASE-DESIGN.md)
- [Security Architecture](../02-architecture/06-SECURITY-ARCHITECTURE.md)
- [Error Recovery Skill](../../skills/error-recovery/SKILL.md)
