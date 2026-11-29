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
  let response: Response;
  try {
    response = await fetch(path, { signal, cache: 'no-store' });
  } catch (error) {
    if (signal.aborted) throw error;
    throw new Error('Could not reach the local API. Make sure the backend is running.');
  }
  if (!response.ok) {
    if (response.status === 401) {
      throw new Error('Sign-in is required. The dashboard login flow is not available yet.');
    }
    if (response.status === 403) {
      throw new Error('Clinical API access is paused until provider and patient permissions are implemented.');
    }
    throw new Error(`The local API returned ${response.status}. Please try again.`);
  }
  return response.json() as Promise<T>;
}

export const api = {
  providers: (signal: AbortSignal) => get<Provider[]>('/api/v1/providers', signal),
  patients: (page: number, signal: AbortSignal) =>
    get<Page<Patient>>(`/api/v1/patients?page=${page}&size=10`, signal),
  appointments: (providerId: string, signal: AbortSignal) =>
    get<Appointment[]>(`/api/v1/providers/${encodeURIComponent(providerId)}/appointments`, signal),
};
