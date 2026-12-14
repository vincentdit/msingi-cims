import type { ComponentKind } from '../../api/types';

/**
 * b213: the assessment plan's rules, as pure functions. A plan has CA and SE components; each has a type and NACTVET's item code
 * (WR I, WR II, Assgm I, PR I ... as on NACTVET's Form 2), a share of CA or of SE, and is marked out of 100. The system weights each
 * mark: 75 on a component of 50% of CA, CA being 40%, counts 75 x 50% x 40% = 15.
 */

export type Category = 'CA' | 'SE';

/** The types each part of the plan takes (HTI Examination Guidelines 2.3; Ndanda COHAS 2.4). */
export const TYPES: Record<Category, ComponentKind[]> = {
  CA: ['THEORY', 'ASSIGNMENT', 'PRACTICAL', 'CLINICAL', 'ORAL', 'PROJECT', 'FIELD_WORK', 'LOGBOOK'],
  SE: ['THEORY', 'PRACTICAL', 'CLINICAL', 'ORAL', 'PROJECT'],
};

export const TYPE_LABEL: Record<Category, Record<string, string>> = {
  CA: { THEORY: 'Written', ASSIGNMENT: 'Assignment', PRACTICAL: 'Practical (OSPE)', CLINICAL: 'Clinical (OSCE)', ORAL: 'Oral', PROJECT: 'Project', FIELD_WORK: 'Field work', LOGBOOK: 'Logbook' },
  SE: { THEORY: 'Theory paper', PRACTICAL: 'Practical paper (OSPE)', CLINICAL: 'Clinical paper (OSCE)', ORAL: 'Oral examination', PROJECT: 'Project / operational research' },
};

/** NACTVET's code stem for each type; the number follows in Roman numerals (WR I, WR II). */
export const CODE_STEM: Record<ComponentKind, string> = {
  THEORY: 'WR', ASSIGNMENT: 'Assgm', PRACTICAL: 'PR', CLINICAL: 'CL', ORAL: 'OR', PROJECT: 'PRJ', FIELD_WORK: 'FR', LOGBOOK: 'LB',
};

/** Theory tests, assignments and projects make up the theory component; oral, practical, clinical, field work and logbooks the practical one. */
export const isPractical = (k?: ComponentKind | null) => k === 'ORAL' || k === 'PRACTICAL' || k === 'CLINICAL' || k === 'FIELD_WORK' || k === 'LOGBOOK';

const ROMAN = ['', 'I', 'II', 'III', 'IV', 'V', 'VI', 'VII', 'VIII', 'IX', 'X', 'XI', 'XII', 'XIII', 'XIV', 'XV'];
export const roman = (n: number) => ROMAN[n] ?? String(n);

/** The same code however spaced or cased: "WRI" and "wr i" are one. */
export const codeKey = (code?: string | null) => (code ?? '').replace(/\s+/g, '').toUpperCase();

/** The next free code of a type (or of a group's own stem) in a part: WR I, then WR II ...; SE papers have no number (WR, PR) unless taken. */
export function nextCode(items: { category: string; code?: string | null }[], cat: Category, kind: ComponentKind, ownStem?: string | null) {
  const used = new Set(items.filter((i) => i.category === cat).map((i) => codeKey(i.code)));
  const stem = ownStem?.trim() || CODE_STEM[kind];
  if (cat === 'SE' && !used.has(codeKey(stem))) return stem;
  for (let n = 1; n < 30; n++) if (!used.has(codeKey(`${stem} ${roman(n)}`))) return `${stem} ${roman(n)}`;
  return stem;
}

const r2 = (n: number) => Math.round((n + (n >= 0 ? 1e-9 : -1e-9)) * 100) / 100;

/** A component's percentage of its part (CA or SE), from its share of the total mark. */
export const withinOf = (totalWeight: number, partWeight: number) => (partWeight > 0 ? r2(Number(totalWeight) / Number(partWeight) * 100) : Number(totalWeight));

