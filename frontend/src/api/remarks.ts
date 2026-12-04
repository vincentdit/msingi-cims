import { api } from './client';

/**
 * b186: remark fields on screen, so a remark is remembered when it goes out with a saved form (not when typed and cancelled).
 * Only text found in the body of a successful staff request is remembered.
 */
const live = new Map<symbol, { field: string; text: string; learned?: string }>();

export function trackRemark(id: symbol, field: string, text: string) {
  const old = live.get(id);
  live.set(id, { field, text, learned: old?.learned });
}

export function untrackRemark(id: symbol) {
  live.delete(id);
}

export function learnRemarks(path: string, body: unknown) {
  if (!live.size || body === undefined || path.startsWith('/api/remarks')) return;
  const sent = JSON.stringify(body);
  const items: { field: string; text: string }[] = [];
  live.forEach((r) => {
    const t = r.text.trim();
    if (t.length >= 4 && t !== r.learned && sent.includes(JSON.stringify(t).slice(1, -1))) {
      items.push({ field: r.field, text: t });
      r.learned = t;
    }
  });
  if (items.length) api('/api/remarks/used', { realm: 'staff', method: 'POST', body: { items } }).catch(() => undefined);
}
