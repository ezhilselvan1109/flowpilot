# FLOWPILOT Workspace Rule — Coding Standards

**Document ID:** RULE-001  
**Version:** 1.1.0  

---

## Purpose and Scope

Mandatory Java 21 / Maven coding standards injected into AI coding agent prompts by `PromptEngine`.

## Rules

1. Use Java 21 LTS features cleanly (`record`, `sealed interface`, `Optional`, `try-with-resources`).
2. Keep the root package as `dev.flowpilot.*`; never add third-party runtime dependencies inside `flowpilot-domain`.
3. Never use `System.out.println` in core engine modules; use SLF4J loggers with MDC correlation (`runId`, `taskId`).
4. Enforce null-safe public method inputs and outputs (`Optional` or `List.of()`).
5. Avoid duplicated logic across modules or adapters; extract shared helpers cleanly.
6. Write all human-readable documentation, Javadoc comments, and inline maintenance comments in English.

## Related Documents

- [Coding Standards](../../docs/06-development/02-CODING-STANDARDS.md)