/** Shares of the total from percentages of the part, the last of each part taking the remainder (3 x 33.33% of 40 = 13.33 + 13.33 + 13.34). */
export function toTotalWeights(items: { category: string; weight: number }[], caWeight: number, seWeight: number): number[] {
  const out = items.map((i) => r2(Number(i.weight || 0) * (i.category === 'CA' ? caWeight : seWeight) / 100));
  for (const cat of ['CA', 'SE']) {
    const idx = items.map((i, k) => (i.category === cat ? k : -1)).filter((k) => k >= 0);
    if (!idx.length || r2(idx.reduce((s, k) => s + Number(items[k].weight || 0), 0)) !== 100) continue;
    const others = r2(idx.slice(0, -1).reduce((s, k) => s + out[k], 0));
    out[idx[idx.length - 1]] = r2((cat === 'CA' ? caWeight : seWeight) - others);
  }
  return out;
}

/** What a mark out of 100 adds to the total: 75 on a component of 50% of CA, CA being 40%, adds 15. */
export const contribution = (mark: number, withinPercent: number, partWeight: number) => r2(mark * withinPercent / 100 * partWeight / 100);

export const sumOf = (items: { category: string; weight: number }[], cat: Category) => r2(items.filter((i) => i.category === cat).reduce((s, i) => s + Number(i.weight || 0), 0));

/** Theory and practical shares of a part, in % of the part. */
export function split(items: { category: string; kind?: ComponentKind | null; weight: number }[], cat: Category) {
  let theory = 0, practical = 0;
  items.filter((i) => i.category === cat).forEach((i) => { if (isPractical(i.kind)) practical += Number(i.weight || 0); else theory += Number(i.weight || 0); });
  return { theory: r2(theory), practical: r2(practical) };
}

/** A score below the component's minimum pass (absent and empty cells are not). */
export const belowPass = (score: number | null | undefined, passMark: number | null | undefined) => score != null && passMark != null && Number(score) < Number(passMark);

export interface PlanItem { category: string; kind?: ComponentKind | null; code?: string | null; name?: string | null; weight: number; plannedWeek?: number | null }

export interface Check { ok: boolean; text: string }

/** The date a planned teaching week ends, counted from the semester's start (week 1 ends 6 days after it). */
export function weekEnds(semesterStart: string, week: number) {
  const d = new Date(`${semesterStart}T00:00:00`);
  d.setDate(d.getDate() + (week - 1) * 7 + 6);
  return d;
}

const fmt = (d: Date) => d.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });

/**
 * What the plan still needs, and the guideline checks: both parts share 100%, every component has a type and a unique code, the
 * examination has a practical paper when the curriculum's examination does, and all coursework ends two weeks before the
 * semester examination (HTI Examination Guidelines 2.3 d). Problems block saving; warnings do not.
 */
