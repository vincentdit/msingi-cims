import { describe, expect, it } from 'vitest';
import {
  certificateError, graduationYearError, indexError, maskCertificate, maskIndex, maskRegistration, maskYear, nameError, registrationError, yearError,
} from './qualificationRules';

describe('qualification inputs (b123)', () => {
  it('filters an index number as it is typed', () => {
    expect(maskIndex('e0545-0045').index).toBe('E0545/0045');
    expect(maskIndex('s 0101 0001').index).toBe('S0101/0001');
    expect(maskIndex('S01').index).toBe('S01');
    expect(maskIndex('s0101/0001/2020')).toEqual({ index: 'S0101/0001', year: '2020' });
    expect(maskIndex('S0101/00012345678').index).toBe('S0101/0001');
  });

  it('checks the index number against the examination', () => {
    expect(indexError('GATCE', 'E0545/0045')).toBeNull();
    expect(indexError('CSEE', 'S0101/0001')).toBeNull();
    expect(indexError('ACSEE', 'E0545/0045')).toMatch(/teachers' college/);
    expect(indexError('CSEE', 'X0101/0001')).toMatch(/starts with S/);
    expect(indexError('DSEE', 'X0545/0045')).toMatch(/starts with E/);
    expect(indexError('CSEE', 'S0101/00')).toMatch(/format/);
    expect(indexError('CSEE', 'S0101/0000')).toMatch(/not an index number/);
    expect(indexError('CSEE', '')).toMatch(/Enter/);
  });

  it('checks years', () => {
    expect(maskYear('20a20x1')).toBe('2020');
    expect(yearError('2020', 1988)).toBeNull();
    expect(yearError('202', 1988)).toMatch(/Four digits/);
    expect(yearError('1970', 1988)).toMatch(/Between 1988/);
    expect(yearError(String(new Date().getFullYear() + 1), 1988)).toMatch(/Between/);
  });

  it('checks NACTVET registration numbers and the graduation year', () => {
    expect(maskRegistration('ns0816-0129 2015')).toBe('NS0816/0129/2015');
    expect(registrationError('NS0816/0129/2015')).toBeNull();
    expect(registrationError('15NAT0012ME')).toBeNull();
    expect(registrationError('E0554/0027/2016')).toBeNull();          // shape only; NACTVET decides
    expect(registrationError('NS0816')).toMatch(/format/);
    expect(graduationYearError('2014', 'NS0816/0129/2015')).toMatch(/Not before 2015/);
    expect(graduationYearError('2017', 'NS0816/0129/2015')).toBeNull();
  });

  it('checks certificates and names', () => {
    expect(maskCertificate('veta 12/ab*')).toBe('VETA12/AB');
    expect(certificateError('VETA12')).toBeNull();
    expect(certificateError('AB')).toMatch(/three/);
    expect(certificateError('ABCDE')).toMatch(/digits/);
    expect(certificateError('', false)).toBeNull();
    expect(nameError('Certificate in ICT', 'award name')).toBeNull();
    expect(nameError('C1', 'award name')).toMatch(/in full/);
  });
});
