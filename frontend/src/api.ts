export interface Provider {
  id: string;
  displayName: string;
}

export interface Patient {
  id: string;
  givenName: string;
  familyName: string;
  dateOfBirth: string;
}

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface Appointment {
  id: string;
  patientId: string;
  providerId: string;
  startsAt: string;
  endsAt: string;
  status: 'SCHEDULED' | 'CANCELLED' | 'COMPLETED' | 'NO_SHOW';
}

async function get<T>(path: string, signal: AbortSignal): Promise<T> {
  return read<T>(path, signal);
}

export const api = {
  providers: (signal: AbortSignal) => get<Provider[]>('/api/v1/providers', signal),
  patients: (page: number, signal: AbortSignal) =>
    get<Page<Patient>>(`/api/v1/patients?page=${page}&size=10`, signal),
  appointments: (providerId: string, signal: AbortSignal) =>
    get<Appointment[]>(`/api/v1/providers/${encodeURIComponent(providerId)}/appointments`, signal),
};

export interface Session {
  email: string;
  roles: string[];
}

export type ApplicationStatus = 'PENDING' | 'APPROVED' | 'DENIED';

export interface ProviderApplication {
  id: string;
  email: string;
  displayName: string;
  status: ApplicationStatus;
  submittedAt: string;
  reviewedBy: string | null;
  reviewedAt: string | null;
  denialReason: string | null;
}

export class ApiError extends Error {
  constructor(public readonly status: number, message: string) {
    super(message);
  }
}

async function request(path: string, init: RequestInit = {}): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(path, { ...init, credentials: 'same-origin', cache: 'no-store' });
  } catch (error) {
    if (init.signal?.aborted) throw error;
    throw new Error('Could not reach the local API. Make sure the backend is running.');
  }
  if (!response.ok) {
    const fallback = response.status === 401 ? 'Sign-in required or invalid credentials.' : `The local API returned ${response.status}.`;
    if (response.headers.get('Content-Type')?.includes('json')) {
      const problem: unknown = await response.json();
      const detail = typeof problem === 'object' && problem !== null && 'detail' in problem
        && typeof problem.detail === 'string' ? problem.detail : fallback;
      throw new ApiError(response.status, detail);
    }
    throw new ApiError(response.status, fallback);
  }
  return response;
}

async function read<T>(path: string, signal?: AbortSignal): Promise<T> {
  return (await request(path, { signal })).json() as Promise<T>;
}

async function mutate(path: string, body?: BodyInit, contentType?: string): Promise<Response> {
  const token = await read<{ headerName: string; token: string }>('/api/v1/auth/csrf');
  const headers = new Headers({ [token.headerName]: token.token });
  if (contentType) headers.set('Content-Type', contentType);
  return request(path, { method: 'POST', headers, body });
}

export const onboardingApi = {
  session: async (signal: AbortSignal): Promise<Session | null> => {
    try {
      return await read<Session>('/api/v1/auth/me', signal);
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return null;
      throw error;
    }
  },
  login: async (email: string, password: string): Promise<void> => {
    await mutate('/api/v1/auth/login', new URLSearchParams({ email, password }),
      'application/x-www-form-urlencoded');
  },
  logout: async (): Promise<void> => { await mutate('/api/v1/auth/logout'); },
  apply: async (email: string, password: string, displayName: string): Promise<ProviderApplication> =>
    (await mutate('/api/v1/onboarding/provider-applications', JSON.stringify({ email, password, displayName }),
      'application/json')).json() as Promise<ProviderApplication>,
  applications: (status: ApplicationStatus, page: number, signal: AbortSignal) =>
    read<Page<ProviderApplication>>(`/api/v1/onboarding/provider-applications?status=${status}&page=${page}&size=10`, signal),
  approve: async (id: string): Promise<void> => {
    await mutate(`/api/v1/onboarding/provider-applications/${encodeURIComponent(id)}/approve`);
  },
  deny: async (id: string, reason: string): Promise<void> => {
    await mutate(`/api/v1/onboarding/provider-applications/${encodeURIComponent(id)}/deny`,
      JSON.stringify({ reason }), 'application/json');
  },
  provider: (signal: AbortSignal) => read<Provider>('/api/v1/onboarding/provider', signal),
};
