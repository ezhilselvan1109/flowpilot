import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { SessionProvider } from '../../app/providers/SessionProvider';
import { SseProvider } from '../../app/providers/SseProvider';
import { AppRoutes } from '../../app/router';
import { ToastProvider } from '../../components/feedback';

describe('Phase 4.6 Operator Controls & Approvals', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('requires explicit confirmation before cancelling and keeps post-approval resume as a separate explicit step', async () => {
    const user = userEvent.setup();
    const calledUrls: string[] = [];

    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = String(input);
      calledUrls.push(`${init?.method ?? 'GET'} ${url}`);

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
      if (url.includes('/approvals/run-7%3ATASK-002/approve')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              approvalId: 'run-7:TASK-002',
              runId: 'run-7',
              taskId: 'TASK-002',
              decision: 'PRE_APPROVED',
              decidedBy: 'operator',
              comment: 'Looks good',
              decidedAt: '2026-12-15T01:05:00Z',
            }),
            { status: 200 },
          ),
        );
      }
      if (url.includes('/executions/run-7/resume')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              runId: 'run-7',
              action: 'RESUME',
              accepted: true,
              resultingStatus: 'RUNNING',
              message: 'Resumed run-7',
              executedAt: '2026-12-15T01:05:10Z',
            }),
            { status: 202 },
          ),
        );
      }
      if (url.includes('/executions/run-7/cancel')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              runId: 'run-7',
              action: 'CANCEL',
              accepted: true,
              resultingStatus: 'STOPPED',
              message: 'Stopped run-7',
              executedAt: '2026-12-15T01:06:00Z',
            }),
            { status: 200 },
          ),
        );
      }
      if (url.includes('/approvals')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              pendingApprovals: [
                {
                  approvalId: 'run-7:TASK-002',
                  executionId: 'run-7',
                  projectId: 'alpha',
                  taskId: 'TASK-002',
                  taskTitle: 'Manual Release Gate',
                  phase: 'PHASE-01',
                  executionMode: 'MANUAL',
                  reason: 'Explicit approval required',
                  requestedAction: 'APPROVE_OR_REJECT_TASK',
                  promptPreview: 'Execute TASK-002 safely.',
                  requestedAt: '2026-12-15T01:01:00Z',
                },
              ],
              history: [],
            }),
            { status: 200 },
          ),
        );
      }
      if (url.endsWith('/executions/run-7/dag')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              runId: 'run-7',
              topologicalOrder: ['TASK-002'],
              nextEligibleTaskId: 'TASK-002',
              nodes: [],
              edges: [],
              snapshotAt: '2026-12-15T01:01:00Z',
            }),
            { status: 200 },
          ),
        );
      }
      if (url.includes('/logs')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({ executionId: 'run-7', entries: [], nextSequence: 0 }),
            { status: 200 },
          ),
        );
      }
      if (url.endsWith('/executions/run-7')) {
        return Promise.resolve(
          new Response(
            JSON.stringify({
              run: {
                runId: 'run-7',
                projectId: 'alpha',
                workflowId: 'WF-HYBRID-001',
                executionMode: 'HYBRID',
                status: 'RUNNING',
                currentTaskId: 'TASK-002',
                leaseOwner: 'operator',
                leaseExpiresAt: null,
                startedAt: '2026-12-15T01:00:00Z',
                updatedAt: '2026-12-15T01:05:10Z',
                completedAt: null,
                totalTasks: 2,
                completedTasks: 1,
                failedTasks: 0,
                skippedTasks: 0,
                pausedOrWaitingTasks: 0,
              },
              tasks: [],
              verificationReports: [],
              approvals: [],
              auditEvents: [],
              totalTokens: 0,
              snapshotAt: '2026-12-15T01:05:10Z',
            }),
            { status: 200 },
          ),
        );
      }
      return Promise.resolve(
        new Response(
          JSON.stringify([
            {
              runId: 'run-7',
              projectId: 'alpha',
              workflowId: 'WF-HYBRID-001',
              executionMode: 'HYBRID',
              status: 'RUNNING',
              currentTaskId: 'TASK-002',
              leaseOwner: 'operator',
              leaseExpiresAt: null,
              startedAt: '2026-12-15T01:00:00Z',
              updatedAt: '2026-12-15T01:05:10Z',
              completedAt: null,
              totalTasks: 2,
              completedTasks: 1,
              failedTasks: 0,
              skippedTasks: 0,
              pausedOrWaitingTasks: 0,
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
            <MemoryRouter initialEntries={['/approvals']}>
              <AppRoutes />
            </MemoryRouter>
          </SseProvider>
        </ToastProvider>
      </SessionProvider>,
    );

    await user.type(screen.getByLabelText(/Session Bearer Token/i), 'ctrl-token-123');
    await user.click(screen.getByRole('button', { name: 'Connect Session' }));

    await waitFor(() => {
      expect(screen.getByText('Execute TASK-002 safely.')).toBeInTheDocument();
    });

    await user.type(screen.getByLabelText(/Comment/i), 'Looks good');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    await waitFor(() => {
      expect(screen.getByText(/Approval Recorded — Explicit Resume Available/i)).toBeInTheDocument();
    });

    // Strict HITL contract: /resume MUST NOT have been called automatically upon /approve!
    expect(calledUrls.some((u) => u.includes('/resume'))).toBe(false);

    // Operator explicitly clicks Resume Execution -> Confirm Resume
    await user.click(screen.getByRole('button', { name: 'Resume Execution' }));
    await user.click(screen.getByRole('button', { name: 'Confirm Resume' }));

    await waitFor(() => {
      expect(calledUrls.some((u) => u.includes('/executions/run-7/resume'))).toBe(true);
    });

    // Clicking Cancel opens ConfirmationDialog first; closing does not cancel until confirmed
    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Cancel' })).toBeInTheDocument();
    });
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.getByRole('dialog', { name: 'Stop / Cancel Execution?' })).toBeInTheDocument();
    expect(calledUrls.some((u) => u.includes('/cancel'))).toBe(false);

    await user.click(screen.getByRole('button', { name: 'Cancel Run' }));
    await waitFor(() => {
      expect(calledUrls.some((u) => u.includes('/executions/run-7/cancel'))).toBe(true);
    });
  });
});
