# Antigravity IDE UI தானியங்கி ஒருங்கிணைப்பு (Antigravity IDE UI Automation)

**ஆவணத் தலைப்பு (Document Title):** Antigravity IDE UI Automation ஆய்வு மற்றும் வடிவமைப்பு  
**ஆவண எண் (Document ID):** DOC-403  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

Antigravity IDE (Electron / VS Code அடிப்படையிலான IDE) பயனர் இடைமுகத்தில் prompt-ஐச் சமர்ப்பித்து வெளியீட்டைக் கண்காணிக்கும் `AntigravityIdeUiAdapter` அணுகுமுறையின் சாத்தியக்கூறுகள், அதிகாரப்பூர்வ ஆதரவு நிலை (`UNVERIFIED`), வரம்புகள் மற்றும் ஆபத்துகளை ஆவணப்படுத்துவதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Windows / Linux / macOS சூழலில் உள்ள `Antigravity IDE` desktop பயன்பாட்டிற்கான experimental integration எல்லைக்குப் பொருந்தும்.

---

## 1. சரிபார்க்கப்பட்ட உண்மைகள் vs `UNVERIFIED` பகுதிகள்

- **நிறுவப்பட்ட கோப்புகள் (Verified Locally):** `AppData\Local\Programs\Antigravity IDE\bin\antigravity-ide.cmd` உள்ளது; இது Electron/VS Code `cli.js` launcher-ஐ இயக்குகிறது.
- **IDE அம்சங்கள் (Doc Verified):** Sidebar Chat, Agent Mode, Planning Mode, Visual Diff Overlays, மற்றும் `.agents/` workspace customizations (`antigravity_guide/references/ide.md`).
- **External UI Automation API:** **UNVERIFIED / NO OFFICIALLY DOCUMENTED API**. Sidebar chat-க்குள் வெளிப்புற Java process-லிருந்து prompt inject செய்யவோ, completion stream-ஐப் படிக்கவோ அதிகாரப்பூர்வ CLI flag அல்லது public extension IPC API ஆவணப்படுத்தப்படவில்லை.
- **UI Selectors / Accessibility Tree / CDP Ports:** **UNVERIFIED**. எந்தவொரு CSS selector, ARIA label, அல்லது Electron remote debugging port-ம் கற்பனையாகப் பரிந்துரைக்கப்படவில்லை.

---

## 2. சாத்தியமான தொழில்நுட்ப வழிகள் (Investigation Candidates for `TASK-064`)

Phase 06-இல் `TASK-064` மூலம் கீழ்க்காணும் வழிகள் மட்டுமே சோதனை செய்யப்படும் (அதுவரை `experimental: true`, disabled by default):

1. **VS Code / Antigravity IDE Extension Bridge (Preferred over raw UI):** Antigravity IDE extension API ஏதேனும் command/URI handler தருகிறதா என ஆய்வு செய்தல் (**UNVERIFIED**).
2. **Chrome DevTools Protocol (CDP) / Playwright:** IDE `--remote-debugging-port` உடன் தொடங்கப்பட்டால் மட்டுமே சாத்தியம்; security மற்றும் DOM மாற்ற அபாயம் அதிகம் (**UNVERIFIED**).
3. **OS Accessibility / UI Automation (Windows UIA / AppleScript / AT-SPI):** Active window focus தேவை; headless-இல் இயங்காது; மிக அதிக fragile தன்மை (**UNVERIFIED**).

---

## 3. முக்கிய வரம்புகள் (Known Limitations & Risks)

| அம்சம் (Aspect) | IDE UI Automation நிலை |
| :--- | :--- |
| **Headless / CI Execution** | இயலாது (Desktop GUI session & window focus தேவை) |
| **Result Retrieval** | UI text scraping அல்லது workspace file watching மட்டுமே சாத்தியம் (`UNVERIFIED`) |
| **Session & Cancellation** | UI Stop button click தவிர்த்து deterministic cancellation கடினம் (`UNVERIFIED`) |
| **Stability across IDE updates** | மிகக் குறைவு (UI layout மாறினால் உடையும்) |

எனவே, `AntigravityCliAdapter` மற்றும் `PythonSdkBridgeAdapter` ஆகியவையே முதன்மைப் பாதைகளாக இருக்கும்; `AntigravityIdeUiAdapter` explicit investigation-க்குப் பிறகே இயக்கப்படும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Agent Adapter Contracts](01-AGENT-ADAPTER-CONTRACTS.md)
- [Antigravity CLI & SDK Integration](02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [TASK-064: IDE UI Automation Spike](../../tasks/phase-06/TASK-064.md)
