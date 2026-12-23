import { afterEach, describe, expect, it } from 'vitest';
import { schoolUi, setSchoolMode } from './schoolText';

// b458: a role's college description is said as a school says it, in English and in Kiswahili
describe('school sentences', () => {
  afterEach(() => setSchoolMode(false));

  it('replaces a college-only role description at a primary school', () => {
    setSchoolMode(true, true);
    const en = schoolUi('Runs admission windows, applications, qualification checks, selection, NACTVET verification and letters.', 'en');
    expect(en).toContain('requests for places');
    expect(en).not.toContain('NACTVET');
    expect(schoolUi("Someone from a sponsor (e.g. HESLB) who sees only that sponsor's students, invoices and statements.", 'en')).toContain("sponsor's pupils");
    expect(schoolUi('Anaendesha madirisha ya alama, uchakataji na uchapishaji wa matokeo, mitihani ya marudio na mafaili ya matokeo ya NACTVET.', 'sw'))
      .not.toContain('NACTVET');
  });

  it('leaves a college alone', () => {
    setSchoolMode(false);
    const s = 'Runs admission windows, applications, qualification checks, selection, NACTVET verification and letters.';
    expect(schoolUi(s, 'en')).toBe(s);
  });
});

// b459: a school's menu names have their Kiswahili
import sw from './staff-sw.json';
describe('school menu in Kiswahili', () => {
  it('has every school label', () => {
    const d = sw as Record<string, string>;
    for (const k of ['Enrolment', 'Term registration', 'School calendar', 'Leaving school', 'Leavers', 'Former pupils', 'School']) expect(d[k]).toBeTruthy();
  });
});
