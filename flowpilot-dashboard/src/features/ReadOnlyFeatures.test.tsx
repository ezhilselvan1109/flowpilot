import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { SessionProvider } from '../app/providers/SessionProvider';
import { SseProvider } from '../app/providers/SseProvider';
import { AppRoutes } from '../app/router';
import { ToastProvider } from '../components/feedback';

async function authenticateIntoApp(
  route: string,
  fetchMock: (url: string, init?: RequestInit) => Response | Promise<Response>,
) {
  const user = userEvent.setup();
  vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) =>
    Promise.resolve(fetchMock(String(input), init)),
  );

  render(
    <SessionProvider>
      <ToastProvider>
        <SseProvider>
          <MemoryRouter initialEntries={[route]}>
            <AppRoutes />
          </MemoryRouter>
        </SseProvider>
      </ToastProvider>
    </SessionProvider>,
  );

  await user.type(screen.getByLabelText(/Session Bearer Token/i), 'test-token-123');
  await user.click(screen.getByRole('button', { name: 'Connect Session' }));
  return user;
}

describe('Phase 4.4 Read-Only Features', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('computes overview KPIs strictly from live backend projects, executions, and approvals', async () => {
    await authenticateIntoApp('/overview', (url) => {
      if (url.endsWith('/projects')) {
        return new Response(
          JSON.stringify([
            {
              projectId: 'alpha',
              projectName: 'Alpha',
              version: '0.1.0',
              defaultWorkflow: 'workflows/hybrid.yaml',
              executionMode: 'HYBRID',
              preferredAdapter: 'mock',
              latestRunId: 'run-1',
              latestRunStatus: 'RUNNING',
              totalTasks: 10,
              completedTasks: 4,
              pendingTasks: 5,
              runningTasks: 1,
              failedTasks: 0,
              completionPercentage: 40,
            },
          ]),
          { status: 200 },
        );
      }
      if (url.includes('/executions')) {
        return new Response(
          JSON.stringify([
            {
              runId: 'run-1',
              projectId: 'alpha',
              workflowId: 'WF-HYBRID-001',
              executionMode: 'HYBRID',
              status: 'RUNNING',
              currentTaskId: 'TASK-005',
              leaseOwner: 'ui',
              leaseExpiresAt: null,
              startedAt: '2026-12-15T01:00:00Z',
              updatedAt: '2026-12-15T01:02:00Z',
              completedAt: null,
              totalTasks: 10,
              completedTasks: 4,
              failedTasks: 0,
              skippedTasks: 0,
              pausedOrWaitingTasks: 0,
            },
          ]),
          { status: 200 },
        );
      }
      return new Response(
        JSON.stringify({
          pendingApprovals: [
            {
              approvalId: 'run-1:TASK-006',
              executionId: 'run-1',
              projectId: 'alpha',
              taskId: 'TASK-006',
              taskTitle: 'Gate',
              phase: 'PHASE-01',
              executionMode: 'MANUAL',
              reason: 'Review',
              requestedAction: 'APPROVE_OR_REJECT_TASK',
              promptPreview: null,
              requestedAt: '2026-12-15T01:02:00Z',
            },
          ],
          history: [],
        }),
        { status: 200 },
      );
    });

    await waitFor(() => {
      expect(screen.getByText('Orchestration Overview')).toBeInTheDocument();
      expect(screen.getByText('4/10 (40%)')).toBeInTheDocument();
      expect(screen.getByText('Total Tasks')).toBeInTheDocument();
    });
  });

  it('loads tasks, workflows, and agents cleanly from backend routes', async () => {
    const user = await authenticateIntoApp('/tasks', (url) => {
      if (url.endsWith('/projects')) {
        return new Response(
          JSON.stringify([
            {
              projectId: 'alpha',
              projectName: 'Alpha',
              version: '0.1.0',
              defaultWorkflow: 'workflows/hybrid.yaml',
              executionMode: 'HYBRID',
              preferredAdapter: 'mock',
              latestRunId: null,
              latestRunStatus: null,
              totalTasks: 1,
              completedTasks: 0,
              pendingTasks: 1,
              runningTasks: 0,
              failedTasks: 0,
              completionPercentage: 0,
            },
          ]),
          { status: 200 },
        );
      }
      if (url.includes('/tasks')) {
        return new Response(
          JSON.stringify([
            {
              taskId: 'TASK-001',
              title: 'Bootstrap Domain',
              phase: 'PHASE-01',
              priority: 'HIGH',
              executionMode: 'AUTOMATIC',
              status: 'PENDING',
              dependencies: [],
              eligible: true,
              attemptCount: 0,
              maxRetries: 2,
              lastError: null,
              updatedAt: null,
            },
          ]),
          { status: 200 },
        );
      }
      if (url.includes('/workflows')) {
        return new Response(
          JSON.stringify({
            projectId: 'alpha',
            workflows: [
              {
                workflowId: 'WF-HYBRID-001',
                workflowName: 'Hybrid Workflow',
                relativePath: 'workflows/hybrid.yaml',
                version: '1.0',
                description: null,
                approvalMode: 'HYBRID',
                maxRetries: 2,
                defaultTaskTimeoutSeconds: 900,
              },
            ],
            baselineDag: {
              runId: null,
              topologicalOrder: ['TASK-001'],
              nextEligibleTaskId: 'TASK-001',
              nodes: [],
              edges: [],
              snapshotAt: '2026-12-15T01:00:00Z',
            },
          }),
          { status: 200 },
        );
      }
      if (url.includes('/agents')) {
        return new Response(
          JSON.stringify([
            {
              adapterId: 'mock',
              adapterType: 'MOCK',
              experimental: false,
              enabled: true,
              healthy: true,
              healthSummary: 'Mock ready',
              capabilities: {
                supportsStreaming: true,
                supportsCancellation: true,
                supportsSandbox: true,
                supportsSessionResume: false,
                maxPromptChars: 32000,
              },
              lastRunId: null,
              lastTaskId: null,
              lastAgentStatus: null,
              lastFinishedAt: null,
            },
          ]),
          { status: 200 },
        );
      }
      return new Response('[]', { status: 200 });
    });

    await waitFor(() => {
      expect(screen.getByText('Bootstrap Domain')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('link', { name: 'Workflows' }));
    await waitFor(() => {
      expect(screen.getByText('Hybrid Workflow')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('link', { name: 'Agents' }));
    await waitFor(() => {
      expect(screen.getByText('Mock ready')).toBeInTheDocument();
    });
  });
});
