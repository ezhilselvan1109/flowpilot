# FLOWPILOT குறியீட்டு விதிகள் (Coding Standards Rule)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Workspace Rule — Coding Standards  
**ஆவண எண் (Document ID):** RULE-001  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் & வரம்பு (Purpose & Scope)

Prompt Engine மூலம் AI coding agents-களுக்கு அனுப்பப்படும் கட்டாய Java 21 / Maven குறியீட்டு விதிகள்.

## விதிகள் (Rules)

1. Java 21 LTS (`record`, `sealed interface`, `Optional`, `try-with-resources`) மட்டுமே பயன்படுத்தவும்.
2. Root package `dev.flowpilot.*`; `flowpilot-domain`-இல் external library imports கூடாது.
3. Core engine classes-இல் `System.out.println` பயன்படுத்தக் கூடாது; SLF4J logger மட்டுமே பயன்படுத்தவும்.
4. ஒவ்வொரு public method-க்கும் null-safe inputs/outputs (`Optional` or `List.of()`) உறுதிசெய்யவும்.
5. ஒரே logic-ஐ நகலெடுக்காமல் helper methods/classes ஆகப் பிரிக்கவும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [குறியீட்டுத் தரநிலைகள்](../../docs/06-development/02-CODING-STANDARDS.md)
