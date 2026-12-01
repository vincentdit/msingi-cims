import { describe, expect, it } from 'vitest';
import type { Qualification } from '../../api/types';
import { explainReason } from './reasonExplain';

const gatce = { id: 1, type: 'GATCE', indexNumber: 'E0544/0349', examYear: 2004, source: 'MANUAL', verified: false, subjects: [], checkStatus: 'PENDING' } as unknown as Qualification;

describe('explainReason', () => {
  it('explains a teacher certificate NECTA does not have, with Accept against the certificate', () => {
    const e = explainReason('NECTA has no Grade IIIA teacher certificate (GATCE) results for E0544/0349 (2004): correct the examination, index number or year with Results from NECTA');
    expect(e.title).toBe('NECTA has no Grade IIIA teacher certificate (GATCE) results for E0544/0349 (2004)');
    expect(e.body).toContain('does not try other years');
    expect(e.todo.join(' ')).toContain('press Accept');
  });

  it('names the unconfirmed qualification that would change the entry level', () => {
    const e = explainReason('Not at your entry level: with your Form Four (CSEE) results you can apply for NVA Levels 1–3 and NTA Level 4 programmes', [gatce]);
    expect(e.title).toBe('Not at the entry level of this programme');
    expect(e.body).toContain('With the Form Four (CSEE) results, this applicant can apply for NVA Levels 1–3 and NTA Level 4 programmes only');
    expect(e.body).toContain('Grade IIIA teacher certificate (GATCE) E0544/0349 (2004), which counts as NTA Level 4, so the applicant could apply for NTA Level 5 programmes');
  });

  it('without anything waiting, says to add a higher qualification or check with the selecting body', () => {
    const e = explainReason('Not at your entry level: with your Form Four (CSEE) results you can apply for NVA Levels 1–3 and NTA Level 4 programmes');
    expect(e.body).not.toContain('Not counted yet');
    expect(e.todo[1]).toContain('the body that selected them');
  });

  it('explains a Form Four NECTA does not have and other names', () => {
    expect(explainReason('NECTA has no Form Four results for S0101/0085 (2015): correct the index number or year').title)
      .toBe('NECTA has no Form Four results for S0101/0085 (2015)');
    expect(explainReason('Grade IIIA teacher certificate (GATCE) E0545/0083 (2018) at NECTA is JUMA ALI, not the applicant').title)
      .toBe('Grade IIIA teacher certificate (GATCE) E0545/0083 belongs to JUMA ALI at NECTA');
  });

  it('keeps an entry requirement as its own title', () => {
    expect(explainReason('Needs four passes').title).toBe('Needs four passes');
  });
});
