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
    expect(p).toContain('Name every component, e.g. CAT 1');
    expect(p).toContain('CAT 1: the minimum pass cannot be more than 30');
    expect(p).toContain('cat 1 is listed twice');
    expect(p).toContain('cat 1: give it a weight');
  });
});
