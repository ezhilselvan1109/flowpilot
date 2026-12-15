# Coding Standards

**Document ID:** DOC-602  
**Version:** 1.1.0  

---

## Purpose

This document defines Java 21 package naming, class and interface design, immutability, error handling, structured logging, and style standards across the FLOWPILOT codebase.

## Scope

Applies to `src/main/java` and `src/test/java` across all seven Maven modules.

---

## 1. Package and Class Naming Conventions

- **Root Package:** `dev.flowpilot`
  - `dev.flowpilot.domain.*` (`model`, `spi`, `exception`, `security`)
  - `dev.flowpilot.persistence.*` (`sqlite`, `migration`, `state`)
  - `dev.flowpilot.workspace.*` (`project`, `document`, `task`)
  - `dev.flowpilot.prompt.*` (`template`, `budget`, `context`)
  - `dev.flowpilot.engine.*` (`workflow`, `approval`, `verification`, `recovery`, `router`, `security`)
  - `dev.flowpilot.adapters.*` (`antigravity.cli`, `antigravity.ide`, `pythonbridge`, `mock`)
  - `dev.flowpilot.cli.*` (`commands`, `output`)
- **Naming Rules:**
  - Interfaces: Name by capability/role (`AgentAdapter`, `TaskRepository`, `Verifier`) — never use an `I` prefix (`IAgentAdapter`).
  - Implementations: Concrete descriptive name (`AntigravityCliAdapter`, `SqliteRunRepository`).
  - Value Objects: Immutable Java `record` (`TaskId`, `RunId`, `RenderedPrompt`).
  - Exceptions: Domain-specific unchecked exception hierarchy rooted at `FlowpilotException` (`ConfigurationException`, `DagValidationException`, `AdapterException`, `VerificationException`).

## 2. Java 21 Design Rules

- **Null Safety:** Public methods must never return `null`; use `Optional<T>` or empty `List.of()`. Validate inputs with `Objects.requireNonNull` in constructors and compact record constructors.
- **Immutability:** Domain models and DTOs must be Java `record` types or wrap collections via `List.copyOf` / `Map.copyOf`.
- **Shallow Nesting & Small Methods:** Use early returns; split long methods (> ~40 lines) into focused helpers.
- **Resource Management:** Close all JDBC connections, streams, and `Process` handles via `try-with-resources` or `AutoCloseable`.
- **Comments & Javadoc:** Write all Javadoc and inline comments in clear English explaining non-obvious invariants.

## 3. Logging and Error Handling

- `System.out.println` is **strictly forbidden** in core modules (`flowpilot-cli` presentation layer excluded).
- Use SLF4J (`LoggerFactory.getLogger(...)`) with MDC fields (`runId`, `taskId`).
- Never swallow exceptions silently; wrap or log with full context (`taskId`, `attempt`).
- Never log raw command outputs or environment variables without passing through `SecretRedactor`.

---

## Related Documents

- [Development Guidelines](01-DEVELOPMENT-GUIDELINES.md)
- [Testing Strategy](../07-testing/01-TESTING-STRATEGY.md)
- [Workspace Coding Standards Rule](../../.flowpilot/rules/coding-standards.md)
