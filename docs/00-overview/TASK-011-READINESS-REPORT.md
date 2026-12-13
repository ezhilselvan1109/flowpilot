# TASK-011 Readiness Report

**Document ID:** DOC-009  
**Version:** 1.3.0  
**Readiness Status:** READY_WITH_CONDITIONS

---

## 1. Task Summary

- **Task ID:** `TASK-011`
- **Title:** Maven Multi-Module Project Setup
- **Phase:** `PHASE-01`
- **Priority:** `HIGH`
- **Current Status:** `PENDING` (unchanged)
- **Execution Mode:** `AUTOMATIC`
- **Max Retries:** `2`
- **Task File:** [TASK-011.md](../../tasks/phase-01/TASK-011.md)

**Objective:** Initialize the Java 21 LTS Maven multi-module build (`pom.xml` parent and 7 submodule POMs: `flowpilot-domain`, `flowpilot-persistence`, `flowpilot-workspace`, `flowpilot-prompt`, `flowpilot-engine`, `flowpilot-adapters`, `flowpilot-cli`) in accordance with `DOC-201`, `DOC-601`, `ADR-001`, and `ADR-002`.

**Expected Files:**
- `pom.xml`
- `flowpilot-domain/pom.xml`
- `flowpilot-persistence/pom.xml`
- `flowpilot-workspace/pom.xml`
- `flowpilot-prompt/pom.xml`
- `flowpilot-engine/pom.xml`
- `flowpilot-adapters/pom.xml`
- `flowpilot-cli/pom.xml`

**Verification Commands:**
- `mvn -q validate`
- `mvn -q test-compile`

---

## 2. Dependency Verification

| Dependency | Current Status | Assessment |
| :--- | :---: | :--- |
| `TASK-004` (Phase 00 Quality Validation and Completion Report) | `COMPLETED` | Phase 00 validations passed (`0` errors), `GAP-01` formally waived (`WAIVED_BY_MAINTAINER`, `2026-12-13`), and maintainer explicitly approved Phase 00 deliverables and `TASK-004` sign-off on `2026-12-13`. |

---

## 3. Prerequisite Verification (Architecture & Local Environment)

| Prerequisite | Status | Observed Evidence |
| :--- | :---: | :--- |
| Authoritative Baseline (`GAP-01`) | **SATISFIED VIA MAINTAINER WAIVER** | Originally `BLOCKED` (`0/2` `.txt` sources inspected); formally waived (`WAIVED_BY_MAINTAINER`) on `2026-12-13`. Existing repository documentation is the accepted baseline. |
| Architecture & Module Boundaries (`DOC-201`, `DOC-202`, `ADR-001`, `ADR-002`) | **VERIFIED** | 7 Maven modules, `dev.flowpilot` root package, zero runtime deps in `flowpilot-domain`, approved dependency list (`DOC-601`). |
| Coding & Dependency Standards (`DOC-601`, `DOC-602`) | **VERIFIED** | Parent `<dependencyManagement>`, `<maven.compiler.release>21</maven.compiler.release>`, Checkstyle/Enforcer guidance defined. |
| Java 21 LTS JDK | **USER REGISTRY CONFIGURED / SYSTEM PATH PRECEDENCE WARNING** | User Registry `JAVA_HOME=C:\Program Files\Java\jdk-21.0.7` and User `Path` `%JAVA_HOME%\bin` are configured (direct binary outputs `java version "21.0.7"` / `javac 21.0.7`). However, System `Machine Path` (`Oracle\Java\javapath`) precedes User `Path` and resolves bare `java`/`javac` on `PATH` to `23.0.2`, and the current host shell caches `JAVA_HOME=jdk-19` until restarted. |
| Apache Maven (`mvn` / `mvnw`) | **MISSING LOCALLY** | `mvn -version` failed (`CommandNotFoundException`); `where.exe mvn` found nothing; `.\mvnw` and `.\mvnw.cmd` do not exist. |

---

## 4. Module Dependency Graph & Maven Configuration Plan

