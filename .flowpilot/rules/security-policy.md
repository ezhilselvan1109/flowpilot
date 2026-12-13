# FLOWPILOT பாதுகாப்புக் கொள்கை (Security Policy Rule)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Workspace Rule — Security Policy  
**ஆவண எண் (Document ID):** RULE-003  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் & வரம்பு (Purpose & Scope)

Autonomous task execution-இன் போது AI agent மற்றும் `VerificationEngine` மீறக் கூடாத பாதுகாப்பு எல்லைகள்.

## விதிகள் (Rules)

1. Workspace root-க்கு வெளியே உள்ள கோப்புகளை (`../`, system directories) படிக்கவோ எழுதவோ கூடாது.
2. API keys, tokens, passwords ஆகியவற்றை source code, SQLite, அல்லது logs-இல் hardcode செய்யக் கூடாது; `SecretRedactor` கட்டாயம்.
3. Denylist கட்டளைகள் (`rm -rf /`, `git push --force`, `curl | sh`, disk format) எப்போதும் நிராகரிக்கப்படும்.
4. Default sandbox mode (`--sandbox`) enabled ஆக இருக்க வேண்டும்; `--dangerously-skip-permissions` வெளிப்படையான மனித அனுமதி இன்றிப் பயன்படுத்தக் கூடாது.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [பாதுகாப்பு கட்டிடக்கலை](../../docs/02-architecture/06-SECURITY-ARCHITECTURE.md)
