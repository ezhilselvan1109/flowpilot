# ADR-001: Java 21 LTS and Maven Build System

**Document ID:** ADR-001  
**Version:** 1.1.0  
**Status:** ACCEPTED (User Confirmed)

---

## Purpose and Scope

Record the confirmed selection of Java 21 LTS and Apache Maven as the primary language runtime and build system for FLOWPILOT.

## Context

FLOWPILOT requires a long-lived, strongly typed, cross-platform CLI and orchestration engine capable of reliable subprocess management, concurrent I/O streaming, and clean modular packaging.

## Decision

FLOWPILOT will be implemented in **Java 21 LTS** using **Apache Maven** (multi-module build), leveraging `record`, `sealed interface`, pattern matching, and virtual threads (`Executors.newVirtualThreadPerTaskExecutor()`).

## Alternatives

1. **Pure Python CLI:** Rapid prototyping, but lacks static compile-time safety across a large 16-component framework and diverges from the confirmed Java baseline.
2. **Go / Rust:** Produces single native binaries easily, but conflicts with the confirmed Java ecosystem requirement.
3. **Gradle instead of Maven:** Flexible DSL, but Maven's standardized conventions and confirmed user preference take precedence.

## Advantages

- Java 21 LTS provides long-term support and virtual threads for clean, scalable subprocess I/O handling.
- `record` and `sealed interface` keep domain models concise and type-safe.
- Standard Maven `pom.xml` integration works reliably across IDEs and CI pipelines.

## Disadvantages

- Requires a Java 21+ runtime unless packaged later with `jpackage` or GraalVM native-image.
- Maven XML configuration is more verbose than some alternatives.

## Consequences

- Contributors and CI environments must provision Java 21 JDK and Maven 3.9+.
- The Python Antigravity SDK cannot be imported in-process from Java and must use an isolated IPC bridge (`ADR-011`).

## Related Documents

- [System Architecture](../01-SYSTEM-ARCHITECTURE.md)
- [ADR-002](ADR-002-modular-adapter-architecture.md)
- [ADR-011](ADR-011-optional-python-sdk-bridge-ipc.md)
