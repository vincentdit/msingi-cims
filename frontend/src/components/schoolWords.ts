import { useInstitution } from './InstitutionContext';

/**
 * b440: a school's words for a college's - classes for programmes, terms for semesters, school for college. Used for the
 * translations once the institution is known to be a school, and through useWords() for wording written into a page.
 */
export { schoolWords } from '../locale/schoolText';
import { schoolWords } from '../locale/schoolText';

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
