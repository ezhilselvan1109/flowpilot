import { AuthenticatedSseClient } from './eventStream';
import { parseDashboardSseEvent, SseFrameParser } from './eventParser';

describe('SSE Frame Parser & AuthenticatedSseClient', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  it('parses chunked SSE frames, ignores : connected comments, and handles multiline data', () => {
    const parser = new SseFrameParser();

    const first = parser.feed(': connected\r\n\r\nid: 41\nevent: TASK_TRANSIT');
    expect(first).toEqual([]);

    const second = parser.feed(
      'IONED\ndata: {"eventId":"41","eventType":"TASK_TRANSITIONED","projectId":"alpha","runId":"run-1","taskId":"TASK-001","message":"Running","occurredAt":"2026-12-15T00:00:00Z"}\n\n',
    );
    expect(second).toHaveLength(1);
    expect(second[0].id).toBe('41');

    const parsed = parseDashboardSseEvent(second[0]);
    expect(parsed).toMatchObject({
      eventId: '41',
      eventType: 'TASK_TRANSITIONED',
      taskId: 'TASK-001',
    });
  });

  it('connects with Authorization Bearer header, sends Last-Event-ID on reconnect with backoff, and stops cleanly', async () => {
    vi.useFakeTimers();

    const encoder = new TextEncoder();
    const fetchCalls: Array<{ url: string; headers: Record<string, string> }> = [];
    let callNum = 0;

    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      callNum += 1;
      fetchCalls.push({
        url: String(input),
        headers: (init?.headers as Record<string, string>) ?? {},
      });

      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          if (callNum === 1) {
            controller.enqueue(
              encoder.encode(
                'id: 7\nevent: RUN_STARTED\ndata: {"eventId":"7","eventType":"RUN_STARTED","runId":"r1","message":"go","occurredAt":"2026-12-15T00:00:00Z"}\n\n',
              ),
            );
            // Simulate stream closing after first event so reconnect triggers cleanly
            controller.close();
          } else {
            controller.enqueue(
              encoder.encode(
                'id: 8\nevent: HEARTBEAT\ndata: {"eventId":"8","eventType":"HEARTBEAT","message":"keepalive","occurredAt":"2026-12-15T00:00:15Z"}\n\n',
              ),
            );
          }
        },
      });
      return Promise.resolve(
        new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } }),
      );
    });

    const events: string[] = [];
    const heartbeats: string[] = [];
    const states: string[] = [];

    const sse = new AuthenticatedSseClient({
      baseUrl: 'http://127.0.0.1:8080/api/v1',
      token: 'sse-tok-123',
      initialDelayMs: 100,
      onEvent: (e) => events.push(e.eventId),
      onHeartbeat: (ts) => heartbeats.push(ts),
      onStatusChange: (s) => states.push(s),
    });

    sse.start();
    await vi.advanceTimersByTimeAsync(20);
    expect(events).toEqual(['7']);
    expect(fetchCalls[0].headers.Authorization).toBe('Bearer sse-tok-123');
    expect(fetchCalls[0].url).not.toContain('sse-tok-123');

    await vi.advanceTimersByTimeAsync(150);
    expect(fetchCalls).toHaveLength(2);
    expect(fetchCalls[1].headers['Last-Event-ID']).toBe('7');
    expect(heartbeats).toEqual(['2026-12-15T00:00:15Z']);

    sse.stop();
  });
});
