import React from 'react';
import styles from './Timeline.module.css';

export interface TimelineEventItem {
  id: string;
  title: string;
  timestamp: string;
  description?: string;
}

export const Timeline: React.FC<{
  items: TimelineEventItem[];
  emptyText?: string;
}> = ({ items, emptyText = 'No timeline events available.' }) => {
  if (items.length === 0) {
    return <p style={{ margin: 0, color: 'var(--fp-text-muted)' }}>{emptyText}</p>;
  }
  return (
    <ol className={styles.timeline}>
      {items.map((item) => (
        <li key={item.id} className={styles.item}>
          <span className={styles.dot} aria-hidden="true" />
          <div className={styles.header}>
            <span className={styles.title}>{item.title}</span>
            <time className={styles.time}>{item.timestamp}</time>
          </div>
          {item.description && <p className={styles.detail}>{item.description}</p>}
        </li>
      ))}
    </ol>
  );
};
