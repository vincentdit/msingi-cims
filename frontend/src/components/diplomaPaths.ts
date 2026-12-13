/**
 * b313: NTA Levels 4 to 6 marketed as one Ordinary Diploma (the same rule as the server's DiplomaPaths): the NTA 4, 5 and 6 programmes
 * of a field are shown as "Ordinary Diploma in {field}"; joining at NTA 4 takes 3 years, at NTA 5 two, at NTA 6 one.
 */
const PREFIX = /^\s*(?:basic\s+technician\s+certificate|technician\s+certificate|ordinary\s+diploma|national\s+technical\s+award|diploma|certificate)\s+(?:in|of|on)\s+/i;

export interface PathProgramme { awardFamily: string; awardLevel: number; programmeName: string }

export function onPath(p: { awardFamily: string; awardLevel: number }) {
  return p.awardFamily === 'NTA' && p.awardLevel >= 4 && p.awardLevel <= 6;
}

export function field(name: string) {
  const n = name.replace(/\s*\((?:NTA|nta)[^)]*\)/g, '').trim();
  const f = n.replace(PREFIX, '').trim();
  return f || n;
}

export function displayName(p: PathProgramme) {
  return onPath(p) ? `Ordinary Diploma in ${field(p.programmeName)}` : p.programmeName;
}

export function years(level: number) {
  return Math.max(1, 7 - level);
}

function key(p: PathProgramme) {
  return onPath(p) ? field(p.programmeName).toLowerCase().replace(/&/g, ' and ').replace(/[^a-z0-9]+/g, ' ').trim() : null;
}

/** The programmes in groups, in order: the levels of a field together (by level), every other programme alone. */
export function groupPaths<T extends PathProgramme>(items: T[]): T[][] {
  const out = new Map<string, T[]>();
  items.forEach((t, i) => {
    const k = key(t) ?? `\u0000${i}`;
    out.set(k, [...(out.get(k) ?? []), t]);
  });
  return [...out.values()].map((g) => [...g].sort((a, b) => a.awardLevel - b.awardLevel));
}
