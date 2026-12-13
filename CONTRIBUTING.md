# பங்களிப்பு வழிகாட்டி (Contributing Guidelines)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT பங்களிப்பு மற்றும் ஆளுமை வழிகாட்டி  
**ஆவண எண் (Document ID):** DOC-005  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT திட்டத்தில் ஆவணங்கள், workflow definitions, Agent Skills, மற்றும் எதிர்கால Java 21 / Maven குறியீடுகளுக்குப் பங்களிக்கும் அனைவரும் பின்பற்ற வேண்டிய ஒரே சீரான விதிகள், கிளை மேலாண்மை (Git branching), commit முறைகள், மற்றும் தர அளவுகோல்களை இந்த ஆவணம் வரையறுக்கிறது.

## வரம்பு (Scope)

இந்த வழிகாட்டி `flowpilot` களஞ்சியத்தில் உள்ள அனைத்து கோப்புகளுக்கும் (`docs/`, `tasks/`, `workflows/`, `skills/`, `.flowpilot/`, மற்றும் Phase 01 முதல் உருவாக்கப்படும் `src/`) பொருந்தும்.

---

## 1. Git Branching Strategy

| கிளை (Branch) | பயன்பாடு (Usage) |
| :--- | :--- |
| `main` | வெளியிடத் தயாரான நிலையான பதிப்புகள் (Production-ready tags மட்டும்) |
| `dev` | ஒருங்கிணைப்புக் கிளை (Active integration branch) |
| `docs/<topic>` | ஆவண மாற்றங்கள் மற்றும் Phase 00 புதுப்பிப்புகள் |
| `feat/<task-id>-<slug>` | புதிய Java module அல்லது அம்ச மேம்பாடு (எ.கா: `feat/TASK-101-maven-setup`) |
| `fix/<task-id>-<slug>` | பிழை திருத்தங்கள் |

## 2. Conventional Commits விதிமுறை

அனைத்து commit செய்திகளும் கீழ்க்காணும் வடிவத்தில் இருக்க வேண்டும்:

```text
<type>(<scope>): <short summary> [TASK-XXX]
```

அனுமதிக்கப்பட்ட `<type>` மதிப்புகள்: `docs`, `feat`, `fix`, `refactor`, `test`, `chore`, `ci`, `build`.

## 3. Definition of Ready (DoR) & Definition of Done (DoD)

### Definition of Ready (ஒரு பணி தொடங்கத் தயாராக இருக்க):
- பணி ஆவணத்தில் (`tasks/phase-XX/TASK-XXX.md`) Objective, Scope, Technical Requirements, Acceptance Criteria, Verification Commands தெளிவாக இருக்க வேண்டும்.
- அனைத்து `dependencies` பணிகளும் `COMPLETED` நிலையில் இருக்க வேண்டும்.
- தொடர்புடைய ADR முடிவுகள் அங்கீகரிக்கப்பட்டிருக்க வேண்டும்.

### Definition of Done (ஒரு பணி முடிந்ததாகக் கருத):
- அனைத்து Acceptance Criteria-களும் நிறைவேறியிருக்க வேண்டும்.
- Verification Commands அனைத்தும் பிழையின்றி (exit code `0`) தேர்ச்சி பெற்றிருக்க வேண்டும்.
- புதிய அல்லது மாற்றப்பட்ட code-க்கு Unit/Integration test-கள் எழுதப்பட்டிருக்க வேண்டும்.
- தொடர்புடைய ஆவணங்கள் மற்றும் `CHANGELOG.md` புதுப்பிக்கப்பட்டிருக்க வேண்டும்.

## 4. ஆவணத் தர விதிகள் (Documentation Standards)

- முதன்மை ஆவணங்கள் தமிழில் இருக்க வேண்டும்; தொழில்நுட்பச் சொற்கள், Java package/class/interface பெயர்கள், API பெயர்கள் மற்றும் code உதாரணங்கள் ஆங்கிலத்தில் இருக்க வேண்டும்.
- ஒவ்வொரு ஆவணத்திலும் Document ID, Version, Purpose, Scope, Detailed Explanation, Related Documents, மற்றும் பொருந்தும் இடங்களில் Mermaid வரைபடங்கள் இருக்க வேண்டும்.
- சரிபார்க்கப்படாத வெளிப்புற CLI flags அல்லது API-களைக் கற்பனையாக எழுதக் கூடாது (`UNVERIFIED` எனக் குறிக்க வேண்டும்).

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [வளர்ச்சி வழிகாட்டுதல்கள்](docs/06-development/01-DEVELOPMENT-GUIDELINES.md)
- [குறியீட்டுத் தரநிலைகள்](docs/06-development/02-CODING-STANDARDS.md)
- [பரிசோதனை உத்தி](docs/07-testing/01-TESTING-STRATEGY.md)
