export interface Provider {
  id: string;
  displayName: string;
}

export interface Patient {
  id: string;
  givenName: string;
  familyName: string;
  dateOfBirth: string;
  ownerProviderId: string | null;
  accountLinked: boolean;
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

async function mutate(path: string, body?: BodyInit, contentType?: string, method = 'POST'): Promise<Response> {
  const token = await read<{ headerName: string; token: string }>('/api/v1/auth/csrf');
  const headers = new Headers({ [token.headerName]: token.token });
  if (contentType) headers.set('Content-Type', contentType);
  return request(path, { method, headers, body });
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

export interface Encounter {
  id: string;
  encounterAt: string;
  visitType: string;
  status: 'SCHEDULED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';
}

export interface AvailabilityWindow {
  dayOfWeek: string;
  startTime: string;
  endTime: string;
}

export interface Slot { startsAt: string; endsAt: string }
export interface Staff { id: string; email: string; assigned: boolean }
export interface InvitationReceipt { id: string; expiresAt: string; deliveryStatus: string }

export interface DashboardAppointment {
  appointment: Appointment;
  patientName: string;
  lastChangedAt: string | null;
  lastChange: 'CANCELLED' | 'RESCHEDULED' | null;
}
export interface DoctorDashboardData {
  date: string;
  timeZone: string;
  upcomingThrough: string;
  changesSince: string;
  today: DashboardAppointment[];
  upcoming: DashboardAppointment[];
  recentChanges: DashboardAppointment[];
}
export type ReviewPriority = 'NORMAL' | 'HIGH';
export interface ReviewItem {
  id: string; patientId: string; patientName: string; providerId: string; appointmentId: string | null;
  priority: ReviewPriority; summary: string; details: string | null;
  createdAt: string; createdBy: string; reviewedAt: string | null; reviewedBy: string | null;
}

async function change(path: string, body?: unknown, method = 'POST'): Promise<void> {
  await mutate(path, body === undefined ? undefined : JSON.stringify(body),
    body === undefined ? undefined : 'application/json', method);
}

export const careApi = {
  dashboard: (provider: string, signal: AbortSignal) =>
    read<DoctorDashboardData>(`/api/v1/dashboard/providers/${provider}`, signal),
  reviewItems: (provider: string, reviewed: boolean, highOnly: boolean, page: number, signal: AbortSignal) =>
    read<Page<ReviewItem>>(`/api/v1/dashboard/providers/${provider}/review-items?reviewed=${reviewed}&highOnly=${highOnly}&page=${page}&size=10`, signal),
  flag: (provider: string, patient: string, priority: string, summary: string, details: string, appointmentId?: string) =>
    change(`/api/v1/dashboard/providers/${provider}/patients/${patient}/review-items`,
      { priority, summary, details, appointmentId }),
  review: (id: string) => change(`/api/v1/dashboard/review-items/${id}/review`),
  patient: (id: string, signal: AbortSignal) => read<Patient>(`/api/v1/patients/${id}`, signal),
  context: (signal: AbortSignal) => read<{ providers: Provider[] }>('/api/v1/access/context', signal),
  patients: api.patients,
  directory: api.providers,
  createPatient: (givenName: string, familyName: string, dateOfBirth: string) =>
    change('/api/v1/patients', { givenName, familyName, dateOfBirth }),
  patientProviders: (id: string, signal: AbortSignal) => read<Provider[]>(`/api/v1/access/patients/${id}/providers`, signal),
  bookingProviders: (id: string, signal: AbortSignal) => read<Provider[]>(`/api/v1/access/patients/${id}/booking-providers`, signal),
  share: (patient: string, provider: string, remove = false) =>
    change(`/api/v1/access/patients/${patient}/providers/${provider}`, undefined, remove ? 'DELETE' : 'PUT'),
  staff: (patient: string | null, signal: AbortSignal) =>
    read<Staff[]>(`/api/v1/access/staff${patient ? `?patientId=${patient}` : ''}`, signal),
  assign: (patient: string, staff: string, remove = false) =>
    change(`/api/v1/access/patients/${patient}/staff/${staff}`, undefined, remove ? 'DELETE' : 'PUT'),
  revokeStaff: (staff: string) => change(`/api/v1/access/staff/${staff}`, undefined, 'DELETE'),
  invite: async (email: string, patient?: string): Promise<InvitationReceipt> =>
    (await mutate(`/api/v1/invitations/${patient ? `patients/${patient}` : 'staff'}`,
      JSON.stringify({ email }), 'application/json')).json() as Promise<InvitationReceipt>,
  accept: (token: string, email: string, password: string) =>
    change('/api/v1/invitations/accept', { token, email, password }),
  encounters: (patient: string, page: number, signal: AbortSignal) =>
    read<Page<Encounter>>(`/api/v1/patients/${patient}/encounters?page=${page}&size=10`, signal),
  createEncounter: (patient: string, encounterAt: string, visitType: string) =>
    change(`/api/v1/patients/${patient}/encounters`, { encounterAt, visitType, status: 'COMPLETED' }),
  appointments: (patient: string, signal: AbortSignal) => read<Appointment[]>(`/api/v1/patients/${patient}/appointments`, signal),
  book: (patient: string, providerId: string, startsAt: string) =>
    change(`/api/v1/patients/${patient}/appointments`, { providerId, startsAt }),
  cancel: (patient: string, appointment: string) => change(`/api/v1/patients/${patient}/appointments/${appointment}/cancel`),
  reschedule: (patient: string, appointment: string, startsAt: string) =>
    change(`/api/v1/patients/${patient}/appointments/${appointment}/reschedule`, { startsAt }),
  availability: (provider: string, signal: AbortSignal) =>
    read<AvailabilityWindow[]>(`/api/v1/providers/${provider}/availability`, signal),
  replaceAvailability: (provider: string, windows: AvailabilityWindow[]) =>
    change(`/api/v1/providers/${provider}/availability`, { windows }, 'PUT'),
  timeOff: (provider: string, startsAt: string, endsAt: string) =>
    change(`/api/v1/providers/${provider}/time-off`, { startsAt, endsAt }),
  slots: (provider: string, date: string, signal: AbortSignal) =>
    read<Slot[]>(`/api/v1/providers/${provider}/available-slots?date=${encodeURIComponent(date)}`, signal),
};
