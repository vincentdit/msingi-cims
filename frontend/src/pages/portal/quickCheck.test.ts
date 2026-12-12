import { describe, expect, it } from 'vitest';
import type { EntryRules } from '../../api/types';
import { quickVerdict, whatsappNumber } from './quickCheck';

const nta4: EntryRules = { summary: '', pathways: [
  { label: 'Form Four', conditions: [{ type: 'CSEE_MIN_PASSES', count: 4, minGrade: 'D' }] },
  { label: 'NVA III', conditions: [{ type: 'PRIOR_AWARD', family: 'NVA', minLevel: 3 }, { type: 'CSEE_MIN_PASSES', count: 1, minGrade: 'D' }] },
] };
const nta5: EntryRules = { summary: '', pathways: [
  { label: 'Form Six', conditions: [{ type: 'ACSEE_MIN_PRINCIPAL_PASSES', count: 1 }] },
  { label: 'NTA 4', conditions: [{ type: 'PRIOR_AWARD', family: 'NTA', minLevel: 4 }] },
] };
const science: EntryRules = { summary: '', pathways: [
  { label: 'Form Four', conditions: [{ type: 'CSEE_MIN_PASSES', count: 4 }, { type: 'CSEE_SUBJECT', subjects: ['BIO', 'CHEM'], count: 2, minGrade: 'D' }] },
] };

describe('quickVerdict', () => {
  it('says yes when the passes are enough', () => {
    expect(quickVerdict(nta4, { highest: 'CSEE', passes: 4 })).toBe('YES');
    expect(quickVerdict(nta4, { highest: 'CSEE', passes: 3 })).toBe('NO');
  });
  it('lets an NVA III holder in with fewer passes', () => {
    expect(quickVerdict(nta4, { highest: 'NVA3', passes: 2 })).toBe('YES');
  });
  it('treats A-level conditions and subjects as maybe', () => {
    expect(quickVerdict(nta5, { highest: 'ACSEE', passes: 6 })).toBe('MAYBE');
    expect(quickVerdict(nta5, { highest: 'CSEE', passes: 7 })).toBe('NO');
    expect(quickVerdict(nta5, { highest: 'NTA4', passes: 4 })).toBe('YES');
    expect(quickVerdict(science, { highest: 'CSEE', passes: 5 })).toBe('MAYBE');
  });
  it('is maybe when the programme has no rules', () => {
    expect(quickVerdict(undefined, { highest: 'CSEE', passes: 0 })).toBe('MAYBE');
  });
});

describe('whatsappNumber', () => {
  it('turns a local number into the international form', () => {
    expect(whatsappNumber('0754 123 456')).toBe('255754123456');
    expect(whatsappNumber('+255 754 123 456')).toBe('255754123456');
    expect(whatsappNumber('754123456')).toBe('255754123456');
    expect(whatsappNumber('12')).toBeNull();
    expect(whatsappNumber(undefined)).toBeNull();
  });
});
