import React, { useId } from 'react';
import { Search, X } from 'lucide-react';
import styles from './FormControls.module.css';

export interface InputProps extends React.InputHTMLAttributes<HTMLInputElement> {
  label?: string;
  hint?: string;
  error?: string;
}

export const Input: React.FC<InputProps> = ({
  label,
  hint,
  error,
  id,
  className = '',
  ...rest
}) => {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  return (
    <div className={styles.field}>
      {label && (
        <label htmlFor={inputId} className={styles.label}>
          {label}
        </label>
      )}
      <input
        id={inputId}
        aria-invalid={error ? true : undefined}
        className={`${styles.control} ${error ? styles.controlError : ''} ${className}`.trim()}
        {...rest}
      />
      {hint && !error && <span className={styles.hint}>{hint}</span>}
      {error && (
        <span className={styles.error} role="alert">
          {error}
        </span>
      )}
    </div>
  );
};

export const SearchInput: React.FC<{
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
  maxLength?: number;
  ariaLabel?: string;
}> = ({
  value,
  onChange,
  placeholder = 'Search...',
  maxLength = 200,
  ariaLabel = 'Search',
}) => (
  <div className={styles.searchWrap}>
    <Search size={15} className={styles.searchIcon} aria-hidden="true" />
    <input
      type="search"
      aria-label={ariaLabel}
      placeholder={placeholder}
      maxLength={maxLength}
      value={value}
      onChange={(e) => onChange(e.target.value)}
      className={`${styles.control} ${styles.searchInput}`}
    />
    {value.length > 0 && (
      <button
        type="button"
        className={styles.clearBtn}
        aria-label="Clear search"
        onClick={() => onChange('')}
      >
        <X size={14} />
      </button>
    )}
  </div>
);

export interface SelectOption {
  value: string;
  label: string;
}

export interface SelectProps extends React.SelectHTMLAttributes<HTMLSelectElement> {
  label?: string;
  options: SelectOption[];
  hint?: string;
  error?: string;
}

export const Select: React.FC<SelectProps> = ({
  label,
  options,
  hint,
  error,
  id,
  className = '',
  ...rest
}) => {
  const generatedId = useId();
  const selectId = id ?? generatedId;
  return (
    <div className={styles.field}>
      {label && (
        <label htmlFor={selectId} className={styles.label}>
          {label}
        </label>
      )}
      <select
        id={selectId}
        aria-invalid={error ? true : undefined}
        className={`${styles.control} ${error ? styles.controlError : ''} ${className}`.trim()}
        {...rest}
      >
        {options.map((opt) => (
          <option key={opt.value} value={opt.value}>
            {opt.label}
          </option>
        ))}
      </select>
      {hint && !error && <span className={styles.hint}>{hint}</span>}
      {error && (
        <span className={styles.error} role="alert">
          {error}
        </span>
      )}
    </div>
  );
};

export interface CheckboxProps extends Omit<React.InputHTMLAttributes<HTMLInputElement>, 'type'> {
  label: string;
  hint?: string;
}

export const Checkbox: React.FC<CheckboxProps> = ({ label, hint, id, ...rest }) => {
  const generatedId = useId();
  const checkboxId = id ?? generatedId;
  return (
    <div className={styles.field}>
      <label htmlFor={checkboxId} className={styles.checkboxRow}>
        <input id={checkboxId} type="checkbox" className={styles.checkboxInput} {...rest} />
        <span>
          <span>{label}</span>
          {hint && (
            <span className={styles.hint} style={{ display: 'block' }}>
              {hint}
            </span>
          )}
        </span>
      </label>
    </div>
  );
};
