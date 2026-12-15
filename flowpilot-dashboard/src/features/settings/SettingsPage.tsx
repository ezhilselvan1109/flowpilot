import React, { useState } from 'react';
import { ShieldCheck } from 'lucide-react';
import { useSession } from '../../app/providers/SessionProvider';
import { Badge, Breadcrumb, Button, Card } from '../../components/common';
import { ErrorState, useToast } from '../../components/feedback';
import { Input, Select } from '../../components/forms';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError } from '../../services/api';

export const SettingsPage: React.FC = () => {
  const {
    theme,
    setTheme,
    density,
    setDensity,
    backendBaseUrl,
    token,
    operatorName,
    setOperatorName,
    defaultProjectId,
    setDefaultProjectId,
    projects,
    connectionState,
    signOut,
  } = useSession();
  const { connectAndSyncProjects } = useDashboardApi();
  const { addToast } = useToast();

  const [urlInput, setUrlInput] = useState(backendBaseUrl);
  const [tokenInput, setTokenInput] = useState('');
  const [operatorInput, setOperatorInput] = useState(operatorName);
  const [connecting, setConnecting] = useState(false);
  const [connectError, setConnectError] = useState<string | null>(null);

  const handleConnect = async (e: React.FormEvent) => {
    e.preventDefault();
    const candidate = tokenInput.trim() || token || '';
    if (!candidate) {
      setConnectError('Enter a local bearer token to authenticate with flowpilot-server.');
      return;
    }
    setConnecting(true);
    setConnectError(null);
    try {
      const loaded = await connectAndSyncProjects(urlInput, candidate);
      setTokenInput('');
      addToast({
        tone: 'success',
        title: 'Backend connected',
        description: `Loaded ${loaded.length} registered project(s).`,
      });
    } catch (err) {
      setConnectError(
        err instanceof ApiError ? err.message : 'Unable to connect to the backend API.',
      );
    } finally {
      setConnecting(false);
    }
  };

  const handleClearToken = () => {
    signOut();
    setTokenInput('');
    setConnectError(null);
    addToast({
      tone: 'info',
      title: 'Session token cleared',
      description: 'In-memory authentication cleared for this tab.',
    });
  };

  return (
    <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
      <Breadcrumb items={[{ label: 'Dashboard', to: '/overview' }, { label: 'Settings' }]} />

      <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: '12px' }}>
        <div>
          <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Settings & Connection</h1>
          <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
            Configure backend connectivity, session authentication, theme, and display preferences.
          </p>
        </div>
        <Badge tone={token ? 'success' : 'neutral'}>
          <ShieldCheck size={13} />
          {token ? `Session Authenticated (${connectionState})` : 'Unauthenticated'}
        </Badge>
      </div>

      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))',
          gap: '20px',
        }}
      >
        <Card
          title="Backend Connection & Session Auth"
          subtitle="Tokens stay strictly in JavaScript memory and vanish on page reload or sign-out."
        >
          <form onSubmit={handleConnect} style={{ display: 'flex', flexDirection: 'column', gap: '14px' }}>
            {connectError && <ErrorState title="Connection failed" message={connectError} />}
            <Input
              label="Backend Base URL"
              value={urlInput}
              onChange={(e) => setUrlInput(e.target.value)}
              hint="Use /api/v1 via Vite dev proxy or http://127.0.0.1:8080/api/v1 directly."
            />
            <Input
              label="Bearer Token (Session Memory Only)"
              type="password"
              autoComplete="off"
              value={tokenInput}
              onChange={(e) => setTokenInput(e.target.value)}
              placeholder={
                token ? 'Active in memory (paste new token to rotate)' : 'Paste bearer token'
              }
              hint="Never persisted to localStorage, sessionStorage, or query strings."
            />
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '10px', justifyContent: 'flex-end' }}>
              {token && (
                <Button variant="secondary" onClick={handleClearToken}>
                  Clear Session Token
                </Button>
              )}
              <Button type="submit" variant="primary" loading={connecting}>
                {token ? 'Verify & Sync Connection' : 'Connect Session'}
              </Button>
            </div>
          </form>
        </Card>

        <Card title="UI & Workspace Preferences" subtitle="Non-secret preferences for this browser.">
          <div style={{ display: 'flex', flexDirection: 'column', gap: '14px' }}>
            <Select
              label="Theme"
              value={theme}
              onChange={(e) => setTheme(e.target.value as 'light' | 'dark')}
              options={[
                { value: 'light', label: 'Light' },
                { value: 'dark', label: 'Dark' },
              ]}
            />
            <Select
              label="Display Density"
              value={density}
              onChange={(e) => setDensity(e.target.value as 'comfortable' | 'compact')}
              options={[
                { value: 'comfortable', label: 'Comfortable' },
                { value: 'compact', label: 'Compact' },
              ]}
            />
            <Input
              label="Operator Identity"
              value={operatorInput}
              onChange={(e) => {
                setOperatorInput(e.target.value);
                setOperatorName(e.target.value);
              }}
              hint="Used as default ownerId/decidedBy when launching runs or submitting approvals."
            />
            <Select
              label="Default Project"
              value={defaultProjectId}
              onChange={(e) => setDefaultProjectId(e.target.value)}
              options={[
                { value: '', label: 'First registered project' },
                ...projects.map((p) => ({
                  value: p.projectId,
                  label: `${p.projectName} (${p.projectId})`,
                })),
              ]}
            />
          </div>
        </Card>
      </div>
    </section>
  );
};
