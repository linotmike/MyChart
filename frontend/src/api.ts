export interface Provider {
  id: string;
  displayName: string;
}

export interface Patient {
  id: string;
  givenName: string;
  familyName: string;
  dateOfBirth: string;
  nationalId: string | null;
  phoneNumber: string | null;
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
  providerName?: string;
  /** The facility whose own record system this came from; null when made in MyChart. */
  source?: string | null;
  cancellationAllowed?: boolean;
}

export type ReviewPriority = 'NORMAL' | 'HIGH';
export interface ReviewItem {
  id: string; patientId: string; patientName: string; providerId: string; appointmentId: string | null;
  priority: ReviewPriority; summary: string; details: string | null;
  createdAt: string; createdBy: string; reviewedAt: string | null; reviewedBy: string | null;
}
export interface DashboardAppointment {
  appointment: Appointment; patientName: string; lastChangedAt: string | null;
  lastChange: 'CANCELLED' | 'RESCHEDULED' | null;
}
export interface DoctorDashboardData {
  date: string; timeZone: string; upcomingThrough: string; changesSince: string;
  today: DashboardAppointment[]; upcoming: DashboardAppointment[]; recentChanges: DashboardAppointment[];
}

async function get<T>(path: string, signal: AbortSignal): Promise<T> {
  return read<T>(path, signal);
}

export const api = {
  providers: (signal: AbortSignal) => get<Provider[]>('/api/v1/providers', signal),
  patients: (page: number, signal: AbortSignal) =>
    get<Page<Patient>>(`/api/v1/patients?page=${page}&size=100`, signal),
  appointments: (providerId: string, signal: AbortSignal) =>
    get<Appointment[]>(`/api/v1/providers/${encodeURIComponent(providerId)}/appointments`, signal),
};

