// Part of the StandardsRegisters pages (split from StandardsRegisters.tsx in b419, review R-10).
import { Stack } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../../api/client';
import type { AcademicYear } from '../../../api/types';
import { ACADEMIC, RegisterSpec, d, label, s, staff } from './shared';
import { MeasuredTiles, Register } from './GovernanceTab';

const FINANCE = ['INSTITUTION_ADMIN', 'BURSAR', 'ACCOUNTANT'];

// ------------------------------------------------------------------ b139: the last items measured

const money = (v: unknown) => (v == null || v === '' ? '' : `TZS ${Number(v).toLocaleString('en-GB', { maximumFractionDigits: 2 })}`);

const PROJECT_KIND: [string, string][] = [['APPLIED_RESEARCH', 'Applied research'], ['INNOVATION', 'Innovation'], ['CONSULTANCY', 'Consultancy'],
  ['COMMUNITY_SERVICE', 'Community service']];

const PROJECT_STATUS: [string, string][] = [['ONGOING', 'Ongoing'], ['PLANNED', 'Planned'], ['COMPLETED', 'Completed'], ['DROPPED', 'Dropped']];

const SECTOR: [string, string][] = [['INDUSTRY', 'Industry'], ['COMMUNITY', 'Community'], ['GOVERNMENT', 'Government'], ['ACADEMIA', 'Universities and colleges'],
  ['NGO', 'NGO'], ['OTHER', 'Other']];

const LINK_KIND: [string, string][] = [['MOU', 'MoU'], ['COLLABORATION', 'Collaboration'], ['ADVISORY', 'Advisory'], ['SPONSORSHIP', 'Sponsorship'],
  ['EXCHANGE', 'Exchange'], ['OTHER', 'Other']];

const INCOME_SOURCE: [string, string][] = [['CONSULTANCY', 'Consultancy'], ['PRODUCTION_UNIT', 'Production unit'], ['SHORT_COURSES', 'Short courses'],
  ['GRANT', 'Grant'], ['DONATION', 'Donation'], ['RENTAL', 'Rental'], ['GOVERNMENT', 'Government'], ['OTHER', 'Other']];

const PROJECTS: RegisterSpec = {
  name: 'research-projects', title: 'Research, innovation, consultancy and community service', add: 'Add project', roles: ACADEMIC, file: 'report',
  attach: 'Attach the report or proposal', empty: 'No projects recorded yet.',
  hint: 'Applied research and innovation by staff and trainees, consultancies and community service, with what came of them.',
  fields: [
    { key: 'title', label: 'Title', type: 'text', required: true, width: 12 },
    { key: 'kind', label: 'Kind', type: 'select', options: PROJECT_KIND },
    { key: 'status', label: 'Status', type: 'select', options: PROJECT_STATUS },
    { key: 'lead', label: 'Led by', type: 'text' },
    { key: 'partners', label: 'Partners', type: 'text' },
    { key: 'startedOn', label: 'Started on', type: 'date', required: true },
    { key: 'endsOn', label: 'Ends on', type: 'date' },
    { key: 'fundingSource', label: 'Funded by', type: 'text' },
    { key: 'budget', label: 'Budget (TZS)', type: 'number' },
    { key: 'outputs', label: 'Outputs (products, publications, patents, people served)', type: 'long', width: 12 },
  ],
  columns: [
    { label: 'Project', show: (r) => `${s(r.title)} · ${label(PROJECT_KIND, r.kind)}` },
    { label: 'Led by', show: (r) => [s(r.lead), s(r.partners)].filter(Boolean).join(' with ') },
    { label: 'Period', show: (r) => `${d(r.startedOn)}${r.endsOn ? ` to ${d(r.endsOn)}` : ''} · ${label(PROJECT_STATUS, r.status)}` },
    { label: 'Budget', show: (r) => money(r.budget) },
  ],
};

