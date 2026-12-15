-- FLOWPILOT Initial SQLite Schema (DOC-205 V001)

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
