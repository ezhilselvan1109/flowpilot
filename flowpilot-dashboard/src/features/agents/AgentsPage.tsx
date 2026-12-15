import React, { useCallback, useEffect, useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { useSession } from '../../app/providers/SessionProvider';
import { Badge, Breadcrumb, Button, Card, StatusBadge } from '../../components/common';
import { AuthGate, EmptyState, ErrorState, LoadingState } from '../../components/feedback';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError, agentsApi } from '../../services/api';
import type { AgentAdapterStatus } from '../../types/api';

export const AgentsPage: React.FC = () => {
  const { selectedProjectId } = useSession();
  const { client, isAuthenticated } = useDashboardApi();

  const [agents, setAgents] = useState<AgentAdapterStatus[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadAgents = useCallback(async () => {
    if (!isAuthenticated) return;
    setLoading(true);
    setError(null);
    try {
      const data = await agentsApi.listAgents(client, selectedProjectId || undefined);
      setAgents(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load agent adapters.');
    } finally {
      setLoading(false);
    }
  }, [client, isAuthenticated, selectedProjectId]);

  useEffect(() => {
    void loadAgents();
  }, [loadAgents]);

  return (
    <AuthGate>
      <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
        <Breadcrumb items={[{ label: 'Dashboard', to: '/overview' }, { label: 'Agents' }]} />

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
          <div>
            <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Agent Adapters</h1>
            <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
              Registered <code>AgentAdapter</code> capability and health telemetry (secrets and credentials redacted by server).
            </p>
          </div>
          <Button size="sm" onClick={() => void loadAgents()} loading={loading}>
            <RefreshCw size={14} />
            <span>Refresh</span>
          </Button>
        </div>

        {error && <ErrorState message={error} onRetry={() => void loadAgents()} />}

        {loading && agents.length === 0 ? (
          <LoadingState label="Inspecting registered agent adapters..." />
        ) : agents.length === 0 ? (
          <EmptyState title="No adapters reported" description="No ServiceLoader adapters found on flowpilot-server." />
        ) : (
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))',
              gap: '16px',
            }}
          >
            {agents.map((agent) => (
              <Card
                key={agent.adapterId}
                title={<span className="mono">{agent.adapterId}</span>}
                subtitle={`Type: ${agent.adapterType} · Max prompt: ${agent.capabilities.maxPromptChars.toLocaleString()} chars`}
                actions={<StatusBadge status={agent.healthy ? 'HEALTHY' : 'UNHEALTHY'} />}
              >
                <div style={{ display: 'flex', flexDirection: 'column', gap: '10px', fontSize: '0.8125rem' }}>
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: '6px' }}>
                    <Badge tone={agent.enabled ? 'success' : 'neutral'}>
                      {agent.enabled ? 'Enabled' : 'Disabled'}
                    </Badge>
                    {agent.experimental && <Badge tone="warning">Experimental</Badge>}
                    {agent.capabilities.supportsStreaming && <Badge tone="info">Streaming</Badge>}
                    {agent.capabilities.supportsCancellation && <Badge>Cancellation</Badge>}
                    {agent.capabilities.supportsSandbox && <Badge>Sandbox</Badge>}
                  </div>
                  <p style={{ margin: 0, color: 'var(--fp-text-secondary)' }}>{agent.healthSummary}</p>
                  {agent.lastRunId && (
                    <div className="mono" style={{ fontSize: '0.75rem', color: 'var(--fp-text-muted)' }}>
                      Last: {agent.lastTaskId ?? '-'} ({agent.lastAgentStatus ?? '-'})
                    </div>
                  )}
                </div>
              </Card>
            ))}
          </div>
        )}
      </section>
    </AuthGate>
  );
};
