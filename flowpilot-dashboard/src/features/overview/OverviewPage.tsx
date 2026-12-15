import React, { useCallback, useEffect, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  CheckSquare,
  FolderGit2,
  ListTodo,
  RefreshCw,
} from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { useSession } from '../../app/providers/SessionProvider';
import { useSseEvents } from '../../app/providers/SseProvider';
import {
  Breadcrumb,
  Button,
  Card,
  DataTable,
  StatCard,
  StatusBadge,
} from '../../components/common';
import { AuthGate, EmptyState, ErrorState, LoadingState } from '../../components/feedback';
import { Timeline } from '../../components/charts';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError, approvalsApi, executionsApi, projectsApi } from '../../services/api';
import type { ApprovalQueue, ProjectSummary, RunSummary } from '../../types/api';

const ACTIVE_RUN_STATUSES = new Set([
  'RUNNING',
  'WAITING_FOR_APPROVAL',
  'PAUSED',
  'PAUSED_FOR_INTERVENTION',
]);

export const OverviewPage: React.FC = () => {
  const navigate = useNavigate();
  const { setProjects } = useSession();
  const { events: sseEvents } = useSseEvents();
  const { client, isAuthenticated } = useDashboardApi();

  const [projects, setLocalProjects] = useState<ProjectSummary[]>([]);
  const [executions, setExecutions] = useState<RunSummary[]>([]);
  const [approvals, setApprovals] = useState<ApprovalQueue | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadOverview = useCallback(async () => {
    if (!isAuthenticated) return;
    setLoading(true);
    setError(null);
    try {
      const [projList, execList, appQueue] = await Promise.all([
        projectsApi.listProjects(client),
        executionsApi.listExecutions(client, { limit: 200 }),
        approvalsApi.listApprovals(client),
      ]);
      setLocalProjects(projList);
      setProjects(projList.map((p) => ({ projectId: p.projectId, projectName: p.projectName })));
      setExecutions(execList);
      setApprovals(appQueue);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load dashboard overview.');
    } finally {
      setLoading(false);
    }
  }, [client, isAuthenticated, setProjects]);

  useEffect(() => {
    void loadOverview();
  }, [loadOverview]);

  const totalTasks = projects.reduce((acc, p) => acc + p.totalTasks, 0);
  const activeCount = executions.filter((r) => ACTIVE_RUN_STATUSES.has(r.status)).length;
  const completedCount = executions.filter((r) => r.status === 'COMPLETED').length;
  const failedCount = executions.filter((r) => r.status === 'FAILED').length;
  const stoppedCount = executions.filter((r) => r.status === 'STOPPED').length;
  const pendingApprovalCount = approvals?.pendingApprovals.length ?? 0;

  const statusDist = [
    { label: 'Running / Gated', count: activeCount, color: '#2563eb' },
    { label: 'Completed', count: completedCount, color: '#16a34a' },
    { label: 'Failed', count: failedCount, color: '#dc2626' },
    { label: 'Stopped', count: stoppedCount, color: '#64748b' },
  ];
  const distTotal = Math.max(1, executions.length);

  return (
    <AuthGate>
      <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
        <Breadcrumb items={[{ label: 'Dashboard', to: '/overview' }, { label: 'Overview' }]} />

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
          <div>
            <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Orchestration Overview</h1>
            <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
              Aggregated telemetry from registered workspaces, SQLite runs, and operator approval queues.
            </p>
          </div>
          <Button size="sm" onClick={() => void loadOverview()} loading={loading}>
            <RefreshCw size={14} />
            <span>Refresh</span>
          </Button>
        </div>

        {error && <ErrorState message={error} onRetry={() => void loadOverview()} />}
        {loading && projects.length === 0 ? (
          <LoadingState label="Loading workspace and execution overview..." />
        ) : (
          <>
            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
                gap: '14px',
              }}
            >
              <StatCard label="Total Projects" value={projects.length} icon={<FolderGit2 size={16} />} />
              <StatCard label="Total Tasks" value={totalTasks} icon={<ListTodo size={16} />} />
              <StatCard label="Active Executions" value={activeCount} icon={<Activity size={16} />} />
              <StatCard label="Completed Runs" value={completedCount} icon={<CheckCircle2 size={16} />} />
              <StatCard label="Failed Runs" value={failedCount} icon={<AlertTriangle size={16} />} />
              <StatCard label="Pending Approvals" value={pendingApprovalCount} icon={<CheckSquare size={16} />} />
            </div>

            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'repeat(auto-fit, minmax(320px, 1fr))',
                gap: '20px',
              }}
            >
              <Card title="Project Health Overview" subtitle="Completion percentage and latest persisted run state">
                {projects.length === 0 ? (
                  <EmptyState
                    title="No projects registered"
                    description="Register at least one workspace when starting flowpilot-server."
                  />
                ) : (
                  <DataTable
                    rowKey={(p) => p.projectId}
                    rows={projects}
                    onRowClick={(p) => navigate(`/projects/${encodeURIComponent(p.projectId)}`)}
                    columns={[
                      {
                        key: 'name',
                        header: 'Project',
                        render: (p) => (
                          <div>
                            <strong>{p.projectName}</strong>
                            <div className="mono" style={{ fontSize: '0.75rem', color: 'var(--fp-text-muted)' }}>
                              {p.projectId}
                            </div>
                          </div>
                        ),
                      },
                      {
                        key: 'progress',
                        header: 'Tasks',
                        render: (p) => `${p.completedTasks}/${p.totalTasks} (${p.completionPercentage}%)`,
                      },
                      {
                        key: 'latest',
                        header: 'Latest Run',
                        render: (p) =>
                          p.latestRunStatus ? <StatusBadge status={p.latestRunStatus} /> : 'None',
                      },
                    ]}
                  />
                )}
              </Card>

              <Card
                title="Execution Status Distribution"
                subtitle={`Derived from ${executions.length} loaded workflow run(s)`}
              >
                {executions.length === 0 ? (
                  <EmptyState title="No executions yet" description="Start a workflow execution from the Executions page." />
                ) : (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
                    {statusDist.map((item) => (
                      <div key={item.label} style={{ display: 'flex', flexDirection: 'column', gap: '4px' }}>
                        <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '0.8125rem' }}>
                          <span>{item.label}</span>
                          <span className="mono">{item.count}</span>
                        </div>
                        <div
                          style={{
                            height: '8px',
                            borderRadius: '999px',
                            backgroundColor: 'var(--fp-bg-subtle)',
                            overflow: 'hidden',
                          }}
                        >
                          <div
                            style={{
                              width: `${Math.round((item.count / distTotal) * 100)}%`,
                              height: '100%',
                              backgroundColor: item.color,
                            }}
                          />
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </Card>
            </div>

            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'repeat(auto-fit, minmax(320px, 1fr))',
                gap: '20px',
              }}
            >
              <Card title="Recent Executions" subtitle="Latest workflow runs across registered workspaces">
                <DataTable
                  rowKey={(r) => r.runId}
                  rows={executions.slice(0, 6)}
                  onRowClick={(r) => navigate(`/executions/${encodeURIComponent(r.runId)}`)}
                  emptyMessage="No workflow executions recorded yet."
                  columns={[
                    {
                      key: 'runId',
                      header: 'Run ID',
                      render: (r) => <span className="mono">{r.runId.slice(0, 12)}</span>,
                    },
                    { key: 'project', header: 'Project', render: (r) => r.projectId },
                    { key: 'mode', header: 'Mode', render: (r) => r.executionMode },
                    { key: 'status', header: 'Status', render: (r) => <StatusBadge status={r.status} /> },
                  ]}
                />
              </Card>

              <Card title="Recent Activity" subtitle="Latest runs and operator approval decisions">
                <Timeline
                  emptyText="No recent orchestration events recorded."
                  items={[
                    ...sseEvents.slice(0, 4).map((e) => ({
                      id: `sse-${e.eventId}`,
                      title: `Live SSE · ${e.eventType}${e.taskId ? ` (${e.taskId})` : ''}`,
                      timestamp: e.occurredAt,
                      description: e.message,
                    })),
                    ...executions.slice(0, 4).map((r) => ({
                      id: `run-${r.runId}`,
                      title: `${r.projectId} · ${r.workflowId} (${r.status})`,
                      timestamp: r.updatedAt,
                      description: r.currentTaskId
                        ? `Current task: ${r.currentTaskId}`
                        : `Completed ${r.completedTasks}/${r.totalTasks} tasks`,
                    })),
                    ...(approvals?.history.slice(0, 3).map((a) => ({
                      id: `apr-${a.approvalId}`,
                      title: `Approval ${a.decision} · ${a.taskId}`,
                      timestamp: a.decidedAt,
                      description: `By ${a.decidedBy}${a.comment ? `: ${a.comment}` : ''}`,
                    })) ?? []),
                  ]}
                />
              </Card>
            </div>
          </>
        )}
      </section>
    </AuthGate>
  );
};