const LINKS: RegisterSpec = {
  name: 'industry-links', title: 'Links with industry and the community', add: 'Add link', roles: ACADEMIC, file: 'agreement', attach: 'Attach the agreement',
  empty: 'No links recorded yet.',
  hint: 'Agreements and working links beyond the placement organisations: industry, the community, government, other colleges.',
  fields: [
    { key: 'partner', label: 'Partner', type: 'text', required: true, width: 12 },
    { key: 'sector', label: 'Sector', type: 'select', options: SECTOR },
    { key: 'kind', label: 'Kind', type: 'select', options: LINK_KIND },
    { key: 'signedOn', label: 'Signed on', type: 'date', required: true },
    { key: 'endsOn', label: 'Ends on', type: 'date' },
    { key: 'contact', label: 'Contact person', type: 'text' },
    { key: 'active', label: 'In force', type: 'bool' },
    { key: 'purpose', label: 'Purpose', type: 'long', width: 12 },
  ],
  columns: [
    { label: 'Partner', show: (r) => `${s(r.partner)} · ${label(SECTOR, r.sector)}` },
    { label: 'Kind', show: (r) => label(LINK_KIND, r.kind) },
    { label: 'Period', show: (r) => `${d(r.signedOn)}${r.endsOn ? ` to ${d(r.endsOn)}` : ''}` },
  ],
};

const INCOME: RegisterSpec = {
  name: 'other-income', title: "Income beyond trainees' fees", add: 'Add income', roles: FINANCE, file: 'receipt', attach: 'Attach the receipt or record',
  empty: 'No other income recorded yet.',
  hint: 'Consultancies, production units, short courses, grants, donations and rentals: what the college earns besides fees.',
  fields: [
    { key: 'receivedOn', label: 'Received on', type: 'date', required: true },
    { key: 'source', label: 'Source', type: 'select', options: INCOME_SOURCE },
    { key: 'description', label: 'Description', type: 'text', required: true, width: 12 },
    { key: 'amount', label: 'Amount (TZS)', type: 'number', required: true },
    { key: 'reference', label: 'Reference', type: 'text' },
  ],
  columns: [
    { label: 'Income', show: (r) => `${s(r.description)} · ${label(INCOME_SOURCE, r.source)}` },
    { label: 'Received on', show: (r) => d(r.receivedOn) },
    { label: 'Amount', show: (r) => money(r.amount) },
    { label: 'Reference', show: (r) => s(r.reference) },
  ],
};

const QA_FEE = (years: [string, string][]): RegisterSpec => ({
  name: 'qa-fee-payments', title: 'NACTVET quality assurance fee paid', add: 'Add payment', roles: FINANCE, file: 'receipt', attach: "Attach NACTVET's receipt",
  empty: 'No QA fee payments recorded yet.',
  hint: "What the college paid NACTVET for each academic year, with the control number and NACTVET's receipt.",
  fields: [
    { key: 'academicYearId', label: 'Academic year', type: 'select', options: years, required: true },
    { key: 'paidOn', label: 'Paid on', type: 'date', required: true },
    { key: 'amount', label: 'Amount (TZS)', type: 'number', required: true },
    { key: 'trainees', label: 'Trainees paid for', type: 'number' },
    { key: 'reference', label: 'Control number or reference', type: 'text' },
  ],
  columns: [
    { label: 'Academic year', show: (r) => s(r.academicYear) },
    { label: 'Paid on', show: (r) => d(r.paidOn) },
    { label: 'Amount', show: (r) => `${money(r.amount)}${r.trainees != null ? ` for ${s(r.trainees)} trainee(s)` : ''}` },
    { label: 'Reference', show: (r) => s(r.reference) },
  ],
});

export function ResearchTab() {
  return (
    <Stack spacing={2.5}>
      <MeasuredTiles items={[['RESEARCH_LINKS', '7.4', 'Applied research, innovation and links with industry and the community']]} />
      <Register spec={PROJECTS} />
      <Register spec={LINKS} />
    </Stack>
  );
}

export function IncomeTab() {
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const options: [string, string][] = (years.data ?? []).map((y) => [String(y.id), y.code]);
  return (
    <Stack spacing={2.5}>
      <MeasuredTiles items={[['OTHER_INCOME', '8.2', "Sources of income beyond trainees' fees"], ['QA_FEE_PAID', '8.3', 'The NACTVET QA fee paid for the year']]} />
      <Register spec={INCOME} />
      <Register spec={QA_FEE(options)} />
    </Stack>
  );
}
