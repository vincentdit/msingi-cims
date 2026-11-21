import { describe, expect, it } from 'vitest';
import { reasonGroups } from './ExternalSelectionsPage';

describe('eligibility reasons grouped (b129)', () => {
  it('names each kind of reason', () => {
    expect(reasonGroups('Not at your entry level: with your Diploma … · NECTA has no Form Four results for S0101/0085 (2015): correct the index number or year'))
      .toEqual(['Wrong level for the programme', 'Form Four not at NECTA']);
    expect(reasonGroups('NECTA has no Grade IIIA (GATCE) results for E0545/0083 (2018): correct the examination, index number or year with Results from NECTA'))
      .toEqual(['Teacher certificate not at NECTA']);
    expect(reasonGroups(null)).toEqual([]);
  });
});
