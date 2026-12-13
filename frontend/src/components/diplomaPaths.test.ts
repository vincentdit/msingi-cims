import { describe, expect, it } from 'vitest';
import { displayName, groupPaths, years } from './diplomaPaths';

const p = (programmeName: string, awardLevel: number, awardFamily = 'NTA') => ({ programmeName, awardLevel, awardFamily });

describe('diplomaPaths', () => {
  it('names a cluster by its top level', () => {
    const bt = p('Basic Technician Certificate In Agriculture Production', 4);
    const tc = p('Technician Certificate in Agriculture Production', 5);
    const nva = p('Electrical Installation', 3, 'NVA');
    const od = p('Ordinary Diploma in Agriculture Production', 6);
    expect(displayName([bt, tc, od])).toBe('Ordinary Diploma in Agriculture Production');
    expect(displayName([bt, tc])).toBe('Technician Certificate in Agriculture Production');
    expect(displayName([bt])).toBe('Basic Technician Certificate In Agriculture Production');
    expect(displayName([nva])).toBe('Electrical Installation');
    expect(years(4, 6)).toBe(3);
    expect(years(4, 5)).toBe(2);
    expect(groupPaths([tc, nva, bt])).toEqual([[bt, tc], [nva]]);
  });
});