export function planChecks(items: PlanItem[], opts: { caWeight: number; seWeight: number; practicalPaper?: boolean; semesterStart?: string | null; examStart?: string | null }) {
  const problems: string[] = [];
  const checks: Check[] = [];
  (['CA', 'SE'] as Category[]).forEach((cat) => {
    // b214: weights are shares of the module: the CA groups make the CA weight (e.g. 40%), the SE groups the SE weight
    const need = r2(Number(cat === 'CA' ? opts.caWeight : opts.seWeight));
    const got = sumOf(items, cat);
    if (got !== need) problems.push(`${cat} groups add up to ${got}% of the module; ${cat} is ${need}%`);
  });
  const seen = new Set<string>();
  items.forEach((i) => {
    const label = i.code || i.name || 'A component';
    if (!i.kind) problems.push(`${label}: choose its type`);
    if (!codeKey(i.code)) problems.push(`${i.name || 'A component'}: give it its NACTVET code, e.g. WR I`);
    else if (seen.has(`${i.category}:${codeKey(i.code)}`)) problems.push(`${i.code} is used twice in ${i.category}`);
    seen.add(`${i.category}:${codeKey(i.code)}`);
    if (!(Number(i.weight) > 0)) problems.push(`${label}: give it a weight`);
    if (i.plannedWeek != null && String(i.plannedWeek) !== '' && (Number(i.plannedWeek) < 1 || Number(i.plannedWeek) > 30)) problems.push(`${label}: the week must be 1 to 30`);
  });
  if (opts.practicalPaper) {
    const has = items.some((i) => i.category === 'SE' && isPractical(i.kind));
    checks.push({ ok: has, text: has ? 'The examination has its practical paper, as the curriculum sets' : 'The curriculum\'s examination has a practical paper: add one' });
  }
  const weeks = items.filter((i) => i.category === 'CA' && i.plannedWeek).map((i) => Number(i.plannedWeek));
  if (opts.semesterStart && opts.examStart && weeks.length) {
    const lastEnd = weekEnds(opts.semesterStart, Math.max(...weeks));
    const limit = new Date(`${opts.examStart}T00:00:00`);
    limit.setDate(limit.getDate() - 14);
    const ok = lastEnd <= limit;
    checks.push({ ok, text: ok ? `Coursework ends ${fmt(lastEnd)}, two weeks before the examination (${fmt(new Date(`${opts.examStart}T00:00:00`))})`
      : `Coursework runs to ${fmt(lastEnd)}: it should end by ${fmt(limit)}, two weeks before the examination (HTI Guidelines 2.3 d)` });
  } else if (!opts.examStart && weeks.length) {
    checks.push({ ok: true, text: 'Add the semester examination to the Almanac to check that coursework ends two weeks before it' });
  }
  return { problems, checks };
}

/** An example student with the same mark everywhere: their CA and SE totals and the total. */
export function example(mark: number, caWeight: number, seWeight: number) {
  return { ca: r2(mark * caWeight / 100), se: r2(mark * seWeight / 100), total: r2(mark) };
}

/** Percentages of the part from shares of the total, the last of each part taking the remainder so they make exactly 100. */
export function toWithin<T extends { category: string; weight: number }>(items: T[], caWeight: number, seWeight: number): T[] {
  const out = items.map((i) => ({ ...i, weight: withinOf(Number(i.weight), i.category === 'CA' ? caWeight : seWeight) }));
  for (const cat of ['CA', 'SE']) {
    const idx = out.map((i, k) => (i.category === cat ? k : -1)).filter((k) => k >= 0);
    const total = r2(items.filter((i) => i.category === cat).reduce((s, i) => s + Number(i.weight || 0), 0));
    if (!idx.length || total !== (cat === 'CA' ? caWeight : seWeight)) continue;
    const others = r2(idx.slice(0, -1).reduce((s, k) => s + out[k].weight, 0));
    out[idx[idx.length - 1]] = { ...out[idx[idx.length - 1]], weight: r2(100 - others) };
  }
  return out;
}

// ---------------------------------------------------------------- b214: the plan by groups, weights as % of the module

/** A total shared equally by n items, to 2 decimals, the last taking the remainder (25 in 3: 8.33, 8.33, 8.34). */
export function equalShares(total: number, n: number): number[] {
  if (n <= 0) return [];
  const each = Math.floor((Number(total) / n) * 100 + 1e-9) / 100;
  const out = Array.from({ length: n }, () => each);
  out[n - 1] = r2(Number(total) - each * (n - 1));
  return out;
}

/**
 * A group of a part: a type (Written, Oral ...) and, for a group the college named itself (b371: Seminar presentation, Quiz), its name.
 * The type says how it counts (theory or practical); the name is what it is called.
 */
export interface Group<T> { category: Category; kind: ComponentKind | null; name: string | null; items: T[]; weight: number }

type Grouped = { category: string; kind?: ComponentKind | null; groupName?: string | null; weight: number };

