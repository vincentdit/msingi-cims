import { api } from './client';

/**
 * b370: what staff type in the text boxes of CIMS, remembered so the boxes can suggest it next time (FieldPredictor). Only what went
 * out with a saved form is remembered (not what was typed and cancelled), kept per college on the server with the remarks (b186), and a
 * value is offered to others only once it has been used twice. Personal and secret details are never remembered: passwords, codes,
 * phone numbers, e-mail addresses, ID and account numbers, amounts, dates, searches and people's names.
 */

const SENSITIVE_LABEL = new RegExp([
  'password', 'passcode', '\\bpin\\b', '\\botp\\b', 'one-time', 'verification code', 'secret', 'token', '\\bkey\\b', '\\bapi\\b',
  'phone', 'mobile', 'whatsapp', 'e-?mail', 'nida', 'national id', 'passport', 'licen[cs]e no', 'tin\\b', 'account', '\\bcard', 'iban', 'swift',
  'username', 'user name', 'login', 'index', 'reg(istration)? ?no', 'number', '\\bno\\.?$', 'amount', 'salary', 'price', 'fee\\b', 'balance', 'tzs', 'cost',
  '\\bdates?\\b', '\\bdob\\b', 'birth', 'search', 'find', 'filter', 'full name', 'first name', 'surname', 'last name', 'middle name', 'other names',
  'name of the (student|applicant|person|parent|guardian|staff)', 'next of kin', 'guardian', '\\bparent', 'address', 'p\\.?o\\.? box', '\\burl\\b', '\\blink\\b', 'website',
].join('|'), 'i');

/** A text box CIMS may suggest for (and learn from). */
export function predictable(el: Element | null): el is HTMLInputElement | HTMLTextAreaElement {
  if (!(el instanceof HTMLInputElement) && !(el instanceof HTMLTextAreaElement)) return false;
  if (el instanceof HTMLInputElement && !['text', ''].includes(el.type)) return false;
  if (el.readOnly || el.disabled || el.getAttribute('aria-hidden') === 'true' || el.tabIndex < 0) return false;
  if (el.getAttribute('aria-autocomplete') || el.getAttribute('role') === 'combobox' || el.classList.contains('MuiSelect-nativeInput')) return false;
  if (el.closest('[data-no-predict], .filter-search, [role="search"]')) return false;
  if (!window.location.pathname.startsWith('/staff')) return false;
  const label = labelOf(el);
  return !!label && !SENSITIVE_LABEL.test(label);
}

/** The words of the box's label (its <label>, aria-label or placeholder), without the required star. */
export function labelOf(el: HTMLElement): string {
  const byFor = el.id ? document.querySelector(`label[for="${CSS.escape(el.id)}"]`)?.textContent : null;
  const t = byFor ?? el.getAttribute('aria-label') ?? el.getAttribute('placeholder') ?? '';
  return t.replace(/[*  ]/g, ' ').replace(/\s+/g, ' ').trim().replace(/\s+\d+$/, '');   // the lines of a list ("Documents to bring 3") share their list's memory
}

const slug = (s: string, max: number) => s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, max).replace(/-+$/, '');

/** Where the box is: the dialog it is in (by its title), or the page (its address with the record numbers taken out). */
export function contextOf(el: HTMLElement): string {
  const dialog = el.closest('[role="dialog"]');
  const title = dialog?.querySelector('h2, .MuiDialogTitle-root')?.textContent;
  if (title) return slug(title.replace(/[·:].*$/, ''), 40) || 'dialog';
  return slug(window.location.pathname.replace(/^\/staff\/?/, '').replace(/\/\d+/g, ''), 40) || 'home';
}

/** The key the server keeps the box's values under, e.g. auto.ask-for-a-document.name */
export function keyOf(el: HTMLElement): string {
  return `auto.${contextOf(el)}.${slug(labelOf(el), 50) || 'text'}`.slice(0, 100).replace(/[.-]+$/, '');
}

/** A value never remembered, whatever the box: an e-mail, a phone, ID or account number, a link. */
export function privateValue(v: string): boolean {
  return /@|https?:\/\/|www\./i.test(v) || /\d[\d\s-]{6,}\d/.test(v) || /^\+?\d{6,}$/.test(v.replace(/\s/g, ''));
}

interface Seen { key: string; text: string }

/** The suggestions read for each box, for a few minutes; a box that has just learned something reads them again. */
export const suggestionCache = new Map<string, { at: number; list: unknown[] }>();

/** The predictable boxes with something in them, as a request is sent. */
export function snapshotFields(): Seen[] {
  if (typeof document === 'undefined' || !window.location.pathname.startsWith('/staff')) return [];
  const out: Seen[] = [];
  document.querySelectorAll('input, textarea').forEach((el) => {
    if (!predictable(el)) return;
    const text = el.value.trim();
    if (text.length < 2 || text.length > 300 || privateValue(text)) return;
    out.push({ key: keyOf(el), text });
  });
  return out.slice(0, 30);
}

/** After a saved form: the values that went out with it are remembered. */
export function learnFields(seen: Seen[], body: unknown) {
  if (!seen.length || body === undefined) return;
  const sent = JSON.stringify(body);
  const items = seen.filter((s) => sent.includes(JSON.stringify(s.text).slice(1, -1))).map((s) => ({ field: s.key, text: s.text })).slice(0, 10);
  if (!items.length) return;
  items.forEach((i) => suggestionCache.delete(i.field));
  api('/api/remarks/used', { realm: 'staff', method: 'POST', body: { items } }).catch(() => undefined);
}

/** A code made from a name, as CIMS codes are written: "Birth certificate" → BIRTH_CERTIFICATE (short words left out). */
export function codeFrom(name: string, max = 20): string {
  const words = name.toUpperCase().replace(/[^A-Z0-9 ]+/g, ' ').split(/\s+/).filter((w) => w && !['OF', 'AND', 'THE', 'FOR', 'IN', 'A', 'AN', 'TO'].includes(w));
  let out = words.join('_');
  if (out.length > max) out = words.map((w) => w.slice(0, 4)).join('_');
  if (out.length > max) out = words.map((w) => w[0]).join('');
  return out.slice(0, max);
}

/** Initials for a short name: "Msingi Demo Technical College" → MDTC. */
export function initialsOf(name: string): string {
  return name.split(/\s+/).filter((w) => /^[A-Z]/.test(w) && !['Of', 'And', 'The', 'For'].includes(w)).map((w) => w[0]).join('').slice(0, 10);
}
