import { describe, expect, it } from 'vitest';
import { categoryFromName, codeFromName, missingCommonItems, priorityFor } from './feeItemPredict';

describe('b332 fee item suggestions', () => {
  it('works out the code from the name', () => {
    expect(codeFromName('Tuition fee')).toBe('TUITION');
    expect(codeFromName('Identity card')).toBe('ID_CARD');
    expect(codeFromName('Library charges')).toBe('LIBRARY');
    expect(codeFromName('Field practical training')).toBe('FIELD');
    expect(codeFromName('Computer lab fee')).toBe('COMPUTER_LAB');
    expect(codeFromName('Ada ya mitihani')).toBe('MITIHANI');
  });
  it('works out the category and priority from the name', () => {
    expect(categoryFromName('Tuition fee')).toBe('TUITION');
    expect(categoryFromName('Ada ya usajili')).toBe('REGISTRATION');
    expect(categoryFromName('Supplementary examination fee')).toBe('EXAMINATION');
    expect(categoryFromName('Hostel fee')).toBe('ACCOMMODATION');
    expect(categoryFromName("Students' union")).toBe('STUDENT_UNION');
    expect(categoryFromName('Library')).toBe('OTHER');
    expect(priorityFor('REGISTRATION')).toBeLessThan(priorityFor('TUITION'));
  });
  it('offers only the common items the college does not have', () => {
    const left = missingCommonItems([{ code: 'TUITION', name: 'Tuition' }, { code: 'REG', name: 'Registration fee' }]);
    expect(left.map((c) => c.code)).not.toContain('TUITION');
    expect(left.map((c) => c.code)).not.toContain('REGISTRATION');
    expect(left.map((c) => c.code)).toContain('EXAM');
  });
});
