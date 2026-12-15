import React, { useState } from 'react';
import { KeyRound } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useSession } from '../../app/providers/SessionProvider';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError } from '../../services/api';
import { Button, Card } from '../common';
import { Input } from '../forms';
import { ErrorState } from './Feedback';

export const AuthGate: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { backendBaseUrl, token } = useSession();
  const { connectAndSyncProjects } = useDashboardApi();

  const [urlInput, setUrlInput] = useState(backendBaseUrl);
  const [tokenInput, setTokenInput] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  if (token) {
    return <>{children}</>;
  }

  const handleConnect = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!tokenInput.trim()) {
      setErrorMsg('Enter the local bearer token printed when starting flowpilot-server.');
      return;
    }
    setSubmitting(true);
    setErrorMsg(null);
    try {
      await connectAndSyncProjects(urlInput, tokenInput);
      setTokenInput('');
    } catch (err) {
      setErrorMsg(err instanceof ApiError ? err.message : 'Unable to connect to backend.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div style={{ maxWidth: '520px', margin: '32px auto' }}>
      <Card
        title={
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}>
            <KeyRound size={17} />
            Connect to FLOWPILOT Backend
          </span>
        }
        subtitle="Session bearer tokens remain strictly in memory and are never written to browser storage."
      >
        <form onSubmit={handleConnect} style={{ display: 'flex', flexDirection: 'column', gap: '14px' }}>
          {errorMsg && <ErrorState title="Authentication failed" message={errorMsg} />}
          <Input
            label="Backend API Base URL"
            value={urlInput}
            onChange={(e) => setUrlInput(e.target.value)}
            placeholder="http://127.0.0.1:8080/api/v1"
          />
          <Input
            label="Session Bearer Token"
            type="password"
            autoComplete="off"
            value={tokenInput}
            onChange={(e) => setTokenInput(e.target.value)}
            placeholder="Paste token from flowpilot-server stdout or server.yaml"
          />
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: '12px' }}>
            <Link to="/settings" style={{ fontSize: '0.8125rem', color: 'var(--fp-accent-primary)' }}>
              Open full connection & UI settings
            </Link>
            <Button type="submit" variant="primary" loading={submitting}>
              Connect Session
            </Button>
          </div>
        </form>
      </Card>
    </div>
  );
};
