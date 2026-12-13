---
id: TASK-EX-001
title: Initialize Inventory Domain Model
phase: PHASE-01
priority: HIGH
status: PENDING
dependencies: []
execution_mode: AUTOMATIC
max_retries: 2
---

# Objective
Create the immutable `InventoryItem` Java 21 record with validation rules and unit tests.

# Scope
Only the `com.example.inventory.domain` package and its corresponding unit test.

# Instructions
1. Create `InventoryItem.java` as a Java 21 `record`.
2. Validate non-blank `sku` and non-negative `quantity`.
3. Write `InventoryItemTest.java` using JUnit 5.

# Technical Requirements
- Package: `com.example.inventory.domain`
- Java 21 `record` with compact constructor validation.

# Constraints
- Do not add external validation frameworks; use standard Java checks.

# Expected Files
- `src/main/java/com/example/inventory/domain/InventoryItem.java`
- `src/test/java/com/example/inventory/domain/InventoryItemTest.java`

# Acceptance Criteria
- Valid `InventoryItem` instantiates cleanly.
- Blank SKU or negative quantity throws `IllegalArgumentException`.

# Verification Commands
- `mvn -q test -Dtest=InventoryItemTest`

# Failure Conditions
- Compilation error or failing JUnit 5 assertion.

# Completion Requirements
- Independent execution of `mvn -q test -Dtest=InventoryItemTest` exits with `0`.

# Next Task
- `TASK-EX-002`
