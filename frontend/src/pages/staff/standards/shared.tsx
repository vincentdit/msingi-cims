// Shared by the StandardsPage pages (split from StandardsPage.tsx in b419, review R-10).


/**
 * NACTVET's Standards for TVET in Tanzania (2025), phases 1 and 2 (b132): admission capacity by Appendix 3, trainer and technician
 * ratios, the trainer compliance register, external examiners, attachment MoUs and insurance, and NACTVET's quality assurance fee.
 */
export const staff = { realm: 'staff' as const };

export const QA = ['INSTITUTION_ADMIN', 'QUALITY_ASSURANCE_OFFICER'];

export interface Check { state: 'OK' | 'WARNING' | 'MISSING'; detail: string }

export const COLOR: Record<string, 'success' | 'warning' | 'error'> = { OK: 'success', WARNING: 'warning', MISSING: 'error' };

export const num = (v: string) => (v.trim() === '' ? null : Number(v));

export const str = (v: number | null | undefined) => (v == null ? '' : String(v));
