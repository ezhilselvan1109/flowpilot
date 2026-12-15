import type { ExecutionMode, Priority, TaskDetail, TaskStatus, TaskSummary } from '../../types/api';
import { ApiError, type ApiClient } from './apiClient';

export interface ListTasksFilter {
  projectId: string;
  runId?: string;
  phase?: string;
  status?: TaskStatus | '';
  priority?: Priority | '';
  executionMode?: ExecutionMode | '';
  search?: string;
}

export const tasksApi = {
  listTasks(
    client: ApiClient,
    filter: ListTasksFilter,
    signal?: AbortSignal,
  ): Promise<TaskSummary[]> {
    const trimmedSearch = filter.search?.trim();
    if (trimmedSearch && trimmedSearch.length > 200) {
      return Promise.reject(
        new ApiError({
          statusCode: 400,
          errorCode: 'INVALID_CONFIGURATION',
          message: 'Search filter must not exceed 200 characters.',
        }),
      );
    }
    const params = new URLSearchParams();
    params.set('projectId', filter.projectId);
    if (filter.runId) params.set('runId', filter.runId);
    if (filter.phase) params.set('phase', filter.phase);
    if (filter.status) params.set('status', filter.status);
    if (filter.priority) params.set('priority', filter.priority);
    if (filter.executionMode) params.set('executionMode', filter.executionMode);
    if (trimmedSearch) params.set('search', trimmedSearch);

    return client.request<TaskSummary[]>(`/tasks?${params.toString()}`, { signal });
  },

  getTaskDetails(
    client: ApiClient,
    projectId: string,
    taskId: string,
    runId?: string,
    signal?: AbortSignal,
  ): Promise<TaskDetail> {
    const params = new URLSearchParams();
    params.set('projectId', projectId);
    if (runId) params.set('runId', runId);
    return client.request<TaskDetail>(
      `/tasks/${encodeURIComponent(taskId)}?${params.toString()}`,
      { signal },
    );
  },
};
