import { describe, expect, it } from 'vitest';
import { belowPass, nextName, schemeProblems, weightOf } from './assessmentScheme';

const item = (name: string, category: 'CA' | 'SE', weight: number, maxScore = 100, passMark?: number) => ({ name, category, weight, maxScore, passMark });

describe('assessment scheme', () => {
  it('accepts CAT 1, CAT 2, two assignments and the examination adding up to 100', () => {
    const items = [item('CAT 1', 'CA', 10, 30, 12), item('CAT 2', 'CA', 10, 30, 12), item('Assignment 1', 'CA', 10), item('Assignment 2', 'CA', 10), item('Final', 'SE', 60, 100, 50)];
    expect(schemeProblems(items)).toEqual([]);
    expect(weightOf(items, 'CA')).toBe(40);
    expect(weightOf(items, 'SE')).toBe(60);
  });
  it('names what is wrong', () => {
    const p = schemeProblems([item('CAT 1', 'CA', 30, 30, 40), item('cat  1', 'CA', 20)]);
    expect(p).toContain('CAT 1: the pass mark cannot be more than 30');
    expect(p).toContain('cat  1 is listed twice');
    expect(p).toContain('Add at least one examination (SE) item');
    expect(p).toContain('The weights must add up to 100 (now 50)');
  });
  it('flags scores below the pass mark only', () => {
    expect(belowPass(11, 12)).toBe(true);
    expect(belowPass(12, 12)).toBe(false);
    expect(belowPass(null, 12)).toBe(false);
    expect(belowPass(5, null)).toBe(false);
  });
  it('numbers the next item', () => {
    expect(nextName([{ name: 'CAT 1' }, { name: 'cat 2' }], 'CAT')).toBe('CAT 3');
    expect(nextName([], 'Assignment')).toBe('Assignment 1');
  });
});

describe('module plan', () => {
  it('needs names, unique components and a minimum pass within the out-of', async () => {
    const { planProblems } = await import('./assessmentScheme');
    expect(planProblems([{ name: 'CAT 1', weight: 20, maxScore: 30, passMark: 12 }, { name: 'Final', weight: 60, maxScore: 100 }])).toEqual([]);
    const p = planProblems([{ name: '', weight: 10, maxScore: 30 }, { name: 'CAT 1', weight: 10, maxScore: 30, passMark: 31 }, { name: 'cat 1', weight: 0, maxScore: 30 }]);
    expect(p).toContain('Name every component, e.g. Theory test 1');
    expect(p).toContain('CAT 1: the minimum pass cannot be more than 30');
    expect(p).toContain('cat 1 is listed twice');
    expect(p).toContain('cat 1: give it a weight');
  });
});

describe('HTI guideline helpers', () => {
  it('codes papers as T1, P1 within CA and SE', async () => {
    const { paperCodes } = await import('./assessmentScheme');
    expect(paperCodes([{ category: 'CA', kind: 'THEORY' }, { category: 'CA', kind: 'THEORY' }, { category: 'CA', kind: 'PRACTICAL' }, { category: 'SE', kind: 'THEORY' }, { category: 'CA', kind: null }]))
      .toEqual(['T1', 'T2', 'P1', 'T1', null]);
  });
  it('splits weights into theory and practical', async () => {
    const { split } = await import('./assessmentScheme');
    expect(split([{ category: 'CA', kind: 'THEORY', weight: 10 }, { category: 'CA', kind: 'ASSIGNMENT', weight: 10 }, { category: 'CA', kind: 'CLINICAL', weight: 20 }], 'CA'))
      .toEqual({ theory: 20, practical: 20 });
  });
  it('wants coursework done two weeks before the semester examination', async () => {
    const { twoWeekProblem } = await import('./assessmentScheme');
    const almanac = [{ id: 1, kind: 'MARKS_ENTRY', startDate: '2027-01-04', endDate: '2027-01-29' }, { id: 2, kind: 'EXAMINATIONS', startDate: '2027-02-08', endDate: '2027-02-19' },
      { id: 3, kind: 'MARKS_ENTRY', startDate: '2027-01-04', endDate: '2027-01-22' }];
    expect(twoWeekProblem([{ category: 'CA', calendarEventId: 1, name: 'CAT 2' }], almanac)).toContain('CAT 2: coursework should be complete two weeks before');
    expect(twoWeekProblem([{ category: 'CA', calendarEventId: 3, name: 'CAT 2' }], almanac)).toBeNull();
    expect(twoWeekProblem([{ category: 'CA', calendarEventId: null, name: 'CAT 2' }], almanac)).toBeNull();
  });
});

describe('guessKind', () => {
  it('reads the type from the name', async () => {
    const { guessKind } = await import('./assessmentScheme');
    expect(guessKind('CAT 1')).toBe('THEORY');
    expect(guessKind('Semester examination')).toBe('THEORY');
    expect(guessKind('Practical examination')).toBe('PRACTICAL');
    expect(guessKind('OSCE')).toBe('CLINICAL');
    expect(guessKind('Assignment 2')).toBe('ASSIGNMENT');
    expect(guessKind('Coursework')).toBeNull();
  });
});

describe('weights as a share of CA and SE (b211)', () => {
  it('turns percentages of the category into shares of the total that add up exactly', async () => {
    const { toTotalWeights, withinOf, contribution } = await import('./assessmentScheme');
    expect(toTotalWeights([{ category: 'CA', weight: 33.33 }, { category: 'CA', weight: 33.33 }, { category: 'CA', weight: 33.34 }, { category: 'SE', weight: 100 }], 40, 60))
      .toEqual([13.33, 13.33, 13.34, 60]);
    expect(toTotalWeights([{ category: 'CA', weight: 30 }, { category: 'CA', weight: 70 }], 40, 60)).toEqual([12, 28]);
    expect(withinOf(12, 40)).toBe(30);
    expect(contribution(75, 30, 40)).toBe(9);
  });
});
