import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { Pause, Play, RefreshCw, RotateCw, Square } from 'lucide-react';
import { useSession } from '../../app/providers/SessionProvider';
import { useSseEvents } from '../../app/providers/SseProvider';
import {
  Badge,
  Breadcrumb,
  Button,
  Card,
  DataTable,
  StatCard,
  StatusBadge,
  Tabs,
} from '../../components/common';
import {
  AuthGate,
  ConfirmationDialog,
  EmptyState,
  ErrorState,
  LoadingState,
  Modal,
  useToast,
} from '../../components/feedback';
import { Checkbox, Input, Select } from '../../components/forms';
import { LogViewer, TaskDagViewer, Timeline, type LogLineItem } from '../../components/charts';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError, agentsApi, executionsApi, workflowsApi } from '../../services/api';
import type {
  AgentAdapterStatus,
  ExecutionLogsPage,
  ExecutionMode,
  RunDetail,
  RunSummary,
  TaskDag,
  WorkflowSummary,
} from '../../types/api';

const TERMINAL_RUN_STATUSES = new Set(['COMPLETED', 'STOPPED']);
const RESUMABLE_RUN_STATUSES = new Set([
  'PAUSED',
  'PAUSED_FOR_INTERVENTION',
  'WAITING_FOR_APPROVAL',
  'FAILED',
]);

function formatDuration(startedAt: string, completedAt: string | null): string {
  const start = Date.parse(startedAt);
  if (Number.isNaN(start)) return '-';
  const end = completedAt ? Date.parse(completedAt) : Date.now();
  const secs = Math.max(0, Math.round((end - start) / 1000));
  if (secs < 60) return `${secs}s`;
  const mins = Math.floor(secs / 60);
  const rem = secs % 60;
  return `${mins}m ${rem}s`;
}

