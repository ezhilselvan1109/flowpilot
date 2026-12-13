# பாதுகாப்பு கட்டிடக்கலை (Security Architecture)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT பாதுகாப்பு கட்டிடக்கலை  
**ஆவண எண் (Document ID):** DOC-206  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

தானியங்கி AI coding agent இயக்கம் மற்றும் shell command சரிபார்ப்பு ஆகியவற்றின் போது ஏற்படக்கூடிய பாதுகாப்பு அபாயங்களைக் (threats) கட்டுப்படுத்தும் கொள்கைகள், sandboxing, secret redaction, மற்றும் அனுமதி எல்லைகளை வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Prompt Engine, Agent Adapters, Verification Engine, Persistence Layer, மற்றும் CLI ஆகிய அனைத்து அடுக்குகளுக்கும் பொருந்தும்.

---

## 1. அச்சுறுத்தல் மாதிரி (Threat Model)

| அச்சுறுத்தல் (Threat) | தாக்கம் (Impact) | தடுப்பு நடவடிக்கை (Mitigation) |
| :--- | :--- | :--- |
| **T-01: Destructive Shell Execution** | `rm -rf`, `format`, அல்லது `git push --force` போன்ற அழிவுகரமான கட்டளைகள் இயங்குதல் | Denylist + Allowlist policy; `HYBRID`/`MANUAL` approval gate; `--sandbox` flag forwarding |
| **T-02: Workspace Path Escape** | `../../` வழியாக project root-க்கு வெளியே உள்ள கணினி கோப்புகளை மாற்றுதல் | `Path.normalize()` + `startsWith(workspaceRoot)` சரிபார்ப்பு கட்டாயம் |
| **T-03: Secret Leakage in Logs/DB** | `GEMINI_API_KEY`, PAT, passwords போன்றவை SQLite அல்லது log-இல் சேமிக்கப்படுதல் | `SecretRedactor` regex + env-var masking; secrets-ஐ prompt-இல் அனுப்பாதிருத்தல் |
| **T-04: Prompt Injection via Repo Files** | வெளிப்புறக் கோப்புகளில் உள்ள தீங்கிழைக்கும் உரை agent-ஐத் தவறான கட்டளை இயக்கத் தூண்டுதல் | System rules-ஐக் கட்டாயப் பிரிவில் தனித்து வைத்தல் + verification allowlist |
| **T-05: Unattended Infinite Loop / Cost Spike** | Retry loop வரம்பின்றி API token-களைச் செலவிடுதல் | `max_retries`, `timeout_seconds`, மற்றும் `max_run_budget_tokens` hard caps |

---

## 2. பாதுகாப்புக் கட்டுப்பாடுகள் (Security Controls)

1. **Command Execution Policy (`SecurityPolicyEnforcer`):**
   - `VerificationEngine` இயக்கும் கட்டளைகள் `project.yaml` மற்றும் `.flowpilot/rules/security-policy.md`-இல் உள்ள allowlist/denylist-க்கு உட்பட்டதாக இருக்க வேண்டும்.
   - Shell metacharacter injection-ஐத் தவிர்க்க `ProcessBuilder(List<String>)` அல்லது கட்டுப்படுத்தப்பட்ட command runner மட்டுமே பயன்படுத்தப்படும்.
2. **Agent Sandbox Forwarding:**
   - `AntigravityCliAdapter`: இயல்புநிலையாக `--sandbox` மற்றும் explicit workspace `--add-dir` மட்டுமே பயன்படுத்தும்; `--dangerously-skip-permissions` பயனர் வெளிப்படையாக `--yolo` / config-இல் அனுமதித்தால் மட்டுமே (மற்றும் எச்சரிக்கையுடன்) பயன்படுத்தப்படும்.
   - `PythonSdkBridgeAdapter`: `LocalAgentConfig` உடன் `RunCommandConfig(enable_sandbox=True)` மற்றும் workspace-restricted policies பயன்படுத்தப் பரிந்துரைக்கப்படும்.
3. **Secret Redaction:**
   - `AIza...`, `sk-...`, `ghp_...`, `Bearer ...`, `password=...` போன்ற வடிவங்கள் `***REDACTED***` என மாற்றப்படும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [ADR-010: பாதுகாப்பு மற்றும் இயக்க அனுமதிகள்](ADR/ADR-010-security-and-execution-permissions.md)
- [பாதுகாப்புக் கொள்கை விதிகள்](../../.flowpilot/rules/security-policy.md)
- [செயல்பாடற்ற தேவைகள்](../01-requirements/02-NON-FUNCTIONAL-REQUIREMENTS.md)
