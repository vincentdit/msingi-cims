/**
 * b332: filling in a new fee item. The usual items of a NACTVET college come ready to pick (code, name, category and the order payments
 * are applied in); for any other item the code, category and priority are worked out from the name, and the Bursar can change each.
 */

export type FeeItemGuess = { code: string; name: string; category: string; allocationPriority: number };

/** Lower priority is paid first: registration and NACTVET's fee before tuition, the hostel and graduation last. */
export const COMMON_FEE_ITEMS: FeeItemGuess[] = [
  { code: 'REGISTRATION', name: 'Registration fee', category: 'REGISTRATION', allocationPriority: 10 },
  { code: 'NACTVET_QA', name: 'NACTVET quality assurance fee', category: 'OTHER', allocationPriority: 15 },
  { code: 'EXAM', name: 'Examination fee', category: 'EXAMINATION', allocationPriority: 20 },
  { code: 'ID_CARD', name: 'Identity card', category: 'OTHER', allocationPriority: 25 },
  { code: 'STUDENT_UNION', name: "Students' organisation fee", category: 'STUDENT_UNION', allocationPriority: 30 },
  { code: 'MEDICAL', name: 'Medical fee', category: 'OTHER', allocationPriority: 35 },
  { code: 'CAUTION', name: 'Caution money', category: 'CAUTION', allocationPriority: 40 },
  { code: 'TUITION', name: 'Tuition fee', category: 'TUITION', allocationPriority: 50 },
  { code: 'HOSTEL', name: 'Accommodation (hostel)', category: 'ACCOMMODATION', allocationPriority: 60 },
  { code: 'FIELD', name: 'Field practical training', category: 'OTHER', allocationPriority: 70 },
  { code: 'GRADUATION', name: 'Graduation fee', category: 'OTHER', allocationPriority: 80 },
];

const CATEGORY_WORDS: [RegExp, string][] = [
  [/tuition|ada ya masomo|course fee/i, 'TUITION'],
  [/regist|usajili|admission/i, 'REGISTRATION'],
  [/exam|mtihani|mitihani|assessment/i, 'EXAMINATION'],
  [/hostel|accommodation|bweni|malazi|residence/i, 'ACCOMMODATION'],
  [/caution|dhamana|deposit/i, 'CAUTION'],
  [/union|organi[sz]ation|serikali ya wanafunzi|students'? govern|dartso|sto\b/i, 'STUDENT_UNION'],
];

const PRIORITY: Record<string, number> = { REGISTRATION: 10, EXAMINATION: 20, STUDENT_UNION: 30, CAUTION: 40, TUITION: 50, ACCOMMODATION: 60, OTHER: 100 };

/** The category a name points to; OTHER when it names none. */
export function categoryFromName(name: string): string {
  return CATEGORY_WORDS.find(([re]) => re.test(name))?.[1] ?? 'OTHER';
}

export function priorityFor(category: string): number {
  return PRIORITY[category] ?? 100;
}

const FILLER = new Set(['FEE', 'FEES', 'ADA', 'YA', 'LA', 'WA', 'THE', 'OF', 'AND', 'FOR', 'A', 'AN', 'CHARGE', 'CHARGES', 'PAYMENT']);

/** "Identity card" → ID_CARD-like codes: the name's own words in capitals, joined by _, leaving out "fee" and the like. */
export function codeFromName(name: string): string {
  const known = COMMON_FEE_ITEMS.find((c) => c.name.toLowerCase() === name.trim().toLowerCase());
  if (known) return known.code;
  const words = name.toUpperCase().replace(/\(.*?\)/g, ' ').replace(/[^A-Z0-9]+/g, ' ').trim().split(' ').filter((w) => w && !FILLER.has(w));
  let code = '';
  for (const w of words) {
    const next = code ? `${code}_${w}` : w;
    if (next.length > 30) break;
    code = next;
  }
  return code || words[0]?.slice(0, 30) || '';
}

/** The common items the college does not have yet (by code, or by a same-named item). */
/** b445: what a Tanzanian school charges: no NACTVET fee, students' organisation, field training or graduation. */
export const SCHOOL_FEE_ITEMS: FeeItemGuess[] = [
  { code: 'ENROLMENT', name: 'Enrolment fee', category: 'REGISTRATION', allocationPriority: 10 },
  { code: 'EXAM', name: 'Examination fee', category: 'EXAMINATION', allocationPriority: 20 },
  { code: 'ID_CARD', name: 'Identity card', category: 'OTHER', allocationPriority: 25 },
  { code: 'UNIFORM', name: 'School uniform', category: 'OTHER', allocationPriority: 30 },
  { code: 'BOOKS', name: 'Books and stationery', category: 'OTHER', allocationPriority: 35 },
  { code: 'CAUTION', name: 'Caution money', category: 'CAUTION', allocationPriority: 40 },
  { code: 'TUITION', name: 'Tuition fee', category: 'TUITION', allocationPriority: 50 },
  { code: 'MEALS', name: 'Meals', category: 'OTHER', allocationPriority: 55 },
  { code: 'TRANSPORT', name: 'School transport', category: 'OTHER', allocationPriority: 58 },
  { code: 'BOARDING', name: 'Boarding', category: 'ACCOMMODATION', allocationPriority: 60 },
  { code: 'TRIPS', name: 'Study trips', category: 'OTHER', allocationPriority: 70 },
  { code: 'DEVELOPMENT', name: 'Development contribution', category: 'OTHER', allocationPriority: 80 },
];

export function missingCommonItems(existing: { code: string; name: string }[], school = false): FeeItemGuess[] {
  const codes = new Set(existing.map((e) => e.code.toUpperCase()));
  const names = new Set(existing.map((e) => e.name.trim().toLowerCase()));
  return (school ? SCHOOL_FEE_ITEMS : COMMON_FEE_ITEMS).filter((c) => !codes.has(c.code) && !names.has(c.name.toLowerCase()));
}