```mermaid
flowchart BT
    DOM["flowpilot-domain (0 external runtime deps)"]
    PER["flowpilot-persistence (sqlite-jdbc)"] --> DOM
    WSP["flowpilot-workspace (jackson-yaml/databind)"] --> DOM
    PRM["flowpilot-prompt"] --> DOM
    PRM --> WSP
    ENG["flowpilot-engine"] --> DOM
    ENG --> PER
    ENG --> WSP
    ENG --> PRM
    ADP["flowpilot-adapters (jackson-databind)"] --> DOM
    CLI["flowpilot-cli (picocli, slf4j, logback)"] --> ENG
    CLI --> ADP
    CLI --> PER
    CLI --> WSP
    CLI --> PRM
    CLI --> DOM
```

**Planned Parent `pom.xml` Configuration:**
- `groupId`: `dev.flowpilot`, `artifactId`: `flowpilot-parent`, `version`: `0.1.0-SNAPSHOT`, `packaging`: `pom`.
- `<properties>`: `<maven.compiler.release>21</maven.compiler.release>`, `<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>`.
- `<dependencyManagement>`: pin versions for JUnit 5, AssertJ, Mockito, Jackson (`jackson-databind`, `jackson-dataformat-yaml`), `org.xerial:sqlite-jdbc`, `info.picocli:picocli`, `org.slf4j:slf4j-api`, and `ch.qos.logback:logback-classic`.
- `<build><pluginManagement>`: configure `maven-compiler-plugin`, `maven-surefire-plugin`, `maven-enforcer-plugin` (enforce Java >= 21 and Maven >= 3.9), and Checkstyle/Spotless formatting verification.

---

## 5. Recommended Windows Maven & Java 21 Setup (Manual Maintainer Action)

Do not modify system environment variables without authorization. To prepare the Windows workstation for `TASK-011`:
1. Download the official Apache Maven 3.9.x binary zip from `https://maven.apache.org/download.cgi` and extract it (e.g., to `C:\Tools\apache-maven-3.9.9`).
2. Set `JAVA_HOME` to `C:\Program Files\Java\jdk-21.0.7` (so Maven runs on Java 21 LTS rather than Java 23.0.2) and `MAVEN_HOME` to `C:\Tools\apache-maven-3.9.9`.
3. Prepend `%JAVA_HOME%\bin` and `%MAVEN_HOME%\bin` to the User `Path` environment variable.
4. Open a new terminal and verify:
   ```powershell
   java -version
   javac -version
   mvn -version
   ```

---

## 6. Potential Blockers

1. **Phase 00 Approval Gate (`TASK-004`):** **SATISFIED (`2026-12-13`).** `TASK-004` is `COMPLETED` with explicit maintainer approval.
2. **Missing Maven Binary & System PATH Precedence:** `mvn` is absent from `PATH` (and no `mvnw` exists), blocking execution of `mvn -q validate` and `mvn -q test-compile`. Additionally, System `Path` (`Oracle\Java\javapath`) overrides User `Path` for bare `java`/`javac` (`23.0.2`), and the host session requires restart for `JAVA_HOME=C:\Program Files\Java\jdk-21.0.7` to propagate.

---

## 7. Readiness Status

- **Readiness Status:** **`READY_WITH_CONDITIONS`**
- Phase 00 (`TASK-004`), architecture, module boundaries, task specifications, and the authoritative baseline (`GAP-01: WAIVED_BY_MAINTAINER`) are satisfied; execution of `TASK-011` remains gated on installing Apache Maven `3.9+` on `PATH` and verifying Java 21 runtime/PATH selection in a fresh shell (`java -version`, `javac -version`, `mvn -version`).

---

## Related Documents

- [TASK-011: Maven Multi-Module Project Setup](../../tasks/phase-01/TASK-011.md)
- [System Architecture](../02-architecture/01-SYSTEM-ARCHITECTURE.md)
- [Development Guidelines](../06-development/01-DEVELOPMENT-GUIDELINES.md)
- [Phase 00 Sign-Off Report](PHASE-00-SIGN-OFF-REPORT.md)
- [Source Specification Parity Report](SOURCE-SPECIFICATION-PARITY-REPORT.md)
