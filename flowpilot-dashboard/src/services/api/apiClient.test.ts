import { ApiClient, ApiError, approvalsApi, executionsApi, projectsApi, tasksApi } from './index';

describe('ApiClient and service wrappers', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('attaches Authorization Bearer header without leaking tokens in query strings', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify([{ projectId: 'alpha' }]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );

    const client = new ApiClient({
      baseUrl: 'http://127.0.0.1:8080/api/v1/',
      token: 'secret-token-xyz',
    });

    const result = await projectsApi.listProjects(client);
    expect(result).toHaveLength(1);
    expect(fetchSpy).toHaveBeenCalledTimes(1);

    const [url, init] = fetchSpy.mock.calls[0];
    expect(url).toBe('http://127.0.0.1:8080/api/v1/projects');
    expect(String(url)).not.toContain('secret-token-xyz');
    expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer secret-token-xyz');
  });

  it.each([400, 401, 403, 404, 405, 409, 413, 429, 500, 503])(
    'normalizes HTTP %i backend errors safely and fires onUnauthorized only on 401',
    async (status) => {
      const onUnauthorized = vi.fn();
      vi.spyOn(globalThis, 'fetch').mockResolvedValue(
        new Response(
          JSON.stringify({
            errorCode: `ERR_${status}`,
            message: `Error body for ${status}`,
            path: '/api/v1/projects',
            details: ['detail-a'],
            timestamp: '2026-12-15T00:00:00Z',
          }),
          { status, headers: { 'Content-Type': 'application/json' } },
        ),
      );

      const client = new ApiClient({
        baseUrl: '/api',
        token: 'tok',
        onUnauthorized,
      });

      await expect(projectsApi.listProjects(client)).rejects.toMatchObject({
        statusCode: status,
        errorCode: `ERR_${status}`,
        message: `Error body for ${status}`,
      });

      if (status === 401) {
        expect(onUnauthorized).toHaveBeenCalledTimes(1);
      } else {
        expect(onUnauthorized).not.toHaveBeenCalled();
      }
    },
  );

  it('rejects missing tokens cleanly before network dispatch and enforces search<=200 limit', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch');
    const unauthClient = new ApiClient({ baseUrl: '/api/v1', token: null });
    await expect(projectsApi.listProjects(unauthClient)).rejects.toBeInstanceOf(ApiError);
    expect(fetchSpy).not.toHaveBeenCalled();

    const authedClient = new ApiClient({ baseUrl: '/api/v1', token: 'tok' });
    await expect(
      tasksApi.listTasks(authedClient, { projectId: 'alpha', search: 'x'.repeat(201) }),
    ).rejects.toMatchObject({ statusCode: 400 });
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it('encodes composite approval IDs and execution IDs cleanly', async () => {
    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockImplementation(() => Promise.resolve(new Response(JSON.stringify({ ok: true }), { status: 200 })));
    const client = new ApiClient({ baseUrl: 'http://127.0.0.1:8080/api/v1', token: 'tok' });

    await approvalsApi.approveTask(client, 'run-1:TASK-002', { decidedBy: 'op', comment: 'go' });
    expect(fetchSpy.mock.calls[0][0]).toBe(
      'http://127.0.0.1:8080/api/v1/approvals/run-1%3ATASK-002/approve',
    );

    await executionsApi.resumeExecution(client, 'run-1', { ownerId: 'op', forceClaim: false });
    expect(fetchSpy.mock.calls[1][0]).toBe('http://127.0.0.1:8080/api/v1/executions/run-1/resume');
  });
});
