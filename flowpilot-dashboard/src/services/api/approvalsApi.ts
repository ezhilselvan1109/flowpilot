import type {
  ApprovalActionResult,
  ApprovalDecisionInput,
  ApprovalQueue,
} from '../../types/api';
import type { ApiClient } from './apiClient';

export const approvalsApi = {
  listApprovals(
    client: ApiClient,
    filter: { projectId?: string; executionId?: string } = {},
    signal?: AbortSignal,
  ): Promise<ApprovalQueue> {
    const params = new URLSearchParams();
    if (filter.projectId) params.set('projectId', filter.projectId);
    if (filter.executionId) params.set('executionId', filter.executionId);
    const qs = params.toString();
    return client.request<ApprovalQueue>(`/approvals${qs ? `?${qs}` : ''}`, { signal });
  },

  approveTask(
    client: ApiClient,
    approvalId: string,
    input: ApprovalDecisionInput,
  ): Promise<ApprovalActionResult> {
    return client.request<ApprovalActionResult>(
      `/approvals/${encodeURIComponent(approvalId)}/approve`,
      { method: 'POST', body: input },
    );
  },

  rejectTask(
    client: ApiClient,
    approvalId: string,
    input: ApprovalDecisionInput,
  ): Promise<ApprovalActionResult> {
    return client.request<ApprovalActionResult>(
      `/approvals/${encodeURIComponent(approvalId)}/reject`,
      { method: 'POST', body: input },
    );
  },
};
