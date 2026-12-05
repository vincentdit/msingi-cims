import type { SchemeAlmanacEntry, SchemeItem } from '../../api/types';

/** b203: what an assessment scheme still needs before it can be saved (the server checks the same). */
export function schemeProblems(items: SchemeItem[]): string[] {
  const out: string[] = [];
  const seen = new Set<string>();
  items.forEach((i) => {
    const k = i.name.trim().replace(/\s+/g, ' ').toLowerCase();
    if (!k) out.push('Give each item a name, e.g. CAT 1');
    else if (seen.has(k)) out.push(`${i.name.trim()} is listed twice`);
    seen.add(k);
    if (!(Number(i.weight) > 0)) out.push(`${i.name.trim() || 'An item'}: give it a weight`);
    if (!(Number(i.maxScore) >= 1)) out.push(`${i.name.trim() || 'An item'}: say what it is marked out of`);
    if (i.passMark != null && String(i.passMark) !== '' && Number(i.passMark) > Number(i.maxScore)) {
      out.push(`${i.name.trim()}: the pass mark cannot be more than ${Number(i.maxScore)}`);
    }
  });
  if (!items.some((i) => i.category === 'CA')) out.push('Add at least one coursework (CA) item');
  if (!items.some((i) => i.category === 'SE')) out.push('Add at least one examination (SE) item');
  const total = weightOf(items, 'CA') + weightOf(items, 'SE');
  if (Math.abs(total - 100) > 1e-9) out.push(`The weights must add up to 100 (now ${round(total)})`);
  return out;
}

export function weightOf(items: { category: string; weight: number }[], cat: 'CA' | 'SE') {
  return round(items.filter((i) => i.category === cat).reduce((s, i) => s + Number(i.weight || 0), 0));
}

/** A score below the item's pass mark (absent and empty cells are not). */
export function belowPass(score: number | null | undefined, passMark: number | null | undefined) {
  return score != null && passMark != null && Number(score) < Number(passMark);
}

/** The next name in a series: CAT 1 → CAT 2, Assignment 2 → Assignment 3. */
export function nextName(items: { name: string }[], stem: string) {
  const used = items.map((i) => i.name.trim().replace(/\s+/g, ' ').toLowerCase());
  let n = 1;
  while (used.includes(`${stem} ${n}`.toLowerCase())) n++;
  return `${stem} ${n}`;
}

export function almanacLabel(e: SchemeAlmanacEntry) {
  return `${e.title} (${fmt(e.startDate)} – ${fmt(e.endDate)})`;
}

function fmt(d: string) {
  return new Date(`${d}T00:00:00`).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
}

function round(n: number) {
  return Math.round(n * 100) / 100;
}

/** b204: what a module's plan still needs (names, out-of, pass marks); the weights are checked against the module's CA/SE split. */
export function planProblems(items: { name: string; weight: number; maxScore: number; passMark?: number | null }[]): string[] {
  const out: string[] = [];
  const seen = new Set<string>();
  items.forEach((i) => {
    const k = i.name.trim().replace(/\s+/g, ' ').toLowerCase();
    if (!k) { if (!out.includes('Name every component, e.g. Theory test 1')) out.push('Name every component, e.g. Theory test 1'); }
    else if (seen.has(k)) out.push(`${i.name.trim()} is listed twice`);
    seen.add(k);
    if (!(Number(i.weight) > 0)) out.push(`${i.name.trim() || 'A component'}: give it a weight`);
    if (!(Number(i.maxScore) >= 1)) out.push(`${i.name.trim() || 'A component'}: say what it is marked out of`);
    if (i.passMark != null && String(i.passMark) !== '' && Number(i.passMark) > Number(i.maxScore)) {
      out.push(`${i.name.trim()}: the minimum pass cannot be more than ${Number(i.maxScore)}`);
    }
  });
  return out;
}

// ---------------------------------------------------------------- b207: types of assessment (HTI Examination Guidelines, 2020)

export type Kind = 'THEORY' | 'ORAL' | 'PRACTICAL' | 'CLINICAL' | 'ASSIGNMENT' | 'PROJECT' | 'FIELD_WORK';

export const KIND_LABEL: Record<'CA' | 'SE', Partial<Record<Kind, string>>> = {
  CA: { THEORY: 'Theory test', ASSIGNMENT: 'Assignment', ORAL: 'Oral test', PRACTICAL: 'Practical test (OSPE)', CLINICAL: 'Clinical test (OSCE)', PROJECT: 'Project work / operational research', FIELD_WORK: 'Field work' },
  SE: { THEORY: 'Theory paper', ORAL: 'Oral examination', PRACTICAL: 'Practical examination (OSPE)', CLINICAL: 'Clinical examination (OSCE)', PROJECT: 'Project work / operational research' },
};

const CODE: Record<Kind, string> = { THEORY: 'T', ORAL: 'O', PRACTICAL: 'P', CLINICAL: 'C', ASSIGNMENT: 'A', PROJECT: 'PR', FIELD_WORK: 'F' };

/** Theory tests, assignments and projects make up the theory component; oral, practical, clinical and field work the practical one. */
export const isPractical = (k?: Kind | null) => k === 'ORAL' || k === 'PRACTICAL' || k === 'CLINICAL' || k === 'FIELD_WORK';

