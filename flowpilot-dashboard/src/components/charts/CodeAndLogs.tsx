import React, { useState } from 'react';
import { Check, Copy } from 'lucide-react';
import { Button } from '../common/Button';
import styles from './CodeAndLogs.module.css';

export const CodeBlock: React.FC<{ title?: string; content: string }> = ({ title, content }) => {
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(content);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      // Clipboard API may be blocked in insecure contexts.
    }
  };

  return (
    <div className={styles.codeContainer}>
      <div className={styles.codeHeader}>
        <span className="mono">{title ?? 'Output'}</span>
        <Button size="sm" variant="ghost" onClick={handleCopy} style={{ color: '#e2e8f0' }}>
          {copied ? <Check size={14} /> : <Copy size={14} />}
          <span>{copied ? 'Copied' : 'Copy'}</span>
        </Button>
      </div>
      <pre className={styles.codePre}>{content}</pre>
    </div>
  );
};

export interface LogLineItem {
  id: string;
  timestamp: string;
  level: string;
  taskId?: string | null;
  source?: string | null;
  message: string;
}

export const LogViewer: React.FC<{
  entries: LogLineItem[];
  emptyText?: string;
}> = ({ entries, emptyText = 'No execution log lines recorded yet.' }) => {
  const [levelFilter, setLevelFilter] = useState<string>('ALL');

  const visible =
    levelFilter === 'ALL' ? entries : entries.filter((e) => e.level.toUpperCase() === levelFilter);

  return (
    <div className={styles.logPanel}>
      <div className={styles.logToolbar}>
        <span style={{ fontSize: '0.75rem', color: '#cbd5e1' }}>
          Logs ({visible.length}/{entries.length})
        </span>
        <select
          aria-label="Filter log level"
          className={styles.logSelect}
          value={levelFilter}
          onChange={(e) => setLevelFilter(e.target.value)}
        >
          <option value="ALL">All levels</option>
          <option value="INFO">INFO</option>
          <option value="WARN">WARN</option>
          <option value="ERROR">ERROR</option>
        </select>
      </div>
      <div className={styles.logStream} role="log" aria-live="polite">
        {visible.length === 0 ? (
          <div style={{ color: '#94a3b8' }}>{emptyText}</div>
        ) : (
          visible.map((entry) => {
            const levelUpper = entry.level.toUpperCase();
            const levelClass =
              levelUpper === 'ERROR'
                ? styles.logLevelERROR
                : levelUpper === 'WARN'
                  ? styles.logLevelWARN
                  : styles.logLevelINFO;
            return (
              <div key={entry.id} className={styles.logLine}>
                <span className={styles.logTime}>{entry.timestamp}</span>
                <span className={levelClass}>{levelUpper}</span>
                <span className={styles.logTask}>{entry.taskId ?? entry.source ?? '-'}</span>
                <span>{entry.message}</span>
              </div>
            );
          })
        )}
      </div>
    </div>
  );
};
