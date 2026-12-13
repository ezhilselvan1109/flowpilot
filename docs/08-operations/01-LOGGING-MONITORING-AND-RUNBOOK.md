# செயல்பாடு, பதிவு மற்றும் கண்காணிப்பு வழிகாட்டி (Operations, Logging & Runbook)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Operations, Logging & Troubleshooting Runbook  
**ஆவண எண் (Document ID):** DOC-801  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT-ஐப் production/developer சூழலில் இயக்கும்போது logs, audit trail, SQLite backup/recovery, மற்றும் பொதுவான பிழைகளைச் சரிசெய்யும் runbook நடைமுறைகளை வழங்குவதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`.flowpilot/logs/`, `.flowpilot/state.db`, மற்றும் CLI செயல்பாட்டுப் பிழைகளுக்குப் பொருந்தும்.

---

## 1. Logging & Audit Architecture

- **Console Log:** Human-readable சுருக்க நிலை (INFO/WARN/ERROR).
- **Structured File Log (`.flowpilot/logs/flowpilot-<runId>.jsonl`):** JSON lines format with `timestamp`, `level`, `runId`, `taskId`, `adapterId`, `message` (SecretRedactor மூலம் வடிகட்டப்பட்டது).
- **Immutable Audit Trail:** SQLite `audit_events` அட்டவணை ஒவ்வொரு state change, approval, agent call, மற்றும் verification result-ஐயும் பதிவு செய்கிறது.

## 2. Troubleshooting Runbook

| அறிகுறி (Symptom) | காரணம் (Root Cause) | தீர்வு (Resolution) |
| :--- | :--- | :--- |
| **`LeaseConflictException`** | முந்தைய process திடீரென நின்று stale lease lock விட்டுச் சென்றது | Process உண்மையில் இயங்கவில்லை என்பதை உறுதிப்படுத்தி `flowpilot resume --force-claim` இயக்கவும் |
| **`PAUSED_FOR_INTERVENTION`** | `max_retries` தீர்ந்தது அல்லது security rule தடுத்தது | `flowpilot status --verbose` பார்த்துக் கோப்பு/சிக்கலைத் திருத்தி `flowpilot resume` இயக்கவும் |
| **`agy binary not found`** | `agy` CLI PATH-இல் இல்லை | `agy` install செய்து PATH சரிபார்க்கவும், அல்லது `--adapter python-sdk` / `mock` பயன்படுத்தவும் |
| **SQLite `SQLITE_BUSY`** | வெளிப்புறக் கருவி DB-ஐ நீண்ட நேரம் lock செய்துள்ளது | Read-only queries WAL mode-இல் இயங்குவதை உறுதிசெய்து `busy_timeout=5000` சரிபார்க்கவும் |

## 3. SQLite Backup & Recovery

- முக்கிய run-க்கு முன் `.flowpilot/state.db` கோப்பை `sqlite3 .flowpilot/state.db ".backup '.flowpilot/state.db.bak'"` மூலம் பாதுகாப்பாக backup எடுக்கலாம்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [தரவுத்தள வடிவமைப்பு](../02-architecture/05-DATABASE-DESIGN.md)
- [பாதுகாப்பு கட்டிடக்கலை](../02-architecture/06-SECURITY-ARCHITECTURE.md)
- [Error Recovery Skill](../../skills/error-recovery/SKILL.md)
