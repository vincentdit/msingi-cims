import { codeFrom } from '../../api/fieldMemory';

/**
 * b370/b373: documents colleges usually ask applicants for, with their code, guidance and size: picking one by its name fills the rest.
 * The most specific comes first: Form Six (ACSEE) before Form Four (CSEE), whose letters it contains.
 */
export const KNOWN_DOCUMENTS: { match: RegExp; code: string; description: string; maxKb: number }[] = [
  { match: /acsee|form\s*(six|6)|a[\s-]?level|advanced certificate/i, code: 'ACSEE_CERT', description: 'Upload the Form Six (ACSEE) certificate, or the result slip if the certificate is not out yet.', maxKb: 1024 },
  { match: /(^|[^a-z])csee|form\s*(four|4)|o[\s-]?level|certificate of secondary/i, code: 'CSEE_CERT', description: 'Upload the Form Four (CSEE) certificate, or the result slip if the certificate is not out yet.', maxKb: 1024 },
  { match: /birth/i, code: 'BIRTH_CERT', description: 'Upload a clear scan or photo of the original birth certificate, showing all four corners.', maxKb: 1024 },
  { match: /\bnta\b|\bnva\b|transcript|diploma|technician certificate/i, code: 'AWARD_CERT', description: 'Upload the certificate and the transcript together, as one PDF.', maxKb: 2048 },
  { match: /photo/i, code: 'PHOTO', description: 'A recent colour photo with a plain white or light-blue background, face straight to the camera.', maxKb: 500 },
  { match: /nida|national id/i, code: 'NIDA', description: 'Upload both sides of the National ID card on one page, or the NIDA number slip.', maxKb: 1024 },
  { match: /medical/i, code: 'MEDICAL_FORM', description: 'The form must be filled in, signed and stamped by a registered medical officer.', maxKb: 2048 },
  { match: /sponsor/i, code: 'SPONSOR_LETTER', description: 'A signed letter from the sponsor, on its letterhead, confirming the fees it will pay.', maxKb: 1024 },
  { match: /recommend/i, code: 'RECOMMENDATION', description: 'A signed letter of recommendation from your school, employer or local leader.', maxKb: 1024 },
];

const AUTO = new Set(KNOWN_DOCUMENTS.map((d) => d.description));

/** A code not used by the window's other documents: CSEE_CERT, else CSEE_CERT_2 ... */
export function freeCode(code: string, taken: string[]): string {
  const used = new Set(taken.map((c) => c.toUpperCase()));
  if (!code || !used.has(code.toUpperCase())) return code;
  for (let n = 2; n < 50; n++) if (!used.has(`${code}_${n}`.toUpperCase())) return `${code}_${n}`;
  return code;
}

/**
 * The rest of the document filled in from its name: the code (until someone types their own; one the window does not use yet), and
 * the guidance and size, unless the guidance was typed by hand (guidance CIMS filled in follows the name as it changes).
 */
export function fromName<T extends { name: string; code: string; description: string; maxKb: number }>(f: T, name: string, codeTouched: boolean, taken: string[] = []): T {
  const known = KNOWN_DOCUMENTS.find((d) => d.match.test(name));
  const auto = !f.description.trim() || AUTO.has(f.description.trim());
  return {
    ...f, name,
    code: codeTouched ? f.code : freeCode(known?.code ?? codeFrom(name), taken),
    description: auto ? (known?.description ?? '') : f.description,
    maxKb: auto && known ? known.maxKb : f.maxKb,
  };
}
