# Upgrade Plan: TraceLab Backend (20261215161138)

- **Generated**: 2026-12-15 21:41 IST
- **HEAD Branch**: master
- **HEAD Commit ID**: N/A (not returned by repository status)

## Available Tools

**JDKs**
- JDK 21: not available (baseline will be skipped)
- JDK 25.0.3: `C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot\bin` (target runtime)

**Build Tools**
- Maven 3.9.15: `C:\Users\LENOVO\.maven\maven-3.9.15\bin` (installed during setup)
- Maven Wrapper: not present

## Guidelines

> Note: You can add any specific guidelines or constraints for the upgrade process here if needed, bullet points are preferred.

- Upgrade only Java runtime/build/container declarations needed to target Java 25; avoid unrelated changes.
- Auto-execute planning and implementation without pausing for plan approval.

## Options

- Working branch: appmod/java-upgrade-20261215161138 (not created; repository has no initial commit)
- Run tests before and after the upgrade: true

## Upgrade Goals

- Java runtime / compile target: 25

## Technology Stack

| Technology/Dependency | Current | Min Compatible Version | Why Incompatible |
| --------------------- | ------- | ---------------------- | ---------------- |
| Java | 21 (Maven `java.version`) | 25 | User requested Java 25. |
| Spring Boot parent | 3.5.7 | 3.5.7 | Current Spring Boot 3.5 line supports Java 25; no framework upgrade needed. |
| Maven | Not installed; no wrapper | 3.9.15 | Required to execute the project build; install for validation. |
| `spring-boot-maven-plugin` | Parent-managed | No change | Managed by Spring Boot parent and compatible with the target Java release. |

## Derived Upgrades

- Set Maven's `java.version` property to 25 so the Spring Boot parent configures Java 25 compilation.
- Install Maven 3.9.15 for reproducible local validation; no Maven wrapper exists to update.
- No Kotlin, Java container image, CI Java runtime declaration, or Java-specific Docker configuration was found. `docker-compose.yml` only declares PostgreSQL and does not run the backend.

## Impact Analysis

### Dependency Changes

| File | Dependency | Current | Action | Target | Reason |
|------|-----------|---------|--------|--------|--------|
| `tracelab-backend/pom.xml` | Java compiler/runtime property (`java.version`) | 21 | upgrade | 25 | The only explicit Java runtime/compile target in the workspace; requested target. |
| `tracelab-backend/pom.xml` | PostgreSQL JDBC (`postgresql.version`) | 42.7.8 (Spring Boot-managed) | upgrade | 42.7.12 | CVE scan identified two high-severity issues fixed in 42.7.12. |

### Source Code Changes

No source changes required. The three backend Java source files do not use removed JDK APIs, internal JDK packages, reflective access to `java.base`, or removed JDK modules.

### Configuration Changes

No application configuration changes required; scanned backend YAML contains no Java runtime declaration.

### CI/CD Changes

No CI/CD configuration files or backend Dockerfile/container image declarations are present. `docker-compose.yml` only provisions PostgreSQL and remains unchanged.

### Risks & Warnings

- **Baseline cannot run**: JDK 21 is not installed; available JDKs are 8, 25.0.3, and 26.0.1. **Mitigation**: Skip baseline as specified, then compile and test with JDK 25.
- **Maven is absent**: No global Maven or Maven wrapper is available. **Mitigation**: Install Maven 3.9.15 before project verification; if installation fails, stop without making project changes.
- **Runtime-only behavior**: No suspicious reflection or internal API usage was found, but the backend has no existing tests. **Mitigation**: Compile production and test sources and run the test suite under JDK 25.
- **Repository has no initial commit**: Branch preparation failed without changing the existing working tree, and version control cannot record changes until an initial commit exists. **Mitigation**: Preserve the working tree; explicitly report the uncommitted state.

## Upgrade Steps

- Step 1: Setup Environment
  - **Rationale**: JDK 25 is available, but a Maven executable is required for verification.
  - **Changes to Make**: Install Maven 3.9.15. Do not install another JDK.
  - **Verification**: Confirm Maven and JDK 25 are available; Maven 3.9.15 and the installed Java 25 runtime must be usable.

- Step 2: Setup Baseline
  - **Rationale**: Establish pre-upgrade compilation/test results when the current JDK is available.
  - **Changes to Make**: None.
  - **Verification**: Skip; JDK 21 is unavailable. Record baseline as skipped.

- Step 3: Set Java target to 25
  - **Rationale**: Align the Maven compiler/runtime declaration with the requested Java LTS.
  - **Changes to Make**: Update the Java property in `tracelab-backend/pom.xml` (Dependency Changes).
  - **Verification**: `mvn clean test-compile -q` using JDK 25.0.3; main and test code compile successfully.

- Step 4: CVE Validation & Fix
  - **Rationale**: Check direct dependency versions used by the upgraded project and resolve any reported fixable vulnerabilities.
  - **Changes to Make**: Scan versioned direct dependencies; upgrade `postgresql.version` from 42.7.8 to 42.7.12 to fix the two reported high-severity CVEs.
  - **Verification**: Scan resolved dependencies, run `mvn clean test-compile -q` under JDK 25 after any fixes, and rescan.

- Step 5: Final Validation
  - **Rationale**: Verify the requested Java target and ensure production/tests compile and tests pass on the target runtime.
  - **Changes to Make**: No additional planned changes; resolve any validation failures with minimal, upgrade-related fixes.
  - **Verification**: `mvn clean test-compile -q` and `mvn clean test -q` using JDK 25.0.3; expected 100% pass rate (baseline unavailable).