export interface Session {
  email: string;
  roles: string[];
  testLabEnabled?: boolean;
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

/** Fired when a signed-in request comes back 401, so the app can return to the sign-in screen. */
export const UNAUTHORIZED_EVENT = 'mychart:unauthorized';

export function reportUnauthorized(path: string, status: number) {
  if (status === 401 && !path.startsWith('/api/v1/auth/')) window.dispatchEvent(new Event(UNAUTHORIZED_EVENT));
}

async function request(path: string, init: RequestInit = {}): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(path, { ...init, credentials: 'same-origin', cache: 'no-store' });
  } catch (error) {
    if (init.signal?.aborted) throw error;
    throw new Error('We could not reach MyChart Ethiopia. Check your connection and try again.');
  }
  if (!response.ok) {
    reportUnauthorized(path, response.status);
    const fallback = response.status === 401 ? 'Please log in.' : 'Something went wrong. Please try again.';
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

let csrfInFlight: Promise<{ headerName: string; token: string }> | null = null;

/**
 * The CSRF token, shared by requests that start together. Right after sign-in the server has no token yet; two
 * separate fetches would each make one, the second would replace the first, and one request would be refused.
 */
export function csrfToken(): Promise<{ headerName: string; token: string }> {
  csrfInFlight ??= read<{ headerName: string; token: string }>('/api/v1/auth/csrf').finally(() => { csrfInFlight = null; });
  return csrfInFlight;
}

async function mutate(path: string, body?: BodyInit, contentType?: string, method = 'POST'): Promise<Response> {
  const token = await csrfToken();
  const headers = new Headers({ [token.headerName]: token.token });
  if (contentType) headers.set('Content-Type', contentType);
  return request(path, { method, headers, body });
}

export interface TwoStepStatus { enabled: boolean; required: boolean; recoveryCodesLeft: number }
export interface TwoStepSetup { secret: string; uri: string }

const json = (body: unknown) => JSON.stringify(body);

export interface TestLabAccount { label: string; email: string }
export interface TestLabSummary {
  generation: number; createdAt: string | null; providerId: string | null; patientId: string | null;
  facilityId: string | null; accounts: TestLabAccount[];
}
export interface TestLabCredentials { generation: number; password: string; accounts: TestLabAccount[] }
export const testLabApi = {
  status: (signal: AbortSignal) => read<TestLabSummary>('/api/v1/admin/test-lab', signal),
  credentials: async (generation: number): Promise<TestLabCredentials> =>
    (await mutate('/api/v1/admin/test-lab/credentials', json({ generation }), 'application/json')).json(),
  reset: async (generation: number, confirmation: string): Promise<TestLabSummary> =>
    (await mutate('/api/v1/admin/test-lab/reset', json({ generation, confirmation }), 'application/json')).json(),
};

/** Two-step sign-in: a code from an authenticator app after the password. */
export const twoStepApi = {
  status: (signal: AbortSignal) => read<TwoStepStatus>('/api/v1/auth/two-step', signal),
  setup: async (): Promise<TwoStepSetup> => (await mutate('/api/v1/auth/two-step/setup')).json() as Promise<TwoStepSetup>,
  enable: async (code: string): Promise<string[]> =>
    ((await (await mutate('/api/v1/auth/two-step/enable', json({ code }), 'application/json')).json()) as { recoveryCodes: string[] }).recoveryCodes,
  verify: async (code: string): Promise<void> => { await mutate('/api/v1/auth/two-step/verify', json({ code }), 'application/json'); },
  newRecoveryCodes: async (code: string): Promise<string[]> =>
    ((await (await mutate('/api/v1/auth/two-step/recovery-codes', json({ code }), 'application/json')).json()) as { recoveryCodes: string[] }).recoveryCodes,
  disable: async (password: string): Promise<void> => {
    await mutate('/api/v1/auth/two-step/disable', json({ password }), 'application/json');
  },
};

export type FacilityType = 'HOSPITAL' | 'CLINIC' | 'HEALTH_CENTER' | 'LABORATORY' | 'PHARMACY' | 'DIAGNOSTIC_IMAGING';
export type RecordSystem = 'MYCHART' | 'EXTERNAL';
export interface Facility {
  id: string; name: string; type: FacilityType; ownership: 'PUBLIC' | 'PRIVATE' | 'NGO'; region: string; city: string;
  subCity: string | null; addressLine: string | null; phone: string | null; licenseNumber: string | null;
  status: 'ACTIVE' | 'SUSPENDED'; recordSystem: RecordSystem; externalSystemName: string | null; organizationId: string | null;
  capabilities?: FacilityCapabilities;
  /** ID in the Ministry of Health's Master Facility Register. */
  registerId?: string | null;
}
export interface FacilityInput {
  name: string; type: FacilityType; ownership: Facility['ownership']; region: string; city: string;
  subCity?: string; addressLine?: string; phone?: string; licenseNumber?: string;
  organizationId?: string | null;
  /** Left out on update, it stays; blank clears it. */
  registerId?: string;
}
export type WorkflowAuthority = 'NATIVE' | 'EXTERNAL' | 'DISABLED';
export interface FacilityCapabilities {
  clinical: WorkflowAuthority; scheduling: WorkflowAuthority; refills: WorkflowAuthority; billing: WorkflowAuthority;
  /** Test results, apart from other clinical records. Left out, it follows clinical. */
  results?: WorkflowAuthority;
}
export interface Connection { facilityId: string; recordSystem: RecordSystem; externalSystemName: string | null; autoReleaseResults: boolean; capabilities?: FacilityCapabilities }
export interface IntegrationKey { id: string; name: string; keyPrefix: string; createdAt: string; lastUsedAt: string | null; revokedAt: string | null }
export interface SynchronizationOverview {
  attempts: { id: string; bundleType: string; status: 'PROCESSING' | 'SUCCEEDED' | 'PARTIAL' | 'FAILED';
    startedAt: string; finishedAt: string | null; accepted: number; rejected: number; errorCode: string | null }[];
  resources: { resourceType: string; externalId: string; version: string | null; sourceUpdatedAt: string | null; importedAt: string }[];
}
export interface AdminProvider { id: string; displayName: string; email: string }

/** Platform administration: facilities, how they keep their records, and the keys their EMRs use. */
export const adminApi = {
  facilities: (signal: AbortSignal) => read<Page<Facility>>('/api/v1/admin/facilities?size=100', signal),
  updateFacility: async (id: string, input: FacilityInput): Promise<Facility> =>
    (await mutate(`/api/v1/admin/facilities/${id}`, json(input), 'application/json', 'PUT')).json() as Promise<Facility>,
  createFacility: async (input: FacilityInput): Promise<Facility> =>
    (await mutate('/api/v1/admin/facilities', json(input), 'application/json')).json() as Promise<Facility>,
  facility: (id: string, signal: AbortSignal) =>
    read<{ facility: Facility; providers: { id: string; displayName: string }[] }>(`/api/v1/facilities/${id}`, signal),
  connection: (id: string, signal: AbortSignal) => read<Connection>(`/api/v1/admin/facilities/${id}/connection`, signal),
  saveConnection: async (id: string, input: Omit<Connection, 'facilityId'>): Promise<Connection> =>
    (await mutate(`/api/v1/admin/facilities/${id}/connection`, json(input), 'application/json', 'PUT')).json() as Promise<Connection>,
  saveCapabilities: async (id: string, input: FacilityCapabilities): Promise<Connection> =>
    (await mutate(`/api/v1/admin/facilities/${id}/capabilities`, json(input), 'application/json', 'PUT')).json() as Promise<Connection>,
  keys: (id: string, signal: AbortSignal) => read<IntegrationKey[]>(`/api/v1/admin/facilities/${id}/integration-keys`, signal),
  synchronization: (id: string, signal: AbortSignal) => read<SynchronizationOverview>(`/api/v1/admin/facilities/${id}/synchronization`, signal),
  issueKey: async (id: string, name: string): Promise<IntegrationKey & { key: string }> =>
    (await mutate(`/api/v1/admin/facilities/${id}/integration-keys`, json({ name }), 'application/json')).json() as Promise<IntegrationKey & { key: string }>,
  revokeKey: async (id: string, keyId: string): Promise<void> => {
    await mutate(`/api/v1/admin/facilities/${id}/integration-keys/${keyId}`, undefined, undefined, 'DELETE');
  },
  providers: (signal: AbortSignal) => read<AdminProvider[]>('/api/v1/admin/providers', signal),
  affiliate: async (id: string, providerId: string): Promise<void> => {
    await mutate(`/api/v1/admin/facilities/${id}/providers/${providerId}`, undefined, undefined, 'PUT');
  },
  unaffiliate: async (id: string, providerId: string): Promise<void> => {
    await mutate(`/api/v1/admin/facilities/${id}/providers/${providerId}`, undefined, undefined, 'DELETE');
  },
};

export interface SignedInSession { id: string; current: boolean; signedInAt: string; lastSeenAt: string; device: string; ipAddress: string }

/** Where the signed-in person is signed in. */
export const sessionsApi = {
  list: (signal: AbortSignal) => read<SignedInSession[]>('/api/v1/auth/sessions', signal),
  end: async (id: string): Promise<void> => {
    await mutate(`/api/v1/auth/sessions/${encodeURIComponent(id)}`, undefined, undefined, 'DELETE');
  },
  endOthers: async (): Promise<number> =>
    ((await (await mutate('/api/v1/auth/sessions/end-others')).json()) as { ended: number }).ended,
};

export interface AuditRow {
  id: string; occurredAt: string; action: string; outcome: 'ALLOWED' | 'DENIED'; actorEmail: string | null;
  actorRole: string | null; patientId: string | null; resourceId: string | null; clientIp: string | null;
}
export interface AuditQuery { from?: string; to?: string; actor?: string; patient?: string; action?: string; outcome?: string }
const auditParams = (q: AuditQuery, extra: Record<string, string> = {}) => {
  const params = new URLSearchParams(extra);
  for (const [key, value] of Object.entries(q)) if (value) params.set(key, value);
  return params.toString();
};

/** The whole access log, for platform administrators. Searches and exports are themselves logged. */
export const auditApi = {
  search: (q: AuditQuery, page: number, signal: AbortSignal) =>
    read<{ content: AuditRow[]; page: number; totalPages: number; totalElements: number }>(
      `/api/v1/admin/audit?${auditParams(q, { page: String(page), size: '50' })}`, signal),
  exportUrl: (q: AuditQuery) => `/api/v1/admin/audit/export?${auditParams(q)}`,
};

export type OrganizationKind = 'HOSPITAL' | 'CLINIC' | 'HEALTH_CENTER' | 'LABORATORY' | 'PHARMACY' | 'DIAGNOSTIC_IMAGING' | 'HEALTH_SYSTEM' | 'OTHER';
export type OrganizationRole = 'ADMIN' | 'CLINICIAN' | 'FRONT_DESK' | 'BILLING' | 'PHARMACIST';
export interface OrganizationSummary {
  id: string; name: string; kind: OrganizationKind; status: 'ACTIVE' | 'SUSPENDED'; facilityCount: number; adminCount: number;
}
export interface OrganizationDetail { id: string; name: string; kind: OrganizationKind; status: 'ACTIVE' | 'SUSPENDED'; facilities: Facility[] }
export interface Membership { organizationId: string; organizationName: string; role: OrganizationRole; organizationKind?: OrganizationKind }
export interface OrganizationMember {
  id: string; accountId: string; email: string; name: string | null; accountRole: 'PROVIDER' | 'STAFF';
  accountEnabled: boolean; role: OrganizationRole; addedAt: string;
}
export interface FacilityContact { subCity: string; addressLine: string; phone: string }

/** Organizations: platform administrators create them; their own administrators manage members and contact details. */
export const organizationApi = {
  list: (signal: AbortSignal) => read<OrganizationSummary[]>('/api/v1/admin/organizations', signal),
  create: async (name: string, kind: OrganizationKind): Promise<OrganizationSummary> =>
    (await mutate('/api/v1/admin/organizations', json({ name, kind }), 'application/json')).json() as Promise<OrganizationSummary>,
  setStatus: async (id: string, action: 'suspend' | 'activate'): Promise<void> => {
    await mutate(`/api/v1/admin/organizations/${id}/${action}`);
  },
  moveFacility: async (facilityId: string, organizationId: string): Promise<void> => {
    await mutate(`/api/v1/admin/facilities/${facilityId}/organization`, json({ organizationId }), 'application/json', 'PUT');
  },
  mine: (signal: AbortSignal) => read<Membership[]>('/api/v1/organizations/mine', signal),
  detail: (id: string, signal: AbortSignal) => read<OrganizationDetail>(`/api/v1/organizations/${id}`, signal),
  members: (id: string, signal: AbortSignal) => read<OrganizationMember[]>(`/api/v1/organizations/${id}/members`, signal),
  addMember: async (id: string, email: string, role: OrganizationRole): Promise<void> => {
    await mutate(`/api/v1/organizations/${id}/members`, json({ email, role }), 'application/json');
  },
  changeRole: async (id: string, memberId: string, role: OrganizationRole): Promise<void> => {
    await mutate(`/api/v1/organizations/${id}/members/${memberId}`, json({ role }), 'application/json', 'PUT');
  },
  removeMember: async (id: string, memberId: string): Promise<void> => {
    await mutate(`/api/v1/organizations/${id}/members/${memberId}`, undefined, undefined, 'DELETE');
  },
  saveContact: async (id: string, facilityId: string, contact: FacilityContact): Promise<void> => {
    await mutate(`/api/v1/organizations/${id}/facilities/${facilityId}/contact`, json(contact), 'application/json', 'PUT');
  },
};

export interface OrganizationDoctor { id: string; name: string; email: string | null; facilities: { id: string; name: string }[] }
/** A hospital's administrators choose which approved MyChart doctors work at its facilities. */
export const organizationDoctorsApi = {
  list: (organization: string, signal: AbortSignal) => read<OrganizationDoctor[]>(`/api/v1/organizations/${organization}/doctors`, signal),
  add: async (organization: string, email: string, facilityId: string): Promise<void> => {
    await mutate(`/api/v1/organizations/${organization}/doctors`, json({ email, facilityId }), 'application/json');
  },
  remove: async (organization: string, doctor: string, facilityId: string): Promise<void> => {
    await mutate(`/api/v1/organizations/${organization}/doctors/${doctor}?facilityId=${facilityId}`, undefined, undefined, 'DELETE');
  },
};
export interface ConsoleOverview {
  date: string;
  queue: { waiting: number; withDoctor: number; seen: number; left: number; averageWaitMinutes: number | null; longestWaitMinutes: number | null };
  doctors: { id: string; name: string; seenToday: number; withNow: number; waitingForThem: number; hasHours: boolean }[];
  money: { cash: number; card: number; online: number; total: number; outstandingBills: number; outstanding: number };
  patients: { registeredToday: number; registeredThisWeek: number; total: number };
  staff: { doctors: number; frontDesk: number; billing: number; administrators: number; pendingInvitations: number };
  alerts: { level: 'info' | 'warning'; text: string }[];
}
export interface ConsoleEmployee {
  memberId: string; accountId: string; name: string | null; email: string; doctor: boolean; role: OrganizationRole; enabled: boolean;
  addedAt: string; lastSignInAt: string | null; facilities: string[]; hasHours: boolean | null;
  thisWeek: { seen: number; checkIns: number; payments: number; paymentsEtb: number };
}
export interface ConsolePatient {
  id: string; name: string; dateOfBirth: string; phoneNumber: string | null; hospitalNumber: string | null; registeredAt: string;
  hasMyChartAccount: boolean; visits: number; lastVisitAt: string | null; outstandingEtb: number;
}
/** A hospital administrator's console: today's work, staff and patients. No health records. */
export const consoleApi = {
  overview: (organization: string, signal: AbortSignal) => read<ConsoleOverview>(`/api/v1/organizations/${organization}/console/overview`, signal),
  employees: (organization: string, signal: AbortSignal) => read<ConsoleEmployee[]>(`/api/v1/organizations/${organization}/console/employees`, signal),
  activity: (organization: string, member: string, signal: AbortSignal) =>
    read<{ at: string; action: string; outcome: string }[]>(`/api/v1/organizations/${organization}/console/employees/${member}/activity`, signal),
  patients: (organization: string, q: string, signal: AbortSignal) =>
    read<ConsolePatient[]>(`/api/v1/organizations/${organization}/console/patients?q=${encodeURIComponent(q)}`, signal),
};

export type PaymentChannel = 'COUNTER' | 'ONLINE';
export interface ConsolePaymentRow {
  receipt: string | null; at: string; patientId: string; patientName: string; description: string; facility: string | null; amountEtb: number;
  method: string; channel: PaymentChannel; reference: string | null; receivedBy: string; status: 'PAID' | 'REFUNDED';
}
export interface CashCloseRow {
  id: string; date: string; cashier: string; cashPayments: number; expectedEtb: number; countedEtb: number; differenceEtb: number;
  note: string | null; closedAt: string; cashPaymentsAfterClose: number; cashAfterCloseEtb: number;
}
export interface ConsolePayments {
  from: string; to: string; totalEtb: number; cashEtb: number; cardEtb: number; onlineEtb: number; refundedEtb: number; count: number;
  byStaff: { accountId: string; email: string; payments: number; cashEtb: number; cardEtb: number; totalEtb: number }[];
  rows: ConsolePaymentRow[]; truncated: boolean; closes: CashCloseRow[]; cashiers: { accountId: string; email: string }[];
}
export interface ReportDay {
  date: string | null; checkIns: number; seen: number; left: number; newPatients: number; averageWaitMinutes: number | null;
  billedEtb: number; collectedEtb: number; cashEtb: number; cardEtb: number; onlineEtb: number;
}
export interface ConsoleReport {
  from: string; to: string; totals: ReportDay; days: ReportDay[]; departments: { department: Department; checkIns: number; seen: number; left: number }[];
  checkInsByHour: number[];
}
export interface PaymentFilter { from: string; to: string; method?: string; staff?: string }
const paymentQuery = (f: PaymentFilter) => {
  const q = new URLSearchParams({ from: f.from, to: f.to });
  if (f.method) q.set('method', f.method);
  if (f.staff) q.set('staff', f.staff);
  return q.toString();
};
/** The hospital console's money and activity views, with CSV downloads for Excel. */
export const consoleMoneyApi = {
  payments: (organization: string, f: PaymentFilter, signal: AbortSignal) =>
    read<ConsolePayments>(`/api/v1/organizations/${organization}/console/payments?${paymentQuery(f)}`, signal),
  paymentsCsvUrl: (organization: string, f: PaymentFilter) => `/api/v1/organizations/${organization}/console/payments.csv?${paymentQuery(f)}`,
  report: (organization: string, from: string, to: string, signal: AbortSignal) =>
    read<ConsoleReport>(`/api/v1/organizations/${organization}/console/report?from=${from}&to=${to}`, signal),
  reportCsvUrl: (organization: string, from: string, to: string) => `/api/v1/organizations/${organization}/console/report.csv?from=${from}&to=${to}`,
};
export interface CashCloseToday {
  date: string; cashPayments: number; cashEtb: number;
  close: { id: string; expectedEtb: number; countedEtb: number; differenceEtb: number; cashPayments: number; note: string | null; closedAt: string } | null;
}
/** A cashier's end-of-day cash count. */
export const cashCloseApi = {
  today: (organization: string, signal: AbortSignal) => read<CashCloseToday>(`/api/v1/front-desk/${organization}/cash-close`, signal),
  close: async (organization: string, countedEtb: string, note: string): Promise<void> => {
    await mutate(`/api/v1/front-desk/${organization}/cash-close`, json({ countedEtb, note }), 'application/json');
  },
};

export interface PatientInvitationSent { id: string; channel: 'EMAIL' | 'SMS'; sentTo: string; expiresAt: string }
/** A hospital invites a patient it registered to open their MyChart account. */
export const patientInvitationApi = {
  invite: async (organization: string, patient: string, channel: 'EMAIL' | 'SMS', email?: string): Promise<PatientInvitationSent> =>
    (await mutate(`/api/v1/front-desk/${organization}/patients/${patient}/invitation`, json({ channel, email: email || null }),
      'application/json')).json() as Promise<PatientInvitationSent>,
  preview: async (token: string): Promise<{ hospital: string; firstName: string; channel: 'EMAIL' | 'SMS'; emailFixed: boolean }> =>
    (await mutate('/api/v1/patient-invitations/preview', json({ token }), 'application/json')).json() as
      Promise<{ hospital: string; firstName: string; channel: 'EMAIL' | 'SMS'; emailFixed: boolean }>,
  accept: async (token: string, email: string, password: string, dateOfBirth: string): Promise<void> => {
    await mutate('/api/v1/patient-invitations/accept', json({ token, email, password, dateOfBirth }), 'application/json');
  },
};

export interface RecordRequestView {
  id: string; patientId: string; patientName: string; kind: 'CORRECTION' | 'CLOSE_ACCOUNT'; status: 'OPEN' | 'DONE' | 'DECLINED' | 'WITHDRAWN';
  area: string | null; details: string; createdAt: string; decidedAt: string | null; response: string | null; answeredBy: string | null;
}
/** Patients' requests about their own data, and the doctors' and MyChart administrators' answers. */
export const recordRequestApi = {
  mine: (patient: string, signal: AbortSignal) => read<RecordRequestView[]>(`/api/v1/patients/${patient}/record-requests`, signal),
  ask: async (patient: string, kind: 'CORRECTION' | 'CLOSE_ACCOUNT', area: string | null, details: string): Promise<void> => {
    await mutate(`/api/v1/patients/${patient}/record-requests`, json({ kind, area, details }), 'application/json');
  },
  withdraw: async (patient: string, request: string): Promise<void> => {
    await mutate(`/api/v1/patients/${patient}/record-requests/${request}/withdraw`);
  },
  exported: async (patient: string): Promise<void> => { await mutate(`/api/v1/patients/${patient}/record-export`); },
  doctorInbox: (signal: AbortSignal) => read<RecordRequestView[]>('/api/v1/inbox/record-requests', signal),
  adminInbox: (signal: AbortSignal) => read<RecordRequestView[]>('/api/v1/admin/record-requests', signal),
  decide: async (request: string, outcome: 'DONE' | 'DECLINED', response: string): Promise<void> => {
    await mutate(`/api/v1/record-requests/${request}/decision`, json({ outcome, response: response || null }), 'application/json');
  },
};

export interface PendingInvitation { id: string; email: string; role: OrganizationRole; sentAt: string | null; expiresAt: string; doctorName?: string | null }
/** Staff invitations: an organization's administrators invite people to join by email. */
export const staffInvitationApi = {
  pending: (organization: string, signal: AbortSignal) =>
    read<PendingInvitation[]>(`/api/v1/organizations/${organization}/invitations`, signal),
  invite: async (organization: string, email: string, role: OrganizationRole): Promise<PendingInvitation> =>
    (await mutate(`/api/v1/organizations/${organization}/invitations`, json({ email, role }), 'application/json')).json() as Promise<PendingInvitation>,
  revoke: async (organization: string, invitation: string): Promise<void> => {
    await mutate(`/api/v1/organizations/${organization}/invitations/${invitation}`, undefined, undefined, 'DELETE');
  },
  inviteDoctor: async (organization: string, body: { email: string; displayName: string; licenseNumber: string; facilityId: string }): Promise<void> => {
    await mutate(`/api/v1/organizations/${organization}/doctor-invitations`, json(body), 'application/json');
  },
  accept: async (token: string, email: string, password: string): Promise<void> => {
    await mutate('/api/v1/staff-invitations/accept', json({ token, email, password }), 'application/json');
  },
};

export interface OpeningDay { open: boolean; opens: string | null; closes: string | null }
export interface PriceItem { id: string; name: string; amountEtb: number; department: Department | null }
export interface HospitalSettings {
  organizationId: string; departments: Department[]; autoNumber: boolean; numberPrefix: string | null; nextNumber: number;
  nextHospitalNumber: string | null;
  receipt: { name: string | null; address: string | null; phone: string | null; tin: string | null; footer: string | null };
  openingHours: OpeningDay[] | null; openNow: boolean | null; todayHours: string | null; prices: PriceItem[]; updatedAt: string;
}
export interface HospitalSettingsUpdate {
  departments: Department[]; autoNumber: boolean; numberPrefix: string; nextNumber: number; receiptName: string; receiptAddress: string;
  receiptPhone: string; receiptTin: string; receiptFooter: string; openingHours: OpeningDay[] | null;
}
/** A hospital's own settings: administrators change them, the front desk uses them. */
export const settingsApi = {
  get: (organization: string, signal: AbortSignal) => read<HospitalSettings>(`/api/v1/organizations/${organization}/settings`, signal),
  update: async (organization: string, body: HospitalSettingsUpdate): Promise<HospitalSettings> =>
    (await mutate(`/api/v1/organizations/${organization}/settings`, json(body), 'application/json', 'PUT')).json() as Promise<HospitalSettings>,
  addPrice: async (organization: string, name: string, amountEtb: string, department: Department | null): Promise<void> => {
    await mutate(`/api/v1/organizations/${organization}/settings/prices`, json({ name, amountEtb, department }), 'application/json');
  },
  changePrice: async (organization: string, id: string, name: string, amountEtb: string, department: Department | null): Promise<void> => {
    await mutate(`/api/v1/organizations/${organization}/settings/prices/${id}`, json({ name, amountEtb, department }), 'application/json', 'PUT');
  },
  removePrice: async (organization: string, id: string): Promise<void> => {
    await mutate(`/api/v1/organizations/${organization}/settings/prices/${id}`, undefined, undefined, 'DELETE');
  },
};
export interface FrontDesk { organizationId: string; name: string; facilities: { id: string; name: string }[]; doctors: { id: string; name: string }[];
  settings: HospitalSettings | null }
export interface DeskPatient {
  id: string; givenName: string; familyName: string; dateOfBirth: string; phoneNumber: string | null; nationalIdLast4: string | null;
  hospitalNumber: string | null; registeredAt: string; hasMyChartAccount: boolean;
}
export interface DeskAppointment {
  id: string; patientId: string; patientName: string; hospitalNumber: string | null; doctorId: string; doctorName: string;
  startsAt: string; endsAt: string; status: 'SCHEDULED' | 'CANCELLED' | 'COMPLETED' | 'NO_SHOW';
}
export interface DeskWalkIn { id: string; number: number; date: string; facility: string; department: Department; doctor: string | null;
  status: QueueStatus; checkedInAt: string }
export interface DeskPatientDetail { patient: DeskPatient; appointments: DeskAppointment[]; walkIns?: DeskWalkIn[];
  invitation?: { channel: 'EMAIL' | 'SMS'; sentTo: string; sentAt: string; expiresAt: string } | null }
export interface RegisterPatient {
  givenName: string; familyName: string; dateOfBirth: string; nationalId?: string; phoneNumber?: string; hospitalNumber?: string;
  doctorId?: string | null; acknowledgePossibleDuplicate?: boolean;
}
export interface CounterPayment {
  txRef: string; receipt: string; amountEtb: number; method: 'CASH' | 'CARD'; reference: string | null; receivedAt: string; receivedBy: string;
}
export interface DaySummary {
  date: string; totalEtb: number;
  totals: { receivedBy: string; method: 'CASH' | 'CARD'; count: number; totalEtb: number }[];
  payments: { receipt: string; receivedAt: string; patientName: string; description: string; amountEtb: number; method: 'CASH' | 'CARD';
    reference: string | null; receivedBy: string; status: string }[];
}

export type Department = 'GENERAL_OPD' | 'EMERGENCY' | 'PEDIATRICS' | 'MATERNAL_HEALTH' | 'INTERNAL_MEDICINE' | 'SURGERY' | 'DENTAL' | 'EYE' | 'LABORATORY' | 'OTHER';
export const DEPARTMENTS: { id: Department; label: string }[] = [
  { id: 'GENERAL_OPD', label: 'General OPD' }, { id: 'EMERGENCY', label: 'Emergency' }, { id: 'PEDIATRICS', label: 'Children (pediatrics)' },
  { id: 'MATERNAL_HEALTH', label: 'Maternal health' }, { id: 'INTERNAL_MEDICINE', label: 'Internal medicine' },
  { id: 'SURGERY', label: 'Surgery' }, { id: 'DENTAL', label: 'Dental' }, { id: 'EYE', label: 'Eye' },
  { id: 'LABORATORY', label: 'Laboratory' }, { id: 'OTHER', label: 'Other' },
];
export const departmentLabel = (id: Department) => DEPARTMENTS.find((d) => d.id === id)?.label ?? id;
export type QueueStatus = 'WAITING' | 'WITH_DOCTOR' | 'DONE' | 'LEFT';
export interface QueueEntry {
  id: string; number: number; facilityId: string; facilityName: string; patientId: string; patientName: string;
  hospitalNumber: string | null; department: Department; reason: string | null; requestedDoctorId: string | null;
  requestedDoctor: string | null; doctorId: string | null; doctor: string | null; status: QueueStatus;
  checkedInAt: string; calledAt: string | null; finishedAt: string | null; appointmentAt: string | null;
}
/** The walk-in queue: the front desk checks patients in; doctors who work there call them in. */
export const queueApi = {
  checkIn: async (organization: string, body: { patientId: string; facilityId: string; department: Department; doctorId: string | null; reason: string }): Promise<QueueEntry> =>
    (await mutate(`/api/v1/front-desk/${organization}/queue`, json(body), 'application/json')).json() as Promise<QueueEntry>,
  day: (organization: string, facilityId: string, signal: AbortSignal) =>
    read<QueueEntry[]>(`/api/v1/front-desk/${organization}/queue?facilityId=${facilityId}`, signal),
  leftAtDesk: async (organization: string, entry: string): Promise<void> => {
    await mutate(`/api/v1/front-desk/${organization}/queue/${entry}/left`, json({}), 'application/json');
  },
  rooms: (signal: AbortSignal) => read<{ facilityId: string; facilityName: string; entries: QueueEntry[] }[]>('/api/v1/queue', signal),
  callNext: async (facility: string): Promise<QueueEntry> =>
    (await mutate(`/api/v1/queue/facilities/${facility}/call-next`, json({}), 'application/json')).json() as Promise<QueueEntry>,
  call: async (entry: string): Promise<QueueEntry> =>
    (await mutate(`/api/v1/queue/${entry}/call`, json({}), 'application/json')).json() as Promise<QueueEntry>,
  back: async (entry: string): Promise<void> => { await mutate(`/api/v1/queue/${entry}/return`, json({}), 'application/json'); },
  done: async (entry: string): Promise<void> => { await mutate(`/api/v1/queue/${entry}/done`, json({}), 'application/json'); },
  left: async (entry: string): Promise<void> => { await mutate(`/api/v1/queue/${entry}/left`, json({}), 'application/json'); },
};

/** The hospital front desk: registration, the day's schedule and payments taken at the counter. No clinical records. */
export const frontDeskApi = {
  desk: (organization: string, signal: AbortSignal) => read<FrontDesk>(`/api/v1/front-desk/${organization}`, signal),
  search: (organization: string, q: string, signal: AbortSignal) =>
    read<DeskPatient[]>(`/api/v1/front-desk/${organization}/patients?q=${encodeURIComponent(q)}`, signal),
  register: async (organization: string, body: RegisterPatient): Promise<DeskPatient> =>
    (await mutate(`/api/v1/front-desk/${organization}/patients`, json(body), 'application/json')).json() as Promise<DeskPatient>,
  link: async (organization: string, nationalId: string, dateOfBirth: string, hospitalNumber: string): Promise<DeskPatient> =>
    (await mutate(`/api/v1/front-desk/${organization}/patients/link`, json({ nationalId, dateOfBirth, hospitalNumber }),
      'application/json')).json() as Promise<DeskPatient>,
  patient: (organization: string, patient: string, signal: AbortSignal) =>
    read<DeskPatientDetail>(`/api/v1/front-desk/${organization}/patients/${patient}`, signal),
  schedule: (organization: string, date: string, signal: AbortSignal) =>
    read<DeskAppointment[]>(`/api/v1/front-desk/${organization}/schedule?date=${date}`, signal),
  daySummary: (organization: string, date: string, signal: AbortSignal) =>
    read<DaySummary>(`/api/v1/front-desk/${organization}/day-summary?date=${date}`, signal),
  takePayment: async (patient: string, bill: string, method: 'CASH' | 'CARD', amountEtb: string, reference: string): Promise<CounterPayment> =>
    (await mutate(`/api/v1/patients/${patient}/bills/${bill}/counter-payments`, json({ method, amountEtb, reference }),
      'application/json')).json() as Promise<CounterPayment>,
};

export interface Pharmacy { id: string; name: string; city: string; subCity: string | null; addressLine: string | null; phone: string | null }
export type PharmacyOrderStatus = 'SENT' | 'ACCEPTED' | 'READY' | 'DISPENSED' | 'DECLINED' | 'CANCELLED';
export interface PharmacyOrder {
  id: string; serialNumber: string; status: PharmacyOrderStatus; medicationId: string; medicationName: string; dose: string;
  instructions: string; refill: boolean; pharmacy: Pharmacy; prescriber: string | null; priceEtb: number | null;
  pharmacyNote: string | null; pickupCode: string | null; sentAt: string; acceptedAt: string | null; readyAt: string | null;
  closedAt: string | null; patientId: string; patientName: string; patientDateOfBirth: string | null;
  /** AT_PHARMACY when the pharmacy doesn't bill in MyChart; otherwise the status of its bill. */
  billId: string | null; payment: 'AT_PHARMACY' | 'DUE' | 'PAID' | 'VOID' | null; receipt: string | null;
}
export const openPharmacyStatus = (status: PharmacyOrderStatus) => status === 'SENT' || status === 'ACCEPTED' || status === 'READY';

/** Electronic prescriptions to a pharmacy: the patient's side, and the pharmacy's queue. */
export const pharmacyApi = {
  directory: (q: string, signal: AbortSignal) => read<Pharmacy[]>(`/api/v1/pharmacies?q=${encodeURIComponent(q)}`, signal),
  forPatient: (patient: string, signal: AbortSignal) =>
    read<{ preferredPharmacy: Pharmacy | null; orders: PharmacyOrder[] }>(`/api/v1/patients/${patient}/pharmacy-orders`, signal),
  setPreferred: async (patient: string, pharmacyId: string | null): Promise<void> => {
    await mutate(`/api/v1/patients/${patient}/preferred-pharmacy`, json({ pharmacyId }), 'application/json', 'PUT');
  },
  send: async (patient: string, medication: string, pharmacyId: string | null): Promise<PharmacyOrder> =>
    (await mutate(`/api/v1/patients/${patient}/medications/${medication}/pharmacy-orders`, json({ pharmacyId }),
      'application/json')).json() as Promise<PharmacyOrder>,
  cancel: async (patient: string, order: string): Promise<void> => {
    await mutate(`/api/v1/patients/${patient}/pharmacy-orders/${order}/cancel`, json({}), 'application/json');
  },
  workplaces: (signal: AbortSignal) => read<Pharmacy[]>('/api/v1/pharmacy', signal),
  queue: (pharmacy: string, closed: boolean, signal: AbortSignal) =>
    read<PharmacyOrder[]>(`/api/v1/pharmacy/${pharmacy}/orders?closed=${closed}`, signal),
  accept: async (pharmacy: string, order: string, priceEtb: string, note: string): Promise<void> => {
    await mutate(`/api/v1/pharmacy/${pharmacy}/orders/${order}/accept`, json({ priceEtb, note }), 'application/json');
  },
  decline: async (pharmacy: string, order: string, reason: string): Promise<void> => {
    await mutate(`/api/v1/pharmacy/${pharmacy}/orders/${order}/decline`, json({ reason }), 'application/json');
  },
  ready: async (pharmacy: string, order: string): Promise<void> => {
    await mutate(`/api/v1/pharmacy/${pharmacy}/orders/${order}/ready`, json({}), 'application/json');
  },
  dispense: async (pharmacy: string, order: string, pickupCode: string, paidWith: 'CASH' | 'CARD' | null, reference: string): Promise<void> => {
    await mutate(`/api/v1/pharmacy/${pharmacy}/orders/${order}/dispense`, json({ pickupCode, paidWith, reference }), 'application/json');
  },
};

export interface IdentitySide {
  id: string; givenName: string; familyName: string; dateOfBirth: string; nationalIdLast4: string | null; phoneLast4: string | null;
  hasAccount: boolean; registeredAt: string[]; entries: Record<string, number>;
}
export interface IdentityMatch {
  id: string; reason: string; status: 'PENDING' | 'LINKED' | 'DISMISSED' | 'UNLINKED'; createdAt: string; decidedAt: string | null;
  decisionNote: string | null; faydaMatches: boolean; newer: IdentitySide; existing: IdentitySide;
}

/** Possible duplicate patients, for platform administrators to decide. */
export const identityApi = {
  pending: (signal: AbortSignal) => read<IdentityMatch[]>('/api/v1/admin/identity-matches', signal),
  decided: (signal: AbortSignal) => read<IdentityMatch[]>('/api/v1/admin/identity-matches/decided', signal),
  decide: async (id: string, action: 'link' | 'dismiss' | 'unlink', note: string): Promise<IdentityMatch> =>
    (await mutate(`/api/v1/admin/identity-matches/${id}/${action}`, json({ note }), 'application/json')).json() as Promise<IdentityMatch>,
};

export const TWO_STEP_PENDING = 'ROLE_TWO_STEP_PENDING';
export const TWO_STEP_SETUP = 'ROLE_TWO_STEP_SETUP';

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
  /** Join with the activation code from a visit summary. */
  activate: async (code: string, dateOfBirth: string, email: string, password: string): Promise<void> => {
    await mutate('/api/v1/activation', JSON.stringify({ code, dateOfBirth, email, password }), 'application/json');
  },
  requestPasswordReset: async (email: string): Promise<void> => {
    await mutate('/api/v1/auth/password-reset/request', JSON.stringify({ email }), 'application/json');
  },
  confirmPasswordReset: async (token: string, password: string): Promise<void> => {
    await mutate('/api/v1/auth/password-reset/confirm', JSON.stringify({ token, password }), 'application/json');
  },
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
  source?: string | null;
}

