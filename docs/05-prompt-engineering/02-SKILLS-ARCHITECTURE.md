# திறன் கட்டிடக்கலை (Agent Skills Architecture)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Agent Skills கட்டிடக்கலை  
**ஆவண எண் (Document ID):** DOC-502  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT-இல் உள்ள **Agent Skills (`skills/*/SKILL.md`)** எவ்வாறு வடிவமைக்கப்படுகின்றன, அவை Java application modules-களிலிருந்து எவ்வாறு வேறுபடுகின்றன, மற்றும் பிற மென்பொருள் திட்டங்களில் எவ்வாறு மறுபயன்பாடு செய்யப்படுகின்றன என்பதை விவரிப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`skills/` கோப்புறையில் உள்ள 8 Agent Skills மற்றும் Antigravity customization discovery (`.agents/skills/` / `skills/`) மரபுகளுக்குப் பொருந்தும்.

---

## 1. முக்கிய வேறுபாடு: Agent Skills vs Java Modules

| அம்சம் (Aspect) | Java Application Modules (`src/`) | Agent Skills (`skills/*/SKILL.md`) |
| :--- | :--- | :--- |
| **என்ன அது?** | JVM-இல் compile ஆகி இயங்கும் Java 21 குறியீடு (`WorkflowEngine`, `VerificationEngine`) | AI coding agent-க்குப் பணிமுறையைக் கற்பிக்கும் Markdown அறிவுறுத்தல் பொதிகள் |
| **யார் இயக்குகிறார்கள்?** | FLOWPILOT CLI / JVM runtime | AI Coding Agent (Antigravity CLI / IDE / SDK) |
| **மறுபயன்பாடு** | Maven dependency JAR ஆகப் பயன்படும் | எந்த Java, Python, TypeScript அல்லது Go திட்டத்திலும் copy/mount செய்யலாம் |

## 2. Skill Directory Convention

```text
skills/<skill-name>/
├── SKILL.md          # YAML frontmatter (name, description) + 10 standard sections
├── references/       # (Optional) பெரிய வழிகாட்டிகள் (Progressive Disclosure)
├── scripts/          # (Optional) சரிபார்ப்பு scripts
└── examples/         # (Optional) மாதிரி உள்ளீடுகள்/வெளியீடுகள்
```

## 3. FLOWPILOT-இன் 8 ஆரம்பத் திறன்கள் (Initial 8 Skills)

1. `project-planning` — திட்டப் பார்வை, கட்டமைப்பு மற்றும் Phase திட்டமிடல்.
2. `document-generation` — தரப்படுத்தப்பட்ட ஆவணங்கள் மற்றும் ADR உருவாக்கம்.
3. `task-planning` — ஆவணங்களைத் தனித்த, dependency-aware `TASK-XXX.md` பணிகளாகப் பிரித்தல்.
4. `prompt-generation` — Task + Rules + Failure context கொண்டு prompt உருவாக்குதல்.
5. `task-execution` — Focus-உடன் ஒரு பணியை மட்டும் நிறைவேற்றி boundary காத்தல்.
6. `task-verification` — Claimed success-ஐ நம்பாமல் verification commands & artifacts சரிபார்த்தல்.
7. `error-recovery` — தோல்வி logs பகுப்பாய்வு செய்து root-cause சரிசெய்தல் அல்லது intervention கோருதல்.
8. `final-review` — முழுத் திட்டம் / கட்டம் முடிந்தபின் தரம், security, docs sync & release readiness தணிக்கை.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Prompt Engineering கட்டிடக்கலை](01-PROMPT-ENGINEERING-ARCHITECTURE.md)
- [கூறு கட்டிடக்கலை](../02-architecture/02-COMPONENT-ARCHITECTURE.md)
