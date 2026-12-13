# பயனர் கதைகள் (User Stories)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT பயனர் கதைகள்  
**ஆவண எண் (Document ID):** DOC-103  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT-ஐப் பயன்படுத்தும் பல்வேறு நபர்களின் (Personas) தேவைகளையும், அவர்கள் எதிர்பார்க்கும் மதிப்பையும் (User Value) சுருக்கமான Agile User Stories வடிவில் ஆவணப்படுத்துவதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

Solo Developer, Tech Lead / Architect, Automation / CI Engineer, மற்றும் Adapter / Skill Author ஆகிய நான்கு பயனர் பாத்திரங்களை உள்ளடக்கியது.

---

## பயனர் பாத்திரங்கள் (Personas)

1. **Developer (மேம்பாட்டாளர்):** தினசரி coding பணிகளை FLOWPILOT மூலம் இயக்கும் மென்பொருள் பொறியாளர்.
2. **Tech Lead / Architect:** திட்ட ஆவணங்கள், விதிகள், workflow policies மற்றும் quality gates-களை வடிவமைப்பவர்.
3. **CI / Automation Engineer:** Unattended அல்லது semi-automated pipeline-களில் FLOWPILOT-ஐ இயக்குபவர்.
4. **Extension / Skill Author:** புதிய Agent Skills அல்லது custom `AgentAdapter` உருவாக்குபவர்.

---

## பயனர் கதைகள் (Stories)

- **US-001 (Project Initialization):** *Tech Lead* என்ற முறையில், `flowpilot init` இயக்கி `.flowpilot/` கட்டமைப்பையும் workflow விதிகளையும் உருவாக்க விரும்புகிறேன்; அதனால் குழு முழுவதும் ஒரே தரத்தில் பணிகளைத் தொடங்க முடியும்.
- **US-002 (DAG Validation):** *Tech Lead* என்ற முறையில், `flowpilot validate` மூலம் task dependencies மற்றும் workflow YAML-இல் circular dependency உள்ளதா என்பதை இயக்கத்திற்கு முன்பே சரிபார்க்க விரும்புகிறேன்.
- **US-003 (Manual Approval Mode):** *Developer* என்ற முறையில், `MANUAL` நிலையில் ஒவ்வொரு prompt-ம் AI agent-க்குச் செல்லும் முன் அதைப் பார்த்து `approve` அல்லது `reject` செய்ய விரும்புகிறேன்; அதனால் முக்கியமான மாற்றங்களில் முழுக் கட்டுப்பாடு இருக்கும்.
- **US-004 (Fully Automatic Sequential Run):** *Developer* என்ற முறையில், `AUTOMATIC` முறையில் PHASE-01 பணிகளைத் தொடங்கி விட்டால், ஒவ்வொரு பணியும் முடிந்து verification pass ஆனவுடன் அடுத்த பணி தானாக இயங்க வேண்டும்; அதனால் நான் ஒவ்வொரு prompt-ஐயும் கைமுறையாகத் தட்டச்சு செய்யத் தேவையில்லை.
- **US-005 (Hybrid Risk-Based Approval):** *Tech Lead* என்ற முறையில், `HYBRID` முறையில் சாதாரண coding பணிகள் தானாகவும், security/database/release பணிகள் மட்டும் மனித ஒப்புதலுடனும் இயங்க வேண்டும்.
- **US-006 (Independent Verification Gate):** *Tech Lead* என்ற முறையில், AI agent "முடிந்துவிட்டது" என்று சொன்னாலும் `mvn test` மற்றும் expected files சரிபார்ப்பு pass ஆகாவிட்டால் பணி `FAILED` ஆக வேண்டும் என விரும்புகிறேன்.
- **US-007 (Automatic Retry with Failure Context):** *Developer* என்ற முறையில், ஒரு பணி verification-இல் தோல்வியடைந்தால் error log-ஐ இணைத்து `max_retries` வரை தானாக மீண்டும் முயற்சிக்க வேண்டும்.
- **US-008 (Human Intervention & Resume):** *Developer* என்ற முறையில், retries தீர்ந்து `PAUSED_FOR_INTERVENTION` நிலைக்குப் போனால், நான் பிரச்சனையைச் சரிசெய்து `flowpilot resume` இயக்கி அதே இடத்திலிருந்து தொடர விரும்புகிறேன்.
- **US-009 (Crash Recovery & Idempotency):** *CI Engineer* என்ற முறையில், JVM நின்று போனாலோ கணினி மறுதொடக்கம் செய்யப்பட்டாலோ `flowpilot resume` இயக்கும்போது ஏற்கனவே முடிந்த பணிகள் மீண்டும் இயங்கக் கூடாது.
- **US-010 (Adapter Switching):** *Extension Author* என்ற முறையில், core engine-ஐ மாற்றாமல் `AntigravityCliAdapter`-இலிருந்து `PythonSdkBridgeAdapter` அல்லது புதிய provider adapter-க்கு config மூலம் மாற விரும்புகிறேன்.
- **US-011 (Run Reporting):** *Tech Lead* என்ற முறையில், `flowpilot report` மூலம் எத்தனை பணிகள் முடிந்தன, எவ்வளவு நேரம் எடுத்தது, எத்தனை retries நிகழ்ந்தன என்ற அறிக்கையைப் பெற விரும்புகிறேன்.
- **US-012 (Reusable Skills):** *Extension Author* என்ற முறையில், `skills/` கோப்புறையில் உள்ள `SKILL.md` வழிகாட்டிகளை வேறொரு Java/Python திட்டத்திலும் மறுபயன்பாடு செய்ய விரும்புகிறேன்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [செயல்பாட்டுத் தேவைகள்](01-FUNCTIONAL-REQUIREMENTS.md)
- [பயன்பாட்டு நிலைகள்](04-USE-CASES.md)
- [தடமறிதல் அட்டவணை](05-TRACEABILITY-MATRIX.md)
