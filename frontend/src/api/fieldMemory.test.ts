import { describe, expect, it } from 'vitest';
import { codeFrom, initialsOf, privateValue } from './fieldMemory';

describe('text box predictions', () => {
  it('makes a code from a name', () => {
    expect(codeFrom('Birth certificate')).toBe('BIRTH_CERTIFICATE');
    expect(codeFrom('Certificate of Secondary Education')).toBe('CERT_SECO_EDUC');
    expect(codeFrom('Letter of recommendation from the head of school')).toMatch(/^[A-Z0-9_]{2,20}$/);
  });
  it('makes a short name from initials', () => {
    expect(initialsOf('Msingi Demo Technical College')).toBe('MDTC');
    expect(initialsOf('Institute of Accountancy Arusha')).toBe('IAA');
  });
  it('never remembers e-mails, links, phones or ID numbers', () => {
    expect(privateValue('admissions@college.ac.tz')).toBe(true);
    expect(privateValue('https://example.com')).toBe(true);
    expect(privateValue('+255 700 123 456')).toBe(true);
    expect(privateValue('20000101-00000-00000-00')).toBe(true);
    expect(privateValue('Main Hall')).toBe(false);
    expect(privateValue('Room 12')).toBe(false);
  });
});

describe('the usual wording (b391)', () => {
  it('is offered by the kind of box', async () => {
    const { phrasesFor } = await import('../components/textPhrases');
    expect(phrasesFor('What was corrected')).toContain('Form Four index number corrected to the NECTA certificate');
    expect(phrasesFor('Reason (recorded in the audit trail)')).toContain('Entered by mistake');
    expect(phrasesFor('Why it is cancelled')).toContain('Duplicate record');
    expect(phrasesFor('Venue')).toEqual([]);
  });
});
