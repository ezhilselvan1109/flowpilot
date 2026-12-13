# மூல ஆவணப் பகுப்பாய்வு மற்றும் இடைவெளி அறிக்கை (Source Document Analysis & Gap Report)

**ஆவணத் தலைப்பு (Document Title):** மூல விவரக்குறிப்பு ஆவணப் பகுப்பாய்வு மற்றும் இடைவெளி அறிக்கை  
**ஆவண எண் (Document ID):** DOC-002  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

PHASE 00 தொடங்குவதற்கு முன் workspace-இல் எதிர்பார்க்கப்பட்ட இரண்டு மூல விவரக்குறிப்பு ஆவணங்களின் இருப்பைச் சரிபார்த்து, கிடைத்த உறுதிப்படுத்தப்பட்ட தகவல்களை ஒருங்கிணைத்து, விடுபட்ட தகவல்கள் மற்றும் தீர்க்கப்படாத தொழில்நுட்பக் கேள்விகளைப் (Unresolved Technical Decisions) பதிவு செய்வதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

இந்தப் பகுப்பாய்வு `d:\learning\flowpilot` workspace, Git வரலாறு, மற்றும் பயனரால் வழங்கப்பட்ட திட்ட விவரக்குறிப்புகளை உள்ளடக்கியது.

---

## 1. மூல ஆவணங்களின் நிலை (Source Document Availability Check)

| எதிர்பார்க்கப்பட்ட ஆவணம் | தேடப்பட்ட இடங்கள் | நிலை (Status) |
| :--- | :--- | :--- |
| `Complete-Project-Specification.txt` | Workspace root (`d:\learning\flowpilot`), `git log --all`, `D:\learning`, User Profile (`Desktop`, `Documents`, `Downloads`) | **UNAVAILABLE (கிடைக்கவில்லை)** |
| `Sequential AI Workflow Framework.txt` | Workspace root (`d:\learning\flowpilot`), `git log --all`, `D:\learning`, User Profile (`Desktop`, `Documents`, `Downloads`) | **UNAVAILABLE (கிடைக்கவில்லை)** |

> [!WARNING]
> மேற்குறிப்பிட்ட இரண்டு `.txt` கோப்புகளும் workspace-இல் இல்லை (Git repository-இல் `377ea74 Initial commit` உடன் `LICENSE` மற்றும் `README.md` மட்டுமே உள்ளன). எனவே, **அந்தக் கோப்புகளின் உள்ளடக்கம் எதுவும் கற்பனையாக உருவாக்கப்படவில்லை (No fabrication)**. கிடைக்கக்கூடிய உறுதிப்படுத்தப்பட்ட தகவல்களின் அடிப்படையில் மட்டுமே அனைத்து ஆவணங்களும் உருவாக்கப்பட்டுள்ளன.

---

## 2. உறுதிப்படுத்தப்பட்ட பயனர் முடிவுகள் (Confirmed Decisions Preserved)

பயனர் வழங்கிய விவரக்குறிப்புகளில் இருந்து கீழ்க்காணும் முடிவுகள் 100% மாற்றமின்றிப் பாதுகாக்கப்பட்டுள்ளன:

1. **Product Identity:** FLOWPILOT — Sequential AI Task Orchestration Framework (Reusable Framework + Agent Skills + Workflow System).
2. **Runtime & Language:** Java 21 LTS + Maven.
3. **Configuration & Docs:** YAML / JSON configurations; Markdown documentation (Tamil primary language, English technical identifiers).
4. **Database:** Initial database SQLite.
5. **Architecture:** 16-module modular, adapter-based architecture.
6. **Integration Strategy:** Antigravity CLI/SDK approach + IDE UI automation adapter (+ Optional Python SDK Bridge boundary).
7. **Execution Modes:** `MANUAL` (Manual Approval), `AUTOMATIC` (Fully Automatic), `HYBRID`.
8. **Interfaces:** Primary CLI; Future Dashboard.
9. **Lifecycle & Verification:** Explicit 7-state forward lifecycle + failure/retry/intervention states; mandatory independent verification before `COMPLETED`.

---

## 3. அடையாளம் காணப்பட்ட இடைவெளிகள் மற்றும் தீர்க்கப்படாத முடிவுகள் (Identified Gaps & Unresolved Questions)

இரண்டு மூல `.txt` கோப்புகள் இல்லாததாலும், உள்ளூர் சூழல் சரிபார்ப்பில் (local environment inspection) சில விவரங்கள் தெளிவுபடுத்தப்பட வேண்டியுள்ளதாலும் கீழ்க்காணும் இடைவெளிகள் ADR-களிலும் பணி ஆவணங்களிலும் பதிவு செய்யப்பட்டுள்ளன:

