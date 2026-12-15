import { expect, test } from '@playwright/test';
import { spawn, execFileSync, type ChildProcess } from 'node:child_process';
import * as fs from 'node:fs';
import * as net from 'node:net';
import * as os from 'node:os';
import * as path from 'node:path';

const REPO_ROOT = path.resolve(process.cwd(), '..');
const JAVA_EXE = 'C:\\Program Files\\Java\\jdk-21.0.7\\bin\\java.exe';
const CLI_JAR = path.join(REPO_ROOT, 'flowpilot-cli', 'target', 'flowpilot-cli-0.1.0-SNAPSHOT.jar');
const SERVER_JAR = path.join(REPO_ROOT, 'flowpilot-server', 'target', 'flowpilot-server-0.1.0-SNAPSHOT.jar');
const CONTROL_TOKEN = 'e2e-ctrl-token-9876543210';

function getFreePort(): Promise<number> {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.listen(0, '127.0.0.1', () => {
      const addr = srv.address();
      if (addr && typeof addr === 'object') {
        const port = addr.port;
        srv.close(() => resolve(port));
      } else {
        reject(new Error('Could not bind free port'));
      }
    });
    srv.on('error', reject);
  });
}

function initWorkspace(wsDir: string, id: string, name: string): void {
  execFileSync(JAVA_EXE, [
    '-jar',
    CLI_JAR,
    'init',
    '--workspace',
    wsDir,
    '--project-id',
    id,
    '--project-name',
    name,
    '--mode',
    'HYBRID',
  ]);

  fs.mkdirSync(path.join(wsDir, '.flowpilot', 'rules'), { recursive: true });
  fs.writeFileSync(
    path.join(wsDir, '.flowpilot', 'rules', 'coding-standards.md'),
    '# Rules\nKeep code clean.\n',
    'utf8',
  );
  fs.writeFileSync(
    path.join(wsDir, '.flowpilot', 'rules', 'verification-rules.md'),
    '# Verification\nVerify commands.\n',
    'utf8',
  );
  fs.writeFileSync(
    path.join(wsDir, '.flowpilot', 'rules', 'security-policy.md'),
    '# Security\nMask secrets.\n',
    'utf8',
  );

  fs.mkdirSync(path.join(wsDir, '.flowpilot', 'templates'), { recursive: true });
  fs.copyFileSync(
    path.join(REPO_ROOT, '.flowpilot', 'templates', 'prompt-template.md'),
    path.join(wsDir, '.flowpilot', 'templates', 'prompt-template.md'),
  );

  fs.mkdirSync(path.join(wsDir, 'workflows'), { recursive: true });
  fs.copyFileSync(
    path.join(REPO_ROOT, 'workflows', 'hybrid.yaml'),
    path.join(wsDir, 'workflows', 'hybrid.yaml'),
  );

  fs.mkdirSync(path.join(wsDir, 'tasks', 'phase-01'), { recursive: true });
  fs.writeFileSync(
    path.join(wsDir, 'tasks', 'phase-01', 'TASK-001.md'),
    `---
id: TASK-001
title: Bootstrap Workspace Check
phase: PHASE-01
priority: HIGH
status: PENDING
dependencies: []
execution_mode: AUTOMATIC
max_retries: 1
timeout_seconds: 60
---

# Objective
Verify base workspace configuration cleanly.

# Expected Files
- \`.flowpilot/project.yaml\`

# Acceptance Criteria
- Project config exists

# Verification Commands
- \`java -version\`
`,
    'utf8',
  );

  fs.writeFileSync(
    path.join(wsDir, 'tasks', 'phase-01', 'TASK-002.md'),
    `---
id: TASK-002
title: Manual Operator Gate
phase: PHASE-01
priority: CRITICAL
status: PENDING
dependencies:
  - TASK-001
execution_mode: MANUAL
max_retries: 1
timeout_seconds: 60
---

# Objective
Await explicit approval and separate resume.

# Expected Files
- \`.flowpilot/project.yaml\`

# Acceptance Criteria
- Approved and resumed explicitly

# Verification Commands
- \`java -version\`
`,
    'utf8',
  );
}

