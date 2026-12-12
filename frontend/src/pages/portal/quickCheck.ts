import type { Condition, EntryRules } from '../../api/types';

/** What a visitor tells the landing page's quick check: their highest qualification and their Form Four passes. */
export interface QuickAnswers {
  /** CSEE = Form Four, ACSEE = Form Six, or an award they already hold. */
  highest: 'CSEE' | 'ACSEE' | 'NVA3' | 'NTA4' | 'NTA5' | 'NTA6';
  /** Form Four passes at grade D or better. */
  passes: number;
}

/** YES: every condition of some route is met; MAYBE: met except things we did not ask (subjects, grades above D); NO: no route fits. */
export type QuickVerdict = 'YES' | 'MAYBE' | 'NO';

type Met = 'YES' | 'MAYBE' | 'NO';

function award(a: QuickAnswers): { family: 'NVA' | 'NTA'; level: number } | null {
  if (a.highest === 'NVA3') return { family: 'NVA', level: 3 };
  if (a.highest.startsWith('NTA')) return { family: 'NTA', level: Number(a.highest.slice(3)) };
  return null;
}

function condition(c: Condition, a: QuickAnswers): Met {
  switch (c.type) {
    case 'CSEE_MIN_PASSES':
      if (a.passes < (c.count ?? 0)) return 'NO';
      return c.minGrade && c.minGrade !== 'D' ? 'MAYBE' : 'YES';
    case 'CSEE_SUBJECT':
      return a.passes > 0 ? 'MAYBE' : 'NO';
    case 'ACSEE_MIN_PRINCIPAL_PASSES':
    case 'ACSEE_SUBJECT':
      return a.highest === 'ACSEE' || a.highest.startsWith('NTA') ? 'MAYBE' : 'NO';
    case 'PRIOR_AWARD': {
      const held = award(a);
      if (!held) return 'NO';
      if (c.family && c.family !== held.family) return 'NO';
      return held.level >= (c.minLevel ?? 0) ? 'YES' : 'NO';
    }
    default:
      return 'MAYBE';
  }
}

/**
 * A rough, friendly guide only: the real check runs on the applicant's NECTA and NACTVET results when they apply.
 * A programme without entry rules is open to anyone with Form Four, so it is MAYBE.
 */
export function quickVerdict(rules: EntryRules | undefined, a: QuickAnswers): QuickVerdict {
  if (!rules?.pathways?.length) return 'MAYBE';
  let best: QuickVerdict = 'NO';
  for (const p of rules.pathways) {
    if (!p.conditions.length) continue;
    const results = p.conditions.map((c) => condition(c, a));
    if (results.includes('NO')) continue;
    if (results.every((r) => r === 'YES')) return 'YES';
    best = 'MAYBE';
  }
  return best;
}

/** wa.me wants the number in international form without +: 0754 123 456 → 255754123456. */
export function whatsappNumber(phone: string | undefined): string | null {
  if (!phone) return null;
  const digits = phone.replace(/\D/g, '');
  if (digits.length < 9) return null;
  if (digits.startsWith('0')) return `255${digits.slice(1)}`;
  if (digits.length === 9) return `255${digits}`;
  return digits;
}
