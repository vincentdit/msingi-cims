import { describe, expect, it } from 'vitest';
import { fieldOfAward, levelOfAward } from './OtherAwardVerifyDialog';

describe('the level and field of an award as on the certificate (b355)', () => {
  it('reads the NTA level from NACTVET award names', () => {
    expect(levelOfAward('Technician Certificate in Records Management')).toEqual({ family: 'NTA', level: 5 });
    expect(levelOfAward('Basic Technician Certificate in Accountancy')).toEqual({ family: 'NTA', level: 4 });
    expect(levelOfAward('Ordinary Diploma in Clinical Medicine')).toEqual({ family: 'NTA', level: 6 });
    expect(levelOfAward('Bachelor Degree in Education')).toEqual({ family: 'NTA', level: 8 });
    expect(levelOfAward('National Vocational Award Level II in Plumbing')).toEqual({ family: 'NVA', level: 2 });
    expect(levelOfAward('General Agriculture')).toBeNull();
  });
  it('takes the field to look the code up by', () => {
    expect(fieldOfAward('Technician Certificate in Records Management')).toBe('Records Management');
    expect(fieldOfAward('General Agriculture')).toBe('');
  });
});
