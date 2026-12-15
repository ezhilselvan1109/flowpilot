import type {
  ControlActionResult,
  ExecutionLogsPage,
  ResumeRequest,
  RunDetail,
  RunSummary,
  StartExecutionRequest,
  TaskDag,
} from '../../types/api';
import type { ApiClient } from './apiClient';

export interface ListExecutionsFilter {
  projectId?: string;
  status?: string;
  limit?: number;
}

export const executionsApi = {
  listExecutions(
    client: ApiClient,
    filter: ListExecutionsFilter = {},
    signal?: AbortSignal,
  ): Promise<RunSummary[]> {
    const params = new URLSearchParams();
    if (filter.projectId) params.set('projectId', filter.projectId);
    if (filter.status) params.set('status', filter.status);
    if (typeof filter.limit === 'number') params.set('limit', String(filter.limit));
    const qs = params.toString();
    return client.request<RunSummary[]>(`/executions${qs ? `?${qs}` : ''}`, { signal });
  },

  startExecution(client: ApiClient, req: StartExecutionRequest): Promise<ControlActionResult> {
    return client.request<ControlActionResult>('/executions', {
      method: 'POST',
      body: req,
    });
  },

  getExecutionDetails(
    client: ApiClient,
    executionId: string,
    signal?: AbortSignal,
  ): Promise<RunDetail> {
    return client.request<RunDetail>(`/executions/${encodeURIComponent(executionId)}`, { signal });
  },

  getExecutionDag(
    client: ApiClient,
    executionId: string,
    signal?: AbortSignal,
  ): Promise<TaskDag> {
    return client.request<TaskDag>(`/executions/${encodeURIComponent(executionId)}/dag`, {
      signal,
    });
  },

  getExecutionLogs(
    client: ApiClient,
    executionId: string,
    options: { afterSequence?: number; limit?: number } = {},
    signal?: AbortSignal,
  ): Promise<ExecutionLogsPage> {
    const params = new URLSearchParams();
    if (typeof options.afterSequence === 'number') {
      params.set('afterSequence', String(options.afterSequence));
    }
    if (typeof options.limit === 'number') {
      params.set('limit', String(options.limit));
    }
    const qs = params.toString();
    return client.request<ExecutionLogsPage>(
      `/executions/${encodeURIComponent(executionId)}/logs${qs ? `?${qs}` : ''}`,
      { signal },
    );
  },

  pauseExecution(client: ApiClient, executionId: string): Promise<ControlActionResult> {
    return client.request<ControlActionResult>(
      `/executions/${encodeURIComponent(executionId)}/pause`,
      { method: 'POST' },
    );
  },

  resumeExecution(
    client: ApiClient,
    executionId: string,
    req: ResumeRequest,
  ): Promise<ControlActionResult> {
    return client.request<ControlActionResult>(
      `/executions/${encodeURIComponent(executionId)}/resume`,
      { method: 'POST', body: req },
    );
  },

  cancelExecution(client: ApiClient, executionId: string): Promise<ControlActionResult> {
    return client.request<ControlActionResult>(
      `/executions/${encodeURIComponent(executionId)}/cancel`,
      { method: 'POST' },
    );
  },
};
