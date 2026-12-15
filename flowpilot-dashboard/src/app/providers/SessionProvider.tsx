import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';

export type ThemeMode = 'light' | 'dark';
export type ConnectionState = 'disconnected' | 'connecting' | 'connected' | 'reconnecting' | 'error';
export type UiDensity = 'comfortable' | 'compact';

export interface NotificationItem {
  id: string;
  title: string;
  message: string;
  level: 'info' | 'warning' | 'error' | 'success';
  timestamp: string;
}

export interface ProjectOption {
  projectId: string;
  projectName: string;
}

interface SessionContextValue {
  theme: ThemeMode;
  toggleTheme: () => void;
  setTheme: (theme: ThemeMode) => void;
  density: UiDensity;
  setDensity: (density: UiDensity) => void;
  backendBaseUrl: string;
  setBackendBaseUrl: (url: string) => void;
  /** Session-only in-memory bearer token (never stored in localStorage or sessionStorage). */
  token: string | null;
  setToken: (token: string | null) => void;
  operatorName: string;
  setOperatorName: (name: string) => void;
  selectedProjectId: string;
  setSelectedProjectId: (projectId: string) => void;
  defaultProjectId: string;
  setDefaultProjectId: (projectId: string) => void;
  projects: ProjectOption[];
  setProjects: (projects: ProjectOption[]) => void;
  globalSearch: string;
  setGlobalSearch: (value: string) => void;
  connectionState: ConnectionState;
  setConnectionState: (state: ConnectionState) => void;
  notifications: NotificationItem[];
  pushNotification: (item: Omit<NotificationItem, 'id' | 'timestamp'>) => void;
  clearNotifications: () => void;
  signOut: () => void;
}

const PREFS_KEY = 'flowpilot.ui.preferences.v1';

interface PersistedPreferences {
  theme?: ThemeMode;
  density?: UiDensity;
  backendBaseUrl?: string;
  defaultProjectId?: string;
  operatorName?: string;
}

function loadSafePreferences(): PersistedPreferences {
  try {
    const raw = window.localStorage.getItem(PREFS_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw) as PersistedPreferences;
    // Strip any accidental secret fields if ever externally edited.
    return {
      theme: parsed.theme === 'dark' ? 'dark' : 'light',
      density: parsed.density === 'compact' ? 'compact' : 'comfortable',
      backendBaseUrl: typeof parsed.backendBaseUrl === 'string' ? parsed.backendBaseUrl : '/api/v1',
      defaultProjectId: typeof parsed.defaultProjectId === 'string' ? parsed.defaultProjectId : '',
      operatorName: typeof parsed.operatorName === 'string' ? parsed.operatorName : 'operator',
    };
  } catch {
    return {};
  }
}

const SessionContext = createContext<SessionContextValue | null>(null);

export const SessionProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const initialPrefs = useMemo(() => loadSafePreferences(), []);
  const [theme, setThemeState] = useState<ThemeMode>(initialPrefs.theme ?? 'light');
  const [density, setDensityState] = useState<UiDensity>(initialPrefs.density ?? 'comfortable');
  const [backendBaseUrl, setBackendBaseUrlState] = useState<string>(
    initialPrefs.backendBaseUrl || '/api/v1',
  );
  const [defaultProjectId, setDefaultProjectIdState] = useState<string>(
    initialPrefs.defaultProjectId ?? '',
  );
  const [operatorName, setOperatorNameState] = useState<string>(
    initialPrefs.operatorName || 'operator',
  );

  // Security rule: bearer token is held exclusively in React component state (RAM only).
  const [token, setTokenState] = useState<string | null>(null);
  const [projects, setProjects] = useState<ProjectOption[]>([]);
  const [selectedProjectId, setSelectedProjectId] = useState<string>(
    initialPrefs.defaultProjectId ?? '',
  );
  const [globalSearch, setGlobalSearch] = useState<string>('');
  const [connectionState, setConnectionState] = useState<ConnectionState>('disconnected');
  const [notifications, setNotifications] = useState<NotificationItem[]>([]);

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    document.documentElement.dataset.density = density;
  }, [theme, density]);

  useEffect(() => {
    try {
      const safePrefs: PersistedPreferences = {
        theme,
        density,
        backendBaseUrl,
        defaultProjectId,
        operatorName,
      };
      window.localStorage.setItem(PREFS_KEY, JSON.stringify(safePrefs));
    } catch {
      // Ignore storage quota / privacy mode issues cleanly.
    }
  }, [theme, density, backendBaseUrl, defaultProjectId, operatorName]);

  const setTheme = useCallback((next: ThemeMode) => setThemeState(next), []);
  const toggleTheme = useCallback(
    () => setThemeState((prev) => (prev === 'light' ? 'dark' : 'light')),
    [],
  );
  const setDensity = useCallback((next: UiDensity) => setDensityState(next), []);
  const setBackendBaseUrl = useCallback(
    (next: string) => setBackendBaseUrlState(next.trim() || '/api/v1'),
    [],
  );
  const setDefaultProjectId = useCallback((next: string) => {
    setDefaultProjectIdState(next);
    if (next) {
      setSelectedProjectId(next);
    }
  }, []);
  const setOperatorName = useCallback(
    (next: string) => setOperatorNameState(next.trim() || 'operator'),
    [],
  );
  const setToken = useCallback((next: string | null) => {
    const clean = next && next.trim().length > 0 ? next.trim() : null;
    setTokenState(clean);
    if (!clean) {
      setConnectionState('disconnected');
    }
  }, []);

  const pushNotification = useCallback((item: Omit<NotificationItem, 'id' | 'timestamp'>) => {
    const entry: NotificationItem = {
      ...item,
      id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      timestamp: new Date().toISOString(),
    };
    setNotifications((prev) => [entry, ...prev].slice(0, 30));
  }, []);

  const clearNotifications = useCallback(() => setNotifications([]), []);

  const signOut = useCallback(() => {
    setTokenState(null);
    setProjects([]);
    setConnectionState('disconnected');
  }, []);

  const value = useMemo<SessionContextValue>(
    () => ({
      theme,
      toggleTheme,
      setTheme,
      density,
      setDensity,
      backendBaseUrl,
      setBackendBaseUrl,
      token,
      setToken,
      operatorName,
      setOperatorName,
      selectedProjectId,
      setSelectedProjectId,
      defaultProjectId,
      setDefaultProjectId,
      projects,
      setProjects,
      globalSearch,
      setGlobalSearch,
      connectionState,
      setConnectionState,
      notifications,
      pushNotification,
      clearNotifications,
      signOut,
    }),
    [
      theme,
      toggleTheme,
      setTheme,
      density,
      setDensity,
      backendBaseUrl,
      setBackendBaseUrl,
      token,
      setToken,
      operatorName,
      setOperatorName,
      selectedProjectId,
      defaultProjectId,
      setDefaultProjectId,
      projects,
      globalSearch,
      connectionState,
      notifications,
      pushNotification,
      clearNotifications,
      signOut,
    ],
  );

  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
};

// eslint-disable-next-line react-refresh/only-export-components
export function useSession(): SessionContextValue {
  const ctx = useContext(SessionContext);
  if (!ctx) {
    throw new Error('useSession must be used within SessionProvider');
  }
  return ctx;
}
