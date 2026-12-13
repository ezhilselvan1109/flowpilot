# Antigravity IDE UI Automation

**Document ID:** DOC-403  
**Version:** 1.1.0  

---

## Purpose

This document evaluates the feasibility, verification status (`UNVERIFIED`), technical boundaries, and operational risks of building an `AntigravityIdeUiAdapter` that interacts with the `Antigravity IDE` desktop UI.

## Scope

Applies to the optional, experimental IDE integration adapter targeting `Antigravity IDE` (Electron / VS Code-based desktop editor) on Windows, Linux, and macOS.

---

## 1. Verified Facts vs. `UNVERIFIED` Capabilities

- **Installed Local Binary (Verified):** `AppData\Local\Programs\Antigravity IDE\bin\antigravity-ide.cmd` exists locally and launches the Electron/VS Code `cli.js` wrapper.
- **IDE Capabilities (Doc Verified):** Sidebar Chat, Agent Mode, Planning Mode, Visual Diff Overlays, and `.agents/` workspace customizations (`antigravity_guide/references/ide.md`).
- **External UI Automation API:** **UNVERIFIED / NO OFFICIALLY DOCUMENTED API**. No public CLI flag, extension IPC contract, or stable UI selector is documented for injecting prompts into the sidebar chat or reading streaming results from an external Java process.
- **UI Selectors / Accessibility Tree / CDP Ports:** **UNVERIFIED**. No CSS selectors, ARIA labels, or Electron debugging ports are assumed or fabricated here.

---

## 2. Investigation Candidates for Phase 06 Spike (`TASK-064`)

Until `TASK-064` verifies a safe, officially supported mechanism, `AntigravityIdeUiAdapter` remains `experimental: true` and disabled by default:

1. **IDE Extension / URI Command Bridge (Preferred if supported):** Investigate whether Antigravity IDE exposes any documented extension command or workspace IPC mechanism (**UNVERIFIED**).
2. **Chrome DevTools Protocol (CDP) / Playwright:** Would require explicit `--remote-debugging-port` startup and carries high DOM-selector churn and security exposure (**UNVERIFIED**).
3. **OS Accessibility / UI Automation (Windows UIA / AppleScript / AT-SPI):** Requires active desktop focus, fails in headless CI, and is highly brittle across UI updates (**UNVERIFIED**).

---

## 3. Known Limitations and Risks

| Aspect | IDE UI Automation Status |
| :--- | :--- |
| **Headless / CI Execution** | Not supported (requires interactive desktop GUI session and window focus) |
| **Result Retrieval** | Unreliable without an official API; UI scraping or file-watch heuristics only (`UNVERIFIED`) |
| **Session & Cancellation** | Deterministic turn cancellation is difficult without an official API (`UNVERIFIED`) |
| **Stability Across Updates** | Low (UI layout changes can break automation selectors) |

Consequently, `AntigravityCliAdapter` and `PythonSdkBridgeAdapter` are the primary production paths, and `AntigravityIdeUiAdapter` is strictly guarded behind `allow_experimental_adapters: true`.

---

## Related Documents

- [Agent Adapter Contracts](01-AGENT-ADAPTER-CONTRACTS.md)
- [Antigravity CLI and SDK Integration](02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [TASK-064: Antigravity IDE UI Automation Spike](../../tasks/phase-06/TASK-064.md)
