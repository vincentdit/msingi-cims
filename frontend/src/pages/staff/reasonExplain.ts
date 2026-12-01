import type { Qualification } from '../../api/types';

/**
 * A reason from an eligibility check, explained for the Admissions Office (b140): what CIMS found, why it matters and what to do.
 * The reasons themselves stay as the check writes them (the groups, the Fix button and the to-fix workbook read them); this only
 * explains them on screen.
 */
export interface Explained { title: string; body: string; todo: string[] }

const TEACHER: Record<string, string> = {
  GATCE: 'Grade IIIA teacher certificate (GATCE)', GATSCEE: 'Grade A special course (GATSCEE)',
  DSEE: 'Diploma in secondary education (DSEE)', DTE: 'Diploma in teacher education (DTE)',
};

/** What a qualification would open once confirmed (the entry-level rule), or null when it would not raise the level. */
function opens(q: Qualification): string | null {
  switch (q.type) {
    case 'GATCE': case 'GATSCEE': return 'counts as NTA Level 4, so the applicant could apply for NTA Level 5 programmes';
    case 'DSEE': case 'DTE': return 'counts as NTA Level 6, so the applicant could apply for NTA Level 7 programmes';
    case 'NTA': return q.awardLevel ? `is NTA Level ${q.awardLevel}, so the applicant could apply for ${q.awardLevel >= 8 ? 'any level' : `NTA Level ${q.awardLevel + 1} programmes`}` : null;
    case 'ACSEE': return 'is Form Six, so the applicant could apply for NTA Level 5 or 7 programmes that admit Form Six leavers';
    default: return null;
  }
}

const NAMES: Record<string, string> = { CSEE: 'Form Four', ACSEE: 'Form Six', NTA: 'NTA award', ...TEACHER };
const name = (q: Qualification) => `${NAMES[q.type] ?? q.type} ${q.indexNumber}${q.examYear ? ` (${q.examYear})` : ''}`;

const EXACT = 'CIMS asked NECTA for exactly this examination, index number and year, and NECTA has no candidate under them. CIMS does not try other years, numbers or examinations.';

export function explainReason(reason: string, qualifications: Qualification[] = []): Explained {
  const t = reason.trim();
  let m = /^NECTA has no Form Four results for (\S+) \((\d{4})\)/.exec(t);
  if (m) {
    return {
      title: `NECTA has no Form Four results for ${m[1]} (${m[2]})`,
      body: `${EXACT} Without Form Four results CIMS cannot check the entry requirements.`,
      todo: [
        "Compare the index number and the year with the applicant's Form Four certificate.",
        'If either is wrong: under Results from NECTA choose Form Four, enter the right number and year, and press Read from NECTA. The applicant is checked again at once.',
        'If both are right: ask the applicant to confirm with NECTA; CIMS checks again when you press Check again.',
      ],
    };
  }
  m = /^NECTA has no .*\((GATCE|GATSCEE|DSEE|DTE)\) results for (\S+) \((\d{4})\)/.exec(t);
  if (m) {
    return {
      title: `NECTA has no ${TEACHER[m[1]]} results for ${m[2]} (${m[3]})`,
      body: `The applicant typed in this teacher qualification. ${EXACT} Until it is confirmed it does not count towards the entry level.`,
      todo: [
        'Compare the examination, the index number and the year with the original certificate. Teacher numbers start with the college’s E number (E0545/0045).',
        'If one is wrong: under Results from NECTA choose the right examination, enter the right number and year, and press Read from NECTA.',
        'If all three are right (older certificates are sometimes missing from NECTA’s online results): see the original certificate, then press Accept beside the qualification. CIMS checks again at once.',
        'If you cannot confirm it: take it off with the bin; the applicant is then judged on the other qualifications.',
      ],
    };
  }
  m = /^(.*?) (\S+) (?:\((\d{4})\) )?at NECTA is (.*), not the applicant$/.exec(t);
  if (m) {
    return {
      title: `${m[1]} ${m[2]} belongs to ${m[4]} at NECTA`,
      body: 'NECTA has results under this number, but for someone with other names than the applicant. CIMS does not take results that carry another person’s names.',
      todo: [
        'Usually the number was mistyped and belongs to someone else: correct it from the certificate and press Read from NECTA.',
        'If it is the same person and the names were misspelt in CIMS: correct the applicant’s names, then press Check again.',
      ],
    };
  }
  if (/could not be reached/.test(t)) {
    return { title: t.replace(/: check again later$/, ''), body: 'NECTA or NACTVET did not answer. Nothing is wrong with the applicant’s details.',
      todo: ['Press Check again later.'] };
  }
  m = /^NACTVET has no NTA award (\S+)(?: for (\d{4}))?/.exec(t);
  if (m) {
    return {
      title: `NACTVET has no NTA award ${m[1]}${m[2] ? ` for ${m[2]}` : ''}`,
      body: 'CIMS asked NACTVET for this registration number and year, and NACTVET has no award under them.',
      todo: [
        'Compare the registration number and the year of the award with the transcript or certificate.',
        'If either is wrong: enter the right ones under NTA award from NACTVET and press Look up at NACTVET.',
        'If both are right: see the original transcript, then press Accept beside the award.',
      ],
    };
  }
  m = /^Not at your entry level: with your (.+) you can apply for (.+) programmes$/.exec(t);
  if (m) {
    const waiting = qualifications.filter((q) => !q.verified && q.checkStatus !== 'REJECTED').map((q) => [q, opens(q)] as const).filter(([, o]) => o);
    return {
      title: 'Not at the entry level of this programme',
      body: `CIMS works out the level an applicant may apply at from the qualifications confirmed so far (by NECTA, NACTVET or the certificate). `
        + `With the ${m[1]}, this applicant can apply for ${m[2]} programmes only, and this programme is at another level.`
        + (waiting.length ? ` Not counted yet, because not confirmed: ${waiting.map(([q, o]) => `${name(q)}, which ${o}`).join('; ')}.` : ''),
      todo: waiting.length
        ? ['Confirm the qualification(s) above (see the other message): once confirmed, CIMS counts them and the level changes.']
        : [
          'If the applicant has a higher qualification (Form Six, a teacher certificate or an NTA award), add it under Results from NECTA or NTA award from NACTVET.',
          'Otherwise the applicant cannot join this programme: check with the body that selected them.',
        ],
    };
  }
  m = /^(.*) has no year/.exec(t);
  if (m) return { title: `${m[1]} has no year`, body: 'NECTA and NACTVET find results only with the year.', todo: ['Enter it again with its year and read it from NECTA or NACTVET.'] };
  if (t.startsWith('No Form Four index number')) {
    return { title: 'No Form Four index number', body: 'CIMS needs the Form Four results to check the entry requirements.',
      todo: ['Under Results from NECTA choose Form Four, enter the index number and year from the certificate, and press Read from NECTA.'] };
  }
  return {
    title: t,
    body: 'The confirmed results do not meet this entry requirement of the programme (see Entry requirements of the programme below).',
    todo: ['If the applicant has results CIMS does not have yet, add them; otherwise the applicant cannot join this programme.'],
  };
}
