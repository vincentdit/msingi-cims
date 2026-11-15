/**
 * The student app's copy for when there is no network (FR-STU-01). Only when the portal runs as the installed app — the student's
 * own phone — the last answers for the home page, fees and invoices, results, timetable, attendance, modules, notices, profile, semester
 * registration, clearance, hostel, resits, appeals and industrial training are kept in this
 * browser's storage. When the server cannot be reached the copy is shown instead, read-only, with the time it was saved. Signing
 * out (by hand) deletes it; a shared or borrowed phone that only opened the portal in a browser keeps nothing.
 */

const PREFIX = 'cims.offline.';
const VIEW_FLAG = 'cims.student.offlineView';
const PATHS = ['/api/student/dashboard', '/api/student/account', '/api/student/results', '/api/student/timetable', '/api/student/attendance', '/api/student/modules', '/api/student/library',
  '/api/student/notices', '/api/student/profile',
  // b109: more of the portal readable without a network
  '/api/student/semester-registration', '/api/student/clearance', '/api/student/hostel', '/api/student/resits', '/api/student/competence', '/api/student/ipt',
  '/api/student/appeals', '/api/student/evaluations'];
/** Pages read by an id or a date in the path (a module, an invoice, a notice, a week of the timetable). */
const PREFIXES = ['/api/student/timetable', '/api/student/modules/', '/api/student/invoices/', '/api/student/notices/'];

interface Saved { at: number; data: unknown }

let servedSince: number | null = null;

/** Running as the installed app (home-screen icon), not in a browser tab. */
export function isInstalled(): boolean {
  try {
    return window.matchMedia('(display-mode: standalone)').matches || (navigator as Navigator & { standalone?: boolean }).standalone === true;
  } catch {
    return false;
  }
}

export function keepsOfflineCopy(path: string): boolean {
  const p = path.split('?')[0];
  return PATHS.includes(p) || PREFIXES.some((x) => p.startsWith(x));
}

export function saveOffline(path: string, data: unknown) {
  if (!isInstalled() || !keepsOfflineCopy(path)) return;
  try {
    localStorage.setItem(PREFIX + path, JSON.stringify({ at: Date.now(), data } satisfies Saved));
  } catch { /* storage full or blocked: nothing kept */ }
  if (servedSince !== null) {
    servedSince = null;
    window.dispatchEvent(new Event('cims:offline-change'));
  }
}

export function readOffline<T>(path: string): T | undefined {
  if (!keepsOfflineCopy(path)) return undefined;
  try {
    const raw = localStorage.getItem(PREFIX + path);
    if (!raw) return undefined;
    const s = JSON.parse(raw) as Saved;
    if (servedSince === null || s.at < servedSince) {
      servedSince = s.at;
      window.dispatchEvent(new Event('cims:offline-change'));
    }
    return s.data as T;
  } catch {
    return undefined;
  }
}

/** When the copy now on screen was saved, or null while the app is talking to the server. */
export function offlineSince(): number | null {
  return servedSince;
}

/** The time of the newest saved answer, or null when this phone keeps no copy. */
export function savedCopyAt(): number | null {
  let newest: number | null = null;
  try {
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (!k?.startsWith(PREFIX)) continue;
      const at = (JSON.parse(localStorage.getItem(k) ?? '{}') as Saved).at;
      if (at && (newest === null || at > newest)) newest = at;
    }
  } catch { /* no storage */ }
  return newest;
}

export function clearOffline() {
  try {
    const keys: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k?.startsWith(PREFIX)) keys.push(k);
    }
    keys.forEach((k) => localStorage.removeItem(k));
    sessionStorage.removeItem(VIEW_FLAG);
  } catch { /* nothing to clear */ }
  servedSince = null;
}

/** Opening the saved copy without signing in (no network, so no sign-in is possible); ends at the next sign-in. */
export function startOfflineView() {
  try { sessionStorage.setItem(VIEW_FLAG, '1'); } catch { /* ignore */ }
}

export function endOfflineView() {
  try { sessionStorage.removeItem(VIEW_FLAG); } catch { /* ignore */ }
}

export function inOfflineView(): boolean {
  try { return sessionStorage.getItem(VIEW_FLAG) === '1'; } catch { return false; }
}
