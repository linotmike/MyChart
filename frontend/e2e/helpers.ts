import { createHmac } from 'node:crypto';
import { expect, request } from '@playwright/test';
import type { APIRequestContext, APIResponse } from '@playwright/test';

export const BASE = process.env.E2E_BASE_URL ?? 'http://127.0.0.1:5173';
export const MAILPIT = process.env.E2E_MAILPIT_URL ?? 'http://127.0.0.1:8025';
export const ADMIN = { email: process.env.E2E_ADMIN_EMAIL ?? 'admin@qa.example.test', password: process.env.E2E_ADMIN_PASSWORD ?? 'qa-admin-password-only' };
export const PASSWORD = 'qa-synthetic-password-1';

/** A signed-in (or anonymous) API session that behaves like the browser: cookie session plus CSRF header. */
export class Session {
  readonly ctx: APIRequestContext;
  readonly email: string | null;

  private constructor(ctx: APIRequestContext, email: string | null) {
    this.ctx = ctx;
    this.email = email;
  }

  static async anonymous(): Promise<Session> {
    return new Session(await request.newContext({ baseURL: BASE }), null);
  }

  static async login(email: string, password = PASSWORD): Promise<Session> {
    const session = await Session.anonymous();
    const response = await session.loginRaw(email, password);
    expect(response.status(), `login ${email}`).toBe(204);
    return new Session(session.ctx, email);
  }

  async loginRaw(email: string, password: string): Promise<APIResponse> {
    return this.ctx.post('/api/v1/auth/login', { form: { email, password }, headers: await this.csrf() });
  }

  async csrf(): Promise<Record<string, string>> {
    const token = await (await this.ctx.get('/api/v1/auth/csrf')).json() as { headerName: string; token: string };
    return { [token.headerName]: token.token };
  }

  get(path: string) { return this.ctx.get(path); }

  async send(method: 'POST' | 'PUT' | 'DELETE', path: string, data?: unknown, withCsrf = true): Promise<APIResponse> {
    const headers = withCsrf ? await this.csrf() : {};
    return this.ctx.fetch(path, { method, headers, data: data === undefined ? undefined : data });
  }

  post(path: string, data?: unknown) { return this.send('POST', path, data); }
  put(path: string, data?: unknown) { return this.send('PUT', path, data); }
  delete(path: string) { return this.send('DELETE', path); }

  async json<T>(response: Promise<APIResponse> | APIResponse, status = 200): Promise<T> {
    const r = await response;
    const body = await r.text();
    expect(r.status(), `${r.url()} -> ${body.slice(0, 300)}`).toBe(status);
    return (body ? JSON.parse(body) : undefined) as T;
  }

  async logout() { return this.post('/api/v1/auth/logout'); }
  async dispose() { await this.ctx.dispose(); }
}

export async function status(response: Promise<APIResponse> | APIResponse): Promise<number> {
  return (await response).status();
}

/** Waits for the newest email to this address that carries a #invite=, #reset= or #proxy= link, and returns its token. */
export async function emailToken(to: string, kind: 'invite' | 'reset' | 'proxy' | 'staff' | 'join', after = 0): Promise<string> {
  const api = await request.newContext({ baseURL: MAILPIT });
  const pattern = new RegExp(`#${kind}=([A-Za-z0-9_-]{43})`);
  try {
    for (let attempt = 0; attempt < 30; attempt++) {
      const search = await (await api.get(`/api/v1/search?query=${encodeURIComponent(`to:"${to}"`)}`)).json() as
        { messages: { ID: string; Created: string }[] };
      const newestFirst = [...search.messages].filter((m) => Date.parse(m.Created) >= after)
        .sort((a, b) => b.Created.localeCompare(a.Created));
      for (const summary of newestFirst) {
        const message = await (await api.get(`/api/v1/message/${summary.ID}`)).json() as { Text: string };
        const match = message.Text.match(pattern);
        if (match) return match[1]!;
      }
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    throw new Error(`No ${kind} email to ${to} arrived in Mailpit`);
  } finally {
    await api.dispose();
  }
}

/** The text of the newest email to this address sent after the given time. */
export async function latestEmail(to: string, after = 0): Promise<string> {
  const api = await request.newContext({ baseURL: MAILPIT });
  try {
    for (let attempt = 0; attempt < 30; attempt++) {
      const search = await (await api.get(`/api/v1/search?query=${encodeURIComponent(`to:"${to}"`)}`)).json() as
        { messages: { ID: string; Created: string }[] };
      const newest = [...search.messages].filter((m) => Date.parse(m.Created) >= after)
        .sort((a, b) => b.Created.localeCompare(a.Created))[0];
      if (newest) return ((await (await api.get(`/api/v1/message/${newest.ID}`)).json()) as { Text: string }).Text;
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    throw new Error(`No email to ${to} arrived in Mailpit`);
  } finally {
    await api.dispose();
  }
}

export const invitationToken = (to: string) => emailToken(to, 'invite');

/** Calendar date in Addis Ababa, `days` from today. */
export function addisDate(days: number): string {
  const d = new Date(Date.now() + days * 86_400_000);
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Addis_Ababa' }).format(d);
}

/** A unique suffix per test run, so reruns against the same database don't collide. */
export const RUN = process.env.E2E_RUN ?? Date.now().toString(36);
export const email = (name: string) => `${name}.${RUN}@qa.example.test`;

/** The current 6-digit authenticator code for a Base32 secret (RFC 6238), as a phone app would show it. */
export function totp(secret: string, offsetSteps = 0): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = '';
  for (const c of secret.replace(/\s/g, '').toUpperCase()) bits += alphabet.indexOf(c).toString(2).padStart(5, '0');
  const key = Buffer.from((bits.match(/.{8}/g) ?? []).map((b) => parseInt(b, 2)));
  const message = Buffer.alloc(8);
  message.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30_000) + offsetSteps));
  const hash = createHmac('sha1', key).update(message).digest();
  const offset = hash[hash.length - 1] & 15;
  return String((hash.readUInt32BE(offset) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}
