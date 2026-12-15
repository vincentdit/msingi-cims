import type { Problem } from './types';
import { inOfflineView, readOffline, saveOffline } from './offline';
import { learnRemarks } from './remarks';
import { learnFields, snapshotFields } from './fieldMemory';

/**
 * Minimal API client.
 * - The institution is resolved by the backend from the host name. For local testing of another
 *   institution set VITE_TENANT (sent as the X-Tenant header).
 * - Applicant, student, staff and Msingi platform sessions are kept separately in sessionStorage.
 */
export type Realm = 'applicant' | 'staff' | 'student' | 'platform' | 'family';

const TENANT = import.meta.env.VITE_TENANT as string | undefined;
const API_BASE = (import.meta.env.VITE_API_BASE as string | undefined) ?? '';

const key = (realm: Realm) => `cims.${realm}.session`;

export function getToken(realm: Realm): string | null {
  try {
    const raw = sessionStorage.getItem(key(realm));
    if (!raw) return null;
    const s = JSON.parse(raw) as { token: string; expiresAt: number };
    if (Date.now() > s.expiresAt) {
      sessionStorage.removeItem(key(realm));
      return null;
    }
    return s.token;
  } catch {
    return null;
  }
}

export function setSession(realm: Realm, token: string, expiresInSeconds: number, user: unknown) {
  sessionStorage.setItem(key(realm), JSON.stringify({ token, expiresAt: Date.now() + expiresInSeconds * 1000 - 30_000, user }));
}

export function getSessionUser<T>(realm: Realm): T | null {
  try {
    const raw = sessionStorage.getItem(key(realm));
    return raw && getToken(realm) ? (JSON.parse(raw).user as T) : null;
  } catch {
    return null;
  }
}

export function clearSession(realm: Realm) {
  sessionStorage.removeItem(key(realm));
}

const UNREACHABLE: Problem = {
  status: 503,
  code: 'SERVER_UNREACHABLE',
  title: 'Cannot reach the CIMS server',
  detail: import.meta.env.DEV
    ? 'Cannot reach the CIMS server. Please check your connection and try again. (Developers: is the backend running, and does the frontend proxy point at it?)'
    : 'Cannot reach the CIMS server. Check your internet connection; if it is working, CIMS may be restarting after an update, so try again in a minute.',
};

export class ApiError extends Error {
  constructor(public problem: Problem) {
    super(problem.detail ?? problem.title ?? 'Request failed');
  }
}

export async function api<T>(path: string, options: { method?: string; body?: unknown; realm?: Realm } = {}): Promise<T> {
  // the installed student app keeps a copy of a few pages for when there is no network (api/offline.ts)
  const offlineCopy = options.realm === 'student' && (options.method ?? 'GET') === 'GET';
  if (offlineCopy && !getToken('student') && inOfflineView()) {
    const saved = readOffline<T>(path);
    if (saved !== undefined) return saved;
    throw new ApiError(UNREACHABLE);
  }
  // b370: the text boxes on screen as the form is sent; what went out with it is remembered for their suggestions
  const fields = (options.realm === 'staff' || options.realm === 'platform') && (options.method ?? 'GET') !== 'GET' && options.body !== undefined
    && !path.startsWith('/api/remarks') ? snapshotFields() : [];
  const data = await request<T>(path, options).catch((e: unknown) => {
    if (offlineCopy && e instanceof ApiError && e.problem.code === 'SERVER_UNREACHABLE') {
      const saved = readOffline<T>(path);
      if (saved !== undefined) return saved;
    }
    throw e;
  });
  if (offlineCopy) saveOffline(path, data);
  // b186: remarks that went out with a saved staff form are remembered for suggestions
  if (options.realm === 'staff' && (options.method ?? 'GET') !== 'GET') learnRemarks(path, options.body);
  if (fields.length) learnFields(fields, options.body);
  return data;
}

