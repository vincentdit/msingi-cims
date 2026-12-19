// Shared by the FinancePages pages (split from FinancePages.tsx in b419, review R-10).
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api } from '../../../api/client';
import type { AcademicYear } from '../../../api/types';
import { useSession } from '../../../auth/session';

export const staff = { realm: 'staff' as const };

export function useRoles() {
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  return {
    canEdit: roles.some((r) => ['INSTITUTION_ADMIN', 'BURSAR', 'ACCOUNTANT'].includes(r)),
    isBursar: roles.some((r) => ['INSTITUTION_ADMIN', 'BURSAR'].includes(r)),
  };
}

export function useYears() {
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const [yearId, setYearId] = useState<number | null>(null);
  useEffect(() => {
    if (years.data?.length && yearId == null) setYearId((years.data.find((y) => y.current) ?? years.data[0]).id);
  }, [years.data, yearId]);
  return { years, yearId, setYearId };
}

export type BulkResult = { done: number; skipped: { structure: string; note: string }[]; invoicesChanged: number };
