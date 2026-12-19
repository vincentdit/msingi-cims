// Shared by the ResultsPages pages (split from ResultsPages.tsx in b419, review R-10).
import { type Decision } from '../../../api/types';

export const staff = { realm: 'staff' as const };

export const DECISION_LABEL: Record<Decision, string> = {
  PASS: 'Pass', SUPPLEMENTARY: 'Supplementary', SPECIAL_EXAM: 'Special exam', INCOMPLETE: 'Incomplete', REPEAT: 'Repeat', DISCONTINUE: 'Discontinue',
  CARRY_OVER: 'Carry over',
};

export const DECISION_COLOUR = { PASS: 'success', SUPPLEMENTARY: 'warning', SPECIAL_EXAM: 'info', INCOMPLETE: 'default', REPEAT: 'error', DISCONTINUE: 'error', CARRY_OVER: 'warning' } as const;
