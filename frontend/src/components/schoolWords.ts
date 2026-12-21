import { useInstitution } from './InstitutionContext';

/**
 * b440: a school's words for a college's - classes for programmes, terms for semesters, school for college. Used for the
 * translations once the institution is known to be a school, and through useWords() for wording written into a page.
 */
const EN: [RegExp, string][] = [
  [/\bProgrammes\b/g, 'Classes'], [/\bprogrammes\b/g, 'classes'], [/\bProgramme\b/g, 'Class'], [/\bprogramme\b/g, 'class'],
  [/\bSemesters\b/g, 'Terms'], [/\bsemesters\b/g, 'terms'], [/\bSemester\b/g, 'Term'], [/\bsemester\b/g, 'term'],
  [/\bColleges\b/g, 'Schools'], [/\bcolleges\b/g, 'schools'], [/\bCollege\b/g, 'School'], [/\bcollege\b/g, 'school'],
];
const SW: [RegExp, string][] = [
  [/\bProgramu\b/g, 'Darasa'], [/\bprogramu\b/g, 'darasa'],
];

export function schoolWords(text: string, lang: 'en' | 'sw' = 'en'): string {
  let out = text;
  for (const [re, to] of lang === 'sw' ? [...SW, ...EN] : EN) out = out.replace(re, to);
  return out;
}

/** Applies a school's words to every string of a translation bundle (nested objects kept). */
export function schoolBundle(bundle: unknown, lang: 'en' | 'sw'): unknown {
  if (typeof bundle === 'string') return schoolWords(bundle, lang);
  if (Array.isArray(bundle)) return bundle.map((x) => schoolBundle(x, lang));
  if (bundle && typeof bundle === 'object') return Object.fromEntries(Object.entries(bundle).map(([k, v]) => [k, schoolBundle(v, lang)]));
  return bundle;
}

/** w('Programme') gives 'Class' at a school and 'Programme' at a college. */
export function useWords(): (text: string) => string {
  const inst = useInstitution();
  return inst.kind === 'SCHOOL' ? (t: string) => schoolWords(t) : (t: string) => t;
}
