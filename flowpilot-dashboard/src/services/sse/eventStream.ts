import type { ConnectionState } from '../../app/providers/SessionProvider';
import type { DashboardSseEvent } from '../../types/api';
import { normalizeBaseUrl } from '../api/apiClient';
import { parseDashboardSseEvent, SseFrameParser } from './eventParser';

export interface SseStreamOptions {
  baseUrl: string;
  token: string;
  projectId?: string;
  executionId?: string;
  onEvent: (event: DashboardSseEvent) => void;
  onHeartbeat?: (occurredAt: string) => void;
  onStatusChange?: (state: ConnectionState) => void;
  onUnauthorized?: () => void;
  initialDelayMs?: number;
  maxDelayMs?: number;
}

export class AuthenticatedSseClient {
  private readonly options: SseStreamOptions;
  private controller: AbortController | null = null;
  private reconnectTimer: number | null = null;
  private stopped = false;
  private lastEventId: string | null = null;
  private attempt = 0;

  constructor(options: SseStreamOptions) {
    this.options = options;
  }

  start(): void {
    this.stopped = false;
    void this.connect();
  }

  stop(): void {
    this.stopped = true;
    if (this.reconnectTimer !== null) {
      window.clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    if (this.controller) {
      this.controller.abort();
      this.controller = null;
    }
  }

  getLastEventId(): string | null {
    return this.lastEventId;
  }

  private async connect(): Promise<void> {
    if (this.stopped) return;

    this.options.onStatusChange?.(this.attempt === 0 ? 'connecting' : 'reconnecting');
    const controller = new AbortController();
    this.controller = controller;

    const base = normalizeBaseUrl(this.options.baseUrl);
    const params = new URLSearchParams();
    if (this.options.projectId) params.set('projectId', this.options.projectId);
    if (this.options.executionId) params.set('executionId', this.options.executionId);
    const qs = params.toString();
    const url = `${base}/events${qs ? `?${qs}` : ''}`;

    const headers: Record<string, string> = {
      Accept: 'text/event-stream',
      Authorization: `Bearer ${this.options.token}`,
    };
    if (this.lastEventId) {
      headers['Last-Event-ID'] = this.lastEventId;
    }

    try {
      const response = await fetch(url, {
        method: 'GET',
        headers,
        signal: controller.signal,
      });

      if (response.status === 401 || response.status === 403) {
        this.stopped = true;
        this.options.onStatusChange?.('error');
        if (response.status === 401) {
          this.options.onUnauthorized?.();
        }
        return;
      }

      if (!response.ok || !response.body) {
        throw new Error(`Unexpected SSE response status ${response.status}`);
      }

      this.attempt = 0;
      this.options.onStatusChange?.('connected');

      const reader = response.body.getReader();
      const decoder = new TextDecoder('utf-8');
      const parser = new SseFrameParser();

      while (!this.stopped) {
        const { done, value } = await reader.read();
        if (done) break;
        const text = decoder.decode(value, { stream: true });
        for (const frame of parser.feed(text)) {
          if (frame.id) {
            this.lastEventId = frame.id;
          }
          const evt = parseDashboardSseEvent(frame);
          if (!evt) continue;
          if (evt.eventType === 'HEARTBEAT') {
            this.options.onHeartbeat?.(evt.occurredAt);
          } else {
            this.options.onEvent(evt);
          }
        }
      }

      if (!this.stopped) {
        this.scheduleReconnect();
      }
    } catch (err) {
      if (this.stopped || (err instanceof DOMException && err.name === 'AbortError')) {
        return;
      }
      this.scheduleReconnect();
    }
  }

  private scheduleReconnect(): void {
    if (this.stopped) return;
    this.options.onStatusChange?.('reconnecting');
    const baseDelay = this.options.initialDelayMs ?? 500;
    const maxDelay = this.options.maxDelayMs ?? 8000;
    const delay = Math.min(maxDelay, baseDelay * Math.pow(2, this.attempt));
    this.attempt += 1;

    this.reconnectTimer = window.setTimeout(() => {
      this.reconnectTimer = null;
      void this.connect();
    }, delay);
  }
}
