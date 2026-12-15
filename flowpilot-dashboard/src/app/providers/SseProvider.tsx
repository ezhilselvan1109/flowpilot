import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { useToast } from '../../components/feedback';
import { AuthenticatedSseClient } from '../../services/sse/eventStream';
import type { DashboardSseEvent } from '../../types/api';
import { useSession } from './SessionProvider';

interface SseContextValue {
  events: DashboardSseEvent[];
  lastHeartbeatAt: string | null;
  clearEvents: () => void;
}

const SseContext = createContext<SseContextValue | null>(null);
const MAX_EVENTS = 300;

export const SseProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const {
    backendBaseUrl,
    token,
    setToken,
    setConnectionState,
    pushNotification,
  } = useSession();
  const { addToast } = useToast();

  const [events, setEvents] = useState<DashboardSseEvent[]>([]);
  const [lastHeartbeatAt, setLastHeartbeatAt] = useState<string | null>(null);
  const seenIdsRef = useRef<Set<string>>(new Set());

  const clearEvents = useCallback(() => {
    seenIdsRef.current.clear();
    setEvents([]);
  }, []);

  useEffect(() => {
    if (!token) {
      seenIdsRef.current.clear();
      setEvents([]);
      setLastHeartbeatAt(null);
      return;
    }

    const sse = new AuthenticatedSseClient({
      baseUrl: backendBaseUrl,
      token,
      onStatusChange: setConnectionState,
      onHeartbeat: setLastHeartbeatAt,
      onUnauthorized: () => {
        setToken(null);
        pushNotification({
          level: 'error',
          title: 'SSE authentication rejected',
          message: 'Re-enter your local bearer token in Settings to resume live streaming.',
        });
      },
      onEvent: (evt) => {
        if (evt.eventId && seenIdsRef.current.has(evt.eventId)) {
          return;
        }
        if (evt.eventId) {
          seenIdsRef.current.add(evt.eventId);
          if (seenIdsRef.current.size > 1000) {
            const first = seenIdsRef.current.values().next().value;
            if (first !== undefined) {
              seenIdsRef.current.delete(first);
            }
          }
        }
        setEvents((prev) => [evt, ...prev].slice(0, MAX_EVENTS));

        if (evt.eventType === 'APPROVAL_REQUESTED') {
          const msg = `${evt.taskId ?? 'Task'} requires operator approval`;
          pushNotification({
            level: 'warning',
            title: 'Approval Requested',
            message: msg,
          });
          addToast({
            tone: 'warning',
            title: 'Approval Required',
            description: msg,
          });
        } else if (evt.eventType === 'RUN_FAILED') {
          pushNotification({
            level: 'error',
            title: 'Run Failed',
            message: evt.message || `Execution ${evt.runId ?? ''} failed`,
          });
        }
      },
    });

    sse.start();
    return () => sse.stop();
  }, [addToast, backendBaseUrl, pushNotification, setConnectionState, setToken, token]);

  const value = useMemo(
    () => ({ events, lastHeartbeatAt, clearEvents }),
    [clearEvents, events, lastHeartbeatAt],
  );

  return <SseContext.Provider value={value}>{children}</SseContext.Provider>;
};

// eslint-disable-next-line react-refresh/only-export-components
export function useSseEvents(): SseContextValue {
  const ctx = useContext(SseContext);
  if (!ctx) {
    throw new Error('useSseEvents must be used within SseProvider');
  }
  return ctx;
}
