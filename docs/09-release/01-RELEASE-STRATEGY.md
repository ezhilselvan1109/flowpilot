# வெளியீட்டு உத்தி (Release Strategy)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT வெளியீட்டு உத்தி மற்றும் பதிப்பு மேலாண்மை  
**ஆவண எண் (Document ID):** DOC-901  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT framework-இன் Semantic Versioning விதிகள், வெளியீட்டுச் சரிபார்ப்புப் பட்டியல் (Release Checklist), விநியோக வடிவங்கள் (Distribution Artifacts), மற்றும் பின்னோக்கிய இணக்கத்தன்மைக் கொள்கையை (Compatibility Policy) வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

`v0.1.0-alpha` முதல் `v1.0.0` மற்றும் அதற்குப் பிந்தைய வெளியீடுகளுக்குப் பொருந்தும்.

---

## 1. Semantic Versioning (`MAJOR.MINOR.PATCH`)

- `0.x.y` (Pre-1.0 Milestones):
  - `0.1.0-phase00`: Documentation & Governance Foundation.
  - `0.5.0-alpha`: Core Engine + Persistence + Prompt Engine + Mock Adapter.
  - `0.8.0-beta`: Antigravity CLI Adapter + Verification + Full CLI.
  - `1.0.0`: Production-ready CLI + Complete E2E & Security Hardening.
- `MAJOR`: `AgentAdapter` SPI அல்லது YAML schema-வில் breaking changes.
- `MINOR`: புதிய adapters, புதிய CLI flags, பின்னோக்கிய இணக்கமான அம்சங்கள்.
- `PATCH`: Bug fixes, documentation fixes, security patches.

## 2. Distribution Artifacts

1. **Executable Uber/Shaded JAR (`flowpilot-cli-<version>.jar`):** Java 21+ உள்ள எந்த OS-லும் `java -jar` மூலம் இயக்கலாம்.
2. **OS Launcher Wrappers (`flowpilot` / `flowpilot.cmd`):** GitHub Releases zip/tar.gz தொகுப்பு.
3. **Maven Artifacts:** `dev.flowpilot:flowpilot-domain` மற்றும் `flowpilot-engine` ஆகியவை பிற Java கருவிகளில் library ஆகப் பயன்பட.
4. **Skills Bundle (`skills/`):** தனி zip அல்லது plugin package-ஆகப் பகிரப்படும்.

## 3. Release Readiness Gate

- `mvn verify` 100% pass.
- All Phase tasks (`TASK-001`..`TASK-104`) `COMPLETED`.
- `CHANGELOG.md` மற்றும் `README.md` புதுப்பிக்கப்பட்டிருத்தல்.
- Checksums (SHA-256) மற்றும் Git signed tag (`v1.0.0`) உருவாக்கப்படுதல்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [மாற்றப் பதிவு](../../CHANGELOG.md)
- [வளர்ச்சிக் கட்டங்கள் மற்றும் திட்டம்](../06-development/03-DEVELOPMENT-PHASES-AND-PLAN.md)
- [பரிசோதனை உத்தி](../07-testing/01-TESTING-STRATEGY.md)