/** A group's name as written (none for the type's own group). */
export const groupNameOf = (i: { groupName?: string | null }) => (i.groupName ?? '').trim() || null;
/** Whether an item is in a group. */
export const inGroup = (i: Grouped, cat: Category, kind: ComponentKind | null, name: string | null) =>
  i.category === cat && (i.kind ?? null) === kind && (groupNameOf(i) ?? '').toLowerCase() === (name ?? '').toLowerCase();
/** What a group is called: its own name, or its type's. */
export const groupLabel = (cat: Category, kind: ComponentKind | null, name?: string | null) => name || (kind ? TYPE_LABEL[cat][kind] : 'Type not set');
/** The code stem a group's items use (SEM of SEM I, SEM II), or its type's. */
export function stemOf(items: { code?: string | null }[], kind: ComponentKind | null): string {
  const c = items.map((i) => (i.code ?? '').trim()).find(Boolean);
  const stem = c?.replace(/\s+([IVX]+|\d+)$/i, '').trim();
  return stem || (kind ? CODE_STEM[kind] : '');
}

/** The groups of a part, in the order of TYPES (a type's own group first, then the groups the college named), then any without a type. */
export function groupsOf<T extends Grouped>(items: T[], cat: Category): Group<T>[] {
  const rows = items.filter((i) => i.category === cat);
  const out: Group<T>[] = [];
  TYPES[cat].forEach((k) => {
    const names: (string | null)[] = [];
    rows.filter((r) => r.kind === k).forEach((r) => { const n = groupNameOf(r); if (!names.some((x) => (x ?? '').toLowerCase() === (n ?? '').toLowerCase())) names.push(n); });
    names.sort((a, b) => (a === null ? -1 : b === null ? 1 : 0));
    names.forEach((n) => out.push({ category: cat, kind: k, name: n, items: rows.filter((r) => inGroup(r, cat, k, n)), weight: 0 }));
  });
  const none = rows.filter((r) => !r.kind);
  if (none.length) out.push({ category: cat, kind: null, name: null, items: none, weight: 0 });
  out.forEach((g) => { g.weight = r2(g.items.reduce((s, i) => s + Number(i.weight || 0), 0)); });
  return out;
}

/** The items of a group re-weighted to share its weight equally (the assessment plans' "average of the tests"). */
export function shareGroup<T extends Grouped>(items: T[], cat: Category, kind: ComponentKind | null, groupWeight: number, name: string | null = null): T[] {
  const idx = items.map((i, k) => (kind === null ? i.category === cat && !i.kind : inGroup(i, cat, kind, name)) ? k : -1).filter((k) => k >= 0);
  const shares = equalShares(groupWeight, idx.length);
  const out = [...items];
  idx.forEach((k, j) => { out[k] = { ...out[k], weight: shares[j] }; });
  return out;
}

export interface PaperSection { label?: string; type?: string; questions?: number | null; marks?: number | null }

/** A paper's marks: questions x marks per section. */
export const paperTotal = (sections: PaperSection[]) => r2(sections.reduce((s, x) => s + Number(x.questions || 0) * Number(x.marks || 0), 0));

/**
 * Durations the guidelines ask for (HTI Examination Guidelines 2.3.1 e, 2.3.2 b): a theory test or examination of at least two hours at
 * NTA levels 4-5 and two and a half at level 6; an oral of at most fifteen minutes. Returns a warning or null.
 */
export function durationWarning(kind: ComponentKind | null | undefined, minutes: number | null | undefined, ntaLevel?: number | null) {
  if (!minutes) return null;
  if (kind === 'THEORY' && ntaLevel) {
    const need = ntaLevel >= 6 ? 150 : 120;
    if (minutes < need) return `A theory paper at NTA level ${ntaLevel} takes at least ${need / 60} hours (HTI Guidelines 2.3.1 e)`;
  }
  if (kind === 'ORAL' && minutes > 15) return 'An oral takes at most 15 minutes (HTI Guidelines 2.3.2 b)';
  return null;
}
