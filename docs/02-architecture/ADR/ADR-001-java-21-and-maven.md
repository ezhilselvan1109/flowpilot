# ADR-001: Java 21 LTS மற்றும் Maven Build System தேர்வு

**ஆவணத் தலைப்பு (Document Title):** ADR-001 — Java 21 LTS மற்றும் Maven  
**ஆவண எண் (Document ID):** ADR-001  
**பதிப்பு (Version):** 1.0.0  
**Status:** ACCEPTED (User Confirmed)

---

## நோக்கம் & வரம்பு (Purpose & Scope)

FLOWPILOT core framework-க்கான முதன்மை நிரலாக்க மொழி, JVM baseline, மற்றும் build tool ஆகியவற்றை உறுதிப்படுத்துதல்.

## Context

ஒரு நீண்டகாலம் பராமரிக்கக்கூடிய, வலுவான type safety கொண்ட, cross-platform CLI மற்றும் orchestration engine உருவாக்க வேண்டியுள்ளது. சுயாதீன process management, concurrent event streaming, மற்றும் எளிய modular packaging தேவைப்படுகின்றன.

## Decision

FLOWPILOT முழுமையாக **Java 21 LTS** மற்றும் **Apache Maven** (multi-module build) கொண்டு உருவாக்கப்படும். `record`, `sealed interface`, pattern matching, மற்றும் virtual threads (`Executors.newVirtualThreadPerTaskExecutor()`) ஆகிய Java 21 அம்சங்கள் பயன்படுத்தப்படும்.

## Alternatives

1. **Python (Pure Python CLI):** வேகமாக எழுதலாம் ஆனால் large-scale static typing மற்றும் enterprise JVM ecosystem-இல் packaging சிக்கல்கள் உள்ளன.
2. **Go / Rust:** சிறந்த single-binary output கிடைக்கும், ஆனால் பயனரின் உறுதிப்படுத்தப்பட்ட Java ecosystem மற்றும் Maven தேவைக்குப் பொருந்தாது.
3. **Gradle instead of Maven:** நெகிழ்வுத்தன்மை அதிகம், ஆனால் Maven-இன் convention-over-configuration மற்றும் உறுதிப்படுத்தப்பட்ட திட்ட முடிவு முன்னுரிமை பெறுகிறது.

## Advantages

- Java 21 LTS நீண்டகால ஆதரவு (LTS) மற்றும் Virtual Threads மூலம் subprocess I/O எளிமையாகிறது.
- `record` மற்றும் `sealed interface` மூலம் domain model-கள் சுருக்கமாகவும் பாதுகாப்பாகவும் இருக்கும்.
- Maven Central / standard `pom.xml` மூலம் எந்த IDE மற்றும் CI/CD-யிலும் எளிதாக build செய்யலாம்.

## Disadvantages

- Native binary (Go போல) நேரடியாகக் கிடைக்காது; JVM (Java 21+) தேவைப்படும் (எதிர்காலத்தில் `jpackage` அல்லது GraalVM மூலம் தீர்க்கலாம்).
- Maven XML verbosity.

## Consequences

- அனைத்து contributors-ம் Java 21 JDK மற்றும் Maven 3.9+ நிறுவியிருக்க வேண்டும்.
- Python SDK-ஐ நேரடியாக Java-வில் import செய்ய முடியாது; அதற்கென தனி IPC bridge (`ADR-011`) தேவைப்படும்.

## தொடர்புடைய ஆவணங்கள் (Related Documents)

- [கணினி கட்டிடக்கலை](../01-SYSTEM-ARCHITECTURE.md)
- [ADR-002](ADR-002-modular-adapter-architecture.md)
- [ADR-011](ADR-011-optional-python-sdk-bridge-ipc.md)
