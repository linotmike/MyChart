import { ApiError, csrfToken, reportUnauthorized } from '../api';

// Patient-portal data. Endpoints marked "planned" are not on the backend yet: until they are,
// they answer 404 and the portal shows an empty state instead of an error.

export interface AccessEvent {
  id: string; occurredAt: string; action: string; outcome: 'ALLOWED' | 'DENIED';
  actorEmail: string | null; actorRole: string | null; resourceId: string | null;
}
export interface ResultComponent { name: string; value: string; unit: string; range: string; flag: 'H' | 'L' | 'A' | null }
export type ResultStatus = 'PRELIMINARY' | 'FINAL' | 'ENTERED_IN_ERROR';
export interface LabResult {
  id: string; name: string; collectedAt: string; orderedBy: string; performedAt: string | null; status: ResultStatus;
  released: boolean; releasedAt: string | null; isNew: boolean; note: string | null; components: ResultComponent[];
  source?: string | null;
}
export interface ComponentInput { name: string; value: string; unit: string; low: number | null; high: number | null; abnormal: boolean }
export interface RecordResult {
  name: string; collectedAt: string; status: 'PRELIMINARY' | 'FINAL'; components: ComponentInput[]; note: string; release: boolean;
}
export interface Medication {
  id: string; name: string; dose: string; instructions: string; prescribedBy: string; startedOn: string; refillsLeft: number;
  status?: 'ACTIVE' | 'STOPPED' | 'ENTERED_IN_ERROR'; refillPending?: boolean; source?: string | null; refillAllowed?: boolean;
}
export type Severity = 'MILD' | 'MODERATE' | 'SEVERE';
export interface Allergy { id: string; substance: string; reaction: string | null; severity: Severity; recordedBy?: string | null; source?: string | null }
export interface Condition { id: string; name: string; since: string; icd10Code?: string | null; status?: 'ACTIVE' | 'RESOLVED'; source?: string | null }
export type RefillStatus = 'PENDING' | 'APPROVED' | 'DENIED';
export interface RefillRequest {
  id: string; medicationId: string; medicationName: string; dose: string; refillsLeft: number; patientId: string;
  patientName: string; status: RefillStatus; requestedAt: string; decidedAt: string | null; decidedBy: string | null;
  decisionNote: string | null;
}
export interface ThreadSummary {
  id: string; subject: string; patientId: string; patientName: string; providerId: string; providerName: string;
  lastMessageAt: string; unread: boolean; preview: string;
}
export interface ThreadMessage { id: string; fromPatient: boolean; senderName: string; body: string; sentAt: string }
export interface ThreadDetail {
  id: string; subject: string; patientId: string; patientName: string; providerId: string; providerName: string;
  canReply: boolean; messages: ThreadMessage[];
}
export interface Bill {
  id: string; description: string; facility: string; serviceDate: string; amountEtb: number; currency: string;
  status: 'DUE' | 'PAID' | 'VOID'; dueDate: string; receipt: string | null; paidAt: string | null;
  voidReason: string | null; pendingTxRef: string | null; canManage?: boolean; paymentAllowed?: boolean;
}
export interface TextMessage { id: string; kind: 'APPOINTMENT_REMINDER' | 'NOTICE'; body: string; status: 'QUEUED' | 'SENT' | 'FAILED' | 'CANCELLED'; createdAt: string; sentAt: string | null }
export type ProxyRelationship = 'PARENT' | 'GUARDIAN' | 'SPOUSE' | 'CHILD' | 'SIBLING' | 'CAREGIVER' | 'OTHER';
export interface Proxy {
  id: string; email: string; relationship: ProxyRelationship; state: 'PENDING' | 'ACTIVE' | 'EXPIRED' | 'REVOKED';
  invitedAt: string; acceptedAt: string | null; revokedAt: string | null;
}
export type PaymentMethod = 'TELEBIRR' | 'CBE_BIRR' | 'CARD' | 'BANK' | 'OTHER' | 'CASH';
export interface PaymentStarted { txRef: string; checkoutUrl: string; sandbox: boolean }
export type PaymentStatus = 'PENDING' | 'SUCCEEDED' | 'FAILED' | 'EXPIRED' | 'REFUNDED';
export interface PaymentState { txRef: string; status: PaymentStatus; failureReason: string | null; bill: Bill }
export interface PaymentRecord {
  txRef: string; billId: string; billDescription: string; amountEtb: number; currency: string; method: string; status: PaymentStatus;
  createdAt: string; completedAt: string | null; needsReview: boolean; reviewReason: string | null; refundReference: string | null;
  refundedAt: string | null; events: { event: string; detail: string | null; at: string }[];
}
export interface PatientSummary { id: string; givenName: string; familyName: string; dateOfBirth: string;
  nationalId: string | null; phoneNumber: string | null; smsOptIn?: boolean; ownerProviderId?: string | null; preferredLanguage?: 'en' | 'am' }

