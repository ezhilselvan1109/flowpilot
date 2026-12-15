import type { AgentAdapterStatus } from '../../types/api';
import type { ApiClient } from './apiClient';

export const agentsApi = {
  listAgents(
    client: ApiClient,
    projectId?: string,
    signal?: AbortSignal,
  ): Promise<AgentAdapterStatus[]> {
    const params = new URLSearchParams();
    if (projectId) params.set('projectId', projectId);
    const qs = params.toString();
    return client.request<AgentAdapterStatus[]>(`/agents${qs ? `?${qs}` : ''}`, { signal });
  },
};
