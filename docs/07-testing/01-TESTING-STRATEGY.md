# பரிசோதனை உத்தி (Testing Strategy)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT பரிசோதனை உத்தி மற்றும் தர வாயில்கள்  
**ஆவண எண் (Document ID):** DOC-701  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT-இன் ஒவ்வொரு module-ம் நம்பகத்தன்மையுடன் இயங்குவதை உறுதிசெய்யும் சோதனை அடுக்குகள் (Unit, Integration, Contract, Chaos/Crash Recovery, E2E) மற்றும் quality gates-களை வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Phase 01 முதல் Phase 10 வரையிலான அனைத்து Java சோதனைகள், Python bridge சோதனைகள் மற்றும் CLI E2E சோதனைகளுக்குப் பொருந்தும்.

---

## 1. Test Pyramid

```mermaid
flowchart TB
    E2E["E2E & Crash Recovery Tests (MockAgent + Temp SQLite)"]
    Contract["AgentAdapter Contract Tests & IPC Bridge Tests"]
    Integration["SQLite Persistence, DAG & Verification Integration Tests"]
    Unit["Unit Tests (Domain, State Machine, Prompt, Security, Parser)"]
    Unit --> Integration --> Contract --> E2E
```

## 2. சோதனை வகைகளும் இலக்குகளும் (Test Categories)

| சோதனை வகை | கருவிகள் (Tools) | நோக்கம் & குறைந்தபட்சத் தரம் |
| :--- | :--- | :--- |
| **Unit Tests** | JUnit 5, AssertJ, Mockito | State transitions, DAG cycles, token trimming, secret redaction (>= 85% coverage) |
| **SQLite Integration** | Temp-dir SQLite JDBC | Migrations, WAL concurrency, `UNIQUE` idempotency constraint, rollback |
| **Adapter Contract Tests** | Reusable `AgentAdapterContractTest` | `MockAgentAdapter`, `AntigravityCliAdapter` (stub script), `PythonSdkBridgeAdapter` (echo worker) |
| **Golden Prompt Tests** | Snapshot Markdown assertions | `PromptEngine` deterministic hash & section ordering |
| **Chaos / Crash Recovery** | Simulated mid-task interruption | `COMPLETED` skip, stale lease recovery, no duplicate submissions |
| **Security Tests** | Policy test fixtures | Denylist command blocking, `../` path escape rejection, API key redaction |

## 3. Quality Gates (CI / Local Verification)

- `mvn verify` (Unit + Integration + Checkstyle/Spotless) exit code `0` கட்டாயம்.
- Live AI API calls CI unit/integration pipeline-இல் கட்டாயம் இருக்கக் கூடாது (`MockAgentAdapter` & process stubs மட்டும்); live `agy` smoke test தனி manual/nightly profile (`-Plive-smoke`) ஆக மட்டுமே இருக்கும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [செயல்பாடற்ற தேவைகள்](../01-requirements/02-NON-FUNCTIONAL-REQUIREMENTS.md)
- [குறியீட்டுத் தரநிலைகள்](../06-development/02-CODING-STANDARDS.md)
- [Verification & Recovery விவரக்குறிப்பு](../03-workflow/03-VERIFICATION-AND-RECOVERY-SPEC.md)
