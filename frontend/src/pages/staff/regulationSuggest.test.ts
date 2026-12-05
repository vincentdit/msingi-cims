import { describe, expect, it } from 'vitest';
import { regulationName, suggestLevels } from './regulationSuggest';

describe('new regulations: what is filled in (b198)', () => {
  it('names the regulations after the award, levels and year', () => {
    expect(regulationName('NTA', 4, 6, '2026/2027')).toBe('NTA Levels 4–6 Examination Regulations 2026/2027');
    expect(regulationName('NVA', 3, 3)).toBe('NVA Level 3 Examination Regulations');
  });
  it('suggests the levels taught that nothing covers yet, never across 6 and 7', () => {
    const progs = [{ awardFamily: 'NTA' as const, awardLevel: 4, entryLevel: 4 }, { awardFamily: 'NTA' as const, awardLevel: 6, entryLevel: 4 },
      { awardFamily: 'NTA' as const, awardLevel: 8, entryLevel: 7 }];
    expect(suggestLevels(progs, [])).toEqual({ awardFamily: 'NTA', levelFrom: 4, levelTo: 6 });
    expect(suggestLevels(progs, [{ awardFamily: 'NTA', levelFrom: 4, levelTo: 6 }])).toEqual({ awardFamily: 'NTA', levelFrom: 7, levelTo: 8 });
    expect(suggestLevels([{ awardFamily: 'NVA', awardLevel: 3, entryLevel: 1 }], [])).toEqual({ awardFamily: 'NVA', levelFrom: 1, levelTo: 3 });
    expect(suggestLevels([], [])).toEqual({ awardFamily: 'NTA', levelFrom: 4, levelTo: 6 });
  });
});

describe('regulations of a department (b200)', () => {
  it('names the department', () => {
    expect(regulationName('NTA', 4, 5, '2026/2027', 'HAS')).toBe('NTA Levels 4–5 Examination Regulations for HAS 2026/2027');
  });
});
