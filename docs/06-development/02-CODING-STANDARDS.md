# குறியீட்டுத் தரநிலைகள் (Coding Standards)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT Java 21 குறியீட்டுத் தரநிலைகள்  
**ஆவண எண் (Document ID):** DOC-602  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT Java 21 codebase முழுவதும் ஒரே சீரான package பெயரிடல், class/interface வடிவமைப்பு, பிழை கையாளுதல், logging மற்றும் style தரங்களை உறுதிசெய்வதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

அனைத்து 7 Maven modules-இன் `src/main/java` மற்றும் `src/test/java` கோப்புகளுக்குப் பொருந்தும்.

---

## 1. Package & Class Naming Conventions

- **Root Package:** `dev.flowpilot`
  - `dev.flowpilot.domain.*` (model, spi, exception)
  - `dev.flowpilot.persistence.*` (sqlite, migration, state)
  - `dev.flowpilot.workspace.*` (project, document, task)
  - `dev.flowpilot.prompt.*` (template, budget, context)
  - `dev.flowpilot.engine.*` (workflow, approval, verification, recovery, router)
  - `dev.flowpilot.adapters.*` (antigravity.cli, antigravity.ide, pythonbridge, mock)
  - `dev.flowpilot.cli.*` (commands, output)
- **Naming:**
  - Interfaces: Capability/Role பெயர் (`AgentAdapter`, `TaskRepository`, `Verifier`) — `I` prefix (`IAgentAdapter`) பயன்படுத்தக் கூடாது.
  - Implementations: Concrete descriptor (`AntigravityCliAdapter`, `SqliteTaskRepository`).
  - Domain Value Objects: Java `record` (`TaskId`, `RunId`, `RenderedPrompt`).
  - Exceptions: Checked exceptions தவிர்த்து domain-specific unchecked hierarchy (`FlowpilotException` base class -> `ConfigurationException`, `DagValidationException`, `AdapterException`, `VerificationException`).

## 2. Java 21 Design Rules

- Null safety: Public methods null return செய்யக் கூடாது; `Optional<T>` அல்லது empty `List.of()` பயன்படுத்தவும். `Objects.requireNonNull` constructor/compact record constructor-இல் பயன்படுத்தவும்.
- Immutability: DTOs மற்றும் domain models அனைத்தும் `record` அல்லது unmodifiable collections (`List.copyOf`) ஆக இருக்க வேண்டும்.
- Shallow nesting & Small methods: Early return பயன்படுத்தவும்; 40 வரிகளுக்கு மேல் செல்லும் methods-களை helper-களாகப் பிரிக்கவும்.
- Resource management: Streams, JDBC connections, `Process` handles அனைத்தும் `try-with-resources` அல்லது explicit `AutoCloseable` மூலம் மூடப்பட வேண்டும்.

## 3. Logging & Error Handling

- `System.out.println` core modules-இல் (`flowpilot-cli` தவிர்த்து) **முற்றிலும் தடைசெய்யப்பட்டுள்ளது**.
- SLF4J (`LoggerFactory.getLogger(...)`) + MDC (`runId`, `taskId`) பயன்படுத்தவும்.
- Exception-களைச் சுவைக்கக் (swallow) கூடாது; log செய்தாலோ அல்லது wrap செய்தாலோ context (`taskId`, `attempt`) சேர்க்கவும்.
- `SecretRedactor` வழியாகச் செல்லாமல் raw command outputs/env vars-ஐ log செய்யக் கூடாது.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [வளர்ச்சி வழிகாட்டுதல்கள்](01-DEVELOPMENT-GUIDELINES.md)
- [பரிசோதனை உத்தி](../07-testing/01-TESTING-STRATEGY.md)
- [குறியீட்டு விதிகள்](../../.flowpilot/rules/coding-standards.md)