async function request<T>(path: string, options: { method?: string; body?: unknown; realm?: Realm }): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (TENANT) headers['X-Tenant'] = TENANT;
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (options.realm) {
    const token = getToken(options.realm);
    if (token) headers.Authorization = `Bearer ${token}`;
  }
  let res: Response;
  try {
    res = await fetch(`${API_BASE}${path}`, {
      method: options.method ?? 'GET',
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    });
  } catch {
    throw new ApiError(UNREACHABLE);
  }
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  let data: unknown;
  try {
    data = text ? JSON.parse(text) : undefined;
  } catch {
    // An HTML page or empty proxy error instead of JSON: the request never reached the CIMS API.
    throw new ApiError(UNREACHABLE);
  }
  if (!res.ok && data === undefined && res.status >= 500) {
    throw new ApiError(UNREACHABLE);
  }
  if (!res.ok) {
    if (res.status === 401 && options.realm) { clearSession(options.realm); window.dispatchEvent(new Event('cims:signed-out')); }
    throw new ApiError((data as Problem) ?? { status: res.status, title: res.statusText });
  }
  return data as T;
}

/** Sends a file (multipart form) to the API, e.g. a photo upload. */
export async function uploadForm<T>(path: string, realm: Realm, form: FormData, method: 'POST' | 'PUT' = 'PUT'): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (TENANT) headers['X-Tenant'] = TENANT;
  const token = getToken(realm);
  if (token) headers.Authorization = `Bearer ${token}`;
  // b367: sent with XMLHttpRequest so the bytes sent can be shown as a percentage (UploadProgress)
  const id = `${Date.now()}-${Math.random()}`;
  const tell = (loaded: number, total: number, done = false) =>
    window.dispatchEvent(new CustomEvent<UploadTick>('cims-upload', { detail: { id, loaded, total, done } }));
  const res = await new Promise<{ status: number; statusText: string; text: string }>((resolve, reject) => {
    const x = new XMLHttpRequest();
    x.open(method, `${API_BASE}${path}`);
    Object.entries(headers).forEach(([k, v]) => x.setRequestHeader(k, v));
    x.upload.onprogress = (e) => { if (e.lengthComputable) tell(e.loaded, e.total); };
    x.onload = () => { tell(1, 1, true); resolve({ status: x.status, statusText: x.statusText, text: x.responseText }); };
    x.onerror = () => { tell(0, 0, true); reject(new ApiError(UNREACHABLE)); };
    x.onabort = x.onerror;
    x.send(form);
  });
  let data: unknown;
  try {
    data = res.text ? JSON.parse(res.text) : undefined;
  } catch {
    data = undefined;
  }
  if (res.status < 200 || res.status >= 300) {
    if (res.status === 401) clearSession(realm);
    throw new ApiError((data as Problem) ?? { status: res.status, title: res.statusText });
  }
  return data as T;
}

/** b367: how far a file being sent has got, for the upload bar. */
export interface UploadTick { id: string; loaded: number; total: number; done: boolean }

/**
 * The address of a public image from the API for an <img>. With a single-institution address (the usual set-up) the
 * path works as it is; when the institution is picked by header (development), the image is fetched with it.
 */
export async function publicImageUrl(path: string): Promise<string> {
  if (!TENANT) return `${API_BASE}${path}`;
  const res = await fetch(`${API_BASE}${path}`, { headers: { 'X-Tenant': TENANT } });
  if (!res.ok) throw new Error('Image not available');
  return URL.createObjectURL(await res.blob());
}

