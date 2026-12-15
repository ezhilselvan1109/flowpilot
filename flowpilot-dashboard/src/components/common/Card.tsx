import React from 'react';
import styles from './Card.module.css';

export const Card: React.FC<{
  title?: React.ReactNode;
  subtitle?: React.ReactNode;
  actions?: React.ReactNode;
  children: React.ReactNode;
  className?: string;
}> = ({ title, subtitle, actions, children, className = '' }) => (
  <section className={`${styles.card} ${className}`.trim()}>
    {(title || subtitle || actions) && (
      <header className={styles.header}>
        <div>
          {title && <h2 className={styles.title}>{title}</h2>}
          {subtitle && <p className={styles.subtitle}>{subtitle}</p>}
        </div>
        {actions && <div>{actions}</div>}
      </header>
    )}
    <div className={styles.body}>{children}</div>
  </section>
);

export const StatCard: React.FC<{
  label: string;
  value: string | number;
  detail?: string;
  icon?: React.ReactNode;
}> = ({ label, value, detail, icon }) => (
  <div className={styles.statCard}>
    <div className={styles.statTop}>
      <span>{label}</span>
      {icon}
    </div>
    <div className={styles.statValue}>{value}</div>
    {detail && <div className={styles.statMeta}>{detail}</div>}
  </div>
);