export const EXAMPLES: Record<'CA' | 'SE', [string, Kind][]> = {
  CA: [['Theory test 1', 'THEORY'], ['Theory test 2', 'THEORY'], ['Assignment 1', 'ASSIGNMENT'], ['Practical test (OSPE)', 'PRACTICAL'],
    ['Clinical test (OSCE)', 'CLINICAL'], ['Oral test', 'ORAL'], ['Project work', 'PROJECT'], ['Field work', 'FIELD_WORK']],
  SE: [['Theory paper', 'THEORY'], ['Practical examination (OSPE)', 'PRACTICAL'], ['Clinical examination (OSCE)', 'CLINICAL'], ['Oral examination', 'ORAL'],
    ['Project / operational research', 'PROJECT']],
};

/** Paper codes as on the module score list (T1 = Test 1, P1 = Practical 1), numbered within CA and within SE. */
export function paperCodes(items: { category: string; kind?: Kind | null }[]): (string | null)[] {
  const seen: Record<string, number> = {};
  return items.map((i) => {
    if (!i.kind) return null;
    const k = `${i.category}:${i.kind}`;
    seen[k] = (seen[k] ?? 0) + 1;
    return `${CODE[i.kind]}${seen[k]}`;
  });
}

/** Weight of the theory and the practical component of a category. */
export function split(items: { category: string; kind?: Kind | null; weight: number }[], cat: 'CA' | 'SE') {
  const r = { theory: 0, practical: 0 };
  items.filter((i) => i.category === cat).forEach((i) => { if (isPractical(i.kind)) r.practical += Number(i.weight || 0); else r.theory += Number(i.weight || 0); });
  return { theory: Math.round(r.theory * 100) / 100, practical: Math.round(r.practical * 100) / 100 };
}

/**
 * "All CA shall be completed two weeks before the start of SE" (Guidelines 2.3 d): the latest CA marks entry must close at least 14 days
 * before the semester examination starts (the earliest SE component's Almanac entry, else the year's Examinations entry for the semester).
 */
export function twoWeekProblem(items: { category: string; calendarEventId?: number | null; name: string }[],
  almanac: { id: number; kind: string; startDate: string; endDate: string }[]): string | null {
  const byId = new Map(almanac.map((a) => [a.id, a]));
  const caEnds = items.filter((i) => i.category === 'CA' && i.calendarEventId && byId.get(i.calendarEventId))
    .map((i) => ({ name: i.name, end: byId.get(i.calendarEventId!)!.endDate }));
  if (!caEnds.length) return null;
  const seStarts = items.filter((i) => i.category === 'SE' && i.calendarEventId && byId.get(i.calendarEventId)).map((i) => byId.get(i.calendarEventId!)!.startDate);
  const exam = seStarts.length ? seStarts.sort()[0] : almanac.filter((a) => a.kind === 'EXAMINATIONS').map((a) => a.startDate).sort()[0];
  if (!exam) return null;
  const limit = new Date(`${exam}T00:00:00`);
  limit.setDate(limit.getDate() - 14);
  const late = caEnds.filter((c) => new Date(`${c.end}T00:00:00`) > limit);
  if (!late.length) return null;
  const d = limit.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
  return `${late.map((c) => c.name).join(', ')}: coursework should be complete two weeks before the semester examination, i.e. by ${d}`;
}

/** A likely type from a component's name, for plans made before types (b207); null when nothing fits. */
export function guessKind(name: string): Kind | null {
  const n = name.toLowerCase();
  if (/osce|clinical/.test(n)) return 'CLINICAL';
  if (/ospe|practical|lab/.test(n)) return 'PRACTICAL';
  if (/oral|viva/.test(n)) return 'ORAL';
  if (/field|attachment|log ?book/.test(n)) return 'FIELD_WORK';
  if (/project|research/.test(n)) return 'PROJECT';
  if (/assignment|essay|presentation/.test(n)) return 'ASSIGNMENT';
  if (/test|cat\b|cat ?\d|theory|paper|written|exam|quiz/.test(n)) return 'THEORY';
  return null;
}

// ---------------------------------------------------------------- b211: component weights as a share of their category

const r2 = (n: number) => Math.round(n * 100) / 100;

/** A component's weight as a percentage of its category (CA or SE), from its share of the total mark. */
export function withinOf(totalWeight: number, categoryWeight: number) {
  return categoryWeight > 0 ? r2(Number(totalWeight) / Number(categoryWeight) * 100) : Number(totalWeight);
}

/**
 * Shares of the total mark from percentages of the category, rounded to 2 decimals with the last component of each category taking
 * the remainder so they add up exactly (3 x 33.33% of 40 = 13.33 + 13.33 + 13.34).
 */
export function toTotalWeights(items: { category: string; weight: number }[], caWeight: number, seWeight: number): number[] {
  const out = items.map((i) => r2(Number(i.weight || 0) * Number(i.category === 'CA' ? caWeight : seWeight) / 100));
  for (const cat of ['CA', 'SE']) {
    const idx = items.map((i, k) => (i.category === cat ? k : -1)).filter((k) => k >= 0);
    if (!idx.length) continue;
    const within = r2(idx.reduce((s, k) => s + Number(items[k].weight || 0), 0));
    if (within !== 100) continue;
    const target = Number(cat === 'CA' ? caWeight : seWeight);
    const others = r2(idx.slice(0, -1).reduce((s, k) => s + out[k], 0));
    out[idx[idx.length - 1]] = r2(target - others);
  }
  return out;
}

/** What a mark out of 100 adds to the total: 75 on a component of 30% of CA, CA being 40%, adds 75 x 30% x 40% = 9. */
export function contribution(mark: number, withinPercent: number, categoryWeight: number) {
  return r2(mark * withinPercent / 100 * categoryWeight / 100);
}
