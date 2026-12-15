# ADR-003: SQLite Initial Persistence Layer

**Document ID:** ADR-003  
**Version:** 1.1.0  
**Status:** ACCEPTED (User Confirmed; migration runner implementation PROPOSED)

---

## Purpose and Scope

Record the database selection for persisting workflow runs, task states, checkpoints, idempotency locks, and audit events.

## Context

FLOWPILOT must operate in a developer's local workspace with zero external database setup while providing ACID transactions, crash recovery, and structured querying.

## Decision

Use **SQLite** (`.flowpilot/state.db`) configured in WAL mode via `xerial/sqlite-jdbc` as the initial persistence layer, paired with a lightweight versioned SQL migration runner (`V001__*.sql`).

## Alternatives

1. **JSON/YAML State Files Only:** Human-readable, but weak under atomic multi-table updates and concurrent locking.
2. **PostgreSQL / MySQL:** Requires external server setup and degrades local zero-config developer experience.
3. **H2 Embedded DB:** Java-native, but SQLite offers broader cross-language inspection tooling (`sqlite3` CLI) and single-file portability.

## Advantages

- Zero external daemon; single portable `.db` file.
- Full ACID guarantees, `UNIQUE` idempotency constraints, and WAL concurrency.

## Disadvantages

- Not designed for high-concurrency multi-node server writes (acceptable for local sequential orchestration).

## Consequences

- Repository interfaces keep SQLite abstracted so a server-grade database can be plugged in later if needed.
- `.flowpilot/state.db` must remain ignored in `.gitignore`.

## Related Documents

- [Database Design](../05-DATABASE-DESIGN.md)
- [ADR-002](ADR-002-modular-adapter-architecture.md)
