/**
 * What an applicant may type for a qualification, checked before anything is sent to NECTA, NACTVET or the Admissions Office (b123).
 * Each field is filtered as it is typed (capitals, no stray characters, slashes put in) and checked against its format; the button
 * stays off until every field is right, and the message says what is wrong.
 */

export const THIS_YEAR = new Date().getFullYear();
export const NECTA_FIRST_YEAR = 1988;

const TEACHER = ['GATCE', 'GATSCEE', 'DSEE', 'DTE'];

/** The letters an index number may start with for an examination: S (school), P (private candidate), E (teachers' college). */
export const indexLetters = (exam: string) => (TEACHER.includes(exam) ? ['S', 'P', 'E'] : ['S', 'P']);

/**
 * A NECTA index number as it is typed: capitals, digits only after the letter, the slash put in (S0101/0001). A year typed on the end
 * (S0101/0001/2020) is given back separately.
 */
export function maskIndex(raw: string): { index: string; year?: string } {
  const s = raw.toUpperCase().replace(/[^A-Z0-9]/g, '');
  if (!s) return { index: '' };
  const letter = /[A-Z]/.test(s[0]) ? s[0] : '';
  const digits = s.slice(letter ? 1 : 0).replace(/\D/g, '');
  const year = digits.length >= 12 ? digits.slice(8, 12) : undefined;
  const d = digits.slice(0, 8);
  return { index: letter + d.slice(0, 4) + (d.length > 4 ? '/' + d.slice(4) : ''), year };
}

export function indexError(exam: string, index: string): string | null {
  if (!index) return 'Enter the index number';
  const letters = indexLetters(exam);
  if (!letters.includes(index[0])) {
    return TEACHER.includes(exam)
      ? 'A teacher index number starts with E (the college), S or P'
      : index[0] === 'E' ? 'E is a teachers\' college number: choose the teacher certificate or diploma'
        : 'A Form Four or Form Six index number starts with S (school) or P (private candidate)';
  }
  if (!/^[A-Z]\d{4}\/\d{4}$/.test(index)) return `Use the format ${index[0]}0101/0001: a letter, four digits, a slash and four digits`;
  if (/^[A-Z]0{4}\//.test(index) || /\/0{4}$/.test(index)) return 'This is not an index number on a certificate';
  return null;
}

/** Digits only, at most four. */
export const maskYear = (raw: string) => raw.replace(/\D/g, '').slice(0, 4);

export function yearError(year: string, from: number, what = 'year'): string | null {
  if (!year) return `Enter the ${what}`;
  if (year.length !== 4) return 'Four digits, e.g. 2020';
  const y = Number(year);
  if (y < from || y > THIS_YEAR) return `Between ${from} and ${THIS_YEAR}`;
  return null;
}

/** A NACTVET registration number: capitals, no spaces, slashes for dashes (NS0816/0129/2015), or an AVN (15NAT0012ME). */
export const maskRegistration = (raw: string) => raw.toUpperCase().replace(/[\s\\-]+/g, '/').replace(/[^A-Z0-9/]/g, '').replace(/\/{2,}/g, '/').slice(0, 24);

const REGISTRATION = /^[A-Z]{1,4}\d{3,5}\/\d{3,5}\/(\d{4})$/;
const AVN = /^\d{2}[A-Z]{2,5}\d{3,6}[A-Z]{0,3}$/;

export function registrationError(reg: string): string | null {
  if (!reg) return 'Enter the registration number';
  if (!REGISTRATION.test(reg) && !AVN.test(reg)) return 'Use NACTVET\'s format, e.g. NS0816/0129/2015, as on your transcript';
  return null;
}

/** The year a NACTVET registration number was given (its last part), when it has one. */
export function registrationYear(reg: string): number | null {
  const m = REGISTRATION.exec(reg);
  return m ? Number(m[1]) : null;
}

export function graduationYearError(year: string, reg: string): string | null {
  const e = yearError(year, 1990, 'year you graduated');
  if (e) return e;
  const joined = registrationYear(reg);
  if (joined && Number(year) < joined) return `Not before ${joined}, the year of the registration number`;
  return null;
}

/** A certificate number: capitals, digits and / . - only. */
export const maskCertificate = (raw: string) => raw.toUpperCase().replace(/\s+/g, '').replace(/[^A-Z0-9/.-]/g, '').slice(0, 40);

export function certificateError(no: string, required = true): string | null {
  if (!no) return required ? 'Enter the certificate number' : null;
  if (no.length < 3) return 'At least three characters';
  if (!/[0-9]/.test(no)) return 'A certificate number has digits';
  return null;
}

/** A name or institution: letters with spaces and ordinary punctuation, at least three letters. */
export const maskName = (raw: string) => raw.replace(/[^\p{L}0-9 .,'&()/-]/gu, '').replace(/\s{2,}/g, ' ').slice(0, 200);

export function nameError(value: string, what: string): string | null {
  const v = value.trim();
  if (!v) return `Enter the ${what}`;
  if ((v.match(/\p{L}/gu) ?? []).length < 3) return `Write the ${what} in full`;
  return null;
}
