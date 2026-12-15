import React, { useCallback, useEffect, useState } from 'react';
import { Check, Play, RefreshCw, X } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { useSession } from '../../app/providers/SessionProvider';
import { useSseEvents } from '../../app/providers/SseProvider';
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
  Modal,
  useToast,
} from '../../components/feedback';
import { Checkbox, Input } from '../../components/forms';
import { CodeBlock } from '../../components/charts';
import { useDashboardApi } from '../../hooks/useDashboardApi';
import { ApiError, approvalsApi, executionsApi } from '../../services/api';
import type { ApprovalQueue, PendingApprovalItem } from '../../types/api';

export const ApprovalsPage: React.FC = () => {
  const navigate = useNavigate();
  const { selectedProjectId, operatorName } = useSession();
  const { events: sseEvents } = useSseEvents();
  const { client, isAuthenticated } = useDashboardApi();
  const { addToast } = useToast();

  const [queue, setQueue] = useState<ApprovalQueue | null>(null);
  const [selectedItem, setSelectedItem] = useState<PendingApprovalItem | null>(null);
  const [decidedBy, setDecidedBy] = useState(operatorName);
  const [comment, setComment] = useState('');
  const [loading, setLoading] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Separate explicit post-approval resume state (never auto-invoked)
  const [approvedRunReadyForResume, setApprovedRunReadyForResume] = useState<string | null>(null);
  const [resumeOpen, setResumeOpen] = useState(false);
  const [resumeOwner, setResumeOwner] = useState(operatorName);
  const [forceClaim, setForceClaim] = useState(false);
  const [resetRetries, setResetRetries] = useState(false);
  const [remediationNote, setRemediationNote] = useState('');

  const loadApprovals = useCallback(async () => {
    if (!isAuthenticated) return;
    setLoading(true);
    setError(null);
    try {
      const data = await approvalsApi.listApprovals(client, {
        projectId: selectedProjectId || undefined,
      });
      setQueue(data);
      setSelectedItem((prev) => {
        if (!prev) return data.pendingApprovals[0] ?? null;
        return data.pendingApprovals.find((p) => p.approvalId === prev.approvalId)
          ?? data.pendingApprovals[0]
          ?? null;
      });
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load approval queue.');
    } finally {
      setLoading(false);
    }
  }, [client, isAuthenticated, selectedProjectId]);

  useEffect(() => {
    void loadApprovals();
  }, [loadApprovals]);

  const latestApprovalSse = sseEvents.find(
    (e) => e.eventType === 'APPROVAL_REQUESTED' || e.eventType === 'APPROVAL_DECIDED',
  );
  useEffect(() => {
    if (latestApprovalSse) {
      void loadApprovals();
    }
  }, [latestApprovalSse, loadApprovals]);

  const handleDecision = async (approved: boolean) => {
    if (!selectedItem || submitting) return;
    if (!decidedBy.trim()) {
      setError('Operator identity (decidedBy) is required.');
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      const res = approved
        ? await approvalsApi.approveTask(client, selectedItem.approvalId, {
            decidedBy: decidedBy.trim(),
            comment: comment.trim() || undefined,
          })
        : await approvalsApi.rejectTask(client, selectedItem.approvalId, {
            decidedBy: decidedBy.trim(),
            comment: comment.trim() || undefined,
          });

      setComment('');
      if (approved) {
        // Explicit HITL contract: approval persists PRE_APPROVED, resume stays separate!
        setApprovedRunReadyForResume(res.runId);
        addToast({
          tone: 'success',
          title: `Task ${res.taskId} pre-approved`,
          description: 'Decision persisted. Click Resume Execution separately when ready to continue.',
        });
      } else {
        setApprovedRunReadyForResume(null);
        addToast({
          tone: 'warning',
          title: `Task ${res.taskId} rejected`,
          description: 'Rejection audited without resuming dependent tasks.',
        });
      }
      await loadApprovals();
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'Failed to submit approval decision.';
      setError(msg);
      addToast({ tone: 'error', title: 'Approval action failed', description: msg });
    } finally {
      setSubmitting(false);
    }
  };

  const handleExplicitResume = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!approvedRunReadyForResume || submitting) return;
    setSubmitting(true);
    setError(null);
    try {
      const res = await executionsApi.resumeExecution(client, approvedRunReadyForResume, {
        ownerId: resumeOwner.trim() || operatorName,
        forceClaim,
        resetRetries,
        remediationNote: remediationNote.trim() || undefined,
      });
      setResumeOpen(false);
      setApprovedRunReadyForResume(null);
      addToast({
        tone: 'info',
        title: 'Execution resumed',
        description: res.message,
      });
      navigate(`/executions/${encodeURIComponent(res.runId)}`);
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'Failed to resume execution.';
      setError(msg);
      addToast({ tone: 'error', title: 'Resume failed', description: msg });
    } finally {
      setSubmitting(false);
    }
  };

  const pending = queue?.pendingApprovals ?? [];
  const history = queue?.history ?? [];

  return (
    <AuthGate>
      <section style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
        <Breadcrumb items={[{ label: 'Dashboard', to: '/overview' }, { label: 'Approvals' }]} />

        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px', flexWrap: 'wrap' }}>
          <div>
            <h1 style={{ margin: 0, fontSize: '1.375rem' }}>Operator Approvals</h1>
            <p style={{ margin: '4px 0 0', color: 'var(--fp-text-secondary)', fontSize: '0.875rem' }}>
              Review gated MANUAL/HYBRID tasks, inspect prompt previews, and submit explicit approval decisions.
            </p>
          </div>
          <Button size="sm" onClick={() => void loadApprovals()} loading={loading}>
            <RefreshCw size={14} />
            <span>Refresh</span>
          </Button>
        </div>

        {approvedRunReadyForResume && (
          <Card
            title="Approval Recorded — Explicit Resume Available"
            subtitle="FLOWPILOT never auto-resumes after approval; confirm resume below to continue the paused workflow run."
            actions={
              <div style={{ display: 'flex', gap: '8px' }}>
                <Button size="sm" variant="primary" onClick={() => setResumeOpen(true)}>
                  <Play size={14} />
                  <span>Resume Execution</span>
                </Button>
                <Button
                  size="sm"
                  variant="ghost"
                  onClick={() => navigate(`/executions/${encodeURIComponent(approvedRunReadyForResume)}`)}
                >
                  Open Run
                </Button>
              </div>
            }
          >
            <div className="mono" style={{ fontSize: '0.8125rem' }}>
              Paused Run Ready: {approvedRunReadyForResume}
            </div>
          </Card>
        )}

        {error && <ErrorState message={error} onRetry={() => void loadApprovals()} />}

        {loading && !queue ? (
          <LoadingState label="Loading approval queue..." />
        ) : (
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))',
              gap: '20px',
              alignItems: 'start',
            }}
          >
            <Card title={`Pending Gates (${pending.length})`}>
              {pending.length === 0 ? (
                <EmptyState
                  title="No pending approval gates"
                  description="Gated MANUAL or HYBRID tasks awaiting operator approval appear here."
                />
              ) : (
                <DataTable
                  rowKey={(a) => a.approvalId}
                  rows={pending}
                  onRowClick={(a) => setSelectedItem(a)}
                  columns={[
                    {
                      key: 'task',
                      header: 'Task',
                      render: (a) => (
                        <div>
                          <span className="mono" style={{ fontWeight: 600 }}>
                            {a.taskId}
                          </span>
                          <div style={{ fontSize: '0.8125rem' }}>{a.taskTitle}</div>
                        </div>
                      ),
                    },
                    { key: 'mode', header: 'Mode', render: (a) => <Badge>{a.executionMode}</Badge> },
                    {
                      key: 'run',
                      header: 'Execution',
                      render: (a) => <span className="mono">{a.executionId.slice(0, 10)}</span>,
                    },
                  ]}
                />
              )}
            </Card>

            <Card
              title={
                selectedItem
                  ? `Review: ${selectedItem.taskId} (${selectedItem.taskTitle})`
                  : 'Approval Inspector'
              }
              subtitle={
                selectedItem
                  ? `Execution ${selectedItem.executionId} · Phase ${selectedItem.phase}`
                  : 'Select a pending approval item'
              }
            >
              {!selectedItem ? (
                <EmptyState
                  title="Nothing selected"
                  description="Select a pending gate from the queue to inspect its rendered prompt preview."
                />
              ) : (
                <div style={{ display: 'flex', flexDirection: 'column', gap: '14px' }}>
                  <div style={{ fontSize: '0.875rem' }}>
                    <strong>Gate Reason:</strong> {selectedItem.reason}
                  </div>
                  <CodeBlock
                    title="Redacted Rendered Prompt Preview"
                    content={selectedItem.promptPreview ?? 'No rendered prompt preview recorded for this task yet.'}
                  />
                  <Input
                    label="Decided By (Operator ID)"
                    value={decidedBy}
                    onChange={(e) => setDecidedBy(e.target.value)}
                    maxLength={128}
                  />
                  <Input
                    label="Comment / Rationale (optional)"
                    value={comment}
                    onChange={(e) => setComment(e.target.value)}
                    maxLength={2000}
                    placeholder="Document review notes..."
                  />
                  <div style={{ display: 'flex', gap: '10px', justifyContent: 'flex-end', flexWrap: 'wrap' }}>
                    <Button
                      variant="danger"
                      loading={submitting}
                      onClick={() => void handleDecision(false)}
                    >
                      <X size={14} />
                      <span>Reject</span>
                    </Button>
                    <Button
                      variant="primary"
                      loading={submitting}
                      onClick={() => void handleDecision(true)}
                    >
                      <Check size={14} />
                      <span>Approve</span>
                    </Button>
                  </div>
                </div>
              )}
            </Card>
          </div>
        )}

        <Card title={`Decision Audit History (${history.length})`}>
          <DataTable
            rowKey={(h) => h.approvalId}
            rows={history}
            emptyMessage="No approval decisions recorded yet."
            columns={[
              { key: 'task', header: 'Task ID', render: (h) => <span className="mono">{h.taskId}</span> },
              { key: 'decision', header: 'Decision', render: (h) => <StatusBadge status={h.decision} /> },
              { key: 'by', header: 'Decided By', render: (h) => h.decidedBy },
              { key: 'comment', header: 'Comment', render: (h) => h.comment ?? '-' },
              { key: 'at', header: 'Decided At', render: (h) => <span className="mono">{h.decidedAt}</span> },
            ]}
          />
        </Card>

        <Modal
          open={resumeOpen}
          title="Resume Approved Execution"
          onClose={() => setResumeOpen(false)}
          footer={
            <>
              <Button variant="secondary" onClick={() => setResumeOpen(false)}>
                Cancel
              </Button>
              <Button type="submit" form="approval-resume-form" variant="primary" loading={submitting}>
                Confirm Resume
              </Button>
            </>
          }
        >
          <form
            id="approval-resume-form"
            onSubmit={handleExplicitResume}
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
              label="Force Claim Expired/Held Lease"
              checked={forceClaim}
              onChange={(e) => setForceClaim(e.target.checked)}
            />
            <Checkbox
              label="Reset Failed Task Retry Counters"
              checked={resetRetries}
              onChange={(e) => setResetRetries(e.target.checked)}
            />
          </form>
        </Modal>
      </section>
    </AuthGate>
  );
};
