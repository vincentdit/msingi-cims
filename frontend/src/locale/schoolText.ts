/**
 * b440/b445: a school's words for a college's. Tanzanian schools have a head teacher (Mkuu wa Shule), teachers, subjects, classes,
 * terms, enrolment and leavers; a primary school has pupils. At a school every string the back-office renders passes through these
 * (see jsx-runtime.ts), after its Kiswahili when Kiswahili is chosen. Whole words only, capitals kept; the longer phrase first.
 */
type Rule = [RegExp, string];

const EN: Rule[] = [
  [/\bDeputy Principal \(Academic\)/g, 'Academic Teacher'], [/\bDeputy Principal\b/g, 'Deputy Head Teacher'],
  [/\bPrincipal's\b/g, "Head Teacher's"], [/\bPrincipal\b/g, 'Head Teacher'], [/\bprincipal(?! pass)\b/g, 'head teacher'],
  [/\bDean of Students\b/g, 'Discipline Teacher'],
  [/\bLecturers\b/g, 'Teachers'], [/\blecturers\b/g, 'teachers'], [/\bLecturer\b/g, 'Teacher'], [/\blecturer\b/g, 'teacher'],
  [/\bLectures\b/g, 'Lessons'], [/\blectures\b/g, 'lessons'], [/\bLecture\b/g, 'Lesson'], [/\blecture\b/g, 'lesson'],
  [/\bModules\b/g, 'Subjects'], [/\bmodules\b/g, 'subjects'], [/\bModule\b/g, 'Subject'], [/\bmodule\b/g, 'subject'],
  [/\bProgrammes\b/g, 'Classes'], [/\bprogrammes\b/g, 'classes'], [/\bProgramme\b/g, 'Class'], [/\bprogramme\b/g, 'class'],
  [/\bSemesters\b/g, 'Terms'], [/\bsemesters\b/g, 'terms'], [/\bSemester\b/g, 'Term'], [/\bsemester\b/g, 'term'],
  [/\bAcademic year\b/g, 'School year'], [/\bacademic year\b/g, 'school year'], [/\bAcademic calendar\b/g, 'School calendar'],
  [/\bAdmissions\b/g, 'Enrolment'], [/\badmissions\b/g, 'enrolment'], [/\bAdmission\b/g, 'Enrolment'], [/\badmission\b/g, 'enrolment'],
  [/\bGraduands\b/g, 'Leavers'], [/\bGraduand\b/g, 'Leaver'], [/\bGraduates\b/g, 'Leavers'], [/\bgraduates\b/g, 'leavers'],
  [/\bGraduation\b/g, 'Leaving school'], [/\bgraduation\b/g, 'leaving school'], [/\bAlumni\b/g, 'Former pupils'], [/\balumni\b/g, 'former pupils'],
  [/\bHostels\b/g, 'Dormitories'], [/\bhostels\b/g, 'dormitories'], [/\bHostel\b/g, 'Dormitory'], [/\bhostel\b/g, 'dormitory'],
  [/\bCampus\b/g, 'School'], [/\bcampus\b/g, 'school'],
  [/\bColleges\b/g, 'Schools'], [/\bcolleges\b/g, 'schools'], [/\bCollege\b/g, 'School'], [/\bcollege\b/g, 'school'],
  [/\bInstitution\b/g, 'School'], [/\binstitution\b/g, 'school'], [/\bInstitutions\b/g, 'Schools'], [/\binstitutions\b/g, 'schools'],
];

/** At a primary school the learners are pupils. */
const PUPILS: Rule[] = [
  [/\bStudents\b/g, 'Pupils'], [/\bstudents\b/g, 'pupils'], [/\bStudent\b/g, 'Pupil'], [/\bstudent\b/g, 'pupil'],
];

const SW: Rule[] = [
  [/\bNaibu Mkuu wa Chuo \(Taaluma\)/g, 'Mwalimu wa Taaluma'], [/\bMkuu wa Chuo\b/g, 'Mkuu wa Shule'], [/\bmkuu wa chuo\b/g, 'mkuu wa shule'],
  [/\bMlezi wa Wanafunzi\b/g, 'Mwalimu wa Nidhamu'],
  [/\bWahadhiri\b/g, 'Walimu'], [/\bwahadhiri\b/g, 'walimu'], [/\bMhadhiri\b/g, 'Mwalimu'], [/\bmhadhiri\b/g, 'mwalimu'],
  [/\bModuli\b/g, 'Masomo'], [/\bmoduli\b/g, 'masomo'], [/\bProgramu\b/g, 'Darasa'], [/\bprogramu\b/g, 'darasa'],
  [/\bMwaka wa masomo\b/g, 'Mwaka wa shule'], [/\bUdahili\b/g, 'Uandikishaji'], [/\budahili\b/g, 'uandikishaji'],
  [/\bMahafali\b/g, 'Kuhitimu shule'], [/\bWahitimu\b/g, 'Waliomaliza shule'], [/\bMabweni\b/g, 'Mabweni'],
  [/\bkampasi\b/g, 'shule'], [/\bKampasi\b/g, 'Shule'], [/\bVyuo\b/g, 'Shule'], [/\bvyuo\b/g, 'shule'], [/\bChuo\b/g, 'Shule'], [/\bchuo\b/g, 'shule'],
];

let mode: { school: boolean; pupils: boolean } = { school: false, pupils: false };

/** Set once the institution is known: a school, and whether its learners are pupils (pre-primary and primary). */
export function setSchoolMode(school: boolean, pupils = false) {
  if (mode.school !== school || mode.pupils !== pupils) {
    mode = { school, pupils };
    cache.clear();
  }
}

export function schoolMode(): boolean {
  return mode.school;
}

const cache = new Map<string, string>();

export function schoolWords(text: string, lang: 'en' | 'sw' = 'en', pupils = mode.pupils): string {
  let out = text;
  const rules = lang === 'sw' ? [...SW, ...EN] : pupils ? [...EN, ...PUPILS] : EN;
  for (const [re, to] of rules) out = out.replace(re, to);
  return out;
}

/** The school's words for a string the runtime renders, kept in a cache. */
export function schoolUi(text: string, lang: 'en' | 'sw'): string {
  if (!mode.school || text.length < 3 || !/[A-Za-z]/.test(text)) return text;
  const key = lang + '\u0000' + text;
  const hit = cache.get(key);
  if (hit !== undefined) return hit;
  const out = schoolWords(text, lang);
  if (cache.size > 20000) cache.clear();
  cache.set(key, out);
  return out;
}
