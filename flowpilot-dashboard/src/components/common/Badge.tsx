import React from 'react';
import styles from './Badge.module.css';

export type BadgeTone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

export const Badge: React.FC<{
  tone?: BadgeTone;
  children: React.ReactNode;
  className?: string;
}> = ({ tone = 'neutral', children, className = '' }) => (
  <span className={`${styles.badge} ${styles[tone]} ${className}`.trim()}>{children}</span>
);

const STATUS_TONE_MAP: Record<string, BadgeTone> = {
  COMPLETED: 'success',
  PASSED: 'success',
  APPROVED: 'success',
  PRE_APPROVED: 'success',
  MODIFIED_AND_APPROVED: 'success',
  HEALTHY: 'success',
  RUNNING: 'info',
  SUBMITTED: 'info',
  VERIFYING: 'info',
  READY: 'info',
  WAITING_FOR_APPROVAL: 'warning',
  PAUSED: 'warning',
  PAUSED_FOR_INTERVENTION: 'warning',
  RETRYING: 'warning',
  FAILED: 'danger',
  REJECTED: 'danger',
  UNHEALTHY: 'danger',
  STOPPED: 'neutral',
  SKIPPED: 'neutral',
  PENDING: 'neutral',
};

export const StatusBadge: React.FC<{ status: string }> = ({ status }) => {
  const normalized = (status || 'UNKNOWN').toUpperCase();
  const tone = STATUS_TONE_MAP[normalized] ?? 'neutral';
  return <Badge tone={tone}>{normalized}</Badge>;
};
