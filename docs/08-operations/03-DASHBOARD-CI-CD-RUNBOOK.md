# Dashboard CI/CD Integration Runbook

**Document ID:** DOC-803
- **Version:** 1.0.0
- **Workflow File:** [dashboard-ci.yml](../../.github/workflows/dashboard-ci.yml)
- **Existing Backend Workflow:** [ci.yml](../../.github/workflows/ci.yml)
- **Frontend Workspace:** `flowpilot-dashboard/` ([package.json](../../flowpilot-dashboard/package.json))
- **Related Runbooks:** [DOC-802 — Dashboard Server Runbook](./02-DASHBOARD-SERVER-RUNBOOK.md), [DOC-903 — Dashboard Frontend Runbook](../09-release/DASHBOARD-FRONTEND-RUNBOOK.md)

---

## 1. CI Workflow Overview

FLOWPILOT separates core backend CI from Web Dashboard CI so the existing 7-module Maven pipeline and release automation remain intact:

- **`ci.yml`** validates the core 7 Java modules (`mvn --batch-mode --no-transfer-progress clean verify`) and shaded CLI wrappers on pushes and pull requests to `dev` and `main`.
- **`dashboard-ci.yml`** validates the React + TypeScript + Vite dashboard, the optional Java 21 `flowpilot-server` Maven profile (`-Pdashboard`), and real-backend Playwright E2E integration across three sequential stages:
  1. **`frontend-validation`** (`ubuntu-latest`, Node.js 22 LTS): clean `npm ci`, ESLint, `tsc` (app & node), Vitest unit suite, Vite production build, and `dist/` upload.
  2. **`backend-build`** (`ubuntu-latest`, Java 21 Temurin): `mvn -B -ntp -Pdashboard clean package`, automated Surefire XML verification confirming all `7` OS-symlink security tests execute with zero skips on Ubuntu Linux, verification of shaded `flowpilot-cli` and `flowpilot-server` JARs, Surefire report upload, and JAR artifact upload.
  3. **`playwright-e2e`** (`needs: [frontend-validation, backend-build]`, `ubuntu-latest`, Java 21 + Node.js 22 LTS + Chromium): reuses verified backend JARs, runs `npm ci`, builds Vite preview bundle, installs Playwright Chromium + OS deps, boots real `flowpilot-server` against isolated temporary workspaces, runs Playwright E2E, and uploads diagnostic artifacts (`if: always()`).

---

## 2. Trigger Conditions, Permissions, and Concurrency

- **Push:** Runs on pushes to `ui`.
- **Pull Requests:** Runs on pull requests targeting `dev` or `main`.
- **Manual Execution:** Supports `workflow_dispatch`.
- **Permissions:** Minimum token scope `permissions: contents: read`.
- **Concurrency:** `group: ${{ github.workflow }}-${{ github.ref }}` with `cancel-in-progress: true` to cancel superseded runs on the same branch/PR ref.
- **Supply Chain Pinning:** Every third-party action (`actions/checkout`, `actions/cache`, `actions/setup-java`, `actions/setup-node`, `actions/upload-artifact`, `actions/download-artifact`) is pinned to a full 40-character commit SHA.

---

## 3. Toolchain Versions

| Tool | CI Version / Configuration | Notes |
| :--- | :--- | :--- |
| Runner OS | `ubuntu-latest` | Single clean Ubuntu pipeline first per Phase 4.8 matrix policy |
| Java | `21` (Eclipse Temurin) | Enforced by root `pom.xml` (`[21,)`) |
| Maven | Runner Maven (`>= 3.9.0`) | Built via `-B -ntp -Pdashboard clean package` with `~/.m2/repository` cache |
| Node.js | `22` LTS | `cache: "npm"` bound to `flowpilot-dashboard/package-lock.json` |
| Browser | Chromium (Playwright-managed) | Installed via `npx playwright install --with-deps chromium` |

---

## 4. Exact Validation Commands

### Backend Build (`-Pdashboard` profile, repository root)

```bash
mvn -B -ntp -Pdashboard clean package
```

Verified executable shaded artifacts (excluding `original-*.jar`, `-sources.jar`, `-javadoc.jar`):

- `flowpilot-cli/target/flowpilot-cli-0.1.0-SNAPSHOT.jar`
- `flowpilot-server/target/flowpilot-server-0.1.0-SNAPSHOT.jar`

### Frontend Validation (`flowpilot-dashboard/`)

```bash
npm ci
npm run lint
npm run typecheck
npx tsc --noEmit -p tsconfig.node.json
npm test
npm run build
```

### Playwright E2E (`flowpilot-dashboard/`)

```bash
npx playwright install --with-deps chromium
npm run test:e2e
```

Playwright configuration ([playwright.config.ts](../../flowpilot-dashboard/playwright.config.ts)) uses `npm run preview -- --host 127.0.0.1 --port 4173 --strictPort`, captures `screenshot: 'only-on-failure'` and `trace: 'retain-on-failure'`, and outputs HTML reports (`playwright-report/`).

