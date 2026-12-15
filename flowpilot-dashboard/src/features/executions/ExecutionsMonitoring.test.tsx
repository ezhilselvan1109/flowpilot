import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { SessionProvider } from '../../app/providers/SessionProvider';
import { SseProvider } from '../../app/providers/SseProvider';
import { AppRoutes } from '../../app/router';
import { ToastProvider } from '../../components/feedback';

describe('Executions monitoring and TaskDagViewer', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('renders executions, SVG DAG + fallback table toggle, logs, and timeline cleanly', async () => {
    const user = userEvent.setup();

    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = String(input);
      if (url.endsWith('/projects')) {
        return Promise.resolve(
          new Response(
            JSON.stringify([{ projectId: 'alpha', projectName: 'Alpha' }]),
            { status: 200 },
          ),
        );
      }
      if (url.includes('/events')) {
        return Promise.resolve(
          new Response(new ReadableStream({ start() {} }), {
            status: 200,
            headers: { 'Content-Type': 'text/event-stream' },
          }),
        );
      }
      if (url.endsWith('/executions/run-9/dag')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              runId: 'run-9',
              topologicalOrder: ['TASK-001', 'TASK-002'],
              nextEligibleTaskId: 'TASK-002',
              nodes: [
                {
                  taskId: 'TASK-001',
                  title: 'Bootstrap',
                  phase: 'PHASE-01',
                  priority: 'HIGH',
                  executionMode: 'AUTOMATIC',
                  status: 'COMPLETED',
                  eligible: false,
                  attemptCount: 1,
                  maxRetries: 2,
                  lastError: null,
                  dependencies: [],
                  dependents: ['TASK-002'],
                },
                {
                  taskId: 'TASK-002',
                  title: 'Manual Gate',
                  phase: 'PHASE-01',
                  priority: 'CRITICAL',
                  executionMode: 'MANUAL',
                  status: 'WAITING_FOR_APPROVAL',
                  eligible: true,
                  attemptCount: 0,
                  maxRetries: 1,
                  lastError: null,
                  dependencies: ['TASK-001'],
                  dependents: [],
                },
              ],
              edges: [{ fromTaskId: 'TASK-001', toTaskId: 'TASK-002' }],
              snapshotAt: '2026-12-15T01:00:00Z',
            }),
            { status: 200 },
          ),
        );
      }
      if (url.endsWith('/executions/run-9/logs?afterSequence=0&limit=200')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              executionId: 'run-9',
              entries: [
                {
                  sequence: 1,
                  source: 'AUDIT_EVENT',
                  level: 'INFO',
                  taskId: 'TASK-001',
                  eventType: 'TASK_COMPLETED',
                  message: 'Verified output',
                  timestamp: '2026-12-15T01:00:05Z',
                },
              ],
              nextSequence: 1,
            }),
            { status: 200 },
          ),
        );
      }
      if (url.endsWith('/executions/run-9')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              run: {
                runId: 'run-9',
                projectId: 'alpha',
                workflowId: 'WF-HYBRID-001',
                executionMode: 'HYBRID',
                status: 'WAITING_FOR_APPROVAL',
                currentTaskId: 'TASK-002',
                leaseOwner: null,
                leaseExpiresAt: null,
                startedAt: '2026-12-15T01:00:00Z',
                updatedAt: '2026-12-15T01:01:00Z',
                completedAt: null,
                totalTasks: 2,
                completedTasks: 1,
                failedTasks: 0,
                skippedTasks: 0,
                pausedOrWaitingTasks: 1,
              },
              tasks: [
                {
                  taskId: 'TASK-001',
                  phase: 'PHASE-01',
                  status: 'COMPLETED',
                  attemptCount: 1,
                  maxRetries: 2,
                  lastError: null,
                  updatedAt: '2026-12-15T01:00:30Z',
                  attempts: [],
                },
              ],
              verificationReports: [],
              approvals: [],
              auditEvents: [],
              totalTokens: 150,
              snapshotAt: '2026-12-15T01:01:00Z',
            }),
            { status: 200 },
          ),
        );
      }
      return Promise.resolve(
        new Response(
          JSON.stringify([
            {
              runId: 'run-9',
              projectId: 'alpha',
              workflowId: 'WF-HYBRID-001',
              executionMode: 'HYBRID',
              status: 'WAITING_FOR_APPROVAL',
              currentTaskId: 'TASK-002',
              leaseOwner: null,
              leaseExpiresAt: null,
              startedAt: '2026-12-15T01:00:00Z',
              updatedAt: '2026-12-15T01:01:00Z',
              completedAt: null,
              totalTasks: 2,
              completedTasks: 1,
              failedTasks: 0,
              skippedTasks: 0,
              pausedOrWaitingTasks: 1,
            },
          ]),
          { status: 200 },
        ),
      );
    });

    render(
      <SessionProvider>
        <ToastProvider>
          <SseProvider>
            <MemoryRouter initialEntries={['/executions']}>
              <AppRoutes />
            </MemoryRouter>
          </SseProvider>
        </ToastProvider>
      </SessionProvider>,
    );

    await user.type(screen.getByLabelText(/Session Bearer Token/i), 'exec-token-123');
    await user.click(screen.getByRole('button', { name: 'Connect Session' }));

    await waitFor(() => {
      expect(screen.getByLabelText('Task dependency graph')).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: 'Table View' }));
    expect(screen.getByText('Blocked/Done')).toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: /Logs & SSE/i }));
    expect(screen.getByText(/Verified output/i)).toBeInTheDocument();
  });
});
