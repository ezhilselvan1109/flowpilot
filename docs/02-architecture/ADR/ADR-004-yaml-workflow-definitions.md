# ADR-004: YAML Workflow Definitions

**ஆவணத் தலைப்பு (Document Title):** ADR-004 — YAML Workflow Definitions  
**ஆவண எண் (Document ID):** ADR-004  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (User Confirmed)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

பணியோட்ட விதிகளை (execution strategy, approval, retry, timeout, dependencies) வரையறுக்கப் பயன்படுத்தப்படும் வடிவத்தைத் தீர்மானித்தல்.

## Context

பணியோட்ட அமைப்புகளை Git-இல் version control செய்யவும், மனிதர்கள் எளிதாகப் படித்துத் திருத்தவும், schema validation செய்யவும் ஏற்ற declarative format தேவை.

## Decision

`workflows/*.yaml` மற்றும் `.flowpilot/workflow.yaml` ஆகியவை **YAML** வடிவத்தில் இருக்கும்; Java-வில் Jackson `jackson-dataformat-yaml` கொண்டு parse செய்யப்பட்டு JSON Schema / custom validator மூலம் சரிபார்க்கப்படும்.

## Alternatives

1. **JSON only:** Comments அனுமதிக்காது மற்றும் நீண்ட configs-க்கு படிப்பது கடினம்.
2. **Java DSL / Groovy:** Compile/security அபாயங்கள் மற்றும் Git diff சிக்கல்கள்.

## Advantages

- Comments ஆதரவு, சுத்தமான readability, மற்றும் GitHub/Antigravity ecosystem-உடன் இயல்பான இணக்கம்.

## Disadvantages

- Indentation errors ஏற்பட வாய்ப்புள்ளது (இதை `flowpilot validate` மூலம் உடனடியாகத் தடுக்கலாம்).

## Consequences

- அனைத்து workflow YAML கோப்புகளும் strict schema validation-க்கு உட்படுத்தப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [Workflow Engine விவரக்குறிப்பு](../../03-workflow/01-WORKFLOW-ENGINE-SPEC.md)
- [Workflows README](../../../workflows/README.md)