---

## 5. E2E Portability, Readiness Checks, and Environment Variables

The E2E harness ([dashboard.spec.ts](../../flowpilot-dashboard/e2e/dashboard.spec.ts)) resolves runtime dependencies portably without hardcoded developer paths or committed credentials:

| Variable | Purpose | Default / Behavior |
| :--- | :--- | :--- |
| `JAVA_HOME` | Preferred JDK 21 root for `java` / `java.exe` resolution | Checks `$JAVA_HOME/bin/java(.exe)` first, then `java(.exe)` on `PATH`; throws explicit error if unavailable |
| `FLOWPILOT_E2E_TOKEN` | Optional override for test bearer token | Generates ephemeral 24-byte random hex token via `crypto.randomBytes(24)` in memory when unset; redacted (`[REDACTED]`) before writing failure logs |
| `CI` | Controls Playwright reporter mode | Selects `['github']` + HTML report in CI, `['list']` + HTML report locally |

Lifecycle guarantees in `dashboard.spec.ts`:
- Initializes isolated temporary workspaces (`alpha-ws`, `beta-ws`) inside `os.tmpdir()` with `cwd: wsDir` so CLI runs never write runtime logs into the repository tree.
- Polls `GET /api/v1/projects` with Bearer authentication up to 80 attempts (20 seconds max), failing immediately with redacted backend stdout/stderr if `flowpilot-server` exits prematurely or times out.
- Terminates `flowpilot-server` cleanly in `afterAll` (`SIGTERM` + bounded 2s `SIGKILL` fallback) and deletes only its temporary directory.

---

## 6. Uploaded CI Artifacts (`retention-days: 7`)

| Artifact Name | Job | Contents | Upload Condition |
| :--- | :--- | :--- | :--- |
| `flowpilot-dashboard-dist` | `frontend-validation` | Built Vite bundle (`flowpilot-dashboard/dist/**`) | `always()` |
| `flowpilot-dashboard-surefire-reports` | `backend-build` | Maven Surefire test reports (`**/target/surefire-reports/**`) | `always()` |
| `flowpilot-dashboard-backend-jars` | `backend-build` | Shaded `flowpilot-cli-*.jar` and `flowpilot-server-*.jar` | `success()` |
| `flowpilot-dashboard-e2e-diagnostics` | `playwright-e2e` | `flowpilot-dashboard/playwright-report/**`, `flowpilot-dashboard/test-results/**` (screenshots, traces, redacted `backend-server.log`) | `always()` |

No bearer tokens, production SQLite databases, `.flowpilot/` live user logs, or secrets are uploaded.

---

## 7. Local Reproduction Instructions

1. Ensure Java 21 LTS (`JAVA_HOME` / `PATH`), Maven 3.9+, and Node.js 22 LTS are available.
2. Build both shaded JARs from repository root:
   ```powershell
   mvn -B -ntp -Pdashboard clean package
   ```
3. Run all frontend checks and Playwright E2E from `flowpilot-dashboard/`:
   ```powershell
   npm ci
   npm run lint
   npm run typecheck
   npx tsc --noEmit -p tsconfig.node.json
   npm test
   npm run build
   npx playwright install chromium
   npm run test:e2e
   ```

---

## 8. Manual Execution on GitHub Actions

1. Open the repository on GitHub and go to **Actions -> FLOWPILOT Dashboard CI**.
2. Click **Run workflow**, select branch `ui` (or another target branch carrying the workflow), and confirm **Run workflow**.
3. Inspect the three job summaries (`frontend-validation`, `backend-build`, `playwright-e2e`) and download `flowpilot-dashboard-e2e-diagnostics` if any Playwright step fails.

---

## 9. Failure Troubleshooting

| Symptom | Likely Cause | Resolution |
| :--- | :--- | :--- |
| `Unable to locate Java 21 executable` | `JAVA_HOME` unset/invalid and `java` missing from `PATH` | Set `JAVA_HOME` to a valid JDK 21 installation or ensure `actions/setup-java` precedes E2E |
| `Missing shaded JAR ... Run mvn -B -ntp -Pdashboard clean package` | `backend-build` JAR artifact missing or local Maven build not run | Verify `actions/download-artifact` output paths in CI or rebuild locally with `-Pdashboard clean package` |
| `flowpilot-server exited prematurely` or readiness timeout | Invalid `server.yaml` or port/startup error | Download `flowpilot-dashboard-e2e-diagnostics` and inspect `test-results/backend-server.log` |
| Playwright browser launch failure on Linux | Missing Chromium OS shared libraries | Ensure `npx playwright install --with-deps chromium` runs with sufficient disk/network access |
| `git diff --check` reports trailing whitespace or CRLF/LF issues | Formatting drift in edited files | Normalize line endings and trailing whitespace cleanly before committing |
