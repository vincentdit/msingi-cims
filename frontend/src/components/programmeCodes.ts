import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { api } from '../api/client';
import type { Programme } from '../api/types';

/**
 * The programme code people see (b95). CIMS keeps its own code for its internal use (for programmes from NACTVET, "N" and the
 * NACTVET programme ID); screens show NACTVET's category code instead, exactly as NACTVET gives it (it can repeat, and is empty
 * when NACTVET gives none: NACTVET is asked to correct those). The staff layout loads the college's programmes once.
 */
const shown = new Map<string, string>();

export function setProgrammeCodes(list: Programme[]) {
  shown.clear();
  for (const p of list) shown.set(p.code, p.displayCode ?? p.code);
}

/** The code to show for a programme's CIMS code; "—" when NACTVET gives the programme no category code. */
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
