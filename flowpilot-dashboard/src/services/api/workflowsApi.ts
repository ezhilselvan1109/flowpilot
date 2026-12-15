import type { WorkflowCatalog } from '../../types/api';
import type { ApiClient } from './apiClient';

export const workflowsApi = {
  listWorkflows(
    client: ApiClient,
    projectId: string,
    signal?: AbortSignal,
  ): Promise<WorkflowCatalog> {
    const params = new URLSearchParams({ projectId });
    return client.request<WorkflowCatalog>(`/workflows?${params.toString()}`, { signal });
  },
};
