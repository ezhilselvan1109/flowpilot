 

# செயல்பாட்டுத் தேவைகள் (Functional Requirements)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT செயல்பாட்டுத் தேவைகள்
**ஆவண எண் (Document ID):** DOC-101
**பதிப்பு (Version):** 1.0.0

---

## நோக்கம் (Purpose)

FLOWPILOT framework வழங்க வேண்டிய அனைத்து மையச் செயல்பாடுகளையும் (Functional Requirements) தனித்துவமான `FR-XXX` அடையாள எண்களுடன், முன்னுரிமை (Priority) மற்றும் சரிபார்ப்பு அளவுகோல்களுடன் வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

16 Java modules, 3 execution modes, Workflow Engine, Prompt Engine, Agent Adapters, Independent Verification, Error Recovery, Persistence, Security மற்றும் CLI இடைமுகம் ஆகியவற்றை உள்ளடக்கியது.

---

## 1. திட்டம் மற்றும் ஆவண மேலாண்மை (Project & Document Management)

| ID               | தேவை (Requirement)                                                                                                                                                                   | முன்னுரிமை | தொடர்புடைய Module |
| :--------------- | :--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | :------------------- | :-------------------------- |
| **FR-001** | `.flowpilot/project.yaml` மற்றும் `.flowpilot/workflow.yaml` மூலம் திட்டத்தை initialize செய்யும் வசதி (`flowpilot init`)                          | MUST                 | Project Management          |
| **FR-002** | Project specs, architecture docs, rules மற்றும் templates-களைப் பதிவு செய்து checksum மூலம் மாற்றங்களைக் கண்காணித்தல்                | MUST                 | Document Management         |
| **FR-003** | Markdown + YAML frontmatter வடிவத்தில் உள்ள `tasks/phase-XX/*.md` கோப்புகளை parse செய்து `TaskDefinition` மாதிரியாக மாற்றுதல்         | MUST                 | Task Management             |
| **FR-004** | Task `dependencies` புலங்களைக் கொண்டு Directed Acyclic Graph (DAG) உருவாக்கி circular dependency மற்றும் missing task ID-களைக் கண்டறிதல் | MUST                 | Task Management             |

## 2. பணியோட்ட இயந்திரம் மற்றும் நிலை மேலாண்மை (Workflow Engine & Lifecycle)

| ID               | தேவை (Requirement)                                                                                                                                                                   | முன்னுரிமை | தொடர்புடைய Module                |
| :--------------- | :--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | :------------------- | :----------------------------------------- |
| **FR-005** | பணிகளை சார்புநிலை வரிசைப்படி (`PENDING → READY → WAITING_FOR_APPROVAL → SUBMITTED → RUNNING → VERIFYING → COMPLETED`) இயக்குதல்               | MUST                 | Workflow Engine                            |
| **FR-006** | `MANUAL`, `AUTOMATIC`, `HYBRID` ஆகிய மூன்று execution modes-களையும் workflow மற்றும் task அளவில் ஆதரித்தல்                                  | MUST                 | Workflow Engine, Approval Manager          |
| **FR-007** | `WAITING_FOR_APPROVAL` நிலையில் உள்ள பணிகளுக்கு CLI மூலம் மனித ஒப்புதல் (`approve` / `reject` / `edit-prompt`) பெறுதல்             | MUST                 | Approval Manager                           |
| **FR-008** | பணியின் ஒவ்வொரு நிலை மாற்றத்தையும் SQLite-இல் atomic transaction மூலம் உடனுக்குடன் சேமித்தல் (`ExecutionStateManager`)      | MUST                 | Execution State Manager, Persistence Layer |
| **FR-009** | `pause`, `resume`, `stop` கட்டளைகளை ஆதரித்து, இடையூறு ஏற்பட்டால் கடைசி valid checkpoint-லிருந்து மீட்டெடுத்தல்         | MUST                 | Workflow Engine, Execution State Manager   |
| **FR-010** | Idempotency token மற்றும் active lease lock மூலம் ஒரே பணி இருமுறை சமர்ப்பிக்கப்படுவதைத் தடுத்தல் (Duplicate Submission Protection) | MUST                 | Workflow Engine, Persistence Layer         |
| **FR-011** | Conditional transitions (`on_success`, `on_failure`, `on_timeout`, `skip_if`) அடிப்படையில் அடுத்த நிலையைத் தீர்மானித்தல்                  | SHOULD               | Workflow Engine                            |

## 3. Prompt Engineering & Agent Integration

