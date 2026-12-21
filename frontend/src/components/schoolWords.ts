import { useInstitution } from './InstitutionContext';

/**
 * b440: a school's words for a college's - classes for programmes, terms for semesters, school for college. Used for the
 * translations once the institution is known to be a school, and through useWords() for wording written into a page.
 */
export { schoolWords } from '../locale/schoolText';
import { schoolWords } from '../locale/schoolText';

/** Applies a school's words to every string of a translation bundle (nested objects kept). */
/**
 * b446: the public home page of a school: parents enrol a child; no NACTVET programmes, no Form Four index number. These replace the
 * college's sentences outright (a word-for-word change would not read right).
 */
const SCHOOL_HOME: Record<'en' | 'sw', Record<string, string>> = {
  en: {
    heroTitle: 'Enrol your child',
    heroText: 'A place for your child at our school. Talk to us about the classes and fees, or apply online when enrolment is open.',
    noWindow: 'Enrolment is closed at the moment. Talk to us about a place for your child.',
    waText: 'Hello {{name}}, I would like to ask about a place for my child.',
  },
  sw: {
    heroTitle: 'Andikisha mtoto wako',
    heroText: 'Nafasi kwa mtoto wako katika shule yetu. Zungumza nasi kuhusu madarasa na ada, au omba mtandaoni uandikishaji ukiwa wazi.',
    noWindow: 'Uandikishaji umefungwa kwa sasa. Zungumza nasi kuhusu nafasi kwa mtoto wako.',
    waText: 'Habari {{name}}, ningependa kuuliza kuhusu nafasi kwa mtoto wangu.',
  },
};

export function schoolBundle(bundle: unknown, lang: 'en' | 'sw', top = true): unknown {
  if (top && bundle && typeof bundle === 'object' && !Array.isArray(bundle)) {
    const mapped = schoolBundle(bundle, lang, false) as Record<string, unknown>;
    if (!mapped.home || typeof mapped.home !== 'object') return mapped;
    return { ...mapped, home: { ...(mapped.home as Record<string, unknown>), ...SCHOOL_HOME[lang] } };
  }
  if (typeof bundle === 'string') return schoolWords(bundle, lang);
  if (Array.isArray(bundle)) return bundle.map((x) => schoolBundle(x, lang, false));
  if (bundle && typeof bundle === 'object') return Object.fromEntries(Object.entries(bundle).map(([k, v]) => [k, schoolBundle(v, lang, false)]));
  return bundle;
}

/** w('Programme') gives 'Class' at a school and 'Programme' at a college. */
export function useWords(): (text: string) => string {
  const inst = useInstitution();
  return inst.kind === 'SCHOOL' ? (t: string) => schoolWords(t) : (t: string) => t;
}
