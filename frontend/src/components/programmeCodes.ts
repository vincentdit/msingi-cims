import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { api } from '../api/client';
import type { Programme } from '../api/types';

/**
 * What people see for a programme (b195: NACTVET's category code with the full name, e.g. "BT0053 · Basic Technician Certificate in …"; b95: the code alone). CIMS keeps its own code for its internal use (for programmes from NACTVET, "N" and the
 * NACTVET programme ID); screens show NACTVET's category code instead, exactly as NACTVET gives it (it can repeat, and is empty
 * when NACTVET gives none: NACTVET is asked to correct those). The staff layout loads the college's programmes once.
 */
const shown = new Map<string, string>();
const codes = new Map<string, string>();

export function setProgrammeCodes(list: Programme[]) {
  shown.clear();
  codes.clear();
  for (const p of list) {
    shown.set(p.code, programmeLabel(p.displayCode ?? p.code, p.name));
    codes.set(p.code, programmeLabel(p.displayCode ?? p.code, null));
  }
}

/** b244: the code people see alone (e.g. "OD0011"), for a caption under the programme's name; empty when there is none to show. */
export function pcodeOnly(code?: string | null): string {
  if (!code) return '';
  const s = codes.get(code);
  return s === undefined ? programmeLabel(code, null) : s;
}

/** "BT0053 · Full name", or the name alone when there is no code to show (never CIMS's internal N code or NACTVET's long ID). */
export function programmeLabel(code?: string | null, name?: string | null): string {
  const c = code && code !== '—' && !/^N[0-9A-F]{4,25}(-\d+)?$/.test(code) && !/^[0-9a-f]{16,}$/i.test(code) ? code : '';
  return [c, name].filter(Boolean).join(' · ') || code || '';
}

/** The programme's code and full name for its CIMS code (b195). */
export function pcode(code?: string | null): string {
  if (!code) return '';
  const s = shown.get(code);
  return s === undefined ? code : s || '—';
}

/** Loads the codes for the signed-in staff member; true once known (or not readable for the role). */
export function useProgrammeCodes(enabled: boolean) {
  const q = useQuery({ queryKey: ['staff', 'programmes'], enabled, retry: false,
    queryFn: () => api<Programme[]>('/api/academic/programmes', { realm: 'staff' }) });
  useEffect(() => { if (q.data) setProgrammeCodes(q.data); }, [q.data]);
  if (q.data) setProgrammeCodes(q.data);
  return !enabled || q.isFetched || q.isError;
}
