// Shared by the StandardsRegisters pages (split from StandardsRegisters.tsx in b419, review R-10).
import { formatDate } from '../../../api/client';

/**
 * b134: the registers behind NACTVET's Std 1 and the quality assurance committee (the Board, committees, meetings, approved
 * documents, the internal QA work plan, internal audits with their actions, employers' feedback), and what module hours and the
 * vocational centre category show.
 */
export const staff = { realm: 'staff' as const };

export const QA = ['INSTITUTION_ADMIN', 'QUALITY_ASSURANCE_OFFICER'];

export const CAPACITY = [...QA, 'DEPUTY_PRINCIPAL_ACADEMIC'];

export const ACADEMIC = CAPACITY;

export type Row = Record<string, unknown> & { id: number; problems: string[]; fileName?: string };

type FieldType = 'text' | 'long' | 'date' | 'number' | 'bool' | 'select';

interface FieldSpec { key: string; label: string; type: FieldType; options?: [string, string][]; required?: boolean; width?: number }

export interface RegisterSpec {
  name: string; title: string; hint: string; add: string; fields: FieldSpec[]; columns: { label: string; show: (r: Row) => string }[];
  file?: string; attach?: string; roles: string[]; empty: string;
}

export const ROLE: [string, string][] = [['CHAIR', 'Chair'], ['MEMBER', 'Member'], ['SECRETARY', 'Secretary']];

export const label = (opts: [string, string][] | undefined, v: unknown) => opts?.find((o) => o[0] === v)?.[1] ?? (v == null ? '' : String(v));

export const s = (v: unknown) => (v == null ? '' : String(v));

export const d = (v: unknown) => (v ? formatDate(String(v)) : '');

export const MEMBERS: RegisterSpec = {
  name: 'committee-members', title: 'Members', add: 'Add member', roles: QA, empty: 'No members recorded yet.',
  hint: 'The QA committee is chaired by the Principal: tick "The Principal" for the chair.',
  fields: [
    { key: 'fullName', label: 'Full name', type: 'text', required: true },
    { key: 'role', label: 'Role', type: 'select', options: ROLE },
    { key: 'position', label: 'Position', type: 'text' },
    { key: 'principal', label: 'The Principal', type: 'bool' },
    { key: 'fromOn', label: 'From', type: 'date' },
    { key: 'toOn', label: 'To', type: 'date' },
    { key: 'active', label: 'Serving', type: 'bool' },
  ],
  columns: [
    { label: 'Member', show: (r) => `${s(r.fullName)}${r.principal ? ' (Principal)' : ''}` },
    { label: 'Role', show: (r) => [label(ROLE, r.role), s(r.position)].filter(Boolean).join(' · ') },
  ],
};

// ------------------------------------------------------------------ Std 1: governance

export interface DocState { kind: string; name: string; id: number | null; title: string | null; approvedOn: string | null; reviewDueOn: string | null; state: string; detail: string }

export const STATE_LABEL: Record<string, string> = { OK: 'In place', WARNING: 'To see to', MISSING: 'Missing' };
