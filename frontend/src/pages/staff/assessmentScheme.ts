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
    if (!k) { if (!out.includes('Name every component, e.g. CAT 1')) out.push('Name every component, e.g. CAT 1'); }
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
