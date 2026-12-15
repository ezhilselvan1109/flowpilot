import type {
  ProjectDetail,
  ProjectSummary,
  UpdateProjectSettingsRequest,
} from '../../types/api';
import type { ApiClient } from './apiClient';

export const projectsApi = {
  listProjects(client: ApiClient, signal?: AbortSignal): Promise<ProjectSummary[]> {
    return client.request<ProjectSummary[]>('/projects', { signal });
  },

  getProjectDetails(
    client: ApiClient,
    projectId: string,
    signal?: AbortSignal,
  ): Promise<ProjectDetail> {
    return client.request<ProjectDetail>(`/projects/${encodeURIComponent(projectId)}`, { signal });
  },

  updateProjectSettings(
    client: ApiClient,
    projectId: string,
    patch: UpdateProjectSettingsRequest,
  ): Promise<ProjectDetail> {
    return client.request<ProjectDetail>(
      `/projects/${encodeURIComponent(projectId)}/settings`,
      {
        method: 'PUT',
        body: patch,
      },
    );
  },
};
