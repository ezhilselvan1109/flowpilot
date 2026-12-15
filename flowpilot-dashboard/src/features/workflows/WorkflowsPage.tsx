import React, { useCallback, useEffect, useState } from 'react';
import { Play, RefreshCw } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { useSession } from '../../app/providers/SessionProvider';
import { Badge, Breadcrumb, Button, Card, DataTable, StatusBadge } from '../../components/common';
import { AuthGate, EmptyState, ErrorState, LoadingState } from '../../components/feedback';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError, workflowsApi } from '../../services/api';
import type { WorkflowCatalog } from '../../types/api';

export const WorkflowsPage: React.FC = () => {
  const navigate = useNavigate();
  const { selectedProjectId } = useSession();
  const { client, isAuthenticated } = useDashboardApi();

  const [catalog, setCatalog] = useState<WorkflowCatalog | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadWorkflows = useCallback(async () => {
    if (!isAuthenticated || !selectedProjectId) return;
    setLoading(true);
    setError(null);
    try {
      const data = await workflowsApi.listWorkflows(client, selectedProjectId);
      setCatalog(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load workflow catalog.');
    } finally {
      setLoading(false);
    }
  }, [client, isAuthenticated, selectedProjectId]);

  useEffect(() => {
    void loadWorkflows();
  }, [loadWorkflows]);

  return (
    <AuthGate>
      <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
        <Breadcrumb items={[{ label: 'Dashboard', to: '/overview' }, { label: 'Workflows' }]} />

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
          <div>
            <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Workflows</h1>
            <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
              Read-only validated workflow policies and topological task DAG for{' '}
              <span className="mono">{selectedProjectId || 'none'}</span>.
            </p>
          </div>
          <Button size="sm" onClick={() => void loadWorkflows()} loading={loading}>
            <RefreshCw size={14} />
            <span>Refresh</span>
          </Button>
        </div>

        {!selectedProjectId ? (
          <EmptyState title="No project selected" description="Select a workspace to inspect its workflows." />
        ) : error ? (
          <ErrorState message={error} onRetry={() => void loadWorkflows()} />
        ) : loading && !catalog ? (
          <LoadingState label="Loading validated workflows..." />
        ) : (
          <>
            <Card title={`Workflow Definitions (${catalog?.workflows.length ?? 0})`}>
              <DataTable
                rowKey={(w) => w.relativePath}
                rows={catalog?.workflows ?? []}
                emptyMessage="No workflow YAML files discovered."
                columns={[
                  {
                    key: 'name',
                    header: 'Workflow',
                    render: (w) => (
                      <div>
                        <strong>{w.workflowName}</strong>
                        <div className="mono" style={{ fontSize: '0.75rem', color: 'var(--fp-text-muted)' }}>
                          {w.workflowId} · {w.relativePath}
                        </div>
                      </div>
                    ),
                  },
                  { key: 'mode', header: 'Approval Policy', render: (w) => <Badge tone="info">{w.approvalMode}</Badge> },
                  {
                    key: 'policy',
                    header: 'Retries / Timeout',
                    render: (w) => `${w.maxRetries} retries · ${w.defaultTaskTimeoutSeconds}s`,
                  },
                  {
                    key: 'run',
                    header: 'Action',
                    render: (w) => (
                      <Button
                        size="sm"
                        variant="primary"
                        onClick={() =>
                          navigate(`/executions?startWorkflow=${encodeURIComponent(w.relativePath)}`)
                        }
                      >
                        <Play size={13} />
                        <span>Run</span>
                      </Button>
                    ),
                  },
                ]}
              />
            </Card>

            {catalog && (
              <Card
                title={`Baseline Task Dependency Structure (${catalog.baselineDag.nodes.length} tasks)`}
                subtitle={`Next eligible baseline task: ${catalog.baselineDag.nextEligibleTaskId ?? 'None'}`}
              >
                <DataTable
                  rowKey={(n) => n.taskId}
                  rows={catalog.baselineDag.nodes}
                  columns={[
                    { key: 'id', header: 'Task ID', render: (n) => <span className="mono">{n.taskId}</span> },
                    { key: 'title', header: 'Title', render: (n) => n.title },
                    { key: 'mode', header: 'Mode', render: (n) => n.executionMode },
                    { key: 'status', header: 'Baseline', render: (n) => <StatusBadge status={n.status} /> },
                    {
                      key: 'deps',
                      header: 'Depends On',
                      render: (n) => (n.dependencies.length ? n.dependencies.join(', ') : 'Root'),
                    },
                  ]}
                />
              </Card>
            )}
          </>
        )}
      </section>
    </AuthGate>
  );
};
