/**
 * b311: HESLB student loans for diploma programmes, from HESLB's "Guidelines and Criteria for Issuance of Loans to Diploma Students
 * for Academic Year 2026/2027" (www.heslb.go.tz). One place to update when HESLB publishes the next year's guidelines.
 * Loans are decided by HESLB, not by the college: the pages say so.
 */
export const HESLB = {
  year: '2026/2027',
  site: 'https://www.heslb.go.tz',
  callCentre: '0736 66 55 33',
  whatsapp: '0739 66 55 33',
  applicationFee: 20000,
};

type Lang = 'en' | 'sw';

/** What a loan can cover in a year (maximum amounts). */
export const LOAN_ITEMS: Record<Lang, [string, string][]> = {
  en: [
    ['Tuition fee', 'up to TZS 1,200,000 a year, paid to the college'],
    ['Meals and accommodation', 'TZS 7,500 a day on campus'],
    ['Books and stationery', 'up to TZS 200,000 a year'],
    ['Special faculty requirements', 'up to TZS 300,000 a year'],
    ['Field practical training', 'TZS 7,500 a day for up to 56 days'],
    ['Project expenses', 'up to TZS 100,000 a year, where the programme has a project'],
  ],
  sw: [
    ['Ada ya masomo', 'hadi TZS 1,200,000 kwa mwaka, hulipwa chuoni'],
    ['Chakula na malazi', 'TZS 7,500 kwa siku ukiwa chuoni'],
    ['Vitabu na viandikwa', 'hadi TZS 200,000 kwa mwaka'],
    ['Mahitaji maalum ya kitivo', 'hadi TZS 300,000 kwa mwaka'],
    ['Mafunzo kwa vitendo', 'TZS 7,500 kwa siku hadi siku 56'],
    ['Gharama za mradi', 'hadi TZS 100,000 kwa mwaka, kwa programu zenye mradi'],
  ],
};

/** Who can apply (HESLB's general criteria, shortened). */
export const LOAN_WHO: Record<Lang, string[]> = {
  en: [
    'Tanzanian, not older than 35 when applying',
    'Completed Form Four, Form Six, a certificate or equivalent between 2022 and 2026',
    'Admitted to an accredited college; not employed and not sponsored by anyone else',
    'National ID number (NIN) if 18 or older, a bank account in your own name and a guarantor with a NIN',
  ],
  sw: [
    'Mtanzania, mwenye umri usiozidi miaka 35 wakati wa kuomba',
    'Umehitimu kidato cha nne, cha sita, astashahada au sawa na hizo kati ya 2022 na 2026',
    'Umedahiliwa chuo kilichosajiliwa; huna ajira na hufadhiliwi na mtu mwingine',
    'Namba ya NIDA (NIN) kama una miaka 18 au zaidi, akaunti ya benki kwa jina lako na mdhamini mwenye NIN',
  ],
};

export const LOAN_TEXT: Record<Lang, Record<string, string>> = {
  en: {
    badge: 'HESLB loan',
    title: 'Study now, pay later: HESLB student loan',
    cluster1: 'Cluster one: first priority for loans',
    cluster2: 'Cluster two: on HESLB\'s loan list',
    covers: 'A loan can cover',
    who: 'Who can apply',
    how: 'Apply online to HESLB (OLAMS) at www.heslb.go.tz when its window opens: the September window ran from 19 June to 31 August 2026 and the March intake window is announced by HESLB. HESLB\'s application fee is TZS 20,000.',
    note: 'HESLB decides who gets a loan and how much, not the college. Amounts are HESLB\'s maximums for 2026/2027.',
    guidelines: 'HESLB website',
    more: 'More about the loan',
    less: 'Less',
    homeChip: 'HESLB loans for {{n}} programme(s)',
    filter: 'With HESLB loan',
  },
  sw: {
    badge: 'Mkopo wa HESLB',
    title: 'Soma sasa, lipa baadaye: mkopo wa HESLB',
    cluster1: 'Kundi la kwanza: kipaumbele cha kwanza cha mikopo',
    cluster2: 'Kundi la pili: imo kwenye orodha ya mikopo ya HESLB',
    covers: 'Mkopo unaweza kugharamia',
    who: 'Nani anaweza kuomba',
    how: 'Omba mtandaoni HESLB (OLAMS) kupitia www.heslb.go.tz dirisha likifunguliwa: dirisha la Septemba lilikuwa 19 Juni hadi 31 Agosti 2026 na la udahili wa Machi hutangazwa na HESLB. Ada ya maombi ya HESLB ni TZS 20,000.',
    note: 'HESLB ndiyo huamua nani apate mkopo na kiasi gani, si chuo. Viwango ni vya juu kabisa vya HESLB kwa 2026/2027.',
    guidelines: 'Tovuti ya HESLB',
    more: 'Zaidi kuhusu mkopo',
    less: 'Punguza',
    homeChip: 'Mikopo ya HESLB kwa programu {{n}}',
    filter: 'Zenye mkopo wa HESLB',
  },
};

export function loanText(lang: string) {
  return LOAN_TEXT[lang === 'sw' ? 'sw' : 'en'];
}

/** HESLB's cluster one programmes (section 6.1), as words to look for in a programme's name. */
const CLUSTER_ONE = ['clinical dentistry', 'radiograph', 'radiotherapy', 'occupational therapy', 'physiotherapy', 'optometry', 'dental laboratory',
  'orthotic', 'prosthetic', 'health record', 'biomedical', 'environmental health', 'medical laboratory', 'primary education',
  'aircraft', 'shipbuilding', 'railway', 'logistics', 'supply chain', 'marine', 'nautical', 'naval architecture', 'renewable energy', 'pipeline',
  'oil and gas', 'environmental engineering', 'lapidary', 'jewellery', 'mineral', 'geology', 'petroleum', 'mine surveying', 'metallurgy',
  'mining', 'leather', 'food technology', 'human nutrition', 'sugar', 'veterinary laboratory', 'horticulture', 'irrigation', 'agro mechani'];

/** Fields of cluster two (section 6.2): energy, mining and earth science, ICT, agriculture and livestock not in cluster one. */
const CLUSTER_TWO = ['agricultur', 'crop', 'animal health', 'animal production', 'livestock', 'aquaculture', 'aquatic', 'beekeeping', 'fish',
  'forest', 'seed', 'food and beverage', 'food production', 'food science', 'land use', 'natural resource', 'information and communication',
  'information technology', 'computer', 'computing', 'cyber', 'multimedia', 'telecommunication', 'electronics', 'instrumentation',
  'electrical', 'energy', 'water supply', 'hydro', 'survey', 'land management', 'urban and regional', 'biotechnology', 'clinical nutrition',
  'mental health'];

/**
 * A suggestion for the college (never applied by itself): the cluster a programme's name points to. HESLB's loans are for diploma
 * students, so a certificate-only programme gets no suggestion.
 */
export function suggestCluster(name: string, awardName?: string, awardLevel?: number, durationSemesters?: number): 1 | 2 | null {
  const n = name.toLowerCase();
  const diploma = /diploma/i.test(`${name} ${awardName ?? ''}`) || (awardLevel ?? 0) >= 6 || (durationSemesters ?? 0) >= 6;
  if (!diploma) return null;
  if (CLUSTER_ONE.some((w) => n.includes(w))) return 1;
  if (CLUSTER_TWO.some((w) => n.includes(w))) return 2;
  return null;
}
