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

  it('turns a whole translation bundle, nested, in Kiswahili too', () => {
    expect(schoolBundle({ a: 'Programme', b: { c: ['Semester'] }, n: 3 }, 'en')).toEqual({ a: 'Class', b: { c: ['Term'] }, n: 3 });
    expect(schoolWords('Programu ya chuo', 'sw')).toBe('Darasa ya chuo');
  });
});