| ID | இடைவெளி / தீர்க்கப்படாத கேள்வி | நிலை | பதிவு செய்யப்பட்ட இடம் |
| :--- | :--- | :--- | :--- |
| **GAP-01** | `Complete-Project-Specification.txt` & `Sequential AI Workflow Framework.txt` ஆகியவற்றில் இருக்கக்கூடிய கூடுதல் domain-specific விதிகள் அல்லது UI wireframe விவரங்கள் | **MISSING SOURCE** | இந்த ஆவணம் & Phase 00 Report |
| **GAP-02** | உள்ளூர் இயந்திரத்தில் `agy` CLI binary PATH-இல் நிறுவப்பட்டிருக்கிறதா மற்றும் அனைத்து headless flags (`-p`, `--output-format stream-json`, `--json-schema`, `--conversation`) எதிர்பார்த்தபடி வேலை செய்கின்றனவா | **UNVERIFIED LOCALLY** | [Antigravity CLI/SDK Integration](../04-agent-integration/02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md), `TASK-061` |
| **GAP-03** | Antigravity IDE (VS Code/Electron) sidebar chat UI-க்கு அதிகாரப்பூர்வ external UI automation API அல்லது நிலையான selectors உள்ளதா | **UNVERIFIED / NO OFFICIAL API** | [Antigravity IDE UI Automation](../04-agent-integration/03-ANTIGRAVITY-IDE-UI-AUTOMATION.md), `TASK-064` |
| **GAP-04** | Java 21-லிருந்து `google-antigravity` Python SDK-ஐ இணைக்க எந்த IPC protocol (Stdio NDJSON vs Local HTTP/gRPC) தேர்ந்தெடுக்கப்பட வேண்டும் | **OPEN ADR** | [ADR-011](../02-architecture/ADR/ADR-011-optional-python-sdk-bridge-ipc.md) |
| **GAP-05** | Maven single-module (`package` boundaries) vs Maven multi-module (`pom.xml` submodules) அமைப்பு | **DECISION PROPOSED (Multi-module)** | [ADR-001](../02-architecture/ADR/ADR-001-java-21-and-maven.md), [ADR-002](../02-architecture/ADR/ADR-002-modular-adapter-architecture.md) |
| **GAP-06** | SQLite schema migration கருவி (Flyway vs lightweight custom SQL migration runner) | **DECISION PROPOSED** | [ADR-003](../02-architecture/ADR/ADR-003-sqlite-persistence.md) |
| **GAP-07** | எதிர்கால Dashboard-க்கான authentication மற்றும் remote access தேவைகள் | **DEFERRED TO POST-v1.0** | [ADR-012](../02-architecture/ADR/ADR-012-cli-primary-and-future-dashboard-api.md) |

---

## 4. பரிந்துரைக்கப்படும் நடவடிக்கை (Recommended Action)

பயனரிடம் `Complete-Project-Specification.txt` மற்றும் `Sequential AI Workflow Framework.txt` கோப்புகள் வேறு இடத்தில் இருந்தால், அவற்றை Phase 00 மதிப்பாய்வின்போது வழங்கலாம்; அவற்றில் உள்ள கூடுதல் விவரங்களை मौजूदा ஆவணங்களுடன் எளிதில் இணைக்க முடியும். அதுவரை, உறுதிப்படுத்தப்பட்ட விவரக்குறிப்புகளின் அடிப்படையில் Phase 00 ஆவணக் கட்டமைப்பு முழுமையாக நிறுவப்பட்டுள்ளது.

## 5. ஏற்பு அளவுகோல்கள் (Acceptance Criteria)

- இரண்டு மூலக் கோப்புகளும் இல்லாதது வெளிப்படையாகப் பதிவு செய்யப்பட்டிருக்க வேண்டும்.
- எந்தவொரு உள்ளடக்கமும் கற்பனையாகச் சேர்க்கப்படாமல், அனைத்துத் தீர்க்கப்படாத முடிவுகளும் ADR-கள் மற்றும் Tasks-உடன் இணைக்கப்பட்டிருக்க வேண்டும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [திட்ட அறிமுகம் மற்றும் நோக்கம்](00-PROJECT-OVERVIEW.md)
- [PHASE 00 நிறைவு அறிக்கை](PHASE-00-COMPLETION-REPORT.md)
- [ADR அட்டவணை](../02-architecture/ADR/README.md)
