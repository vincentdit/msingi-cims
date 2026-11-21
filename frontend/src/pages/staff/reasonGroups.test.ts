import { describe, expect, it } from 'vitest';
import { reasonGroups } from './ExternalSelectionsPage';

describe('eligibility reasons grouped (b129)', () => {
  it('names each kind of reason', () => {
    expect(reasonGroups('Not at your entry level: with your Diploma … · Form Four found at NECTA as S0101/0085 (2014), not S0101/0085 (2015): corrected'))
      .toEqual(['Wrong level for the programme', 'Corrected by CIMS']);
    expect(reasonGroups('NECTA has no teacher results for E0545/0083 (2018) under GATCE, GATSCEE, DSEE or DTE, nor in 2017 or 2019: correct …'))
      .toEqual(['Teacher certificate not at NECTA']);
    expect(reasonGroups('NECTA has no Form Four results for S0101/0000 (2024), nor in 2023 or 2025: correct the index number or year'))
      .toEqual(['Form Four not at NECTA']);
    expect(reasonGroups(null)).toEqual([]);
  });
});
