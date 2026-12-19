// Shared by the AcademicPages pages (split from AcademicPages.tsx in b419, review R-10).
import { useQuery } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { type AcademicYear, type CalendarEvent, type Intake } from '../../../api/types';
import { useSession } from '../../../auth/session';

export const staff = { realm: 'staff' as const };

export const AUDIENCE_LABEL: Record<string, string> = { ALL: 'Everyone', STAFF: 'Staff only', STUDENTS: 'Students and staff' };

export const CALENDAR_EDITORS = ['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC'];

export const PREPARERS = ['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC', 'HEAD_OF_DEPARTMENT', 'PROGRAMME_COORDINATOR'];

export const num = (n: number) => Number(n).toLocaleString('en-GB', { maximumFractionDigits: 1 });

export function useRoles() {
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  return (allowed: string[]) => roles.some((r) => allowed.includes(r));
}

export function useYears() {
  return useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
}

export function useIntakes() {
  return useQuery({ queryKey: ['staff', 'intakes'], queryFn: () => api<Intake[]>('/api/academic/intakes', staff) });
}

/** The year to show first: the current one, otherwise the latest. */
export function defaultYear(years?: AcademicYear[]) {
  if (!years?.length) return undefined;
  return (years.find((y) => y.current) ?? [...years].sort((a, b) => b.startDate.localeCompare(a.startDate))[0]).id;
}

export type EventForm = { id?: number; academicYearId: number; semesterId: string; kind: string; title: string; startDate: string; endDate: string;
  audience: string; venue: string; responsible: string; description: string };

/** A new entry for a year: everyone sees it unless set otherwise. */
export const newEvent = (academicYearId: number, kind = 'TEACHING'): EventForm =>
  ({ academicYearId, semesterId: '', kind, title: '', startDate: '', endDate: '', audience: 'ALL', venue: '', responsible: '', description: '' });

export const eventForm = (e: CalendarEvent | (Omit<CalendarEvent, 'id' | 'academicYearId'> & { id: number; academicYearId: number })): EventForm => ({
  id: e.id, academicYearId: e.academicYearId, semesterId: e.semesterId ? String(e.semesterId) : '', kind: e.kind, title: e.title, startDate: e.startDate,
  endDate: e.endDate, audience: e.audience ?? 'ALL', venue: e.venue ?? '', responsible: e.responsible ?? '', description: e.description ?? '',
});
