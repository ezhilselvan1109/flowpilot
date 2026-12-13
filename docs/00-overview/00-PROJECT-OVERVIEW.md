# திட்ட அறிமுகம், பிரச்சனை அறிக்கை மற்றும் நோக்கம் (Project Overview, Problem Statement, Goals & Scope)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT திட்ட அறிமுகம் மற்றும் வரம்பு  
**ஆவண எண் (Document ID):** DOC-001  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

**FLOWPILOT (Sequential AI Task Orchestration Framework)** திட்டத்தின் தொலைநோக்குப் பார்வை (Vision), அது தீர்க்கும் முக்கியப் பிரச்சனைகள், இலக்குகள், மற்றும் கட்டம்-வாரியான வரம்பை (Scope & Non-Goals) துல்லியமாக வரையறுப்பதே இந்த ஆவணத்தின் நோக்கமாகும்.

## வரம்பு (Scope)

இந்த ஆவணம் FLOWPILOT framework-இன் வணிக மற்றும் தொழில்நுட்ப அடித்தளத்தை (Phase 00 முதல் Phase 10 வரை) உள்ளடக்கியது.

---

## 1. திட்டப் பார்வை (Project Vision)

மென்பொருள் மேம்பாட்டாளர்கள் தங்கள் முழு மென்பொருள் உருவாக்கச் செயல்முறையையும் ஆவணங்கள் (Specifications, Architecture, Task Markdown files, Workflows) மூலம் வரையறுக்க வேண்டும். அந்த ஆவணங்களை FLOWPILOT:
1. சார்புநிலை-அடிப்படையிலான (dependency-aware) தொடர் பணிகளாகப் (sequential tasks) பிரிக்கும்.
2. ஒவ்வொரு பணிக்கும் தேவையான context, விதிகள், மற்றும் இலக்குகளை இணைத்து prompt-ஐத் தானாக உருவாக்கும்.
3. தேர்ந்தெடுக்கப்பட்ட AI coding agent-க்கு (எ.கா: Antigravity CLI, SDK, அல்லது IDE) சமர்ப்பிக்கும்.
4. Agent “முடிந்துவிட்டது” என்று கூறுவதை மட்டும் நம்பாமல், **சுயாதீன சரிபார்ப்பை (Independent Verification)** (build, tests, expected files, git diff) இயக்கும்.
5. சரிபார்ப்பு தேர்ச்சி பெற்ற பிறகே அடுத்த பணியைத் தானாக அல்லது மனித ஒப்புதலுக்குப் பிறகு சமர்ப்பிக்கும்.

இதன் மூலம் டெவலப்பர் ஒவ்வொரு அடுத்த prompt-ஐயும் கைமுறையாக உள்ளிட வேண்டிய அவசியம் நீங்குகிறது.

## 2. பிரச்சனை அறிக்கை (Problem Statement)

தற்போதைய AI coding agent பயன்பாட்டில் கீழ்க்காணும் இடைவெளிகள் உள்ளன:
- **Manual Prompt Chaining:** ஒரு கட்டம் முடிந்ததும் அடுத்த கட்டத்திற்கான prompt-ஐ மனிதரே மீண்டும் மீண்டும் நகலெடுத்து அனுப்ப வேண்டியுள்ளது.
- **Unverified Completion:** AI agent பிழைகளை மறைத்தோ அல்லது test-களை இயக்காமலோ “Task Completed” எனக் கூறும் அபாயம் உள்ளது.
- **Lack of Deterministic State:** செயல்முறை பாதியில் நின்றால் (crash, timeout, quota limit), எந்தப் பணி எங்கு நின்றது என்பதை மீண்டும் தொடங்குவதற்கான checkpoint/SQLite state இல்லை.
- **Vendor Lock-in:** ஒரு குறிப்பிட்ட AI CLI அல்லது IDE-க்கு மட்டுமே குறியீடு கட்டமைக்கப்பட்டால் எதிர்கால agent-களை இணைப்பது கடினமாகிறது.
- **Safety & Governance Risk:** தானியங்கி முறையில் shell command-களை இயக்கும்போது அனுமதி எல்லைகள் (execution permissions) மற்றும் மனித ஒப்புதல் (human-in-the-loop) கட்டுப்பாடுகள் இல்லாவிடில் பாதுகாப்பற்ற மாற்றங்கள் நிகழலாம்.

## 3. திட்ட இலக்குகள் (Goals)

