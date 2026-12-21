import { describe, expect, it } from 'vitest';
import { schoolBundle, schoolWords } from './schoolWords';

// b440: a school's words for a college's
describe('school words', () => {
  it('uses classes, terms and school, keeping capitals and plurals', () => {
    expect(schoolWords('Programme reports')).toBe('Class reports');
    expect(schoolWords('One programme puts; 3 programmes put')).toBe('One class puts; 3 classes put');
    expect(schoolWords('Semester registration before semester examinations')).toBe('Term registration before term examinations');
    expect(schoolWords("the college's accounts and other Colleges")).toBe("the school's accounts and other Schools");
    expect(schoolWords('programmeId and NTA level')).toBe('programmeId and NTA level'); // whole words only
  });

  // b446: a school's public home page speaks to parents
  it('gives a school its own home page sentences', () => {
    const b = schoolBundle({ home: { heroTitle: 'Apply online for {{year}}', programmes: 'Programmes on offer' }, nav: { apply: 'Apply' } }, 'en') as
      { home: Record<string, string>; nav: Record<string, string> };
    expect(b.home.heroTitle).toBe('Enrol your child');
    expect(b.home.noWindow).toContain('Enrolment is closed');
    expect(b.home.programmes).toBe('Classes on offer');
    expect(b.nav.apply).toBe('Apply');
  });

  // b445: a Tanzanian school's people and parts
  it('has a head teacher, teachers, subjects and enrolment, and pupils at a primary school', () => {
    expect(schoolWords('The Principal and the Deputy Principal (Academic) sign')).toBe('The Head Teacher and the Academic Teacher sign');
    expect(schoolWords('Lecturers mark each module; attendance by module')).toBe('Teachers mark each subject; attendance by subject');
    expect(schoolWords('Admission windows and Graduation')).toBe('Enrolment windows and Leaving school');
    expect(schoolWords('two principal passes')).toBe('two principal passes');
    expect(schoolWords("Students' records", 'en', true)).toBe("Pupils' records");
    expect(schoolWords("Students' records", 'en', false)).toBe("Students' records");
    expect(schoolWords('Mkuu wa Chuo na Wahadhiri', 'sw')).toBe('Mkuu wa Shule na Walimu');
  });

  it('turns a whole translation bundle, nested, in Kiswahili too', () => {
    expect(schoolBundle({ a: 'Programme', b: { c: ['Semester'] }, n: 3 }, 'en')).toEqual({ a: 'Class', b: { c: ['Term'] }, n: 3 });
    expect(schoolWords('Programu ya chuo', 'sw')).toBe('Darasa ya shule');
  });
});
