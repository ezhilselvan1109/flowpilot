# Antigravity IDE UI Automation

**Document ID:** DOC-403  
**Version:** 1.2.0  
**Last Updated:** 2026-12-14  
**Spike Status:** Completed (`TASK-064` — Autonomous UI Execution Unsupported; Guarded Experimental Prototype Only)

---

## Purpose

This document records the empirical findings from `TASK-064` evaluating officially supported, safe mechanisms to interact with `Antigravity IDE` UI from FLOWPILOT, along with the strict experimental safety boundary enforced by `AntigravityIdeUiAdapter` and `DefaultAgentRouter`.

## Scope

Applies to the optional, experimental IDE integration prototype (`flowpilot-adapters`: `dev.flowpilot.adapters.antigravity.ide.AntigravityIdeUiAdapter`) targeting `Antigravity IDE` desktop installations.

---

## 1. Empirically Verified CLI & Runtime Capabilities (Antigravity IDE 1.107.0)

Inspected locally without modifying application binaries or bypassing security boundaries:

- **Wrapper Binary:** `%LOCALAPPDATA%\Programs\Antigravity IDE\bin\antigravity-ide.cmd`
  - Invokes `"Antigravity IDE.exe" "resources\app\out\cli.js" %*` with `ELECTRON_RUN_AS_NODE=1`.
- **Verified Version Output (`antigravity-ide.cmd --version`):**
  - Version: `1.107.0`
  - Commit: `e712547946e22d9e25f4b8d2c262da5f6862ac8b`
  - Architecture: `x64`
- **Verified Subcommands (`antigravity-ide.cmd --help`):**
  - `chat`: Pass in a prompt to run in a chat session in the current working directory.
  - `serve-web`: Run a server that displays the editor UI in browsers.
  - `tunnel`: Make the current machine accessible from `vscode.dev` or other machines through a secure tunnel.
- **Verified `chat` Options (`antigravity-ide.cmd chat --help`):**
  - `Usage: antigravity-ide.exe chat [options] [prompt]` (supports stdin `-`)
  - `-m --mode <mode>`: `'ask'`, `'edit'`, `'agent'`, or custom mode id (defaults to `'agent'`)
  - `-a --add-file <path>`: Add files as context to the chat session
  - `--maximize`, `-r --reuse-window`, `-n --new-window`, `--profile <profileName>`
- **Verified MCP & Extension CLI Management Flags:**
  - `--add-mcp <json>` (registers an MCP server JSON definition in the user profile)
  - `--list-extensions`, `--install-extension <ext-id | path>`, `--uninstall-extension <ext-id>`

---

## 2. Verified vs. Unfeasible Autonomous Automation Capabilities

| Capability | Verification Result | Technical Assessment |
| :--- | :--- | :--- |
| **Executable Discovery & Non-GUI `--version` Probe** | **Verified Safe** | `antigravity-ide.cmd --version` runs in headless CLI mode via `ELECTRON_RUN_AS_NODE=1` and exits with `0` without spawning a desktop window. |
| **Opening IDE Chat With Prompt (`chat`)** | **Interactive Fire-and-Forget Only** | Launches/focuses GUI Electron session (`chat`); does not provide deterministic completion waiting (`--wait` is for file close, not AI turn completion). |
| **Structured JSON / Streaming Result Retrieval** | **UNSUPPORTED / UNVERIFIED** | `chat --help` exposes no `--output-format json\|stream-json`, no transcript output file flag, and no IPC API returning agent outcomes, file-change summaries, or token usage to an external Java caller. |
| **Programmatic Turn Cancellation** | **UNSUPPORTED / UNVERIFIED** | No CLI handle or official extension IPC endpoint exists to cancel a submitted UI chat turn cleanly from FLOWPILOT. |
| **Chrome DevTools Protocol (CDP) / DOM Scraping** | **Rejected (Unsafe & Brittle)** | Requires launching Electron with `--remote-debugging-port` (unauthenticated local debug surface) and depends on undocumented, unstable DOM selectors. |
| **OS Accessibility / UIA / Synthetic Keystrokes** | **Rejected (Brittle & Unsafe)** | Requires active desktop session and foreground window focus, fails in headless CI, and risks sending keystrokes/mouse clicks to unintended windows. |
| **Security-Boundary Bypass / Private Electron IPC** | **Explicitly Prohibited** | FLOWPILOT never bypasses OS/app security controls or targets undocumented internal IPC sockets. |

---

## 3. Experimental Guardrail Contract (`AntigravityIdeUiAdapter`)

Because Antigravity IDE 1.107.0 provides no officially documented synchronous completion, streaming, or cancellation IPC contract for external UI automation:

1. **`experimental = true` Mandatory:** `AntigravityIdeUiAdapter.capabilities()` returns `AdapterCapabilities(false, false, false, false, false, true)`.
2. **Router Enforcement:** `DefaultAgentRouter` (`flowpilot-engine`) blocks `antigravity-ide-ui` whenever `allow_experimental_adapters` is `false` (default in `.flowpilot/project.yaml`), logging `experimental adapter disabled (allow_experimental_adapters=false)`.
3. **Health & Submit Fail-Fast Guard:**
   - `checkHealth()` only runs the safe non-GUI `--version` probe (never opens GUI windows) and reports unhealthy by default because no official UI automation IPC bridge is present (`officialUiBridgeAvailable = false`).
   - `submit(...)` never fabricates DOM selectors or injects OS input events; it fails fast cleanly with redacted diagnostics (`IDE_PRECONDITIONS_UNMET` or `IDE_UI_AUTOMATION_UNSUPPORTED`) via `AgentOutcome.Failure`.
4. **Recommended Production Paths:** Use `AntigravityCliAdapter` (`antigravity-cli`, `agy.exe`) as primary adapter and `PythonSdkBridgeAdapter` (`python-sdk-bridge`) when `google-antigravity` SDK is installed.

---

## Related Documents

- [Agent Adapter Contracts](01-AGENT-ADAPTER-CONTRACTS.md)
- [Antigravity CLI and SDK Integration](02-ANTIGRAVITY-CLI-SDK-INTEGRATION.md)
- [ADR-006: Agent Adapter Abstraction](../02-architecture/ADR/ADR-006-agent-adapter-abstraction.md)
- [TASK-064: Antigravity IDE UI Automation Spike](../../tasks/phase-06/TASK-064.md)