| இலக்கு எண் | இலக்கு (Goal) | அளவீடு / வெளிப்பாடு (Success Metric) |
| :--- | :--- | :--- |
| **G-01** | ஆவண-வழி திட்ட ஒருங்கிணைப்பு | YAML workflow + Markdown tasks மூலம் முழுப் பணியோட்டத்தையும் இயக்குதல் |
| **G-02** | சுயாதீன சரிபார்ப்பு கட்டாயமாக்கல் | Verification command-கள் 100% pass ஆனால் மட்டுமே `COMPLETED` நிலை |
| **G-03** | மூன்று இயக்க முறைகள் | `MANUAL`, `AUTOMATIC`, `HYBRID` முறைகளுக்கு முழு ஆதரவு |
| **G-04** | பிழை மீட்பு & நிலைத்தன்மை | SQLite checkpoint மூலம் இடையூறுக்குப் பிறகும் duplicate submission இன்றி resume செய்தல் |
| **G-05** | Adapter-அடிப்படையிலான வடிவமைப்பு | Core `WorkflowEngine`-ஐ மாற்றாமல் புதிய `AgentAdapter`-களைச் சேர்க்கும் வசதி |
| **G-06** | மறுபயன்பாட்டு Agent Skills | 8 தரப்படுத்தப்பட்ட Agent Skills (`SKILL.md`) எந்தத் திட்டத்திலும் பயன்படுத்தக்கூடிய வகையில் உருவாக்குதல் |

## 4. வரம்பு மற்றும் எல்லைகள் (In-Scope & Out-of-Scope)

### உள்ளடங்கியவை (In-Scope — Phase 01 to Phase 10)
- Java 21 LTS + Maven அடிப்படையிலான 16-module core framework.
- CLI முதன்மை இடைமுகம் (`flowpilot init/plan/run/status/approve/resume/verify/report`).
- SQLite நிலைத்தன்மை அடுக்கு (Persistence & Checkpoint State).
- Antigravity CLI adapter, Optional Python SDK IPC bridge, மற்றும் Experimental IDE UI Automation ஆய்வு/adapter.
- 4 Workflow YAML templates மற்றும் 8 Agent Skills.
- எதிர்கால Dashboard-க்கான read/control API contract தயாரிப்பு.

### தற்போதைய வரம்பிற்கு அப்பாற்பட்டவை (Out-of-Scope for Initial Core)
- Phase 00-இல் Java குறியீடு எழுதுதல்.
- Web/Desktop Dashboard UI-ஐ முழுமையாக உருவாக்குதல் (இது Phase 10-க்குப் பிந்தைய எதிர்கால இடைமுகம்).
- Distributed multi-node cloud cluster orchestration (தற்போது local single-workspace sequential orchestration முதன்மை இலக்கு).

```mermaid
flowchart TD
    Vision["FLOWPILOT Vision: Zero-Manual-Chaining"] --> Pillar1["Document & Task DAG"]
    Vision --> Pillar2["Autonomous Prompt & Agent Routing"]
    Vision --> Pillar3["Independent Verification Gate"]
    Vision --> Pillar4["SQLite Checkpoint & Recovery"]
    Pillar1 --> CLI["Primary Interface: Java 21 CLI"]
    Pillar2 --> CLI
    Pillar3 --> CLI
    Pillar4 --> CLI
    CLI -.->|Future Interface| Dash["Dashboard UI (Post-v1.0)"]
```

## 5. ஏற்பு அளவுகோல்கள் (Acceptance Criteria)

- திட்டப் பார்வை, பிரச்சனை அறிக்கை, இலக்குகள் மற்றும் வரம்புகள் தெளிவாக ஆவணப்படுத்தப்பட்டிருக்க வேண்டும்.
- உறுதிப்படுத்தப்பட்ட அனைத்து தொழில்நுட்ப முடிவுகளும் (Java 21, Maven, SQLite, YAML/JSON, Markdown, Adapter architecture) மாற்றமின்றிப் பாதுகாக்கப்பட்டிருக்க வேண்டும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [மூல ஆவணப் பகுப்பாய்வு மற்றும் இடைவெளி அறிக்கை](01-SOURCE-SPEC-ANALYSIS.md)
- [செயல்பாட்டுத் தேவைகள் (Functional Requirements)](../01-requirements/01-FUNCTIONAL-REQUIREMENTS.md)
- [கணினி கட்டிடக்கலை](../02-architecture/01-SYSTEM-ARCHITECTURE.md)
- [வளர்ச்சிக் கட்டங்கள் மற்றும் திட்டம்](../06-development/03-DEVELOPMENT-PHASES-AND-PLAN.md)
