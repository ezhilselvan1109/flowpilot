import React, { useCallback, useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { RefreshCw, Save } from 'lucide-react';
import { useSession } from '../../app/providers/SessionProvider';
import {
  Badge,
  Breadcrumb,
  Button,
  Card,
  DataTable,
  StatusBadge,
} from '../../components/common';
import {
  AuthGate,
  EmptyState,
  ErrorState,
  LoadingState,
  useToast,
} from '../../components/feedback';
import { Checkbox, Input, SearchInput, Select } from '../../components/forms';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError, projectsApi } from '../../services/api';
import type { ExecutionMode, ProjectDetail, ProjectSummary } from '../../types/api';

export const ProjectsPage: React.FC = () => {
  const { projectId: routeProjectId } = useParams<{ projectId?: string }>();
  const navigate = useNavigate();
  const { selectedProjectId, setSelectedProjectId, setProjects } = useSession();
  const { client, isAuthenticated } = useDashboardApi();
  const { addToast } = useToast();

  const [list, setList] = useState<ProjectSummary[]>([]);
  const [search, setSearch] = useState('');
  const [detail, setDetail] = useState<ProjectDetail | null>(null);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Editable project settings fields (subset explicitly permitted by DOC-207)
  const [defaultWorkflow, setDefaultWorkflow] = useState('');
  const [executionMode, setExecutionMode] = useState<ExecutionMode>('HYBRID');
  const [preferredAdapter, setPreferredAdapter] = useState('');
  const [maxPromptTokens, setMaxPromptTokens] = useState('16000');
  const [taskTimeoutSeconds, setTaskTimeoutSeconds] = useState('900');
  const [maxRetries, setMaxRetries] = useState('2');
  const [sandboxEnabled, setSandboxEnabled] = useState(true);
  const [allowExperimentalAdapters, setAllowExperimentalAdapters] = useState(false);
  const [requireIndependentVerification, setRequireIndependentVerification] = useState(true);

  const activeId = routeProjectId ?? selectedProjectId;

  const populateForm = (p: ProjectDetail) => {
    setDefaultWorkflow(p.summary.defaultWorkflow);
    setExecutionMode(p.summary.executionMode);
    setPreferredAdapter(p.summary.preferredAdapter);
    setMaxPromptTokens(String(p.maxPromptTokens));
    setTaskTimeoutSeconds(String(p.taskTimeoutSeconds));
    setMaxRetries(String(p.maxRetries));
    setSandboxEnabled(p.sandboxEnabled);
    setAllowExperimentalAdapters(p.allowExperimentalAdapters);
    setRequireIndependentVerification(p.requireIndependentVerification);
  };

  const loadProjectsAndDetail = useCallback(async () => {
    if (!isAuthenticated) return;
    setLoading(true);
    setError(null);
    try {
      const items = await projectsApi.listProjects(client);
      setList(items);
      setProjects(items.map((p) => ({ projectId: p.projectId, projectName: p.projectName })));
      const targetId = routeProjectId || selectedProjectId || items[0]?.projectId || '';
      if (targetId) {
        const d = await projectsApi.getProjectDetails(client, targetId);
        setDetail(d);
        populateForm(d);
      } else {
        setDetail(null);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load projects.');
    } finally {
      setLoading(false);
    }
  }, [client, isAuthenticated, routeProjectId, selectedProjectId, setProjects]);

  useEffect(() => {
    void loadProjectsAndDetail();
  }, [loadProjectsAndDetail]);

  const handleSaveSettings = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!detail) return;
    setSaving(true);
    setError(null);
    try {
      const updated = await projectsApi.updateProjectSettings(client, detail.summary.projectId, {
        defaultWorkflow: defaultWorkflow.trim(),
        executionMode,
        preferredAdapter: preferredAdapter.trim(),
        maxPromptTokens: Number(maxPromptTokens),
        taskTimeoutSeconds: Number(taskTimeoutSeconds),
        maxRetries: Number(maxRetries),
        sandboxEnabled,
        allowExperimentalAdapters,
        requireIndependentVerification,
      });
      setDetail(updated);
      populateForm(updated);
      addToast({
        tone: 'success',
        title: 'Project settings updated',
        description: `Saved .flowpilot/project.yaml atomically for ${updated.summary.projectId}.`,
      });
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'Failed to save settings.';
      setError(msg);
      addToast({ tone: 'error', title: 'Settings update rejected', description: msg });
    } finally {
      setSaving(false);
    }
  };

  const filtered = list.filter((p) => {
    const q = search.trim().toLowerCase();
    return !q || p.projectId.toLowerCase().includes(q) || p.projectName.toLowerCase().includes(q);
  });

  return (
    <AuthGate>
      <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
        <Breadcrumb
          items={
            routeProjectId
              ? [
                  { label: 'Dashboard', to: '/overview' },
                  { label: 'Projects', to: '/projects' },
                  { label: routeProjectId },
                ]
              : [{ label: 'Dashboard', to: '/overview' }, { label: 'Projects' }]
          }
        />

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
          <div>
            <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Registered Projects</h1>
            <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
              Workspaces registered on server startup. Metadata, workspace paths, and active rules remain immutable.
            </p>
          </div>
          <Button size="sm" onClick={() => void loadProjectsAndDetail()} loading={loading}>
            <RefreshCw size={14} />
            <span>Refresh</span>
          </Button>
        </div>

        {error && <ErrorState message={error} onRetry={() => void loadProjectsAndDetail()} />}

        {loading && list.length === 0 ? (
          <LoadingState label="Loading registered workspaces..." />
        ) : (
          <>
            <Card
              title="Workspace Registry"
              actions={
                <div style={{ width: '240px' }}>
                  <SearchInput
                    value={search}
                    onChange={setSearch}
                    placeholder="Filter projects..."
                    ariaLabel="Filter registered projects"
                  />
                </div>
              }
            >
              {filtered.length === 0 ? (
                <EmptyState title="No matching projects" description="Adjust search filter or register workspaces in server.yaml." />
              ) : (
                <DataTable
                  rowKey={(p) => p.projectId}
                  rows={filtered}
                  onRowClick={(p) => {
                    setSelectedProjectId(p.projectId);
                    navigate(`/projects/${encodeURIComponent(p.projectId)}`);
                  }}
                  columns={[
                    {
                      key: 'project',
                      header: 'Project',
                      render: (p) => (
                        <div>
                          <strong>{p.projectName}</strong>
                          <div className="mono" style={{ fontSize: '0.75rem', color: 'var(--fp-text-muted)' }}>
                            {p.projectId} ({p.version})
                          </div>
                        </div>
                      ),
                    },
                    { key: 'mode', header: 'Default Mode', render: (p) => <Badge>{p.executionMode}</Badge> },
                    { key: 'adapter', header: 'Preferred Adapter', render: (p) => <span className="mono">{p.preferredAdapter}</span> },
                    {
                      key: 'progress',
                      header: 'Completion',
                      render: (p) => `${p.completedTasks}/${p.totalTasks} (${p.completionPercentage}%)`,
                    },
                    {
                      key: 'latestRun',
                      header: 'Latest Run',
                      render: (p) => (p.latestRunStatus ? <StatusBadge status={p.latestRunStatus} /> : 'None'),
                    },
                  ]}
                />
              )}
            </Card>

            {detail && (
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))',
                  gap: '20px',
                }}
              >
                <Card
                  title={`Project Configuration (${detail.summary.projectId})`}
                  subtitle={`${detail.language} ${detail.javaVersion} · ${detail.buildTool}`}
                >
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '12px', fontSize: '0.8125rem' }}>
                    <div>
                      <strong>Immutable Workspace Paths (relative):</strong>
                      <ul className="mono" style={{ margin: '6px 0 0', paddingLeft: '18px' }}>
                        <li>tasksDir: {detail.paths.tasksDir}</li>
                        <li>workflowsDir: {detail.paths.workflowsDir}</li>
                        <li>rulesDir: {detail.paths.rulesDir}</li>
                        <li>databaseFile: {detail.paths.databaseFile}</li>
                        <li>logsDir: {detail.paths.logsDir}</li>
                      </ul>
                    </div>
                    <div>
                      <strong>Active Rules ({detail.activeRules.length}):</strong>
                      <div style={{ display: 'flex', flexWrap: 'wrap', gap: '6px', marginTop: '6px' }}>
                        {detail.activeRules.map((rule) => (
                          <Badge key={rule}>{rule}</Badge>
                        ))}
                      </div>
                    </div>
                  </div>
                </Card>

                <Card
                  title={`Editable Settings (${activeId})`}
                  subtitle="Updates defaults.* and verification.* atomically via PUT /settings"
                >
                  <form onSubmit={handleSaveSettings} style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
                    <Input
                      label="Default Workflow"
                      value={defaultWorkflow}
                      onChange={(e) => setDefaultWorkflow(e.target.value)}
                    />
                    <Select
                      label="Execution Mode"
                      value={executionMode}
                      onChange={(e) => setExecutionMode(e.target.value as ExecutionMode)}
                      options={[
                        { value: 'HYBRID', label: 'HYBRID' },
                        { value: 'MANUAL', label: 'MANUAL' },
                        { value: 'AUTOMATIC', label: 'AUTOMATIC' },
                      ]}
                    />
                    <Input
                      label="Preferred Adapter"
                      value={preferredAdapter}
                      onChange={(e) => setPreferredAdapter(e.target.value)}
                    />
                    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: '10px' }}>
                      <Input
                        label="Max Tokens"
                        type="number"
                        min={500}
                        max={200000}
                        value={maxPromptTokens}
                        onChange={(e) => setMaxPromptTokens(e.target.value)}
                      />
                      <Input
                        label="Timeout (s)"
                        type="number"
                        min={5}
                        max={86400}
                        value={taskTimeoutSeconds}
                        onChange={(e) => setTaskTimeoutSeconds(e.target.value)}
                      />
                      <Input
                        label="Max Retries"
                        type="number"
                        min={0}
                        max={10}
                        value={maxRetries}
                        onChange={(e) => setMaxRetries(e.target.value)}
                      />
                    </div>
                    <Checkbox
                      label="Enable Adapter Sandbox"
                      checked={sandboxEnabled}
                      onChange={(e) => setSandboxEnabled(e.target.checked)}
                    />
                    <Checkbox
                      label="Require Independent Verification"
                      checked={requireIndependentVerification}
                      onChange={(e) => setRequireIndependentVerification(e.target.checked)}
                    />
                    <Checkbox
                      label="Allow Experimental Adapters"
                      checked={allowExperimentalAdapters}
                      onChange={(e) => setAllowExperimentalAdapters(e.target.checked)}
                    />
                    <div style={{ display: 'flex', justifyContent: 'flex-end' }}>
                      <Button type="submit" variant="primary" loading={saving}>
                        <Save size={14} />
                        <span>Save Settings</span>
                      </Button>
                    </div>
                  </form>
                </Card>
              </div>
            )}
          </>
        )}
      </section>
    </AuthGate>
  );
};
