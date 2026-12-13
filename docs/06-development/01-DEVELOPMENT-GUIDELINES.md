# வளர்ச்சி வழிகாட்டுதல்கள் (Development Guidelines)

**ஆவணத் தலைப்பு (Document Title):** FLOWPILOT வளர்ச்சி மற்றும் ஆளுமை வழிகாட்டுதல்கள்  
**ஆவண எண் (Document ID):** DOC-601  
**பதிப்பு (Version):** 1.0.0  

---

## நோக்கம் (Purpose)

FLOWPILOT திட்டத்தில் Java 21 குறியீடு மற்றும் ஆவணங்களை உருவாக்கும்போது கடைப்பிடிக்க வேண்டிய Git, Maven, Dependency Management, Definition of Ready (DoR), Definition of Done (DoD), மற்றும் Traceability விதிகளை வரையறுப்பதே இதன் நோக்கமாகும்.

## வரம்பு (Scope)

அனைத்து Phase-கள் (`PHASE-00` முதல் `PHASE-10` வரை) மற்றும் அனைத்து contributors/AI agents-களுக்கும் பொருந்தும்.

---

## 1. Environment & Dependency Management

- **JDK:** Java 21 LTS (`<maven.compiler.release>21</maven.compiler.release>`).
- **Build Tool:** Apache Maven 3.9+ (Maven Wrapper `mvnw` பரிந்துரைக்கப்படுகிறது).
- **Dependency Policy:**
  - `flowpilot-domain`-இல் மூன்றாம் தரப்பு runtime libraries **கூடாது** (Pure Java 21 stdlib மட்டும்).
  - அனைத்து dependencies-களின் versions root `pom.xml`-இன் `<dependencyManagement>`-இல் மட்டுமே நிர்வகிக்கப்பட வேண்டும்.
  - அனுமதிக்கப்பட்ட core libraries: Picocli, Jackson (`jackson-databind`, `jackson-dataformat-yaml`), `xerial/sqlite-jdbc`, SLF4J + Logback, JUnit 5, AssertJ, Mockito.

## 2. Git Branching & Commit Rules

- `main`: வெளியீட்டுக்குத் தயாரான குறியீடு; direct push தடை செய்யப்பட்டுள்ளது.
- `dev`: ஒருங்கிணைப்புக் கிளை.
- Feature branches: `feat/TASK-XXX-short-slug` -> PR / review -> `dev`.
- Commit format: `<type>(<scope>): <summary> [TASK-XXX]` (Conventional Commits).

## 3. Definition of Ready (DoR) & Definition of Done (DoD)

| நிலை | கட்டாய நிபந்தனைகள் (Mandatory Criteria) |
| :--- | :--- |
| **DoR** | Task Markdown செல்லுபடியான frontmatter கொண்டிருத்தல்; dependencies `COMPLETED`; ADR முடிவுகள் தெளிவாக இருத்தல் |
| **DoD** | Code எழுதப்பட்டிருத்தல்; Unit/Integration tests pass (`mvn test`); Checkstyle/Spotless pass; Docs & Traceability updated |

## 4. End-to-End Traceability

ஒவ்வொரு PR மற்றும் commit-ம் `TASK-XXX` ID-ஐக் குறிப்பிட வேண்டும்; `TASK-XXX` ஆவணம் `DOC-105` (Traceability Matrix)-இல் உள்ள `FR-XXX` / `NFR-XXX`-உடன் இணைக்கப்பட்டிருக்கும்.

---

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [குறியீட்டுத் தரநிலைகள்](02-CODING-STANDARDS.md)
- [வளர்ச்சிக் கட்டங்கள் மற்றும் திட்டம்](03-DEVELOPMENT-PHASES-AND-PLAN.md)
- [பங்களிப்பு வழிகாட்டி](../../CONTRIBUTING.md)
