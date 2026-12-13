# ADR-012: Primary CLI & Future Dashboard API Boundary

**ஆவணத் தலைப்பு (Document Title):** ADR-012 — Primary CLI & Future Dashboard Boundary  
**ஆவண எண் (Document ID):** ADR-012  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED

---

## நோக்கம் & வரம்பு (Purpose & Scope)

முதன்மை CLI இடைமுகத்திற்கும் எதிர்கால Web/Desktop Dashboard இடைமுகத்திற்கும் இடையிலான கட்டிடக்கலைப் பிரிப்பை வரையறுத்தல்.

## Context

இப்போது முதன்மை இடைமுகம் CLI; ஆனால் எதிர்காலத்தில் run status, task DAG, prompt preview, approval buttons, மற்றும் logs-ஐக் காட்ட ஒரு Dashboard தேவைப்படும்.

## Decision

1. அனைத்து orchestration மற்றும் query logic-களும் `flowpilot-engine` & `flowpilot-persistence`-இல் UI-agnostic Java services ஆக இருக்கும் (`WorkflowFacade` / `RunQueryService`).
2. `flowpilot-cli` (Picocli) இந்த services-ஐ நேரடியாக அழைக்கும்; எந்த business logic-ம் CLI classes-க்குள் எழுதப்படாது.
3. Phase 10-இல் எதிர்கால Dashboard-க்கான read/control DTOs மற்றும் event stream contract (`ExecutionEventBus`) மட்டும் ஆவணப்படுத்தப்பட்டு தயார்நிலையில் வைக்கப்படும்.

## Alternatives

1. **CLI-coupled business logic (`System.out.println` inside engine):** பின்னர் Dashboard உருவாக்கும்போது முழு engine-ஐயும் rewrite செய்ய நேரிடும்.
2. **Build Dashboard immediately in Phase 01–08:** Scope creep ஏற்பட்டு core orchestration தாமதமாகும்.

## Advantages

- Core stability-யை இழக்காமல் எதிர்காலத்தில் REST/WebSocket server (`flowpilot-server`) எளிதில் சேர்க்கலாம்.

## Disadvantages

- CLI output formatting-க்கு தனி presenter/DTO mapping தேவை.

## Consequences

- `flowpilot-engine`-இல் `System.in` / `System.out` நேரடிப் பயன்பாடு தடைசெய்யப்படும்; `ApprovalChannel` & `ExecutionEventListener` interfaces மட்டுமே பயன்படுத்தப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கணினி கட்டிடக்கலை](../01-SYSTEM-ARCHITECTURE.md)
- [குறியீட்டுத் தரநிலைகள்](../../06-development/02-CODING-STANDARDS.md)
