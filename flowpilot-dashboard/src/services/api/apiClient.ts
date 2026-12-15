import type { ErrorResponse } from '../../types/api';

export class ApiError extends Error {
  readonly statusCode: number;
  readonly errorCode: string;
  readonly path: string | null;
  readonly details: string[];
  readonly timestamp: string | null;

  constructor(params: {
    statusCode: number;
    errorCode: string;
    message: string;
    path?: string | null;
    details?: string[];
    timestamp?: string | null;
  }) {
    super(params.message);
    this.name = 'ApiError';
    this.statusCode = params.statusCode;
    this.errorCode = params.errorCode;
    this.path = params.path ?? null;
    this.details = params.details ?? [];
    this.timestamp = params.timestamp ?? null;
  }

  get isAuthError(): boolean {
    return this.statusCode === 401;
  }

  get isForbidden(): boolean {
    return this.statusCode === 403;
  }

  get isConflict(): boolean {
    return this.statusCode === 409;
  }
}

export interface ApiClientConfig {
  baseUrl: string;
  token: string | null;
  timeoutMs?: number;
  onUnauthorized?: (error: ApiError) => void;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT';
  body?: unknown;
  signal?: AbortSignal;
  timeoutMs?: number;
}

export function normalizeBaseUrl(rawUrl: string): string {
  const trimmed = (rawUrl || '/api/v1').trim();
  const stripped = trimmed.replace(/\/+$/, '');
  if (stripped === '/api') {
    return '/api/v1';
  }
  return stripped || '/api/v1';
}

function defaultMessageForStatus(status: number): { errorCode: string; message: string } {
  switch (status) {
    case 400:
      return { errorCode: 'BAD_REQUEST', message: 'Invalid request parameters or payload.' };
    case 401:
      return {
        errorCode: 'UNAUTHORIZED',
        message: 'Authentication required. Enter a valid local bearer token.',
      };
    case 403:
      return {
        errorCode: 'FORBIDDEN',
        message: 'Permission denied. Control scope or trusted Origin is required.',
      };
    case 404:
      return { errorCode: 'NOT_FOUND', message: 'Requested resource was not found.' };
    case 405:
      return { errorCode: 'METHOD_NOT_ALLOWED', message: 'HTTP method not allowed.' };
    case 409:
      return {
        errorCode: 'STATE_CONFLICT',
        message: 'Operation conflicts with the current execution or lease state.',
      };
    case 413:
      return { errorCode: 'PAYLOAD_TOO_LARGE', message: 'Request body exceeds server size limit.' };
    case 429:
      return {
        errorCode: 'RATE_LIMITED',
        message: 'Too many requests. Please wait briefly before retrying.',
      };
    case 503:
      return {
        errorCode: 'ADAPTER_UNAVAILABLE',
        message: 'Required agent adapter is unavailable or unhealthy.',
      };
    default:
      return {
        errorCode: status >= 500 ? 'INTERNAL_ERROR' : 'HTTP_ERROR',
        message: `Backend returned unexpected HTTP status ${status}.`,
      };
  }
}

export class ApiClient {
  private readonly baseUrl: string;
  private readonly token: string | null;
  private readonly timeoutMs: number;
  private readonly onUnauthorized?: (error: ApiError) => void;

  constructor(config: ApiClientConfig) {
    this.baseUrl = normalizeBaseUrl(config.baseUrl);
    this.token = config.token && config.token.trim() ? config.token.trim() : null;
    this.timeoutMs = config.timeoutMs ?? 15_000;
    this.onUnauthorized = config.onUnauthorized;
  }

  getBaseUrl(): string {
    return this.baseUrl;
  }

  async request<T>(path: string, options: RequestOptions = {}): Promise<T> {
    if (!this.token) {
      const err = new ApiError({
        statusCode: 401,
        errorCode: 'UNAUTHORIZED',
        message: 'No bearer token set for this browser session.',
        path,
      });
      this.onUnauthorized?.(err);
      throw err;
    }

    const method = options.method ?? 'GET';
    const cleanPath = path.startsWith('/') ? path : `/${path}`;
    const url = `${this.baseUrl}${cleanPath}`;

    const headers: Record<string, string> = {
      Accept: 'application/json',
      Authorization: `Bearer ${this.token}`,
    };

    let payload: string | undefined;
    if (options.body !== undefined) {
      headers['Content-Type'] = 'application/json';
      payload = JSON.stringify(options.body);
    }

    const controller = new AbortController();
    const timeoutId = window.setTimeout(
      () => controller.abort(new DOMException('Request timeout', 'TimeoutError')),
      options.timeoutMs ?? this.timeoutMs,
    );

    const onExternalAbort = () => controller.abort(options.signal?.reason);
    if (options.signal) {
      if (options.signal.aborted) {
        controller.abort(options.signal.reason);
      } else {
        options.signal.addEventListener('abort', onExternalAbort, { once: true });
      }
    }

    let response: Response;
    try {
      response = await fetch(url, {
        method,
        headers,
        body: payload,
        signal: controller.signal,
      });
    } catch (err) {
      window.clearTimeout(timeoutId);
      if (options.signal) {
        options.signal.removeEventListener('abort', onExternalAbort);
      }
      if (err instanceof DOMException && err.name === 'AbortError') {
        throw new ApiError({
          statusCode: 0,
          errorCode: 'REQUEST_ABORTED',
          message: 'Request was cancelled or timed out before the server responded.',
          path: cleanPath,
        });
      }
      if (err instanceof DOMException && err.name === 'TimeoutError') {
        throw new ApiError({
          statusCode: 0,
          errorCode: 'TIMEOUT',
          message: 'Backend request timed out.',
          path: cleanPath,
        });
      }
      throw new ApiError({
        statusCode: 0,
        errorCode: 'NETWORK_ERROR',
        message: 'Unable to reach FLOWPILOT backend server. Verify the server is running.',
        path: cleanPath,
      });
    }

    window.clearTimeout(timeoutId);
    if (options.signal) {
      options.signal.removeEventListener('abort', onExternalAbort);
    }

    if (!response.ok) {
      const apiErr = await this.parseErrorResponse(response, cleanPath);
      if (apiErr.statusCode === 401) {
        this.onUnauthorized?.(apiErr);
      }
      throw apiErr;
    }

    try {
      return (await response.json()) as T;
    } catch {
      throw new ApiError({
        statusCode: response.status,
        errorCode: 'INVALID_RESPONSE',
        message: 'Backend returned malformed JSON response.',
        path: cleanPath,
      });
    }
  }

  private async parseErrorResponse(response: Response, fallbackPath: string): Promise<ApiError> {
    const fallback = defaultMessageForStatus(response.status);
    try {
      const text = await response.text();
      if (!text.trim()) {
        return new ApiError({
          statusCode: response.status,
          errorCode: fallback.errorCode,
          message: fallback.message,
          path: fallbackPath,
        });
      }
      const parsed = JSON.parse(text) as Partial<ErrorResponse>;
      return new ApiError({
        statusCode: response.status,
        errorCode: parsed.errorCode || fallback.errorCode,
        message: parsed.message || fallback.message,
        path: parsed.path ?? fallbackPath,
        details: Array.isArray(parsed.details) ? parsed.details : [],
        timestamp: parsed.timestamp ?? null,
      });
    } catch {
      return new ApiError({
        statusCode: response.status,
        errorCode: fallback.errorCode,
        message: fallback.message,
        path: fallbackPath,
      });
    }
  }
}