test.describe('FLOWPILOT Dashboard End-to-End with Real Java Backend', () => {
  let tempRoot: string;
  let serverProc: ChildProcess | null = null;
  let apiBaseUrl: string;

  test.beforeAll(async () => {
    tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'fp-e2e-'));
    const alphaWs = path.join(tempRoot, 'alpha-ws');
    const betaWs = path.join(tempRoot, 'beta-ws');
    initWorkspace(alphaWs, 'alpha', 'Alpha Project');
    initWorkspace(betaWs, 'beta', 'Beta Project');

    const port = await getFreePort();
    apiBaseUrl = `http://127.0.0.1:${port}/api/v1`;
    const serverYaml = path.join(tempRoot, 'server.yaml');
    fs.writeFileSync(
      serverYaml,
      `server:
  host: 127.0.0.1
  port: ${port}
  bearer_token: "${CONTROL_TOKEN}"
  allowed_origins:
    - http://127.0.0.1:4173
    - http://localhost:4173
    - http://127.0.0.1:5173
    - http://localhost:5173
projects:
  - id: alpha
    workspace: alpha-ws
  - id: beta
    workspace: beta-ws
`,
      'utf8',
    );

    serverProc = spawn(JAVA_EXE, ['-jar', SERVER_JAR, '--config', serverYaml], {
      cwd: REPO_ROOT,
      stdio: 'pipe',
    });

    for (let i = 0; i < 40; i += 1) {
      try {
        const res = await fetch(`${apiBaseUrl}/projects`, {
          headers: { Authorization: `Bearer ${CONTROL_TOKEN}` },
        });
        if (res.ok) break;
      } catch {
        // Server still booting
      }
      await new Promise((r) => setTimeout(r, 250));
    }
  });

  test.afterAll(() => {
    if (serverProc && !serverProc.killed) {
      serverProc.kill();
    }
    if (tempRoot && fs.existsSync(tempRoot)) {
      fs.rmSync(tempRoot, { recursive: true, force: true });
    }
  });

  test('authenticates, monitors SSE execution DAG/logs, completes HITL approve + explicit resume, toggles themes & mobile layout', async ({
    page,
  }) => {
    const pageErrors: string[] = [];
    page.on('pageerror', (err) => pageErrors.push(err.message));

    await page.goto('/settings');

    // Invalid token triggers clean 401 feedback
    await page.getByLabel('Backend Base URL').fill(apiBaseUrl);
    await page.getByLabel(/Bearer Token/i).fill('wrong-token');
    await page.getByRole('button', { name: 'Connect Session' }).click();
    await expect(page.getByText(/Authentication failed|Connection failed/i)).toBeVisible();

    // Valid token authenticates without touching localStorage/sessionStorage
    await page.getByLabel(/Bearer Token/i).fill(CONTROL_TOKEN);
    await page.getByRole('button', { name: 'Connect Session' }).click();
    await expect(page.getByText(/Session Authenticated \(connected\)/i)).toBeVisible();

    const storedLocal = await page.evaluate(() => JSON.stringify(window.localStorage));
    const storedSession = await page.evaluate(() => JSON.stringify(window.sessionStorage));
    expect(storedLocal).not.toContain(CONTROL_TOKEN);
    expect(storedSession).not.toContain(CONTROL_TOKEN);

    // Overview displays real project metrics
    await page.getByRole('link', { name: 'Overview' }).click();
    await expect(page.getByText('Alpha Project', { exact: true })).toBeVisible();
    await expect(page.getByText('Beta Project', { exact: true })).toBeVisible();

    // Projects settings update persists through PUT /settings
    await page.getByRole('link', { name: 'Projects' }).click();
    await expect(page.getByText('Immutable Workspace Paths (relative):')).toBeVisible();
    await page.getByLabel('Max Retries').fill('3');
    await page.getByRole('button', { name: 'Save Settings' }).click();
    await expect(page.getByText('Project settings updated')).toBeVisible();

    // Switch project & browse Tasks, Workflows, Agents
    await page.getByLabel('Active project selector').selectOption('beta');
    await page.getByRole('link', { name: 'Tasks' }).click();
    await expect(page.getByText('Bootstrap Workspace Check', { exact: true })).toBeVisible();
    await page.getByRole('link', { name: 'Workflows' }).click();
    await expect(page.getByText(/workflows\/hybrid\.yaml/i).first()).toBeVisible();
    await page.getByRole('link', { name: 'Agents' }).click();
    await expect(page.getByText('mock', { exact: true })).toBeVisible({ timeout: 15_000 });

    // Switch back to alpha and execute HYBRID workflow via real backend
    await page.getByLabel('Active project selector').selectOption('alpha');
    await page.getByRole('link', { name: 'Executions' }).click();
    await page.getByRole('button', { name: 'Start Execution' }).first().click();
    await expect(page.getByLabel('Agent Adapter (optional override)')).toBeVisible();
    await page.getByLabel('Execution Mode').selectOption('HYBRID');
    await page.getByLabel('Agent Adapter (optional override)').selectOption('mock');
    await page.getByRole('button', { name: 'Launch Workflow' }).click();

    // Run stops at MANUAL gate TASK-002 (PAUSED_FOR_INTERVENTION)
    await expect(
      page.locator('span', { hasText: /^PAUSED_FOR_INTERVENTION$/ }).first(),
    ).toBeVisible({ timeout: 20_000 });
    await expect(page.getByLabel('Task dependency graph')).toBeVisible();
    await page.getByRole('tab', { name: /Logs & SSE/i }).click();
    await expect(page.getByRole('log')).toBeVisible();

    // Approvals: review prompt preview, approve WITHOUT auto-resume, then explicitly resume
    await page.getByRole('link', { name: 'Approvals' }).click();
    await expect(page.getByText('Manual Operator Gate', { exact: true })).toBeVisible();
    await expect(page.getByText('Redacted Rendered Prompt Preview')).toBeVisible();
    await page.getByLabel(/Comment/i).fill('Verified E2E gate');
    await page.getByRole('button', { name: 'Approve' }).click();
    await expect(page.getByText(/Approval Recorded — Explicit Resume Available/i)).toBeVisible();

    await page.getByRole('button', { name: 'Resume Execution' }).click();
    await page.getByRole('button', { name: 'Confirm Resume' }).click();

    // After explicit resume, run completes COMPLETED
    await expect(page.locator('span', { hasText: /^COMPLETED$/ }).first()).toBeVisible({
      timeout: 20_000,
    });

    // Light/dark theme switcher
    await page.getByRole('button', { name: /Switch to dark theme/i }).click();
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');

    // Responsive mobile viewport drawer
    await page.setViewportSize({ width: 390, height: 844 });
    await page.getByRole('button', { name: 'Open navigation menu' }).click();
    await page.getByRole('button', { name: 'Close navigation menu' }).click();

    // Clean sign out clears session token (open mobile drawer to reach Settings)
    await page.getByRole('button', { name: 'Open navigation menu' }).click();
    await page.getByRole('link', { name: 'Settings' }).click();
    await expect(page.getByText('Backend Connection & Session Auth')).toBeVisible();
    await page.getByRole('button', { name: 'Clear Session Token' }).click();
    await expect(page.locator('span:visible', { hasText: /^Unauthenticated$/ })).toBeVisible();

    expect(pageErrors).toEqual([]);
  });
});
