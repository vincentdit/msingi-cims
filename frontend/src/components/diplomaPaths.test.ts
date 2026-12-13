import { describe, expect, it } from 'vitest';
import { displayName, groupPaths, years } from './diplomaPaths';

const p = (programmeName: string, awardLevel: number, awardFamily = 'NTA') => ({ programmeName, awardLevel, awardFamily });

describe('diplomaPaths', () => {
  it('shows NTA 4 to 6 as one Ordinary Diploma', () => {
    const bt = p('Basic Technician Certificate In Agriculture Production', 4);
    const tc = p('Technician Certificate in Agriculture Production', 5);
    const nva = p('Electrical Installation', 3, 'NVA');
    expect(displayName(bt)).toBe('Ordinary Diploma in Agriculture Production');
    expect(displayName(nva)).toBe('Electrical Installation');
    expect(years(4)).toBe(3);
    expect(years(5)).toBe(2);
    expect(groupPaths([tc, nva, bt])).toEqual([[bt, tc], [nva]]);
  });
});
