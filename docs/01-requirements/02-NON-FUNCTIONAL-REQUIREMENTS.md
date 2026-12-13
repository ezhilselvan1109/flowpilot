# செயல்பாடற்ற தேவைகள் (Non-Functional Requirements)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT செயல்பாடற்ற தேவைகள்  
**ஆவண எண் (Document ID):** DOC-102  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT அமைப்பின் செயல்திறன், நம்பகத்தன்மை, பாதுகாப்பு, நீட்டிப்புத் திறன் (extensibility), மற்றும் பராமரிப்புத் தரம் (maintainability) ஆகிய தர அளவுகோல்களை அளவிடக்கூடிய வகையில் வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Java 21 runtime, SQLite persistence, adapter boundaries, CLI responsiveness, மற்றும் நீண்ட நேர autonomous இயக்கங்களுக்குப் பொருந்தும்.

---

## தரத் தேவைகள் அட்டவணை (Quality Attributes)

| ID | வகை (Category) | தேவை (Requirement) | இலக்கு அளவீடு (Target Metric) |
| :--- | :--- | :--- | :--- |
| **NFR-001** | **Performance** | CLI startup மற்றும் `status` / `validate` கட்டளைகளின் பதில் நேரம் | `< 500 ms` (JVM warm) / `< 1.5 s` (cold start) |
| **NFR-002** | **Reliability & Durability** | மின்சாரம்/செயல்முறை திடீரென நின்றாலும் SQLite WAL மூலம் நிலை இழப்பின்மை | 0 committed state loss; 100% checkpoint recovery |
| **NFR-003** | **Idempotency** | Duplicate submission தடுப்பு மற்றும் safe re-run | ஒரே idempotency key-க்கு 0 இரட்டை agent அழைப்புகள் |
| **NFR-004** | **Extensibility** | Core `WorkflowEngine`-ஐ மாற்றாமல் புதிய `AgentAdapter` சேர்த்தல் | `ServiceLoader` / DI மூலம் 1 interface implementation |
| **NFR-005** | **Portability** | Windows, Linux, macOS ஆகியவற்றில் Java 21 LTS மூலம் இயங்குதல் | OS-independent path handling (`java.nio.file.Path`) |
| **NFR-006** | **Security** | Secret redaction, path traversal தடுப்பு, command allowlist/denylist | 0 plaintext secrets in logs or SQLite DB |
| **NFR-007** | **Auditability** | ஒவ்வொரு prompt, approval, agent exit status, verification result பதிவு | 100% immutable `audit_events` பதிவு |
| **NFR-008** | **Testability** | Network அல்லது live LLM இன்றி core logic-ஐச் சோதித்தல் | `MockAgentAdapter` மூலம் >= 85% line coverage |
| **NFR-009** | **Observability** | `run_id` மற்றும் `task_id` MDC correlation ID உடன் JSON/text logs | அனைத்து log வரிகளிலும் `runId` & `taskId` |
| **NFR-010** | **Maintainability** | Modular boundaries மற்றும் தெளிவான package பிரிப்பு | Circular module dependency = 0 |
| **NFR-011** | **Scalability (Task DAG)** | ஒரு திட்டத்தில் பெரிய அளவிலான sequential task-களைக் கையாளுதல் | >= 500 tasks DAG validation `< 200 ms` |
| **NFR-012** | **Fault Isolation** | Optional Python SDK bridge அல்லது IDE adapter செயலிழந்தால் core JVM crash ஆகாதிருத்தல் | Out-of-process failure contained as `AdapterException` |

---

## ஏற்பு அளவுகோல்கள் (Acceptance Criteria)

- அனைத்து NFR-களும் அளவிடக்கூடிய (measurable) இலக்குகளைக் கொண்டிருக்க வேண்டும்.
- Testing Strategy (`DOC-701`) மற்றும் Security Architecture (`DOC-206`) ஆகியவை இந்த NFR-களைச் சரிபார்க்கும் சோதனைகளை வரையறுத்திருக்க வேண்டும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [செயல்பாட்டுத் தேவைகள்](01-FUNCTIONAL-REQUIREMENTS.md)
- [பாதுகாப்பு கட்டிடக்கலை](../02-architecture/06-SECURITY-ARCHITECTURE.md)
- [பரிசோதனை உத்தி](../07-testing/01-TESTING-STRATEGY.md)
