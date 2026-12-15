import { useCallback, useMemo } from 'react';
import { useSession } from '../app/providers/SessionProvider';
import { ApiClient, ApiError, normalizeBaseUrl, projectsApi } from '../services/api';

export function useDashboardApi() {
  const {
    backendBaseUrl,
    setBackendBaseUrl,
    token,
    setToken,
    setProjects,
    selectedProjectId,
    setSelectedProjectId,
    defaultProjectId,
    setConnectionState,
    pushNotification,
  } = useSession();

  const handleUnauthorized = useCallback(
    (err: ApiError) => {
      setConnectionState('error');
      setToken(null);
      pushNotification({
        level: 'error',
        title: 'Session authentication expired or rejected',
        message: err.message,
      });
    },
    [pushNotification, setConnectionState, setToken],
  );

  const client = useMemo(
    () =>
      new ApiClient({
        baseUrl: backendBaseUrl,
        token,
        onUnauthorized: handleUnauthorized,
      }),
    [backendBaseUrl, handleUnauthorized, token],
  );

  const connectAndSyncProjects = useCallback(
    async (nextBaseUrl?: string, nextToken?: string) => {
      const targetUrl = normalizeBaseUrl(nextBaseUrl ?? backendBaseUrl);
      const targetToken = (nextToken ?? token ?? '').trim();
      const tempClient = new ApiClient({
        baseUrl: targetUrl,
        token: targetToken,
      });

      setConnectionState('connecting');
      try {
        const list = await projectsApi.listProjects(tempClient);
        setBackendBaseUrl(targetUrl);
        setToken(targetToken);
        setProjects(list.map((p) => ({ projectId: p.projectId, projectName: p.projectName })));
        if (list.length > 0) {
          const validSelected = list.some((p) => p.projectId === selectedProjectId);
          const validDefault = list.some((p) => p.projectId === defaultProjectId);
          if (!validSelected) {
            setSelectedProjectId(validDefault ? defaultProjectId : list[0].projectId);
          }
        }
        setConnectionState('connected');
        return list;
      } catch (err) {
        setConnectionState('error');
        throw err;
      }
    },
    [
      backendBaseUrl,
      defaultProjectId,
      selectedProjectId,
      setBackendBaseUrl,
      setConnectionState,
      setProjects,
      setSelectedProjectId,
      setToken,
      token,
    ],
  );

  return {
    client,
    connectAndSyncProjects,
    isAuthenticated: Boolean(token),
  };
}
