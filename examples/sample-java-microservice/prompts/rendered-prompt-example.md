# FLOWPILOT TASK EXECUTION PROMPT (EXAMPLE OUTPUT)

## 1. Execution Identity
- **Run ID:** `run-20261213-001`
- **Task ID:** `TASK-EX-001`
- **Attempt:** `1` of `3`
- **Workspace Root:** `examples/sample-java-microservice`

## 2. Objective & Scope
Create the immutable `InventoryItem` Java 21 record with validation rules and unit tests.

### Scope
Only the `com.example.inventory.domain` package and its corresponding unit test.

## 3. Step-by-Step Instructions
1. Create `InventoryItem.java` as a Java 21 `record`.
2. Validate non-blank `sku` and non-negative `quantity`.
3. Write `InventoryItemTest.java` using JUnit 5.

## 4. Technical Requirements & Constraints
- Package: `com.example.inventory.domain`
- Java 21 `record` with compact constructor validation.
- Do not add external validation frameworks; use standard Java checks.

## 5. Expected Files & Verification Commands
### Expected Files
- `src/main/java/com/example/inventory/domain/InventoryItem.java`
- `src/test/java/com/example/inventory/domain/InventoryItemTest.java`

### Verification Commands
- `mvn -q test -Dtest=InventoryItemTest`
