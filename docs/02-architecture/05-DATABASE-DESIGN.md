# தரவுத்தள வடிவமைப்பு — SQLite (Database Design)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT SQLite தரவுத்தள வடிவமைப்பு  
**ஆவண எண் (Document ID):** DOC-205  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT-இன் execution state, checkpoints, idempotency locks, verification reports, approvals, மற்றும் audit logs ஆகியவற்றைச் சேமிப்பதற்கான SQLite தரவுத்தள schema, PRAGMA அமைப்புகள் மற்றும் migration உத்தியை வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`.flowpilot/state.db` கோப்பில் இயங்கும் SQLite 3.x Persistence Layer-க்கு பொருந்தும்.

---

## 1. SQLite Runtime Configuration (PRAGMA)

- `PRAGMA journal_mode = WAL;` (இணக்கமான read/write மற்றும் crash safety)
- `PRAGMA synchronous = NORMAL;` (WAL mode-இல் வேகம் + durability சமநிலை)
- `PRAGMA foreign_keys = ON;` (Referential integrity கட்டாயம்)
- `PRAGMA busy_timeout = 5000;` (Lock contention தடுப்பு)

---

## 2. Core SQLite DDL Schema (`V001__initial_schema.sql`)

```sql
CREATE TABLE IF NOT EXISTS schema_migrations (
    version TEXT PRIMARY KEY,
    applied_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS workflow_runs (
    run_id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL,
    workflow_id TEXT NOT NULL,
    execution_mode TEXT NOT NULL,
    status TEXT NOT NULL,
    current_task_id TEXT,
    lease_owner TEXT,
    lease_expires_at TEXT,
    started_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    completed_at TEXT
);

CREATE TABLE IF NOT EXISTS task_executions (
    run_id TEXT NOT NULL,
    task_id TEXT NOT NULL,
    phase TEXT NOT NULL,
    status TEXT NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    max_retries INTEGER NOT NULL,
    last_error TEXT,
    updated_at TEXT NOT NULL,
    PRIMARY KEY (run_id, task_id),
    FOREIGN KEY (run_id) REFERENCES workflow_runs(run_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS execution_attempts (
    attempt_id TEXT PRIMARY KEY,
    run_id TEXT NOT NULL,
    task_id TEXT NOT NULL,
    attempt_number INTEGER NOT NULL,
    idempotency_key TEXT NOT NULL UNIQUE,
    adapter_id TEXT NOT NULL,
    prompt_hash TEXT NOT NULL,
    prompt_preview TEXT,
    agent_status TEXT,
    token_total INTEGER DEFAULT 0,
    started_at TEXT NOT NULL,
    finished_at TEXT,
    FOREIGN KEY (run_id, task_id) REFERENCES task_executions(run_id, task_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS verification_reports (
    report_id TEXT PRIMARY KEY,
    attempt_id TEXT NOT NULL,
    passed INTEGER NOT NULL CHECK (passed IN (0, 1)),
    summary TEXT NOT NULL,
    details_json TEXT NOT NULL,
    verified_at TEXT NOT NULL,
    FOREIGN KEY (attempt_id) REFERENCES execution_attempts(attempt_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS approval_records (
    approval_id TEXT PRIMARY KEY,
    run_id TEXT NOT NULL,
    task_id TEXT NOT NULL,
    decision TEXT NOT NULL,
    decided_by TEXT NOT NULL,
    comment TEXT,
    decided_at TEXT NOT NULL,
    FOREIGN KEY (run_id, task_id) REFERENCES task_executions(run_id, task_id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS audit_events (
    event_id INTEGER PRIMARY KEY AUTOINCREMENT,
    run_id TEXT NOT NULL,
    task_id TEXT,
    event_type TEXT NOT NULL,
    payload_json TEXT NOT NULL,
    created_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_task_exec_status ON task_executions(run_id, status);
CREATE INDEX IF NOT EXISTS idx_audit_run ON audit_events(run_id, created_at);
```

---

## 3. Idempotency & Checkpoint Strategy

- `execution_attempts.idempotency_key` மீது `UNIQUE` constraint இருப்பதால், ஒரே `run_id + task_id + attempt_number` இருமுறை சமர்ப்பிக்கப்படுவது database அளவிலேயே தடுக்கப்படுகிறது.
- `workflow_runs.lease_owner` + `lease_expires_at` மூலம் ஒரே சமயத்தில் இரண்டு CLI செயல்முறைகள் ஒரே run-ஐ இயக்குவது தடுக்கப்படுகிறது.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Domain Models](03-DOMAIN-MODELS.md)
- [ADR-003: SQLite Persistence](ADR/ADR-003-sqlite-persistence.md)
- [Workflow Engine விவரக்குறிப்பு](../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
