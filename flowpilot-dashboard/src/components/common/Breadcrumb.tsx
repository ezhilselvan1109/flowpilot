import React from 'react';
import { Link } from 'react-router-dom';
import { ChevronRight } from 'lucide-react';

export interface BreadcrumbItem {
  label: string;
  to?: string;
}

export const Breadcrumb: React.FC<{ items: BreadcrumbItem[] }> = ({ items }) => (
  <nav
    aria-label="Page breadcrumb"
    style={{
      display: 'flex',
      alignItems: 'center',
      gap: '6px',
      fontSize: '0.8125rem',
      color: 'var(--fp-text-muted)',
      marginBottom: '8px',
    }}
  >
    {items.map((item, idx) => (
      <React.Fragment key={item.label + idx}>
        {idx > 0 && <ChevronRight size={14} aria-hidden="true" />}
        {item.to && idx < items.length - 1 ? (
          <Link to={item.to}>{item.label}</Link>
        ) : (
          <span
            aria-current={idx === items.length - 1 ? 'page' : undefined}
            style={{ color: 'var(--fp-text-primary)', fontWeight: 600 }}
          >
            {item.label}
          </span>
        )}
      </React.Fragment>
    ))}
  </nav>
);
