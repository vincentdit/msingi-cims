/**
 * b313/b316: the NTA levels of a field offered together are one award (the same rule as the server's DiplomaPaths): up to NTA 6 an
 * "Ordinary Diploma in {field}", up to NTA 5 a "Technician Certificate in {field}"; the years run from the level joined to the top level.
 * A level offered alone keeps its own name.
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

export function award(top: number) {
  return top >= 6 ? 'Ordinary Diploma' : top === 5 ? 'Technician Certificate' : 'Basic Technician Certificate';
}

export function topLevel(path: PathProgramme[]) {
  return Math.max(...path.map((p) => p.awardLevel));
}

/** The name applicants see for a cluster (its first level's name when it is offered alone). */
export function displayName(path: PathProgramme[]) {
  return path.length > 1 ? `${award(topLevel(path))} in ${field(path[0].programmeName)}` : path[0].programmeName;
}

export function years(level: number, top: number) {
  return Math.max(1, top - level + 1);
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
