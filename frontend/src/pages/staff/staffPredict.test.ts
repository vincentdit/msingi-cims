import { describe, expect, it } from 'vitest';
import { birthFromNin, categoryFromJob, fromQualifications, sexFromTitle, splitTitle } from './staffPredict';
import { ownDepartments } from '../../components/departments';

describe('b324: the staff form fills in what it can', () => {
  it('reads the sex from the title only when the title says it', () => {
    expect(sexFromTitle('Mr.')).toBe('M');
    expect(sexFromTitle('Mrs')).toBe('F');
    expect(sexFromTitle('Ms.')).toBe('F');
    expect(sexFromTitle('Sr.')).toBe('F');
    expect(sexFromTitle('Dr.')).toBeUndefined();
    expect(sexFromTitle(undefined)).toBeUndefined();
  });

  it('moves a title typed in the full name to the Title field', () => {
    expect(splitTitle('Dr. Amina Juma')).toEqual(['Dr.', 'Amina Juma']);
    expect(splitTitle('mr Chriford M. Magesa')).toEqual(['Mr.', 'Chriford M. Magesa']);
    expect(splitTitle('Drew Kisanga')).toEqual([undefined, 'Drew Kisanga']);
  });

  it('reads the date of birth from the NIDA number, when it is a real date', () => {
    expect(birthFromNin('19850612-00000-00000-00')).toBe('1985-06-12');
    expect(birthFromNin('19991399-00000-00000-00')).toBeUndefined();
    expect(birthFromNin('19850231-12345')).toBeUndefined();
    expect(birthFromNin('1234')).toBeUndefined();
  });

  it('works out the category from the job title', () => {
    expect(categoryFromJob('Head of Department')).toBe('ACADEMIC');
    expect(categoryFromJob('Assistant Tutor')).toBe('ACADEMIC');
    expect(categoryFromJob('Laboratory Technician')).toBe('TECHNICAL');
    expect(categoryFromJob('Driver')).toBe('SUPPORT');
    expect(categoryFromJob('Accountant')).toBe('ADMINISTRATIVE');
    expect(categoryFromJob('')).toBeUndefined();
  });

  it('takes the highest qualification and its field', () => {
    expect(fromQualifications([{ level: 'DIPLOMA', award: 'Diploma in Records Management' },
      { level: 'BACHELOR', award: 'Bachelor of Science in Agriculture' }])).toEqual({ highest: 'BACHELOR', specialisation: 'Agriculture' });
    expect(fromQualifications([])).toEqual({});
  });

  it('leaves NACTVET boards and inactive departments out of the lists', () => {
    const list = [{ id: 1, placeholder: true, active: true }, { id: 2, active: true }, { id: 3, active: false }, { id: 4, placeholder: false, active: true }];
    expect(ownDepartments(list).map((d) => d.id)).toEqual([2, 4]);
    expect(ownDepartments(list, 1).map((d) => d.id)).toEqual([1, 2, 4]);   // the one already chosen stays
  });
});