export interface AvailabilityWindow {
  dayOfWeek: string;
  startTime: string;
  endTime: string;
}

export interface Slot { startsAt: string; endsAt: string }
export interface Staff { id: string; email: string; assigned: boolean }
export interface InvitationReceipt { id: string; expiresAt: string; deliveryStatus: string }

async function change(path: string, body?: unknown, method = 'POST'): Promise<void> {
  await mutate(path, body === undefined ? undefined : JSON.stringify(body),
    body === undefined ? undefined : 'application/json', method);
}

export const careApi = {
  context: (signal: AbortSignal) => read<{ providers: Provider[] }>('/api/v1/access/context', signal),
  patients: api.patients,
  searchPatients: (page: number, q: string, providerId: string | null, signal: AbortSignal) => {
    const params = new URLSearchParams({ page: String(page), size: '10', q });
    if (providerId) params.set('providerId', providerId);
    return read<Page<Patient>>(`/api/v1/patients?${params}`, signal);
  },
  patient: (id: string, signal: AbortSignal) => read<Patient>(`/api/v1/patients/${encodeURIComponent(id)}`, signal),
  dashboard: (provider: string, signal: AbortSignal) =>
    read<DoctorDashboardData>(`/api/v1/dashboard/providers/${provider}`, signal),
  reviewItems: (provider: string, reviewed: boolean, highOnly: boolean, page: number, signal: AbortSignal) =>
    read<Page<ReviewItem>>(`/api/v1/dashboard/providers/${provider}/review-items?reviewed=${reviewed}&highOnly=${highOnly}&page=${page}&size=10`, signal),
  flagReview: (provider: string, patient: string, priority: ReviewPriority, summary: string, details: string,
    appointmentId: string | null) =>
    change(`/api/v1/dashboard/providers/${provider}/patients/${patient}/review-items`, { priority, summary, details, appointmentId }),
  review: (id: string) => change(`/api/v1/dashboard/review-items/${id}/review`),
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
  acceptProxy: async (token: string, email: string, password: string): Promise<void> => {
    await mutate('/api/v1/proxies/accept', JSON.stringify({ token, email, password }), 'application/json');
  },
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