export const ExecutionsPage: React.FC = () => {
  const { executionId: routeRunId } = useParams<{ executionId?: string }>();
  const [searchParams, setSearchParams] = useSearchParams();
  const navigate = useNavigate();
  const { selectedProjectId, operatorName } = useSession();
  const { events: sseEvents, lastHeartbeatAt } = useSseEvents();
  const { client, isAuthenticated } = useDashboardApi();
  const { addToast } = useToast();

  const [runs, setRuns] = useState<RunSummary[]>([]);
  const [statusFilter, setStatusFilter] = useState('');
  const [detail, setDetail] = useState<RunDetail | null>(null);
  const [dag, setDag] = useState<TaskDag | null>(null);
  const [logsPage, setLogsPage] = useState<ExecutionLogsPage | null>(null);
  const [activeTab, setActiveTab] = useState('dag');
  const [loading, setLoading] = useState(false);
  const [controlBusy, setControlBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Start execution modal state
  const [startModalOpen, setStartModalOpen] = useState(false);
  const [workflows, setWorkflows] = useState<WorkflowSummary[]>([]);
  const [adapters, setAdapters] = useState<AgentAdapterStatus[]>([]);
  const [startWorkflowPath, setStartWorkflowPath] = useState('workflows/hybrid.yaml');
  const [startMode, setStartMode] = useState<ExecutionMode>('HYBRID');
  const [startAdapter, setStartAdapter] = useState('');
  const [startFromTask, setStartFromTask] = useState('');
  const [startOwner, setStartOwner] = useState(operatorName);

  // Cancel confirmation & explicit resume modal state
  const [cancelConfirmOpen, setCancelConfirmOpen] = useState(false);
  const [resumeModalOpen, setResumeModalOpen] = useState(false);
  const [resumeOwner, setResumeOwner] = useState(operatorName);
  const [forceClaim, setForceClaim] = useState(false);
  const [resetRetries, setResetRetries] = useState(false);
  const [remediationNote, setRemediationNote] = useState('');

  const selectedRunId = routeRunId || runs[0]?.runId || '';

  // Support deep link from Workflows page: /executions?startWorkflow=...
  useEffect(() => {
    const requestedWf = searchParams.get('startWorkflow');
    if (requestedWf && isAuthenticated) {
      setStartWorkflowPath(requestedWf);
      setStartModalOpen(true);
      setSearchParams({}, { replace: true });
    }
  }, [isAuthenticated, searchParams, setSearchParams]);

  const loadRuns = useCallback(async () => {
    if (!isAuthenticated) return;
    setLoading(true);
    setError(null);
    try {
      const data = await executionsApi.listExecutions(client, {
        projectId: selectedProjectId || undefined,
        status: statusFilter || undefined,
        limit: 100,
      });
      setRuns(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load workflow executions.');
    } finally {
      setLoading(false);
    }
  }, [client, isAuthenticated, selectedProjectId, statusFilter]);

  const loadRunDetail = useCallback(
    async (runId: string) => {
      if (!isAuthenticated || !runId) return;
      // Retry briefly past transient 404 right after async POST /executions 202
      for (let attempt = 0; attempt < 4; attempt += 1) {
        try {
          const [d, g, l] = await Promise.all([
            executionsApi.getExecutionDetails(client, runId),
            executionsApi.getExecutionDag(client, runId),
            executionsApi.getExecutionLogs(client, runId, { afterSequence: 0, limit: 200 }),
          ]);
          setDetail(d);
          setDag(g);
          setLogsPage(l);
          return;
        } catch (err) {
          if (err instanceof ApiError && err.statusCode === 404 && attempt < 3) {
            await new Promise((resolve) => window.setTimeout(resolve, 150));
            continue;
          }
          setError(err instanceof ApiError ? err.message : 'Failed to load execution details.');
          return;
        }
      }
    },
    [client, isAuthenticated],
  );

  useEffect(() => {
    void loadRuns();
  }, [loadRuns]);

  useEffect(() => {
    if (selectedRunId) {
      void loadRunDetail(selectedRunId);
    } else {
      setDetail(null);
      setDag(null);
      setLogsPage(null);
    }
  }, [loadRunDetail, selectedRunId]);

  // Populate workflow & adapter dropdowns when Start modal opens
  useEffect(() => {
    if (!startModalOpen || !isAuthenticated || !selectedProjectId) return;
    void (async () => {
      try {
        const [wfCatalog, adapterList] = await Promise.all([
          workflowsApi.listWorkflows(client, selectedProjectId),
          agentsApi.listAgents(client, selectedProjectId),
        ]);
        setWorkflows(wfCatalog.workflows);
        setAdapters(adapterList);
      } catch {
        // Optional dropdown enrichment; manual input fallback still works.
      }
    })();
  }, [client, isAuthenticated, selectedProjectId, startModalOpen]);

  const latestSseForRun = useMemo(
    () => sseEvents.find((e) => !selectedRunId || e.runId === selectedRunId),
    [selectedRunId, sseEvents],
  );

  useEffect(() => {
    if (!latestSseForRun) return;
    if (latestSseForRun.eventType !== 'LOG_LINE') {
      void loadRuns();
      if (selectedRunId && latestSseForRun.runId === selectedRunId) {
        void loadRunDetail(selectedRunId);
      }
    }
  }, [latestSseForRun, loadRunDetail, loadRuns, selectedRunId]);

  const handleStartExecution = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedProjectId || controlBusy) return;
    setControlBusy(true);
    setError(null);
    try {
      const res = await executionsApi.startExecution(client, {
        projectId: selectedProjectId,
        workflowPath: startWorkflowPath.trim() || undefined,
        executionMode: startMode,
        adapterId: startAdapter.trim() || undefined,
        fromTaskId: startFromTask.trim() || undefined,
        ownerId: startOwner.trim() || operatorName,
        nonInteractive: true,
      });
      setStartModalOpen(false);
      addToast({ tone: 'success', title: 'Execution started', description: res.message });
      await loadRuns();
      navigate(`/executions/${encodeURIComponent(res.runId)}`);
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'Failed to start execution.';
      setError(msg);
      addToast({ tone: 'error', title: 'Start execution failed', description: msg });
    } finally {
      setControlBusy(false);
    }
  };

  const handlePause = async () => {
    if (!detail || controlBusy) return;
    setControlBusy(true);
    setError(null);
    try {
      const res = await executionsApi.pauseExecution(client, detail.run.runId);
      addToast({ tone: 'info', title: 'Pause requested', description: res.message });
      await Promise.all([loadRuns(), loadRunDetail(detail.run.runId)]);
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'Pause failed.';
      setError(msg);
      addToast({ tone: 'error', title: 'Pause failed', description: msg });
    } finally {
      setControlBusy(false);
    }
  };

  const handleConfirmCancel = async () => {
    if (!detail || controlBusy) return;
    setControlBusy(true);
    setError(null);
    try {
      const res = await executionsApi.cancelExecution(client, detail.run.runId);
      setCancelConfirmOpen(false);
      addToast({ tone: 'warning', title: 'Execution stopped', description: res.message });
      await Promise.all([loadRuns(), loadRunDetail(detail.run.runId)]);
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'Cancel failed.';
      setError(msg);
      addToast({ tone: 'error', title: 'Cancel failed', description: msg });
    } finally {
      setControlBusy(false);
    }
  };

  const handleResume = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!detail || controlBusy) return;
    setControlBusy(true);
    setError(null);
    try {
      const res = await executionsApi.resumeExecution(client, detail.run.runId, {
        ownerId: resumeOwner.trim() || operatorName,
        forceClaim,
        resetRetries,
        remediationNote: remediationNote.trim() || undefined,
      });
      setResumeModalOpen(false);
      addToast({ tone: 'success', title: 'Execution resumed', description: res.message });
      await Promise.all([loadRuns(), loadRunDetail(detail.run.runId)]);
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'Resume failed.';
      setError(msg);
      addToast({ tone: 'error', title: 'Resume failed', description: msg });
    } finally {
      setControlBusy(false);
    }
  };

  const mergedLogEntries: LogLineItem[] = useMemo(() => {
    const items: LogLineItem[] = [];
    const seen = new Set<string>();

    for (const e of logsPage?.entries ?? []) {
      const key = `${e.source}-${e.sequence}-${e.timestamp}`;
      if (!seen.has(key)) {
        seen.add(key);
        items.push({
          id: key,
          timestamp: e.timestamp,
          level: e.level,
          taskId: e.taskId,
          source: e.source,
          message: e.eventType ? `[${e.eventType}] ${e.message}` : e.message,
        });
      }
    }

    for (const s of sseEvents) {
      if (!selectedRunId || s.runId !== selectedRunId) continue;
      const key = `sse-${s.eventId}`;
      if (!seen.has(key)) {
        seen.add(key);
        items.push({
          id: key,
          timestamp: s.occurredAt,
          level: s.eventType.includes('FAIL') || s.eventType.includes('TIMED_OUT') ? 'ERROR' : 'INFO',
          taskId: s.taskId,
          source: 'SSE',
          message: `[${s.eventType}] ${s.message}`,
        });
      }
    }

    return items.sort((a, b) => a.timestamp.localeCompare(b.timestamp));
  }, [logsPage, selectedRunId, sseEvents]);

  const timelineItems = useMemo(() => {
    if (!detail) return [];
    const liveRunEvents = sseEvents
      .filter((e) => e.runId === detail.run.runId && e.eventType !== 'LOG_LINE')
      .map((e) => ({
        id: `sse-${e.eventId}`,
        title: e.taskId ? `${e.eventType} · ${e.taskId}` : e.eventType,
        timestamp: e.occurredAt,
        description: e.message,
      }));
    const auditItems = detail.auditEvents.map((a, idx) => ({
      id: `audit-${a.eventId ?? idx}`,
      title: a.taskId ? `${a.eventType} · ${a.taskId}` : a.eventType,
      timestamp: a.createdAt,
      description: a.payloadJson,
    }));
    return [...liveRunEvents, ...auditItems].sort((a, b) => a.timestamp.localeCompare(b.timestamp));
  }, [detail, sseEvents]);

  const isTerminal = detail ? TERMINAL_RUN_STATUSES.has(detail.run.status) : true;
  const canPause = detail?.run.status === 'RUNNING';
  const canResume = detail ? RESUMABLE_RUN_STATUSES.has(detail.run.status) : false;

  return (
    <AuthGate>
      <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
        <Breadcrumb
          items={
            routeRunId
              ? [
                  { label: 'Dashboard', to: '/overview' },
                  { label: 'Executions', to: '/executions' },
                  { label: routeRunId },
                ]
              : [{ label: 'Dashboard', to: '/overview' }, { label: 'Executions' }]
          }
        />

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
          <div>
            <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Executions & Live Stream</h1>
            <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
              Start, monitor, pause, explicitly resume, or cancel sequential workflow executions
              {lastHeartbeatAt ? ` · Last heartbeat ${lastHeartbeatAt}` : ''}.
            </p>
          </div>
          <div style={{ display: 'flex', gap: '10px', alignItems: 'center', flexWrap: 'wrap' }}>
            <div style={{ width: '190px' }}>
              <Select
                aria-label="Filter execution status"
                value={statusFilter}
                onChange={(e) => setStatusFilter(e.target.value)}
                options={[
                  { value: '', label: 'All run statuses' },
                  { value: 'RUNNING', label: 'RUNNING' },
                  { value: 'PAUSED_FOR_INTERVENTION', label: 'PAUSED_FOR_INTERVENTION' },
                  { value: 'WAITING_FOR_APPROVAL', label: 'WAITING_FOR_APPROVAL' },
                  { value: 'PAUSED', label: 'PAUSED' },
                  { value: 'COMPLETED', label: 'COMPLETED' },
                  { value: 'FAILED', label: 'FAILED' },
                  { value: 'STOPPED', label: 'STOPPED' },
                ]}
              />
            </div>
            <Button size="sm" onClick={() => void loadRuns()} loading={loading}>
              <RefreshCw size={14} />
              <span>Refresh</span>
            </Button>
            <Button
              size="sm"
              variant="primary"
              disabled={!selectedProjectId || controlBusy}
              onClick={() => setStartModalOpen(true)}
            >
              <Play size={14} />
              <span>Start Execution</span>
            </Button>
          </div>
        </div>

        {error && <ErrorState message={error} onRetry={() => void loadRuns()} />}

        {loading && runs.length === 0 ? (
          <LoadingState label="Loading workflow execution runs..." />
        ) : runs.length === 0 ? (
          <EmptyState
            title="No workflow runs recorded"
            description="Launch a workflow execution to monitor live DAG nodes, SSE events, and verification output."
            action={
              selectedProjectId ? (
                <Button variant="primary" onClick={() => setStartModalOpen(true)}>
                  Start Execution
                </Button>
              ) : undefined
            }
          />
        ) : (
          <Card title={`Workflow Executions (${runs.length})`}>
            <DataTable
              rowKey={(r) => r.runId}
              rows={runs}
              onRowClick={(r) => navigate(`/executions/${encodeURIComponent(r.runId)}`)}
              columns={[
                {
                  key: 'runId',
                  header: 'Run ID',
                  render: (r) => <span className="mono">{r.runId}</span>,
                },
                { key: 'project', header: 'Project', render: (r) => r.projectId },
                { key: 'mode', header: 'Mode', render: (r) => <Badge>{r.executionMode}</Badge> },
                { key: 'status', header: 'Status', render: (r) => <StatusBadge status={r.status} /> },
                {
                  key: 'progress',
                  header: 'Progress',
                  render: (r) => `${r.completedTasks}/${r.totalTasks}`,
                },
                {
                  key: 'duration',
                  header: 'Duration',
                  render: (r) => formatDuration(r.startedAt, r.completedAt),
                },
                {
                  key: 'current',
                  header: 'Current Task',
                  render: (r) => <span className="mono">{r.currentTaskId ?? '-'}</span>,
                },
              ]}
            />
          </Card>
        )}

        {detail && (
          <Card
            title={
              <span>
                Run Detail: <span className="mono">{detail.run.runId}</span>
              </span>
            }
            subtitle={`Workflow ${detail.run.workflowId} · Mode ${detail.run.executionMode} · Duration ${formatDuration(detail.run.startedAt, detail.run.completedAt)}`}
            actions={
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
                <StatusBadge status={detail.run.status} />
                {canPause && (
                  <Button size="sm" variant="secondary" disabled={controlBusy} onClick={() => void handlePause()}>
                    <Pause size={14} />
                    <span>Pause</span>
                  </Button>
                )}
                {canResume && (
                  <Button
                    size="sm"
                    variant="primary"
                    disabled={controlBusy}
                    onClick={() => setResumeModalOpen(true)}
                  >
                    <RotateCw size={14} />
                    <span>Resume</span>
                  </Button>
                )}
                {!isTerminal && (
                  <Button
                    size="sm"
                    variant="danger"
                    disabled={controlBusy}
                    onClick={() => setCancelConfirmOpen(true)}
                  >
                    <Square size={14} />
                    <span>Cancel</span>
                  </Button>
                )}
              </div>
            }
          >
            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))',
                gap: '12px',
                marginBottom: '16px',
              }}
            >
              <StatCard label="Completed" value={`${detail.run.completedTasks}/${detail.run.totalTasks}`} />
              <StatCard label="Current Task" value={detail.run.currentTaskId ?? 'None'} />
              <StatCard label="Failed Tasks" value={detail.run.failedTasks} />
              <StatCard label="Total Tokens" value={detail.totalTokens.toLocaleString()} />
            </div>

            <Tabs
              activeTab={activeTab}
              onChange={setActiveTab}
              tabs={[
                { id: 'dag', label: 'Task DAG', count: dag?.nodes.length },
                { id: 'logs', label: 'Logs & SSE', count: mergedLogEntries.length },
                { id: 'timeline', label: 'Timeline', count: timelineItems.length },
                { id: 'tasks', label: 'Task States', count: detail.tasks.length },
              ]}
            />

            {activeTab === 'dag' && dag && (
              <TaskDagViewer
                dag={dag}
                currentTaskId={detail.run.currentTaskId}
                onSelectTask={() => {}}
              />
            )}

            {activeTab === 'logs' && <LogViewer entries={mergedLogEntries} />}

            {activeTab === 'timeline' && <Timeline items={timelineItems} />}

            {activeTab === 'tasks' && (
              <DataTable
                rowKey={(t) => t.taskId}
                rows={detail.tasks}
                columns={[
                  { key: 'id', header: 'Task ID', render: (t) => <span className="mono">{t.taskId}</span> },
                  { key: 'phase', header: 'Phase', render: (t) => <Badge>{t.phase}</Badge> },
                  { key: 'status', header: 'Status', render: (t) => <StatusBadge status={t.status} /> },
                  {
                    key: 'attempts',
                    header: 'Attempts',
                    render: (t) => `${t.attemptCount}/${t.maxRetries}`,
                  },
                  { key: 'error', header: 'Last Error', render: (t) => t.lastError ?? '-' },
                ]}
              />
            )}
          </Card>
        )}

        <Modal
          open={startModalOpen}
          title={`Start Execution (${selectedProjectId})`}
          onClose={() => setStartModalOpen(false)}
          footer={
            <>
              <Button variant="secondary" onClick={() => setStartModalOpen(false)}>
                Close
              </Button>
              <Button type="submit" form="start-exec-form" variant="primary" loading={controlBusy}>
                Launch Workflow
              </Button>
            </>
          }
        >
          <form
            id="start-exec-form"
            onSubmit={handleStartExecution}
            style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}
          >
            {workflows.length > 0 ? (
              <Select
                label="Workflow Definition"
                value={startWorkflowPath}
                onChange={(e) => setStartWorkflowPath(e.target.value)}
                options={workflows.map((w) => ({
                  value: w.relativePath,
                  label: `${w.workflowName} (${w.relativePath})`,
                }))}
              />
            ) : (
              <Input
                label="Workflow Path (workspace-relative)"
                value={startWorkflowPath}
                onChange={(e) => setStartWorkflowPath(e.target.value)}
              />
            )}
            <Select
              label="Execution Mode"
              value={startMode}
              onChange={(e) => setStartMode(e.target.value as ExecutionMode)}
              options={[
                { value: 'HYBRID', label: 'HYBRID' },
                { value: 'MANUAL', label: 'MANUAL' },
                { value: 'AUTOMATIC', label: 'AUTOMATIC' },
              ]}
            />
            {adapters.length > 0 ? (
              <Select
                label="Agent Adapter (optional override)"
                value={startAdapter}
                onChange={(e) => setStartAdapter(e.target.value)}
                options={[
                  { value: '', label: 'Project default adapter' },
                  ...adapters.map((a) => ({
                    value: a.adapterId,
                    label: `${a.adapterId} (${a.adapterType}${a.healthy ? '' : ' - unhealthy'})`,
                  })),
                ]}
              />
            ) : (
              <Input
                label="Adapter ID (optional)"
                value={startAdapter}
                onChange={(e) => setStartAdapter(e.target.value)}
                placeholder="Default from project.yaml"
              />
            )}
            <Input
              label="From Task ID (optional)"
              value={startFromTask}
              onChange={(e) => setStartFromTask(e.target.value)}
              placeholder="TASK-001"
            />
            <Input
              label="Owner ID"
              value={startOwner}
              onChange={(e) => setStartOwner(e.target.value)}
              required
            />
          </form>
        </Modal>

        <ConfirmationDialog
          open={cancelConfirmOpen}
          title="Stop / Cancel Execution?"
          message={`Cooperatively cancel active run ${detail?.run.runId ?? ''} and transition pending frontier state cleanly to STOPPED?`}
          confirmLabel="Cancel Run"
          danger
          loading={controlBusy}
          onCancel={() => setCancelConfirmOpen(false)}
          onConfirm={() => void handleConfirmCancel()}
        />

        <Modal
          open={resumeModalOpen}
          title="Resume Execution"
          onClose={() => setResumeModalOpen(false)}
          footer={
            <>
              <Button variant="secondary" onClick={() => setResumeModalOpen(false)}>
                Close
              </Button>
              <Button type="submit" form="resume-exec-form" variant="primary" loading={controlBusy}>
                Confirm Resume
              </Button>
            </>
          }
        >
          <form
            id="resume-exec-form"
            onSubmit={handleResume}
            style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}
          >
            <Input
              label="Owner ID"
              value={resumeOwner}
              onChange={(e) => setResumeOwner(e.target.value)}
              required
            />
            <Input
              label="Remediation Note (optional)"
              value={remediationNote}
              onChange={(e) => setRemediationNote(e.target.value)}
            />
            <Checkbox
              label="Force Claim Lease"
              checked={forceClaim}
              onChange={(e) => setForceClaim(e.target.checked)}
            />
            <Checkbox
              label="Reset Retry Counters"
              checked={resetRetries}
              onChange={(e) => setResetRetries(e.target.checked)}
            />
          </form>
        </Modal>
      </section>
    </AuthGate>
  );
};
