import React from 'react';
import { AlertTriangle, Inbox } from 'lucide-react';
import { Button } from '../common/Button';
import styles from './Feedback.module.css';

export const Skeleton: React.FC<{ width?: string; height?: string }> = ({
  width = '100%',
  height = '16px',
}) => <div className={styles.skeleton} style={{ width, height }} aria-hidden="true" />;

export const LoadingState: React.FC<{ label?: string }> = ({ label = 'Loading data...' }) => (
  <div className={styles.stateBox} role="status" aria-busy="true">
    <div className={styles.spinner} aria-hidden="true" />
    <p className={styles.stateText}>{label}</p>
  </div>
);

export const EmptyState: React.FC<{
  title: string;
  description: string;
  action?: React.ReactNode;
}> = ({ title, description, action }) => (
  <div className={styles.stateBox}>
    <Inbox size={26} color="var(--fp-text-muted)" aria-hidden="true" />
    <h3 className={styles.stateTitle}>{title}</h3>
    <p className={styles.stateText}>{description}</p>
    {action}
  </div>
);

export const ErrorState: React.FC<{
  title?: string;
  message: string;
  details?: string[];
  onRetry?: () => void;
}> = ({ title = 'Unable to load resource', message, details, onRetry }) => (
  <div className={`${styles.stateBox} ${styles.errorBox}`} role="alert">
    <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
      <AlertTriangle size={18} aria-hidden="true" />
      <h3 className={styles.stateTitle}>{title}</h3>
    </div>
    <p className={styles.stateText}>{message}</p>
    {details && details.length > 0 && (
      <ul style={{ margin: 0, paddingLeft: '18px', fontSize: '0.8125rem' }}>
        {details.map((d, idx) => (
          <li key={idx}>{d}</li>
        ))}
      </ul>
    )}
    {onRetry && (
      <Button size="sm" variant="secondary" onClick={onRetry}>
        Retry
      </Button>
    )}
  </div>
);
