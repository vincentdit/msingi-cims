/** b198: what the New regulations form can fill in by itself: the levels not yet covered, and a name from the award, levels and year. */

export interface ProgLevels { awardFamily: 'NTA' | 'NVA'; awardLevel: number; entryLevel?: number; active?: boolean }
export interface Covered { awardFamily: 'NTA' | 'NVA'; levelFrom: number; levelTo: number }

/** "NTA Level 4–5 Examination Regulations 2026/2027" (NACTVET's way of naming a level band); the year is left out when not chosen. */
export function regulationName(award: string, from: number, to: number, yearCode?: string, department?: string): string {
  const levels = !from ? '' : to && to > from ? `Levels ${from}–${to}` : `Level ${from}`;
  return [award, levels, 'Examination Regulations', department ? `for ${department}` : '', yearCode ?? ''].filter(Boolean).join(' ').trim();
}

/**
 * The levels the college teaches that no regulations cover yet, as the first band: certificates and diplomas (NTA 4–6) and degrees
 * (NTA 7–8) are graded on different scales, so a band never crosses from 6 to 7. Falls back to NTA 4–6.
 */
export function suggestLevels(programmes: ProgLevels[], existing: Covered[]): { awardFamily: 'NTA' | 'NVA'; levelFrom: number; levelTo: number } {
  for (const family of ['NTA', 'NVA'] as const) {
    const taught = new Set<number>();
    programmes.filter((p) => p.awardFamily === family && p.active !== false).forEach((p) => {
      const from = Math.min(p.entryLevel || p.awardLevel, p.awardLevel);
      for (let l = from; l <= p.awardLevel; l++) taught.add(l);
    });
    const covered = (l: number) => existing.some((r) => r.awardFamily === family && l >= r.levelFrom && l <= r.levelTo);
    const open = [...taught].filter((l) => !covered(l)).sort((a, b) => a - b);
    if (!open.length) continue;
    const band = (l: number) => (family === 'NTA' ? (l <= 6 ? 0 : 1) : 0);
    let to = open[0];
    for (const l of open.slice(1)) { if (l === to + 1 && band(l) === band(open[0])) to = l; else break; }
    return { awardFamily: family, levelFrom: open[0], levelTo: to };
  }
  return { awardFamily: 'NTA', levelFrom: 4, levelTo: 6 };
}
