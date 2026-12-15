import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { RefreshCw } from 'lucide-react';
import { useSession } from '../../app/providers/SessionProvider';
import {
  Badge,
  Breadcrumb,
  Button,
  Card,
  DataTable,
  Pagination,
  StatusBadge,
} from '../../components/common';
import { AuthGate, EmptyState, ErrorState, LoadingState } from '../../components/feedback';
import { SearchInput, Select } from '../../components/forms';
import { CodeBlock } from '../../components/charts';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError, tasksApi } from '../../services/api';
import type { ExecutionMode, Priority, TaskDetail, TaskStatus, TaskSummary } from '../../types/api';

const PAGE_SIZE = 15;

export const TasksPage: React.FC = () => {
  const { taskId: routeTaskId } = useParams<{ taskId?: string }>();
  const navigate = useNavigate();
  const { selectedProjectId, globalSearch, setGlobalSearch } = useSession();
  const { client, isAuthenticated } = useDashboardApi();

  const [tasks, setTasks] = useState<TaskSummary[]>([]);
  const [selectedDetail, setSelectedDetail] = useState<TaskDetail | null>(null);
  const [phaseFilter, setPhaseFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState<TaskStatus | ''>('');
  const [priorityFilter, setPriorityFilter] = useState<Priority | ''>('');
  const [modeFilter, setModeFilter] = useState<ExecutionMode | ''>('');
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadTasks = useCallback(async () => {
    if (!isAuthenticated || !selectedProjectId) return;
    setLoading(true);
    setError(null);
    try {
      const result = await tasksApi.listTasks(client, {
        projectId: selectedProjectId,
        phase: phaseFilter || undefined,
        status: statusFilter,
        priority: priorityFilter,
        executionMode: modeFilter,
        search: globalSearch,
      });
      setTasks(result);
      setPage(1);
      if (routeTaskId) {
        const d = await tasksApi.getTaskDetails(client, selectedProjectId, routeTaskId);
        setSelectedDetail(d);
      } else {
        setSelectedDetail(null);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load task catalog.');
    } finally {
      setLoading(false);
    }
  }, [
    client,
    globalSearch,
    isAuthenticated,
    modeFilter,
    phaseFilter,
    priorityFilter,
    routeTaskId,
    selectedProjectId,
    statusFilter,
  ]);

  useEffect(() => {
    void loadTasks();
  }, [loadTasks]);

  const phases = useMemo(() => Array.from(new Set(tasks.map((t) => t.phase))).sort(), [tasks]);
  const pagedRows = useMemo(
    () => tasks.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
    [page, tasks],
  );

  return (
    <AuthGate>
      <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
        <Breadcrumb
          items={
            routeTaskId
              ? [
                  { label: 'Dashboard', to: '/overview' },
                  { label: 'Tasks', to: '/tasks' },
                  { label: routeTaskId },
                ]
              : [{ label: 'Dashboard', to: '/overview' }, { label: 'Tasks' }]
          }
        />

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
          <div>
            <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Tasks</h1>
            <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
              Task definitions merged with latest SQLite execution state for project{' '}
              <span className="mono">{selectedProjectId || 'none'}</span>.
            </p>
          </div>
          <Button size="sm" onClick={() => void loadTasks()} loading={loading}>
            <RefreshCw size={14} />
            <span>Refresh</span>
          </Button>
        </div>

        {!selectedProjectId ? (
          <EmptyState
            title="No active project selected"
            description="Select or connect a workspace in Settings to browse its task DAG."
          />
        ) : (
          <>
            <Card title="Filters">
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))',
                  gap: '12px',
                  alignItems: 'end',
                }}
              >
                <SearchInput
                  value={globalSearch}
                  onChange={setGlobalSearch}
                  maxLength={200}
                  placeholder="Search task ID, title, objective (max 200)"
                  ariaLabel="Search tasks"
                />
                <Select
                  label="Phase"
                  value={phaseFilter}
                  onChange={(e) => setPhaseFilter(e.target.value)}
                  options={[
                    { value: '', label: 'All phases' },
                    ...phases.map((p) => ({ value: p, label: p })),
                  ]}
                />
                <Select
                  label="Status"
                  value={statusFilter}
                  onChange={(e) => setStatusFilter(e.target.value as TaskStatus | '')}
                  options={[
                    { value: '', label: 'All statuses' },
                    { value: 'PENDING', label: 'PENDING' },
                    { value: 'READY', label: 'READY' },
                    { value: 'WAITING_FOR_APPROVAL', label: 'WAITING_FOR_APPROVAL' },
                    { value: 'RUNNING', label: 'RUNNING' },
                    { value: 'COMPLETED', label: 'COMPLETED' },
                    { value: 'FAILED', label: 'FAILED' },
                    { value: 'PAUSED_FOR_INTERVENTION', label: 'PAUSED_FOR_INTERVENTION' },
                    { value: 'STOPPED', label: 'STOPPED' },
                  ]}
                />
                <Select
                  label="Priority"
                  value={priorityFilter}
                  onChange={(e) => setPriorityFilter(e.target.value as Priority | '')}
                  options={[
                    { value: '', label: 'All priorities' },
                    { value: 'CRITICAL', label: 'CRITICAL' },
                    { value: 'HIGH', label: 'HIGH' },
                    { value: 'MEDIUM', label: 'MEDIUM' },
                    { value: 'LOW', label: 'LOW' },
                  ]}
                />
                <Select
                  label="Execution Mode"
                  value={modeFilter}
                  onChange={(e) => setModeFilter(e.target.value as ExecutionMode | '')}
                  options={[
                    { value: '', label: 'All modes' },
                    { value: 'AUTOMATIC', label: 'AUTOMATIC' },
                    { value: 'HYBRID', label: 'HYBRID' },
                    { value: 'MANUAL', label: 'MANUAL' },
                  ]}
                />
              </div>
            </Card>

            {error && <ErrorState message={error} onRetry={() => void loadTasks()} />}

            {loading && tasks.length === 0 ? (
              <LoadingState label="Loading project tasks..." />
            ) : (
              <Card title={`Task Catalog (${tasks.length})`}>
                <DataTable
                  rowKey={(t) => t.taskId}
                  rows={pagedRows}
                  onRowClick={(t) => navigate(`/tasks/${encodeURIComponent(t.taskId)}`)}
                  emptyMessage="No tasks match the selected filters."
                  columns={[
                    {
                      key: 'id',
                      header: 'Task',
                      render: (t) => (
                        <div>
                          <span className="mono" style={{ fontWeight: 600 }}>
                            {t.taskId}
                          </span>
                          <div style={{ fontSize: '0.8125rem' }}>{t.title}</div>
                        </div>
                      ),
                    },
                    { key: 'phase', header: 'Phase', render: (t) => <Badge>{t.phase}</Badge> },
                    { key: 'priority', header: 'Priority', render: (t) => <Badge>{t.priority}</Badge> },
                    { key: 'mode', header: 'Mode', render: (t) => t.executionMode },
                    { key: 'status', header: 'Status', render: (t) => <StatusBadge status={t.status} /> },
                    {
                      key: 'deps',
                      header: 'Dependencies',
                      render: (t) => (t.dependencies.length ? t.dependencies.join(', ') : 'None'),
                    },
                  ]}
                />
                <Pagination page={page} pageSize={PAGE_SIZE} totalItems={tasks.length} onPageChange={setPage} />
              </Card>
            )}

            {selectedDetail && (
              <Card
                title={`${selectedDetail.summary.taskId} — ${selectedDetail.summary.title}`}
                subtitle={`Phase ${selectedDetail.summary.phase} · Timeout ${selectedDetail.timeoutSeconds}s · Retries ${selectedDetail.summary.attemptCount}/${selectedDetail.summary.maxRetries}`}
                actions={<StatusBadge status={selectedDetail.summary.status} />}
              >
                <div style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
                  <div>
                    <strong>Objective</strong>
                    <p style={{ margin: '6px 0 0', color: 'var(--fp-text-secondary)' }}>
                      {selectedDetail.objective}
                    </p>
                  </div>
                  <div
                    style={{
                      display: 'grid',
                      gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))',
                      gap: '16px',
                      fontSize: '0.8125rem',
                    }}
                  >
                    <div>
                      <strong>Expected Files</strong>
                      <ul className="mono" style={{ margin: '6px 0 0', paddingLeft: '18px' }}>
                        {selectedDetail.expectedFiles.length === 0 ? (
                          <li>None</li>
                        ) : (
                          selectedDetail.expectedFiles.map((f) => <li key={f}>{f}</li>)
                        )}
                      </ul>
                    </div>
                    <div>
                      <strong>Verification Commands</strong>
                      <ul className="mono" style={{ margin: '6px 0 0', paddingLeft: '18px' }}>
                        {selectedDetail.verificationCommands.length === 0 ? (
                          <li>None</li>
                        ) : (
                          selectedDetail.verificationCommands.map((c) => <li key={c}>{c}</li>)
                        )}
                      </ul>
                    </div>
                  </div>
                  {selectedDetail.verificationReports.length > 0 && (
                    <CodeBlock
                      title="Latest Verification Checks"
                      content={JSON.stringify(selectedDetail.verificationReports, null, 2)}
                    />
                  )}
                </div>
              </Card>
            )}
          </>
        )}
      </section>
    </AuthGate>
  );
};