/** An image the API serves only to signed-in users (e.g. a student's photo), as an address for an <img>. */
/** b357: a file behind sign-in as an object URL, with its type and the name the server gives it (to show it, or save it). */
export async function fetchPrivateFile(path: string, realm: Realm): Promise<{ url: string; type: string; name: string; blob: Blob }> {
  const headers: Record<string, string> = {};
  if (TENANT) headers['X-Tenant'] = TENANT;
  const token = getToken(realm);
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await trackBusy(fetch(`${API_BASE}${path}`, { headers }));
  if (!res.ok) throw new Error('File not available');
  const blob = await res.blob();
  const cd = res.headers.get('Content-Disposition') ?? '';
  const m = cd.match(/filename\*=UTF-8''([^;]+)/i) ?? cd.match(/filename="?([^";]+)"?/i);
  const type = blob.type || res.headers.get('Content-Type') || '';
  const ext = type.includes('pdf') ? '.pdf' : type.includes('png') ? '.png' : type.includes('jpeg') ? '.jpg' : '';
  return { url: URL.createObjectURL(blob), type, name: m ? decodeURIComponent(m[1]) : `document${ext}`, blob };
}

export async function privateImageUrl(path: string, realm: Realm): Promise<string> {
  const headers: Record<string, string> = {};
  if (TENANT) headers['X-Tenant'] = TENANT;
  const token = getToken(realm);
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`${API_BASE}${path}`, { headers });
  if (!res.ok) throw new Error('Image not available');
  return URL.createObjectURL(await res.blob());
}

/** Downloads a file from the API with the session token (e.g. CSV exports); method POST for documents issued on request. */
/** Work done outside React Query (downloads, uploads), counted so the progress bar at the top shows it too. */
export function trackBusy<T>(work: Promise<T>): Promise<T> {
  window.dispatchEvent(new CustomEvent('cims-busy', { detail: 1 }));
  return work.finally(() => window.dispatchEvent(new CustomEvent('cims-busy', { detail: -1 })));
}

export function download(path: string, realm: Realm, filename: string, method: 'GET' | 'POST' = 'GET', body?: unknown) {
  return trackBusy(downloadNow(path, realm, filename, method, body));
}

async function downloadNow(path: string, realm: Realm, filename: string, method: 'GET' | 'POST' = 'GET', body?: unknown) {
  const headers: Record<string, string> = {};
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (TENANT) headers['X-Tenant'] = TENANT;
  const token = getToken(realm);
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`${API_BASE}${path}`, { headers, method, body: body !== undefined ? JSON.stringify(body) : undefined });
  if (!res.ok) {
    const problem = await res.json().catch(() => undefined);
    throw new ApiError(problem ?? { status: res.status, title: 'Download failed', detail: 'The file could not be downloaded.' });
  }
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

/** Sends a file as the raw request body (e.g. a filled Excel template) and returns the JSON response. */
export async function upload<T>(path: string, realm: Realm, file: File): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json', 'Content-Type': file.type || 'application/octet-stream' };
  if (TENANT) headers['X-Tenant'] = TENANT;
  const token = getToken(realm);
  if (token) headers.Authorization = `Bearer ${token}`;
  let res: Response;
  try {
    res = await fetch(`${API_BASE}${path}`, { method: 'POST', headers, body: file });
  } catch {
    throw new ApiError(UNREACHABLE);
  }
  const data = await res.json().catch(() => undefined);
  if (!res.ok) throw new ApiError((data as Problem) ?? { status: res.status, title: res.statusText });
  return data as T;
}

export const formatTzs = (n: number | undefined | null) =>
  n == null ? '—' : `TZS ${Number(n).toLocaleString('en-TZ', { maximumFractionDigits: 0 })}`;

/** Dates in the language on screen: "14 Oct 2026" or "14 Okt 2026" (BR-40). */
const dateLocale = () => (document.documentElement.lang === 'sw' ? 'sw-TZ' : 'en-GB');

export const formatDate = (iso?: string) =>
  iso ? new Date(iso).toLocaleDateString(dateLocale(), { day: 'numeric', month: 'short', year: 'numeric' }) : '—';

export const formatDateTime = (iso?: string) =>
  iso ? new Date(iso).toLocaleString(dateLocale(), { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '—';