| ID               | தேவை (Requirement)                                                                                                                                                                        | முன்னுரிமை | தொடர்புடைய Module   |
| :--------------- | :-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | :------------------- | :---------------------------- |
| **FR-012** | Task definition, project rules, முன்னர் முடிந்த பணிகளின் சுருக்கம் மற்றும் template-களை இணைத்து deterministic prompt உருவாக்குதல் | MUST                 | Prompt Engine                 |
| **FR-013** | Prompt-இன் அளவு (token budget) வரம்பை மீறும்போது முன்னுரிமை அடிப்படையில் context-ஐச் சுருக்குதல் (trimming/summarization)          | SHOULD               | Prompt Engine                 |
| **FR-014** | `AgentAdapter` interface வழியாகத் தகுந்த AI முகவரைத் தேர்ந்தெடுத்து (`AgentRouter`) prompt-ஐச் சமர்ப்பித்தல்                          | MUST                 | Agent Router                  |
| **FR-015** | `agy` CLI headless mode (`-p`, `--output-format json/stream-json`) வழியாகப் பணிகளை இயக்கும் `AntigravityCliAdapter` வழங்குதல்                          | MUST                 | Antigravity CLI Adapter       |
| **FR-016** | `google-antigravity` Python SDK-ஐ தனி IPC boundary வழியாக இணைக்கும் விருப்ப `PythonSdkBridgeAdapter` வழங்குதல்                                         | SHOULD               | Optional Python SDK Bridge    |
| **FR-017** | Antigravity IDE UI automation adapter-க்கான contract மற்றும் experimental implementation (`UNVERIFIED` வரை feature-flagged)                                                  | MAY                  | Antigravity IDE UI Adapter    |
| **FR-018** | Timeout மீறும்போது active agent session-ஐ ரத்து செய்து (`cancel`) `FAILED`/`RETRYING` நிலைக்கு நகர்த்துதல்                                     | MUST                 | Workflow Engine, Agent Router |

## 4. சுயாதீன சரிபார்ப்பு, மறுமுயற்சி மற்றும் மீட்பு (Verification & Recovery)

| ID               | தேவை (Requirement)                                                                                                                                                                                                                                                                                 | முன்னுரிமை | தொடர்புடைய Module            |
| :--------------- | :----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | :------------------- | :------------------------------------- |
| **FR-019** | AI agent வெற்றிகரமாக முடித்ததாகக் கூறினாலும், `VerificationEngine` வழியாக expected files, verification commands (exit code 0), மற்றும் diff checks அனைத்தும் தேர்ச்சி பெற்ற பிறகே `COMPLETED` எனக் குறித்தல் | MUST                 | Verification Engine                    |
| **FR-020** | சரிபார்ப்பு தோல்வியடைந்தால் `VERIFYING → FAILED → RETRYING → RUNNING` சுழற்சியை `max_retries` வரம்பு வரை (exponential backoff உடன்) இயக்குதல்                                                                                          | MUST                 | Retry & Recovery Engine                |
| **FR-021** | மறுமுயற்சிகள் தீர்ந்தபின் `FAILED → PAUSED_FOR_INTERVENTION` நிலைக்கு மாற்றி மனிதர் தலையிட்டுத் திருத்தி `resume` செய்ய அனுமதித்தல்                                                                                | MUST                 | Retry & Recovery Engine                |
| **FR-022** | மறுமுயற்சி prompt-இல் முந்தைய தோல்வியின் verification logs மற்றும் stderr சுருக்கத்தைத் தானாக இணைத்தல்                                                                                                                                  | MUST                 | Prompt Engine, Retry & Recovery Engine |

## 5. பாதுகாப்பு, பதிவு மற்றும் CLI (Security, Logging & CLI)

| ID               | தேவை (Requirement)                                                                                                                                                                                                                       | முன்னுரிமை | தொடர்புடைய Module     |
| :--------------- | :------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | :------------------- | :------------------------------ |
| **FR-023** | Allowlist/Denylist விதிகளின் அடிப்படையில் ஆபத்தான shell கட்டளைகளைத் தடுத்தல் மற்றும் workspace எல்லைக்கு வெளியே எழுதுவதைக் கட்டுப்படுத்துதல் | MUST                 | Security Policy (Cross-cutting) |
| **FR-024** | அனைத்து agent வெளியீடுகள், verification logs, மற்றும் audit நிகழ்வுகளில் API key/token போன்ற ரகசியங்களை redact செய்தல்                                                            | MUST                 | Logging & Reporting             |
| **FR-025** | `flowpilot init`, `validate`, `plan`, `run`, `status`, `approve`, `pause`, `resume`, `stop`, `verify`, `report` ஆகிய CLI கட்டளைகளை வழங்குதல்                                                     | MUST                 | CLI Interface                   |
| **FR-026** | Run history, token usage, duration, pass/fail புள்ளிவிவரங்களை Markdown/JSON அறிக்கையாக (`flowpilot report`) வெளியிடுதல்                                                                                | SHOULD               | Logging & Reporting             |

---

## ஏற்பு அளவுகோல்கள் (Acceptance Criteria)

- அனைத்து 26 செயல்பாட்டுத் தேவைகளும் (`FR-001` முதல் `FR-026` வரை) [Traceability Matrix](05-TRACEABILITY-MATRIX.md) வழியாக 16 Java modules மற்றும் Phase 01–10 பணிகளுடன் இணைக்கப்பட்டிருக்க வேண்டும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [செயல்பாடற்ற தேவைகள் (NFR)](02-NON-FUNCTIONAL-REQUIREMENTS.md)
- [பயனர் கதைகள் (User Stories)](03-USER-STORIES.md)
- [பயன்பாட்டு நிலைகள் (Use Cases)](04-USE-CASES.md)
- [கூறு கட்டிடக்கலை](../02-architecture/02-COMPONENT-ARCHITECTURE.md)
