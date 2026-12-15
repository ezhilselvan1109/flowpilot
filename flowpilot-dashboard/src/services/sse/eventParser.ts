import type { DashboardSseEvent } from '../../types/api';

export interface ParsedSseFrame {
  id: string | null;
  event: string | null;
  data: string;
}

export class SseFrameParser {
  private buffer = '';
  private currentId: string | null = null;
  private currentEvent: string | null = null;
  private dataLines: string[] = [];

  feed(chunkText: string): ParsedSseFrame[] {
    this.buffer += chunkText.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
    const emitted: ParsedSseFrame[] = [];

    let newlineIndex = this.buffer.indexOf('\n');
    while (newlineIndex >= 0) {
      const line = this.buffer.slice(0, newlineIndex);
      this.buffer = this.buffer.slice(newlineIndex + 1);

      if (line === '') {
        if (this.currentId !== null || this.currentEvent !== null || this.dataLines.length > 0) {
          emitted.push({
            id: this.currentId,
            event: this.currentEvent,
            data: this.dataLines.join('\n'),
          });
          this.currentId = null;
          this.currentEvent = null;
          this.dataLines = [];
        }
      } else if (line.startsWith(':')) {
        // Ignore SSE comment frames such as `: connected`
      } else {
        const colonIdx = line.indexOf(':');
        const field = colonIdx >= 0 ? line.slice(0, colonIdx) : line;
        let value = colonIdx >= 0 ? line.slice(colonIdx + 1) : '';
        if (value.startsWith(' ')) {
          value = value.slice(1);
        }

        if (field === 'id') {
          this.currentId = value;
        } else if (field === 'event') {
          this.currentEvent = value;
        } else if (field === 'data') {
          this.dataLines.push(value);
        }
      }

      newlineIndex = this.buffer.indexOf('\n');
    }

    return emitted;
  }

  reset(): void {
    this.buffer = '';
    this.currentId = null;
    this.currentEvent = null;
    this.dataLines = [];
  }
}

export function parseDashboardSseEvent(frame: ParsedSseFrame): DashboardSseEvent | null {
  if (!frame.data || !frame.data.trim()) {
    return null;
  }
  try {
    const parsed = JSON.parse(frame.data) as Partial<DashboardSseEvent>;
    if (!parsed.eventType || !parsed.occurredAt) {
      return null;
    }
    return {
      eventId: String(parsed.eventId ?? frame.id ?? ''),
      eventType: parsed.eventType,
      projectId: parsed.projectId ?? null,
      runId: parsed.runId ?? null,
      taskId: parsed.taskId ?? null,
      fromStatus: parsed.fromStatus ?? null,
      toStatus: parsed.toStatus ?? null,
      message: parsed.message ?? '',
      occurredAt: parsed.occurredAt,
    };
  } catch {
    return null;
  }
}
