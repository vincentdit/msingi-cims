import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { api } from '../api/client';
import type { Programme } from '../api/types';

/**
 * What people see for a programme (b194: its full name; before, NACTVET's category code, b95). CIMS keeps its own code for its internal use (for programmes from NACTVET, "N" and the
 * NACTVET programme ID); screens show NACTVET's category code instead, exactly as NACTVET gives it (it can repeat, and is empty
 * when NACTVET gives none: NACTVET is asked to correct those). The staff layout loads the college's programmes once.
 */
const shown = new Map<string, string>();

export function setProgrammeCodes(list: Programme[]) {
  shown.clear();
  for (const p of list) shown.set(p.code, p.name || p.displayCode || p.code);
}

/** The programme's full name for its CIMS code (no codes are shown: b194). */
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