async function call(path: string, init: RequestInit = {}): Promise<Response> {
  let response: Response;
  try {
    response = await fetch(path, { ...init, credentials: 'same-origin', cache: 'no-store' });
  } catch (error) {
    if (init.signal?.aborted) throw error;
    throw new Error('We could not reach MyChart Ethiopia. Check your connection and try again.');
  }
  if (!response.ok) {
    reportUnauthorized(path, response.status);
    let detail = response.status === 401 ? 'Please log in again.' : 'Something went wrong. Please try again.';
    if (response.headers.get('Content-Type')?.includes('json')) {
      const problem: unknown = await response.json();
      if (typeof problem === 'object' && problem !== null && 'detail' in problem && typeof problem.detail === 'string') {
        detail = problem.detail;
      }
    }
    throw new ApiError(response.status, detail);
  }
  return response;
}

async function send(path: string, method: string, body?: unknown): Promise<Response> {
  const token = await csrfToken();
  const headers = new Headers({ [token.headerName]: token.token });
  if (body !== undefined) headers.set('Content-Type', 'application/json');
  return call(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
}

const read = async <T,>(path: string, signal?: AbortSignal) => (await call(path, { signal })).json() as Promise<T>;

/** A planned endpoint: a 404 means "not offered yet", so return the empty value. */
async function planned<T>(path: string, empty: T, signal?: AbortSignal): Promise<T> {
  try {
    return await read<T>(path, signal);
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return empty;
    throw error;
  }
}

const base = (patient: string) => `/api/v1/patients/${encodeURIComponent(patient)}`;

export type RequestStatus = 'REQUESTED' | 'ACCEPTED' | 'IN_PROGRESS' | 'COMPLETED' | 'REJECTED' | 'CANCELLED';
export type TimelineKind = 'HEALTH_ISSUE' | 'ALLERGY' | 'MEDICATION' | 'RESULT' | 'VISIT' | 'APPOINTMENT';
export interface TimelineEntry {
  kind: TimelineKind; id: string; at: string | null; dateOnly: boolean; title: string | null; detail: string | null;
  status: string; source: string | null;
}
export interface TimelineSource { facilityId: string; name: string; connected: boolean; lastReceivedAt: string | null }
export interface TimelineData { upcoming: TimelineEntry[]; entries: TimelineEntry[]; sources: TimelineSource[] }

export interface FacilityRequest {
  id: string; facility: string; kind: 'REFILL' | 'APPOINTMENT' | 'APPOINTMENT_CANCEL'; status: RequestStatus; about: string;
  details: string | null; responseNote: string | null; createdAt: string; updatedAt: string;
  appointmentId: string | null; medicationId: string | null;
}
export interface ConnectedFacility { id: string; name: string; phone: string | null }

export const portalApi = {
  payments: (patient: string, signal: AbortSignal) => read<PaymentRecord[]>(`${base(patient)}/payments`, signal),
  recordRefund: async (patient: string, txRef: string, reference: string, note: string): Promise<PaymentRecord> =>
    (await send(`${base(patient)}/payments/${encodeURIComponent(txRef)}/refund`, 'POST', { reference, note })).json() as Promise<PaymentRecord>,
  timeline: (patient: string, signal: AbortSignal) => read<TimelineData>(`${base(patient)}/timeline`, signal),
  connectedFacilities: (patient: string, signal: AbortSignal) => read<ConnectedFacility[]>(`${base(patient)}/connected-facilities`, signal),
  facilityRequests: (patient: string, signal: AbortSignal) => read<FacilityRequest[]>(`${base(patient)}/facility-requests`, signal),
  requestVisit: async (patient: string, facilityId: string, details: string): Promise<FacilityRequest> =>
    (await send(`${base(patient)}/facility-requests/appointment`, 'POST', { facilityId, details })).json() as Promise<FacilityRequest>,
  requestCancellation: async (patient: string, appointment: string, details: string): Promise<FacilityRequest> =>
    (await send(`${base(patient)}/appointments/${appointment}/cancellation-request`, 'POST', { details })).json() as Promise<FacilityRequest>,
  activationCode: async (patient: string): Promise<{ code: string; expiresAt: string }> =>
    (await send(`${base(patient)}/activation-code`, 'POST')).json() as Promise<{ code: string; expiresAt: string }>,
  patients: (signal: AbortSignal) =>
    read<{ content: PatientSummary[] }>('/api/v1/patients?page=0&size=20', signal).then((page) => page.content),
  accessLog: (patient: string, signal: AbortSignal) =>
    read<{ content: AccessEvent[] }>(`${base(patient)}/access-log?size=50`, signal).then((page) => page.content),
  proxies: (patient: string, signal: AbortSignal) => read<Proxy[]>(`${base(patient)}/proxies`, signal),
  inviteProxy: async (patient: string, email: string, relationship: ProxyRelationship) =>
    (await send(`${base(patient)}/proxies`, 'POST', { email, relationship })).json() as Promise<Proxy>,
  revokeProxy: async (patient: string, proxy: string) =>
    (await send(`${base(patient)}/proxies/${proxy}`, 'DELETE')).json() as Promise<Proxy>,
  setTextLanguage: async (patient: string, language: 'en' | 'am') =>
    (await send(`${base(patient)}/language`, 'PUT', { language })).json() as Promise<PatientSummary>,
  setSmsPreference: async (patient: string, optIn: boolean) =>
    (await send(`${base(patient)}/sms-preference`, 'PUT', { optIn })).json() as Promise<PatientSummary>,
  texts: (patient: string, signal: AbortSignal) => read<TextMessage[]>(`${base(patient)}/texts`, signal),
  updateIdentifiers: async (patient: string, nationalId: string, phoneNumber: string) =>
    (await send(`${base(patient)}/identifiers`, 'PUT', { nationalId, phoneNumber })).json() as Promise<PatientSummary>,
  // Planned endpoints.
  results: (patient: string, signal: AbortSignal) => read<LabResult[]>(`${base(patient)}/results`, signal),
  result: (patient: string, result: string) => read<LabResult>(`${base(patient)}/results/${result}`),
  recordResult: async (patient: string, body: RecordResult) =>
    (await send(`${base(patient)}/results`, 'POST', body)).json() as Promise<LabResult>,
  releaseResult: async (patient: string, result: string, note: string) =>
    (await send(`${base(patient)}/results/${result}/release`, 'PUT', { note: note || null })).json() as Promise<LabResult>,
  setResultStatus: async (patient: string, result: string, status: ResultStatus) =>
    (await send(`${base(patient)}/results/${result}/status`, 'PUT', { status })).json() as Promise<LabResult>,
  medications: (patient: string, signal: AbortSignal) => planned<Medication[]>(`${base(patient)}/medications`, [], signal),
  allergies: (patient: string, signal: AbortSignal) => planned<Allergy[]>(`${base(patient)}/allergies`, [], signal),
  conditions: (patient: string, signal: AbortSignal) => planned<Condition[]>(`${base(patient)}/conditions`, [], signal),
  bills: (patient: string, signal: AbortSignal) => read<Bill[]>(`${base(patient)}/bills`, signal),
  // Secure messaging: the signed-in patient's or provider's conversations.
  threads: (signal: AbortSignal) => read<ThreadSummary[]>('/api/v1/messages/threads', signal),
  thread: (thread: string, signal?: AbortSignal) => read<ThreadDetail>(`/api/v1/messages/threads/${encodeURIComponent(thread)}`, signal),
  startThread: async (body: { providerId?: string; patientId?: string; subject: string; body: string }) =>
    (await send('/api/v1/messages/threads', 'POST', body)).json() as Promise<ThreadDetail>,
  reply: async (thread: string, body: string) =>
    (await send(`/api/v1/messages/threads/${encodeURIComponent(thread)}/messages`, 'POST', { body })).json() as Promise<ThreadDetail>,
  requestRefill: (patient: string, medication: string) =>
    send(`${base(patient)}/medications/${medication}/refill-requests`, 'POST'),
  // Clinic side: recording and correcting entries.
  recordAllergy: async (patient: string, body: { substance: string; reaction: string; severity: Severity }) =>
    (await send(`${base(patient)}/allergies`, 'POST', body)).json() as Promise<Allergy>,
  recordCondition: async (patient: string, body: { name: string; icd10Code: string; onsetDate: string | null }) =>
    (await send(`${base(patient)}/conditions`, 'POST', body)).json() as Promise<Condition>,
  prescribe: async (patient: string, body: { name: string; dose: string; instructions: string; startedOn: string; refills: number }) =>
    (await send(`${base(patient)}/medications`, 'POST', body)).json() as Promise<Medication>,
  setStatus: (patient: string, kind: 'allergies' | 'conditions' | 'medications', id: string, status: string) =>
    send(`${base(patient)}/${kind}/${id}/status`, 'PUT', { status }),
  refillRequests: (patient: string, signal: AbortSignal) => read<RefillRequest[]>(`${base(patient)}/refill-requests`, signal),
  refillInbox: (signal: AbortSignal) => read<RefillRequest[]>('/api/v1/inbox/refill-requests', signal),
  decideRefill: async (patient: string, refill: string, decision: 'APPROVED' | 'DENIED', note: string) =>
    (await send(`${base(patient)}/refill-requests/${refill}/decision`, 'PUT', { decision, note: note || null })).json() as Promise<RefillRequest>,
  startPayment: async (patient: string, bill: string, method: PaymentMethod) =>
    (await send(`${base(patient)}/bills/${bill}/payments`, 'POST', { method })).json() as Promise<PaymentStarted>,
  checkPayment: async (txRef: string) =>
    (await send(`/api/v1/payments/${encodeURIComponent(txRef)}/check`, 'POST')).json() as Promise<PaymentState>,
  completeSandbox: async (txRef: string, success: boolean) =>
    (await send(`/api/v1/payments/sandbox/${encodeURIComponent(txRef)}`, 'POST', { success })).json() as Promise<PaymentState>,
  billingFacilities: (patient: string, signal: AbortSignal) =>
    read<{ id: string; name: string }[]>(`${base(patient)}/bills/facilities`, signal),
  createBill: async (patient: string, body: { description: string; serviceDate: string; dueDate: string; amountEtb: string; facilityId?: string | null }) =>
    (await send(`${base(patient)}/bills`, 'POST', body)).json() as Promise<Bill>,
  voidBill: async (patient: string, bill: string, reason: string) =>
    (await send(`${base(patient)}/bills/${bill}/void`, 'PUT', { reason })).json() as Promise<Bill>,
};
