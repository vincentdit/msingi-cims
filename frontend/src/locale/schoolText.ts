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

/**
 * b458: whole sentences that only make sense at a college (role descriptions that speak of selection, NACTVET files, HESLB), said as a
 * school says them. Looked up by the exact English, or by its Kiswahili when Kiswahili is chosen; the word rules then still apply.
 */
const SENTENCES_EN: Record<string, string> = {
  "Runs the academic calendar and approves for the Academic Committee: selection, curricula, results.": "Runs the school calendar, the classes' subjects and the results, and approves them for the school.",
  "Runs admission windows, applications, qualification checks, selection, NACTVET verification and letters.": "Handles requests for places: looks at each request, offers places or puts children on the waiting list, enrols them and sends the letters.",
  "Runs marks windows, results processing and publication, resits and NACTVET results files.": "Runs marks entry, the term's results and school reports, and their publication.",
  "Prepares the programme's curriculum and looks after its classes.": "Looks after one class: its pupils, subjects and teachers.",
  "Someone from a sponsor (e.g. HESLB) who sees only that sponsor's students, invoices and statements.": "Someone from a sponsor (e.g. a church, an NGO or a company) who sees only that sponsor's students, invoices and statements.",
};
const SENTENCES_SW: Record<string, string> = {
  "Anaendesha kalenda ya masomo na kuidhinisha kwa niaba ya Kamati ya Taaluma: uteuzi, mitaala, matokeo.": "Anaendesha kalenda ya shule, masomo ya madarasa na matokeo, na kuyaidhinisha kwa niaba ya shule.",
  "Anaendesha madirisha ya udahili, maombi, uhakiki wa sifa, uteuzi, uhakiki wa NACTVET na barua.": "Anashughulikia maombi ya nafasi: anapitia kila ombi, anatoa nafasi au kuweka watoto kwenye orodha ya kusubiri, anawaandikisha na kutuma barua.",
  "Anaendesha madirisha ya alama, uchakataji na uchapishaji wa matokeo, mitihani ya marudio na mafaili ya matokeo ya NACTVET.": "Anaendesha uingizaji wa alama, matokeo ya muhula na ripoti za shule, na uchapishaji wake.",
  "Anaandaa mtaala wa programu na kusimamia madarasa yake.": "Anasimamia darasa moja: wanafunzi wake, masomo na walimu.",
  "Mtu kutoka kwa mfadhili (mf. HESLB) anayeona wanafunzi, ankara na taarifa za mfadhili huyo tu.": "Mtu kutoka kwa mfadhili (mf. kanisa, shirika au kampuni) anayeona wanafunzi, ankara na taarifa za mfadhili huyo tu.",
};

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
  const out = schoolWords((lang === 'sw' ? SENTENCES_SW[text] : SENTENCES_EN[text]) ?? text, lang);
  if (cache.size > 20000) cache.clear();
  cache.set(key, out);
  return out;
}
