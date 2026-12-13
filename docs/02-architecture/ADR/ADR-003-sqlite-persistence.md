# ADR-003: SQLite Initial Persistence Layer

**ஆவணத் தலைப்பு (Document Title):** ADR-003 — SQLite Persistence  
**ஆவண எண் (Document ID):** ADR-003  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (User Confirmed; Migration runner choice PROPOSED)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

Workflow runs, task states, checkpoints, idempotency keys, மற்றும் audit logs-க்கான ஆரம்பத் தரவுத்தளத் தேர்வைப் பதிவு செய்தல்.

## Context

FLOWPILOT ஒரு developer-ன் உள்ளூர் workspace-இல் zero-setup உடன் இயங்க வேண்டும்; அதே சமயம் crash recovery, ACID transactions, மற்றும் structured querying தேவை.

## Decision

ஆரம்பத் தரவுத்தளமாக **SQLite** (`.flowpilot/state.db`) WAL mode-இல் `xerial/sqlite-jdbc` வழியாகப் பயன்படுத்தப்படும். Schema version மேலாண்மைக்கு lightweight versioned SQL migration runner (`V001__*.sql` in `PersistenceLayer`) பரிந்துரைக்கப்படுகிறது.

## Alternatives

1. **JSON/YAML State Files only:** மனிதர் படிக்க எளிது, ஆனால் atomic multi-table update மற்றும் concurrent lock பாதுகாப்பு பலவீனமானது.
2. **PostgreSQL / MySQL:** வெளிப்புற server installation தேவைப்படுவதால் local CLI developer experience பாதிக்கப்படும்.
3. **H2 Embedded DB:** Java-native ஆனால் file format locking மற்றும் external CLI/GUI tools (`sqlite3`) மூலம் inspect செய்யும் எளிமை SQLite-இல் அதிகம்.

## Advantages

- Zero external database daemon; ஒரு single `.db` கோப்பு.
- Full ACID transactions, `UNIQUE` constraint வழியாக idempotency, மற்றும் WAL mode.

## Disadvantages

- High multi-writer concurrency-க்கு ஏற்றதல்ல (தற்போதைய local sequential orchestration-க்கு போதுமானது).

## Consequences

- Repository pattern மூலம் abstraction பராமரிக்கப்படுவதால் எதிர்காலத்தில் enterprise server-க்கு Postgres தேவைப்பட்டால் மாற்ற முடியும்.
- SQLite binary file `.gitignore`-இல் சேர்க்கப்பட வேண்டும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [தரவுத்தள வடிவமைப்பு](../05-DATABASE-DESIGN.md)
- [ADR-002](ADR-002-modular-adapter-architecture.md)
