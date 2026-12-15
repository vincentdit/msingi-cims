/**
 * b391: the usual wording for the text boxes that come back again and again (what was corrected, why something is cancelled, a decision,
 * a note), offered by text prediction under what the staff member typed before. Matched on the box's label.
 */
export const PHRASES: { label: RegExp; phrases: string[] }[] = [
  {
    label: /correct/i,
    phrases: [
      'Form Four index number corrected to the NECTA certificate',
      'Name spelled as on the NECTA certificate',
      'Date of birth corrected to the birth certificate',
      'Form Six results added',
      'NTA award details corrected to the NACTVET certificate',
      'Gender corrected',
      'Programme changed to one the applicant qualifies for',
      'Contacts updated (phone and email)',
    ],
  },
  {
    label: /cancel|withdraw|delet|replac|reprint|why (it|is|the)/i,
    phrases: [
      'Entered by mistake',
      'Duplicate record',
      'Requested by the student in writing',
      'Replaced by a corrected one',
      'Approved by the Deputy Principal (Academic)',
      'Approved by the Principal',
      'Original lost or damaged',
    ],
  },
  {
    label: /reason/i,
    phrases: [
      'Requested by the student in writing',
      'Approved by the Deputy Principal (Academic)',
      'Approved by the Principal',
      'Entered by mistake',
      'Duplicate record',
      'Documents verified at the registry',
      'As decided by the Academic Board',
    ],
  },
  {
    label: /decision|outcome/i,
    phrases: [
      'Approved',
      'Approved as requested',
      'Not approved: the requirements are not met',
      'Returned for the missing documents',
      'Referred to the Academic Board',
    ],
  },
  {
    label: /note|remark|comment/i,
    phrases: [
      'Called the applicant; confirmed by phone',
      'Documents seen and verified',
      'Original documents to be brought at registration',
      'Follow up next week',
      'As agreed with the Head of Department',
    ],
  },
];

/** The usual wording for a box, by its label (each phrase once). */
export function phrasesFor(label: string): string[] {
  const out: string[] = [];
  PHRASES.filter((p) => p.label.test(label)).forEach((p) => p.phrases.forEach((t) => { if (!out.includes(t)) out.push(t); }));
  return out;
}
