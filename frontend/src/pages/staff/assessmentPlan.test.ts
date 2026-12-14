import { describe, expect, it } from 'vitest';
import { belowPass, codeKey, contribution, nextCode, planChecks, split, toTotalWeights, withinOf } from './assessmentPlan';

describe('assessment plan (b213)', () => {
  it('numbers NACTVET codes per type: WR I, WR II; SE papers WR and PR', () => {
    const items = [{ category: 'CA', code: 'WR I' }, { category: 'CA', code: 'Assgm I' }];
    expect(nextCode(items, 'CA', 'THEORY')).toBe('WR II');
    expect(nextCode(items, 'CA', 'ASSIGNMENT')).toBe('Assgm II');
    expect(nextCode(items, 'CA', 'PRACTICAL')).toBe('PR I');
    expect(nextCode([], 'SE', 'THEORY')).toBe('WR');
    expect(codeKey('wr i')).toBe(codeKey('WRI'));
  });
  it('turns % of CA and SE into shares of the total that add up exactly', () => {
    expect(toTotalWeights([{ category: 'CA', weight: 33.33 }, { category: 'CA', weight: 33.33 }, { category: 'CA', weight: 33.34 }, { category: 'SE', weight: 100 }], 40, 60))
      .toEqual([13.33, 13.33, 13.34, 60]);
    expect(withinOf(12, 40)).toBe(30);
    expect(contribution(75, 50, 40)).toBe(15);
  });
  it('splits a part into theory and practical', () => {
    expect(split([{ category: 'SE', kind: 'THEORY', weight: 50 }, { category: 'SE', kind: 'CLINICAL', weight: 50 }], 'SE')).toEqual({ theory: 50, practical: 50 });
  });
  it('lists what the plan still needs and checks the guideline rules', () => {
    const items = [
      { category: 'CA', kind: 'THEORY' as const, code: 'WR I', weight: 24, plannedWeek: 6 },
      { category: 'CA', kind: 'ASSIGNMENT' as const, code: 'wr i', weight: 12, plannedWeek: 14 },
      { category: 'SE', kind: 'THEORY' as const, code: 'WR', weight: 60 },
    ];
    const r = planChecks(items, { caWeight: 40, seWeight: 60, practicalPaper: true, semesterStart: '2027-01-04', examStart: '2027-04-12' });
    expect(r.problems).toContain('CA groups add up to 36% of the module; CA is 40%');
    expect(r.problems).toContain('wr i is used twice in CA');
    expect(r.checks.find((c) => c.text.includes('practical paper'))?.ok).toBe(false);
    // week 14 ends 11 Apr 2027: later than 29 Mar, two weeks before the examination
    expect(r.checks.find((c) => c.text.startsWith('Coursework'))?.ok).toBe(false);
    const ok = planChecks(items.map((i, k) => (k === 1 ? { ...i, code: 'Assgm I', weight: 16, plannedWeek: 10 } : i)), { caWeight: 40, seWeight: 60, semesterStart: '2027-01-04', examStart: '2027-04-12' });
    expect(ok.problems).toEqual([]);
    expect(ok.checks[0].ok).toBe(true);
  });
  it('flags marks below the minimum pass only', () => {
    expect(belowPass(45, 50)).toBe(true);
    expect(belowPass(50, 50)).toBe(false);
    expect(belowPass(null, 50)).toBe(false);
  });
});

describe('back to % of the part', () => {
  it('makes exactly 100% of CA from 13.33 + 13.33 + 13.34 of 40', async () => {
    const { toWithin } = await import('./assessmentPlan');
    const w = toWithin([{ category: 'CA', weight: 13.33 }, { category: 'CA', weight: 13.33 }, { category: 'CA', weight: 13.34 }, { category: 'SE', weight: 60 }], 40, 60)
      .map((i) => i.weight);
    expect(w[0] + w[1] + w[2]).toBeCloseTo(100, 6);
    expect(w[3]).toBe(100);
  });
});

describe('groups (b214)', () => {
  it('shares a group weight equally and keeps the total exact', async () => {
    const { equalShares, shareGroup, groupsOf } = await import('./assessmentPlan');
    expect(equalShares(25, 3)).toEqual([8.33, 8.33, 8.34]);
    expect(equalShares(10, 2)).toEqual([5, 5]);
    const items = [{ category: 'CA', kind: 'THEORY' as const, weight: 3 }, { category: 'CA', kind: 'THEORY' as const, weight: 9 }, { category: 'CA', kind: 'CLINICAL' as const, weight: 25 }];
    const shared = shareGroup(items, 'CA', 'THEORY', 10);
    expect(shared.map((i) => i.weight)).toEqual([5, 5, 25]);
    expect(groupsOf(shared, 'CA').map((g) => [g.kind, g.weight])).toEqual([['THEORY', 10], ['CLINICAL', 25]]);
  });
  it('totals a paper and checks durations', async () => {
    const { paperTotal, durationWarning } = await import('./assessmentPlan');
    expect(paperTotal([{ questions: 20, marks: 1 }, { questions: 4, marks: 2.5 }, { questions: 4, marks: 5 }, { questions: 2, marks: 10 }, { questions: 3, marks: 10 }])).toBe(100);
    expect(durationWarning('THEORY', 120, 6)).toContain('2.5 hours');
    expect(durationWarning('THEORY', 150, 6)).toBeNull();
    expect(durationWarning('ORAL', 20, 4)).toContain('15 minutes');
  });
});

describe('b371: groups the college names', () => {
  it('keeps a named group apart from its type\'s own group, and shares weight within it', async () => {
    const { groupsOf, shareGroup, stemOf, groupLabel, nextCode } = await import('./assessmentPlan');
    const items = [
      { category: 'CA', kind: 'THEORY' as const, code: 'WR I', weight: 10 },
      { category: 'CA', kind: 'THEORY' as const, groupName: 'Seminar presentation', code: 'SEM I', weight: 0 },
      { category: 'CA', kind: 'THEORY' as const, groupName: 'seminar presentation', code: 'SEM II', weight: 0 },
    ];
    const shared = shareGroup(items, 'CA', 'THEORY', 20, 'Seminar presentation');
    const groups = groupsOf(shared, 'CA');
    expect(groups.map((g) => [groupLabel('CA', g.kind, g.name), g.weight, g.items.length])).toEqual([['Written', 10, 1], ['Seminar presentation', 20, 2]]);
    expect(stemOf(groups[1].items, 'THEORY')).toBe('SEM');
    expect(nextCode(shared, 'CA', 'THEORY', 'SEM')).toBe('SEM III');
  });
});
