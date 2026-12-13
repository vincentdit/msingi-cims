/**
 * b324: what the staff record form can work out for itself, so HR fills less: the sex from the title, the date of birth from the NIDA
 * number, the category from the job title, the highest qualification and specialisation from the qualifications recorded.
 * Each guess is only offered for an empty field and shown as a suggestion; the person changes it if it is wrong.
 */

export const TITLES = ['Mr.', 'Mrs.', 'Ms.', 'Miss', 'Dr.', 'Prof.', 'Eng.', 'CPA', 'Rev.', 'Fr.', 'Sr.', 'Sheikh', 'Hon.'];

/** "Mr" → M, "Mrs"/"Ms"/"Miss"/"Sr" (Sister) → F; the others say nothing about sex. */
export function sexFromTitle(title?: string): 'M' | 'F' | undefined {
  const t = (title ?? '').trim().toLowerCase().replace(/\.$/, '');
  if (['mr', 'fr', 'bro', 'brother', 'father'].includes(t)) return 'M';
  if (['mrs', 'ms', 'miss', 'sr', 'sister', 'madam', 'bi'].includes(t)) return 'F';
  return undefined;
}

/** A title written at the start of the full name ("Dr. Amina Juma"), split off: [title, name]. */
export function splitTitle(fullName?: string): [string | undefined, string] {
  const n = (fullName ?? '').trim();
  const m = /^(mr|mrs|ms|miss|dr|prof|eng|rev|fr|sr|hon|sheikh|cpa)\.?\s+(.+)$/i.exec(n);
  if (!m) return [undefined, n];
  const found = TITLES.find((t) => t.toLowerCase().replace(/\.$/, '') === m[1].toLowerCase());
  return [found, m[2]];
}

/** The NIDA number (YYYYMMDD-XXXXX-XXXXX-XX) begins with the date of birth: "19850612-…" → 1985-06-12. */
export function birthFromNin(nin?: string): string | undefined {
  const d = (nin ?? '').replace(/\D/g, '');
  if (d.length < 8) return undefined;
  const y = Number(d.slice(0, 4)), mo = Number(d.slice(4, 6)), da = Number(d.slice(6, 8));
  const now = new Date().getFullYear();
  if (y < now - 80 || y > now - 15 || mo < 1 || mo > 12 || da < 1 || da > 31) return undefined;
  const date = new Date(Date.UTC(y, mo - 1, da));
  if (date.getUTCMonth() !== mo - 1) return undefined;
  return `${d.slice(0, 4)}-${d.slice(4, 6)}-${d.slice(6, 8)}`;
}

/** The staff category a job title points to. */
export function categoryFromJob(job?: string): string | undefined {
  const j = (job ?? '').toLowerCase();
  if (!j.trim()) return undefined;
  if (/(tutor|lecturer|instructor|teacher|trainer|assessor|head of department|\bhod\b|coordinator|principal \(academic\)|academic|mkufunzi|mhadhiri)/.test(j)) return 'ACADEMIC';
  if (/(technician|laboratory|lab |workshop|ict officer|it officer|system administrator|fundi)/.test(j)) return 'TECHNICAL';
  if (/(driver|guard|security|cleaner|cook|messenger|gardener|attendant|watchman|mlinzi|dereva|mpishi)/.test(j)) return 'SUPPORT';
  return 'ADMINISTRATIVE';
}

const RANK = ['NONE', 'CERTIFICATE', 'DIPLOMA', 'ADVANCED_DIPLOMA', 'BACHELOR', 'POSTGRADUATE_DIPLOMA', 'MASTERS', 'PHD'];

/** The highest of the qualifications recorded, and the field of its award ("Bachelor of Records Management" → Records Management). */
export function fromQualifications(qs?: { level: string; award: string }[]): { highest?: string; specialisation?: string } {
  if (!qs?.length) return {};
  const top = [...qs].sort((a, b) => RANK.indexOf(b.level) - RANK.indexOf(a.level))[0];
  const field = top.award.replace(/^\s*(bachelor|master|masters|doctor|diploma|advanced diploma|postgraduate diploma|certificate|ordinary diploma|higher diploma|phd)\s*(of|in)?\s*(science|arts)?\s*(in|of)?\s*/i, '').trim();
  return { highest: RANK.includes(top.level) ? top.level : undefined, specialisation: field && field.length < 120 ? field : undefined };
}
