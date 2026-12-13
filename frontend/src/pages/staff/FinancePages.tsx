import AddIcon from '@mui/icons-material/Add';
import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import DownloadIcon from '@mui/icons-material/Download';
import ReceiptLongIcon from '@mui/icons-material/ReceiptLong';
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle,
  FormControlLabel, IconButton, InputAdornment, LinearProgress, MenuItem, Stack, Switch, Tab, Table, TableCell,
  TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState, type ReactNode } from 'react';
import { api, download, formatDate, formatDateTime, formatTzs } from '../../api/client';
import type {
  ClearanceImpact,
  AcademicYear, ClearanceGateRule, CollectionsReport, DebtorsReport, FeeItem, FeeStructure, Programme,
} from '../../api/types';
import { useSession } from '../../auth/session';
import { JobProgress, useJob } from '../../components/JobProgress';
import { ErrorAlert, Loading, PageTitle, humanise, statusColour } from '../../components/common';
import { useInstitution } from '../../components/InstitutionContext';
import InstalmentsTab from './InstalmentsTab';
import PaymentMethodsTab from './PaymentMethodsTab';
import { NamedListTab, useCategories } from './StructurePages';
import ReconciliationTab from './ReconciliationTab';
import { IntakeSelect } from '../../components/YearIntakeFilter';
import { RemarkField } from '../../components/RemarkField';
import { useSearchParams } from 'react-router-dom';
import { WaiversPage } from './FinanceOverviewPages';
import ChargesTab from './ChargesTab';
import BankStatementTab from './BankStatementTab';
import { PaymentHistoryTab, ProgrammeReportsTab } from './StudentAccountsTabs';
import { pcodeOnly } from '../../components/programmeCodes';
import { categoryFromName, codeFromName, missingCommonItems, priorityFor, type FeeItemGuess } from './feeItemPredict';

const staff = { realm: 'staff' as const };
const CATEGORIES = ['TUITION', 'REGISTRATION', 'EXAMINATION', 'ACCOMMODATION', 'CAUTION', 'STUDENT_UNION', 'OTHER'];
type TabKey = 'structures' | 'items' | 'categories' | 'instalments' | 'gates' | 'collections' | 'history' | 'reports' | 'debtors' | 'reconciliation' | 'methods' | 'charges' | 'waivers' | 'statements';

function useRoles() {
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  return {
    canEdit: roles.some((r) => ['INSTITUTION_ADMIN', 'BURSAR', 'ACCOUNTANT'].includes(r)),
    isBursar: roles.some((r) => ['INSTITUTION_ADMIN', 'BURSAR'].includes(r)),
  };
}

const SETUP_TABS: TabKey[] = ['structures', 'items', 'categories', 'instalments', 'gates', 'methods'];
const COLLECTION_TABS: TabKey[] = ['collections', 'history', 'reports', 'debtors', 'reconciliation', 'statements', 'charges', 'waivers'];

/**
 * Bursar's office (BP-06), in two pages (b196): fee setup (fee structures, items, categories, instalments, clearance rules, payment
 * methods) and collections (what came in, debtors, reconciliation, one-off charges, waivers, refunds, write-offs and transfers).
 */
export default function FinancePage({ section = 'setup' }: { section?: 'setup' | 'collections' }) {
  const [params, setParams] = useSearchParams();
  const keys = section === 'setup' ? SETUP_TABS : COLLECTION_TABS;
  const asked = params.get('tab') as TabKey | null;
  const tab: TabKey = asked && keys.includes(asked) ? asked : keys[0];
  const setTab = (v: TabKey) => setParams(v === keys[0] ? {} : { tab: v }, { replace: true });
  const { canEdit, isBursar } = useRoles();
  const gepg = (useInstitution().payment?.mode ?? 'GEPG') === 'GEPG';
  const pagesOff = useQuery({ queryKey: ['staff', 'pages-off'], staleTime: 120_000, retry: false,
    queryFn: () => api<{ page: string }[]>('/api/auth/pages-off', staff) });
  const waiversOn = !(pagesOff.data ?? []).some((p) => p.page === 'waivers');
  return (
    <Container maxWidth="lg" disableGutters>
      {section === 'setup'
        ? <PageTitle title="Fee setup" subtitle={gepg
          ? 'Fee structures approved by the Bursar, fee items, student categories, instalments, clearance rules and how fees are paid (GePG).'
          : 'Fee structures approved by the Bursar, fee items, student categories, instalments, clearance rules and the college’s mobile money and bank accounts.'} />
        : <PageTitle title="Collections" subtitle={gepg
          ? 'What came in, who owes, daily GePG reconciliation, one-off charges, and waivers, refunds, write-offs and payment transfers with their approvals.'
          : 'What came in, who owes, daily statement reconciliation, one-off charges, and waivers, refunds, write-offs and payment transfers with their approvals.'} />}
      <Tabs value={tab} onChange={(_, v) => setTab(v)} variant="scrollable" sx={{ mb: 2 }}>
        {section === 'setup' && [
          <Tab key="structures" value="structures" label="Fee structures" />,
          <Tab key="items" value="items" label="Fee items" />,
          <Tab key="categories" value="categories" label="Student categories" />,
          <Tab key="instalments" value="instalments" label="Instalments and reminders" />,
          <Tab key="gates" value="gates" label="Clearance rules" />,
          <Tab key="methods" value="methods" label="Payment methods" />,
        ]}
        {section === 'collections' && [
          <Tab key="collections" value="collections" label="Collections" />,
          <Tab key="history" value="history" label="Payment history" />,
          <Tab key="reports" value="reports" label="Programme reports" />,
          <Tab key="debtors" value="debtors" label="Debtors" />,
          <Tab key="reconciliation" value="reconciliation" label={gepg ? 'GePG reconciliation' : 'Reconciliation'} />,
          canEdit && <Tab key="statements" value="statements" label="Bank statements" />,
          <Tab key="charges" value="charges" label="One-off charges" />,
          waiversOn && <Tab key="waivers" value="waivers" label="Waivers, refunds & transfers" />,
        ]}
      </Tabs>
      {tab === 'structures' && <StructuresTab />}
      {tab === 'items' && <ItemsTab />}
      {tab === 'categories' && <NamedListTab kind="student-categories" canEdit={isBursar} />}
      {tab === 'instalments' && <InstalmentsTab canEdit={isBursar} />}
      {tab === 'gates' && <GatesTab />}
      {tab === 'collections' && <CollectionsTab />}
      {tab === 'history' && <PaymentHistoryTab />}
      {tab === 'reports' && <ProgrammeReportsTab />}
      {tab === 'debtors' && <DebtorsTab />}
      {tab === 'reconciliation' && <ReconciliationTab canWork={canEdit} isBursar={isBursar} />}
      {tab === 'charges' && <ChargesTab canEdit={canEdit} />}
      {tab === 'statements' && canEdit && <BankStatementTab />}
      {tab === 'waivers' && waiversOn && <WaiversPage embedded />}
      {tab === 'methods' && <PaymentMethodsTab canManage={isBursar} />}
    </Container>
  );
}

// ============================================================ fee structures

type LineForm = { feeItemId: string; amount: string; foreignAmount: string; instalment: string };
type StructureForm = { id?: number; programmeId: string; yearOfStudy: string; intakeId: string; categoryId: string; notes: string; lines: LineForm[] };

function useYears() {
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const [yearId, setYearId] = useState<number | null>(null);
  useEffect(() => {
    if (years.data?.length && yearId == null) setYearId((years.data.find((y) => y.current) ?? years.data[0]).id);
  }, [years.data, yearId]);
  return { years, yearId, setYearId };
}

function StructuresTab() {
  const [replanning, setReplanning] = useState<FeeStructure | null>(null);
  const [bulk, setBulk] = useState<'split' | 'apply' | null>(null);
  const qc = useQueryClient();
  const { canEdit, isBursar } = useRoles();
  const { years, yearId, setYearId } = useYears();
  const [intakeFilter, setIntakeFilter] = useState('');
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const intakes = useQuery({ queryKey: ['staff', 'intakes'], queryFn: () => api<{ id: number; code: string; name: string }[]>('/api/academic/intakes', staff) });
  const categories = useCategories();
  const variant = (x: FeeStructure) => [x.intakeName && `${x.intakeName} intake`, x.studentCategoryName].filter(Boolean).join(' · ');
  const items = useQuery({ queryKey: ['staff', 'fee-items'], queryFn: () => api<FeeItem[]>('/api/finance/fee-items', staff) });
  const list = useQuery({
    queryKey: ['staff', 'fee-structures', yearId], enabled: yearId != null,
    queryFn: () => api<FeeStructure[]>(`/api/finance/fee-structures?academicYearId=${yearId}`, staff),
  });
  const [form, setForm] = useState<StructureForm | null>(null);
  const [viewing, setViewing] = useState<FeeStructure | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff', 'fee-structures'] });
  const save = useMutation({
    mutationFn: (f: StructureForm) => {
      const lines = f.lines.map((l) => ({ feeItemId: Number(l.feeItemId), amount: Number(l.amount), foreignAmount: l.foreignAmount === '' ? null : Number(l.foreignAmount), instalment: Number(l.instalment) }));
      return f.id
        ? api<FeeStructure>(`/api/finance/fee-structures/${f.id}`, { method: 'PUT', ...staff, body: { notes: f.notes, lines } })
        : api<FeeStructure>('/api/finance/fee-structures', { method: 'POST', ...staff, body: { academicYearId: yearId, programmeId: Number(f.programmeId), yearOfStudy: Number(f.yearOfStudy), notes: f.notes, lines,
          intakeId: f.intakeId ? Number(f.intakeId) : null, studentCategoryId: f.categoryId ? Number(f.categoryId) : null } });
    },
    onSuccess: (s) => { setForm(null); setNotice(`Draft saved: ${s.programmeName}, year ${s.yearOfStudy}, version ${s.structureVersion}. It needs the Bursar's approval before it is used for invoices.`); refresh(); },
  });
  const approve = useMutation({
    mutationFn: (id: number) => api<FeeStructure>(`/api/finance/fee-structures/${id}/approve`, { method: 'POST', ...staff }),
    onSuccess: (s) => { setViewing(null); setNotice(`Approved: ${s.programmeName}, year ${s.yearOfStudy}, version ${s.structureVersion}. New invoices use it; invoices already issued keep their amounts.`); refresh(); },
  });
  const revise = useMutation({
    mutationFn: (id: number) => api<FeeStructure>(`/api/finance/fee-structures/${id}/revise`, { method: 'POST', ...staff }),
    onSuccess: (s) => { setViewing(null); refresh(); setForm(toForm(s)); },
  });
  // b220: a structure entered wrongly - a draft is deleted directly; an approved one through the Bursar's approval
  const [asking, setAsking] = useState<FeeStructure | null>(null);
  const [reason, setReason] = useState('');
  const label = (s: FeeStructure) => `${s.programmeName}, year ${s.yearOfStudy}, version ${s.structureVersion}`;
  const remove = useMutation({
    mutationFn: (s: FeeStructure) => api(`/api/finance/fee-structures/${s.id}`, { method: 'DELETE', ...staff }),
    onSuccess: (_, s) => { setViewing(null); setNotice(`Deleted the draft: ${label(s)}.`); refresh(); },
  });
  const askDeletion = useMutation({
    mutationFn: (s: FeeStructure) => api<FeeStructure>(`/api/finance/fee-structures/${s.id}/deletion`, { method: 'POST', ...staff, body: { reason } }),
    onSuccess: (s) => { setAsking(null); setReason(''); setViewing(null); setNotice(`Deletion requested: ${label(s)}. It stays in use until a Bursar approves the deletion.`); refresh(); },
  });
  const decideDeletion = useMutation({
    mutationFn: ({ s, ok }: { s: FeeStructure; ok: boolean }) =>
      api(`/api/finance/fee-structures/${s.id}/deletion/${ok ? 'approve' : 'reject'}`, { method: 'POST', ...staff, body: ok ? undefined : { reason } }),
    onSuccess: (_, { s, ok }) => { setViewing(null); setReason('');
      setNotice(ok ? `Deleted: ${label(s)}.${s.status === 'APPROVED' ? ' The version it had replaced, if any, is in use again.' : ''}` : `Deletion returned: ${label(s)} stays.`); refresh(); },
  });
  // b225: in the background, with a progress bar and its percentage
  const runJob = useJob<{ billed: number; alreadyBilled: number; noStructure: number; programmesWithoutStructure: string[] }>((r) => setNotice(
    `Billing run: ${r.billed} invoice(s) issued with payment numbers by SMS; ${r.alreadyBilled} already billed.`
      + (r.noStructure ? ` ${r.noStructure} not billed — no approved structure for ${r.programmesWithoutStructure.join('; ')}.` : '')));
  const run = { isPending: runJob.running, error: runJob.error, mutate: () => runJob.start('/api/finance/billing-runs', { body: { academicYearId: yearId } }) };
  // b244: every draft of the year at once, by someone who did not prepare them
  const approveAll = useMutation({
    mutationFn: () => api<BulkResult>(`/api/finance/fee-structures/approve-drafts?academicYearId=${yearId}`, { method: 'POST', ...staff }),
    onSuccess: (r) => { refresh(); setNotice(`${r.done} draft${r.done === 1 ? '' : 's'} approved.`
      + (r.skipped.length ? ` Not approved: ${r.skipped.map((x) => `${x.structure} (${x.note})`).join('; ')}.` : '')
      + (r.done ? ' Use Apply instalments to invoices so the invoices already issued follow them.' : '')); },
  });
  const drafts = list.data?.filter((s) => s.status === 'DRAFT').length ?? 0;
  const yearCode = years.data?.find((y) => y.id === yearId)?.code ?? '';

  if (years.isLoading) return <Loading />;
  const busy = approveAll.isPending || save.isPending || approve.isPending || revise.isPending || run.isPending || remove.isPending || askDeletion.isPending || decideDeletion.isPending;
  const toForm = (s: FeeStructure): StructureForm => ({
    id: s.id, programmeId: String(s.programmeId), yearOfStudy: String(s.yearOfStudy), notes: s.notes ?? '',
    intakeId: s.intakeId ? String(s.intakeId) : '', categoryId: s.studentCategoryId ? String(s.studentCategoryId) : '',
    lines: s.lines.map((l) => ({ feeItemId: String(l.feeItemId), amount: String(l.amount), foreignAmount: l.foreignAmount == null ? '' : String(l.foreignAmount), instalment: String(l.instalment) })),
  });
  const blank: StructureForm = { programmeId: '', yearOfStudy: '1', intakeId: '', categoryId: '', notes: '', lines: [{ feeItemId: '', amount: '', foreignAmount: '', instalment: '1' }] };

  return (
    <>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} justifyContent="space-between" sx={{ mb: 2 }}>
        <Stack direction="row" spacing={1.5}>
          <TextField fullWidth={false} select size="small" label="Academic year" value={yearId ?? ''} onChange={(e) => { setYearId(Number(e.target.value)); setIntakeFilter(''); }} sx={{ minWidth: 180 }}>
            {years.data?.map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
          </TextField>
          <Box sx={{ minWidth: 170 }}><IntakeSelect yearId={yearId == null ? '' : String(yearId)} value={intakeFilter} onChange={setIntakeFilter} /></Box>
        </Stack>
        {canEdit && (
          <Stack direction="row" spacing={1} sx={{ '& .MuiButton-root': { whiteSpace: 'nowrap' } }}>
            <Tooltip title="Issue annual invoices to new students and accepted applicants of this year who have none">
              <span><Button variant="outlined" startIcon={<ReceiptLongIcon />} disabled={busy} onClick={() => run.mutate()}>Billing run</Button></span>
            </Tooltip>
            <Button variant="contained" startIcon={<AddIcon />} onClick={() => setForm(blank)}>New fee structure</Button>
          </Stack>
        )}
      </Stack>
      {isBursar && yearId != null && !!list.data?.length && (
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
          <Button size="small" variant="outlined" onClick={() => setBulk('split')}>Split into instalments</Button>
          <Tooltip title="Approve every draft of this year, except the ones you prepared yourself">
            <span><Button size="small" variant="outlined" disabled={!drafts || busy} onClick={() => approveAll.mutate()}>Approve all drafts ({drafts})</Button></span>
          </Tooltip>
          <Button size="small" variant="outlined" onClick={() => setBulk('apply')}>Apply instalments to invoices</Button>
        </Stack>
      )}
      {bulk === 'split' && yearId != null && <SplitStructuresDialog yearId={yearId} year={yearCode} onClose={() => setBulk(null)} />}
      {bulk === 'apply' && yearId != null && <ApplyAllDialog yearId={yearId} year={yearCode} onClose={() => setBulk(null)} />}
      {busy && !run.isPending && <LinearProgress sx={{ mb: 2 }} />}
      <ErrorAlert error={list.error ?? run.error ?? approve.error ?? revise.error ?? approveAll.error} />
      {runJob.job && runJob.job.state !== 'DONE' && <Box sx={{ mb: 2 }}><JobProgress job={runJob.job} note="You can leave this page; the billing run carries on." /></Box>}
      {notice && <Alert severity="success" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}
      <Card>
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Programme</TableCell><TableCell align="center">Year</TableCell><TableCell align="center">Version</TableCell><TableCell>Status</TableCell>
              <TableCell align="right">Annual (TZ)</TableCell><TableCell align="right">Other nationalities</TableCell><TableCell align="right">1st instalment</TableCell><TableCell>Approved</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {list.data?.filter((s) => !intakeFilter || !s.intakeId || String(s.intakeId) === intakeFilter).map((s) => (
                <TableRow key={s.id} hover sx={{ cursor: 'pointer', opacity: s.status === 'SUPERSEDED' ? 0.55 : 1 }} onClick={() => setViewing(s)}>
                  <TableCell>{s.programmeName}{variant(s) && <Typography variant="caption" display="block" color="text.secondary">{variant(s)}</Typography>}</TableCell>
                  <TableCell align="center">{s.yearOfStudy}</TableCell>
                  <TableCell align="center">{s.structureVersion}</TableCell>
                  <TableCell><Chip size="small" color={s.status === 'APPROVED' ? 'success' : s.status === 'DRAFT' ? 'warning' : 'default'} label={humanise(s.status)} />
                    {s.deletionRequestedAt && <Tooltip title={`Requested by ${s.deletionRequestedByName}: ${s.deletionReason}`}><Chip size="small" color="error" variant="outlined" label="Deletion requested" sx={{ ml: 0.5 }} /></Tooltip>}</TableCell>
                  <TableCell align="right">{formatTzs(s.total)}</TableCell>
                  <TableCell align="right">{s.foreignTotal !== s.total ? formatTzs(s.foreignTotal) : '—'}</TableCell>
                  <TableCell align="right">{formatTzs(s.firstInstalment)}</TableCell>
                  <TableCell>{s.approvedAt ? <>{formatDate(s.approvedAt)}<Typography variant="caption" display="block" color="text.secondary">{s.approvedByName}</Typography></> : '—'}</TableCell>
                </TableRow>
              ))}
              {!list.data?.length && <TableRow><TableCell colSpan={8}><Typography color="text.secondary" sx={{ py: 2 }}>No fee structures for this academic year yet.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </Card>

      {replanning && <ApplyInstalmentsDialog structure={replanning} label={label(replanning)} onClose={() => setReplanning(null)} />}

      {/* view */}
      <Dialog open={!!viewing} onClose={() => setViewing(null)} maxWidth="md" fullWidth>
        {viewing && (
          <>
            <DialogTitle>{viewing.programmeName} — year {viewing.yearOfStudy}, {viewing.academicYear}{variant(viewing) ? ` · ${variant(viewing)}` : ''}
              <Chip size="small" sx={{ ml: 1 }} color={viewing.status === 'APPROVED' ? 'success' : viewing.status === 'DRAFT' ? 'warning' : 'default'} label={`Version ${viewing.structureVersion} · ${humanise(viewing.status)}`} />
            </DialogTitle>
            <DialogContent>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                Prepared by {viewing.createdByName}{viewing.approvedAt && <> · approved by {viewing.approvedByName} on {formatDateTime(viewing.approvedAt)}</>}
                {viewing.notes && <> · {viewing.notes}</>}
              </Typography>
              <LinesTable s={viewing} />
              {viewing.status === 'DRAFT' && !viewing.canApprove && isBursar && <Alert severity="info" sx={{ mt: 2 }}>You prepared this draft, so another Bursar's office member must approve it.</Alert>}
              {viewing.deletionRequestedAt && (
                <Alert severity="warning" sx={{ mt: 2 }}>
                  <strong>Deletion requested</strong> by {viewing.deletionRequestedByName} on {formatDateTime(viewing.deletionRequestedAt)}: {viewing.deletionReason}.{' '}
                  {viewing.canDecideDeletion ? 'Approve to delete it, or return the request.' : 'A Bursar other than the person who asked decides; it stays in use until then.'}
                  {viewing.canDecideDeletion && (
                    <TextField size="small" fullWidth sx={{ mt: 1 }} label="Why you return it (optional)" value={reason} onChange={(e) => setReason(e.target.value)} />
                  )}
                </Alert>
              )}
              {viewing.status !== 'DRAFT' && !viewing.deletionRequestedAt && (viewing.invoices ?? 0) > 0 && canEdit && (
                <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 1.5 }}>
                  {viewing.invoices} invoice(s) were raised from it, so it cannot be deleted: revise it instead.
                </Typography>
              )}
              <ErrorAlert error={approve.error ?? revise.error ?? remove.error ?? decideDeletion.error} />
            </DialogContent>
            <DialogActions>
              {viewing.canDelete && (
                <Button color="error" disabled={busy} sx={{ mr: 'auto' }}
                  onClick={() => { if (window.confirm(`Delete the draft ${label(viewing)}? It was never approved, so nothing else changes.`)) remove.mutate(viewing); }}>Delete draft</Button>
              )}
              {viewing.canRequestDeletion && <Button color="error" disabled={busy} sx={{ mr: 'auto' }} onClick={() => { setReason(''); setAsking(viewing); }}>Request deletion</Button>}
              {viewing.canDecideDeletion && (
                <>
                  <Button color="error" variant="contained" disabled={busy} sx={{ mr: 'auto' }}
                    onClick={() => { if (window.confirm(`Approve the deletion of ${label(viewing)}? This cannot be undone.`)) decideDeletion.mutate({ s: viewing, ok: true }); }}>Approve deletion</Button>
                  <Button disabled={busy} onClick={() => decideDeletion.mutate({ s: viewing, ok: false })}>Return request</Button>
                </>
              )}
              <Button onClick={() => setViewing(null)}>Close</Button>
              {canEdit && viewing.status === 'DRAFT' && <Button onClick={() => { setForm(toForm(viewing)); setViewing(null); }}>Edit</Button>}
              {isBursar && viewing.status === 'APPROVED' && <Button disabled={busy} onClick={() => setReplanning(viewing)}>Apply instalments to invoices</Button>}
              {canEdit && viewing.status === 'APPROVED' && !viewing.deletionRequestedAt && <Button disabled={busy} onClick={() => revise.mutate(viewing.id)}>Revise (new version)</Button>}
              {isBursar && viewing.status === 'DRAFT' && <Button variant="contained" disabled={!viewing.canApprove || busy} onClick={() => approve.mutate(viewing.id)}>Approve</Button>}
            </DialogActions>
          </>
        )}
      </Dialog>

      {/* b220: request the deletion of an approved structure */}
      <Dialog open={!!asking} onClose={() => setAsking(null)} maxWidth="sm" fullWidth>
        {asking && (
          <>
            <DialogTitle>Request deletion: {label(asking)}</DialogTitle>
            <DialogContent>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
                This fee structure was approved, so deleting it goes through the same approval: a Bursar other than you approves the deletion.
                It stays in use until then.{asking.status === 'APPROVED' && ' Once deleted, the version it replaced (if any) is in use again.'}
              </Typography>
              <TextField fullWidth multiline minRows={2} label="Why it is to be deleted" value={reason} onChange={(e) => setReason(e.target.value)}
                placeholder="e.g. Entered for the wrong programme" slotProps={{ htmlInput: { maxLength: 300 } }} />
              <ErrorAlert error={askDeletion.error} />
            </DialogContent>
            <DialogActions>
              <Button onClick={() => setAsking(null)}>Cancel</Button>
              <Button variant="contained" color="error" disabled={!reason.trim() || askDeletion.isPending} onClick={() => askDeletion.mutate(asking)}>Request deletion</Button>
            </DialogActions>
          </>
        )}
      </Dialog>

      {/* create / edit */}
      <Dialog open={!!form} onClose={() => setForm(null)} maxWidth="md" fullWidth>
        <DialogTitle>{form?.id ? 'Edit draft fee structure' : 'New fee structure'}</DialogTitle>
        {form && (
          <DialogContent>
            <Grid container spacing={2} sx={{ mt: 0.5 }}>
              <Grid size={{ xs: 12, sm: 8 }}>
                <TextField select fullWidth label="Programme" value={form.programmeId} disabled={!!form.id} onChange={(e) => setForm({ ...form, programmeId: e.target.value })}>
                  {programmes.data?.map((p) => <MenuItem key={p.id} value={String(p.id)}>{p.name}</MenuItem>)}
                </TextField>
              </Grid>
              <Grid size={{ xs: 12, sm: 4 }}>
                <TextField select fullWidth label="Year of study" value={form.yearOfStudy} disabled={!!form.id} onChange={(e) => setForm({ ...form, yearOfStudy: e.target.value })}>
                  {[1, 2, 3, 4].map((y) => <MenuItem key={y} value={String(y)}>Year {y}</MenuItem>)}
                </TextField>
              </Grid>
              <Grid size={{ xs: 12, sm: 6 }}>
                <TextField select fullWidth label="Intake" value={form.intakeId} disabled={!!form.id} onChange={(e) => setForm({ ...form, intakeId: e.target.value })}
                  slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                  <MenuItem value="">Every intake</MenuItem>
                  {intakes.data?.map((i) => <MenuItem key={i.id} value={String(i.id)}>{i.name}</MenuItem>)}
                </TextField>
              </Grid>
              <Grid size={{ xs: 12, sm: 6 }}>
                <TextField select fullWidth label="Student category" value={form.categoryId} disabled={!!form.id} onChange={(e) => setForm({ ...form, categoryId: e.target.value })}
                  slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
                  helperText="Students are billed under their intake and category, else the general structure">
                  <MenuItem value="">Every category</MenuItem>
                  {categories.data?.filter((c) => c.active).map((c) => <MenuItem key={c.id} value={String(c.id)}>{c.name}</MenuItem>)}
                </TextField>
              </Grid>
            </Grid>
            <Typography variant="subtitle2" sx={{ mt: 2.5, mb: 1 }}>Fee items</Typography>
            {form.lines.map((l, i) => {
              const set = (k: keyof LineForm, v: string) => setForm({ ...form, lines: form.lines.map((x, j) => (j === i ? { ...x, [k]: v } : x)) });
              return (
                <Grid container spacing={1} key={i} sx={{ mb: 1 }} alignItems="center">
                  <Grid size={{ xs: 12, sm: 4 }}>
                    <TextField select fullWidth size="small" label="Item" value={l.feeItemId} onChange={(e) => set('feeItemId', e.target.value)}>
                      {items.data?.filter((it) => it.active).map((it) => <MenuItem key={it.id} value={String(it.id)}>{it.name}</MenuItem>)}
                    </TextField>
                  </Grid>
                  <Grid size={{ xs: 6, sm: 3 }}>
                    <TextField fullWidth size="small" label="Amount (TZ)" value={l.amount} onChange={(e) => set('amount', e.target.value.replace(/[^\d.]/g, ''))}
                      slotProps={{ input: { startAdornment: <InputAdornment position="start">TZS</InputAdornment> } }} />
                  </Grid>
                  <Grid size={{ xs: 6, sm: 2.5 }}>
                    <TextField fullWidth size="small" label="Other nationalities" placeholder="Same" value={l.foreignAmount} onChange={(e) => set('foreignAmount', e.target.value.replace(/[^\d.]/g, ''))} />
                  </Grid>
                  <Grid size={{ xs: 9, sm: 1.8 }}>
                    <TextField select fullWidth size="small" label="Instalment" value={l.instalment} onChange={(e) => set('instalment', e.target.value)}>
                      {[1, 2, 3, 4].map((n) => <MenuItem key={n} value={String(n)}>{n}</MenuItem>)}
                    </TextField>
                  </Grid>
                  <Grid size={{ xs: 3, sm: 0.7 }}>
                    <IconButton aria-label="Remove line" disabled={form.lines.length === 1} onClick={() => setForm({ ...form, lines: form.lines.filter((_, j) => j !== i) })}><DeleteIcon /></IconButton>
                  </Grid>
                </Grid>
              );
            })}
            <Button size="small" startIcon={<AddIcon />} onClick={() => setForm({ ...form, lines: [...form.lines, { feeItemId: '', amount: '', foreignAmount: '', instalment: '1' }] })}>Add item</Button>
            <Typography sx={{ mt: 1.5 }}>Total (Tanzanian students): <strong>{formatTzs(form.lines.reduce((t, l) => t + (Number(l.amount) || 0), 0))}</strong></Typography>
            <RemarkField field="finance.notes" label="Notes" fullWidth sx={{ mt: 2 }} value={form.notes} onChange={(e) => setForm({ ...form, notes: e.target.value })} inputProps={{ maxLength: 500 }} />
            <Box sx={{ mt: 2 }}><ErrorAlert error={save.error} /></Box>
          </DialogContent>
        )}
        <DialogActions>
          <Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={!form || !form.programmeId || form.lines.some((l) => !l.feeItemId || l.amount === '') || save.isPending}
            onClick={() => form && save.mutate(form)}>Save draft</Button>
        </DialogActions>
      </Dialog>
    </>
  );
}

function LinesTable({ s }: { s: FeeStructure }) {
  const instalments = [...new Set(s.lines.map((l) => l.instalment))].sort();
  return (
    <Table size="small">
      <TableHead><TableRow><TableCell>Item</TableCell><TableCell>Instalment</TableCell><TableCell align="right">Tanzanian</TableCell><TableCell align="right">Other nationalities</TableCell></TableRow></TableHead>
      <TableBody>
        {s.lines.map((l) => (
          <TableRow key={`${l.feeItemId}-${l.instalment}`}>
            <TableCell>{l.feeItemName}<Typography variant="caption" color="text.secondary" display="block">{l.feeItemCode}</Typography></TableCell>
            <TableCell>{l.instalment}</TableCell>
            <TableCell align="right">{formatTzs(l.amount)}</TableCell>
            <TableCell align="right">{l.foreignAmount != null ? formatTzs(l.foreignAmount) : 'Same'}</TableCell>
          </TableRow>
        ))}
        {instalments.length > 1 && instalments.map((n) => (
          <TableRow key={`i${n}`}><TableCell colSpan={2} sx={{ color: 'text.secondary' }}>Instalment {n}</TableCell>
            <TableCell align="right" sx={{ color: 'text.secondary' }}>{formatTzs(s.lines.filter((l) => l.instalment === n).reduce((t, l) => t + l.amount, 0))}</TableCell><TableCell /></TableRow>
        ))}
        <TableRow>
          <TableCell colSpan={2}><strong>Total per year</strong></TableCell>
          <TableCell align="right"><strong>{formatTzs(s.total)}</strong></TableCell>
          <TableCell align="right"><strong>{formatTzs(s.foreignTotal)}</strong></TableCell>
        </TableRow>
      </TableBody>
    </Table>
  );
}

// ============================================================ fee items

function ItemsTab() {
  const gepg = (useInstitution().payment?.mode ?? 'GEPG') === 'GEPG';
  const qc = useQueryClient();
  const { canEdit } = useRoles();
  const items = useQuery({ queryKey: ['staff', 'fee-items'], queryFn: () => api<FeeItem[]>('/api/finance/fee-items', staff) });
  type Form = { id?: number; code: string; name: string; category: string; gfsCode: string; allocationPriority: string; active: boolean; touched?: string[] };
  const [form, setForm] = useState<Form | null>(null);
  // b332: on a new item, the code, category and priority follow the name until the Bursar sets them
  const auto = (f: Form, field: string) => !f.id && !(f.touched ?? []).includes(field);
  const touch = (f: Form, field: string): string[] => [...new Set([...(f.touched ?? []), field])];
  const named = (f: Form, name: string): Form => {
    const category = auto(f, 'category') ? categoryFromName(name) : f.category;
    return {
      ...f, name,
      code: auto(f, 'code') ? codeFromName(name) : f.code,
      category,
      allocationPriority: auto(f, 'priority') ? String(priorityFor(category)) : f.allocationPriority,
    };
  };
  const pick = (f: Form, c: FeeItemGuess): Form => ({ ...f, code: c.code, name: c.name, category: c.category, allocationPriority: String(c.allocationPriority), touched: [] });
  const suggested = (f: Form, field: string, value: string) => auto(f, field) && value !== '' && f.name.trim() !== '';
  const save = useMutation({
    mutationFn: (f: Form) => api<FeeItem>(f.id ? `/api/finance/fee-items/${f.id}` : '/api/finance/fee-items', {
      method: f.id ? 'PUT' : 'POST', ...staff,
      body: { code: f.code.trim().toUpperCase(), name: f.name, category: f.category, gfsCode: f.gfsCode, allocationPriority: Number(f.allocationPriority) || 100, active: f.active },
    }),
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', 'fee-items'] }); },
  });
  if (items.isLoading) return <Loading />;
  return (
    <>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 2 }}>
        <Typography variant="body2" color="text.secondary">Payments are applied to the first instalment, then by priority (lower first) — e.g. the registration fee before tuition.</Typography>
        {canEdit && <Button variant="contained" startIcon={<AddIcon />} sx={{ whiteSpace: 'nowrap', ml: 2 }}
          onClick={() => setForm({ code: '', name: '', category: 'OTHER', gfsCode: '', allocationPriority: '100', active: true })}>New fee item</Button>}
      </Stack>
      <Card><TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell>Category</TableCell>{gepg && <TableCell>GFS code</TableCell>}<TableCell align="center">Priority</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
        <TableBody>
          {items.data?.map((i) => (
            <TableRow key={i.id} hover sx={{ cursor: canEdit ? 'pointer' : 'default' }}
              onClick={() => canEdit && setForm({ id: i.id, code: i.code, name: i.name, category: i.category, gfsCode: i.gfsCode ?? '', allocationPriority: String(i.allocationPriority), active: i.active })}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{i.code}</TableCell><TableCell>{i.name}</TableCell><TableCell>{humanise(i.category)}</TableCell>
              {gepg && <TableCell>{i.gfsCode ?? '—'}</TableCell>}<TableCell align="center">{i.allocationPriority}</TableCell>
              <TableCell>{i.active ? <Chip size="small" color="success" label="Active" /> : <Chip size="small" label="Inactive" />}</TableCell>
            </TableRow>
          ))}
          {!items.data?.length && <TableRow><TableCell colSpan={6}><Typography color="text.secondary" sx={{ py: 2 }}>No fee items yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table></TableContainer></Card>
      <Dialog open={!!form} onClose={() => setForm(null)} maxWidth="sm" fullWidth>
        <DialogTitle>{form?.id ? 'Edit fee item' : 'New fee item'}</DialogTitle>
        {form && (
          <DialogContent>
            {!form.id && missingCommonItems(items.data ?? []).length > 0 && (
              <Box sx={{ mb: 2, p: 1.5, borderRadius: 2, bgcolor: 'action.hover' }}>
                <Typography variant="body2" sx={{ mb: 1, display: 'flex', alignItems: 'center', gap: 0.75 }}>
                  <AutoAwesomeIcon fontSize="small" color="primary" />Pick a common fee item, or type your own name below.
                </Typography>
                <Stack direction="row" useFlexGap sx={{ flexWrap: 'wrap', gap: 1 }}>
                  {missingCommonItems(items.data ?? []).map((c) => (
                    <Chip key={c.code} label={c.name} size="small" clickable variant={form.code === c.code ? 'filled' : 'outlined'}
                      color={form.code === c.code ? 'primary' : 'default'} onClick={() => setForm(pick(form, c))} />
                  ))}
                </Stack>
              </Box>
            )}
            <Grid container spacing={2} sx={{ mt: 0.5 }}>
              <Grid size={{ xs: 12, sm: 7 }}><TextField label="Name" fullWidth autoFocus={!form.id} value={form.name} placeholder="e.g. Tuition fee"
                onChange={(e) => setForm(named(form, e.target.value))} /></Grid>
              <Grid size={{ xs: 12, sm: 5 }}><TextField label="Code" fullWidth value={form.code} disabled={!!form.id}
                helperText={form.id ? 'Printed on invoices; cannot change' : suggested(form, 'code', form.code) ? 'Suggested from the name' : 'e.g. TUITION'}
                onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase().replace(/[^A-Z0-9_-]/g, ''), touched: touch(form, 'code') })} inputProps={{ maxLength: 30 }} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField select label="Category" fullWidth value={form.category}
                helperText={suggested(form, 'category', form.category) && form.category !== 'OTHER' ? 'Suggested from the name' : undefined}
                onChange={(e) => {
                  const category = e.target.value;
                  setForm({ ...form, category, touched: touch(form, 'category'),
                    allocationPriority: auto(form, 'priority') ? String(priorityFor(category)) : form.allocationPriority });
                }}>
                {CATEGORIES.map((c) => <MenuItem key={c} value={c}>{humanise(c)}</MenuItem>)}</TextField></Grid>
              {gepg && <Grid size={{ xs: 6, sm: 3 }}><TextField label="GFS code" fullWidth value={form.gfsCode} onChange={(e) => setForm({ ...form, gfsCode: e.target.value })} /></Grid>}
              <Grid size={{ xs: 6, sm: gepg ? 3 : 6 }}><TextField label="Priority" fullWidth value={form.allocationPriority}
                helperText={!form.id ? 'Lower is paid first' : undefined}
                onChange={(e) => setForm({ ...form, allocationPriority: e.target.value.replace(/\D/g, ''), touched: touch(form, 'priority') })} /></Grid>
              <Grid size={12}><FormControlLabel control={<Switch checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />} label="Active (available for new fee structures)" /></Grid>
            </Grid>
            <ErrorAlert error={save.error} />
          </DialogContent>
        )}
        <DialogActions>
          <Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={!form?.code || !form?.name || save.isPending} onClick={() => form && save.mutate(form)}>Save</Button>
        </DialogActions>
      </Dialog>
    </>
  );
}

// ============================================================ clearance rules

const GATE_TEXT: Record<string, string> = {
  REGISTRATION: 'Before Registry approves registration', EXAMINATION: 'Before sitting semester examinations', RESULTS: 'Before results are released',
  HOSTEL: 'Before a hostel place is confirmed', GRADUATION: 'Before graduation clearance',
};

/** b243: an approved structure's instalments applied to the annual invoices already issued from it or an earlier version. */
function ApplyInstalmentsDialog({ structure, label, onClose }: { structure: FeeStructure; label: string; onClose: () => void }) {
  type R = { invoices: number; changed: number; alreadySo: number; applied: boolean; skipped: { invoiceNo: string; payer: string; reason: string }[] };
  const qc = useQueryClient();
  const url = `/api/finance/fee-structures/${structure.id}/apply-instalments`;
  const preview = useQuery({ queryKey: ['staff', 'replan', structure.id], queryFn: () => api<R>(url, { method: 'POST', ...staff }), gcTime: 0 });
  const apply = useMutation({
    mutationFn: () => api<R>(`${url}?apply=true`, { method: 'POST', ...staff }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff', 'gate-impact'] }); },
  });
  const d = apply.data ?? preview.data;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Apply instalments to invoices</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          The annual invoices already issued for {label} (from this version or an earlier one) take this structure&apos;s instalments. Each invoice
          keeps its total; what a student has paid fills the earliest instalment first. Nobody is billed again.
        </Typography>
        <ErrorAlert error={preview.error ?? apply.error} />
        {(preview.isLoading || apply.isPending) && <LinearProgress sx={{ my: 1 }} />}
        {d && (
          <Stack spacing={1}>
            {apply.data
              ? <Alert severity="success">{d.changed} invoice{d.changed === 1 ? '' : 's'} now follow{d.changed === 1 ? 's' : ''} this structure&apos;s instalments.</Alert>
              : <Typography>{d.invoices} invoice(s): <strong>{d.changed}</strong> would change, {d.alreadySo} already match{d.skipped.length ? `, ${d.skipped.length} left as they are` : ''}.</Typography>}
            {d.skipped.length > 0 && (
              <Box sx={{ maxHeight: 220, overflow: 'auto' }}>
                {d.skipped.map((x) => <Typography key={x.invoiceNo} variant="body2" color="text.secondary">{x.invoiceNo} · {x.payer}: {x.reason}</Typography>)}
              </Box>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{apply.data ? 'Close' : 'Cancel'}</Button>
        {!apply.data && <Button variant="contained" disabled={!d || d.changed === 0 || apply.isPending} onClick={() => apply.mutate()}>
          {d && d.changed ? `Apply to ${d.changed} invoice${d.changed === 1 ? '' : 's'}` : 'Nothing to change'}</Button>}
      </DialogActions>
    </Dialog>
  );
}

type BulkResult = { done: number; skipped: { structure: string; note: string }[]; invoicesChanged: number };
type AllInFirst = { academicYearId: number; approved: number; allInFirst: number; withDraft: number;
  items: { feeItemId: number; code: string; name: string; category: string; structures: number; total: number }[] };

function Skipped({ list }: { list: BulkResult['skipped'] }) {
  if (!list.length) return null;
  return (
    <Box sx={{ maxHeight: 220, overflow: 'auto', mt: 1 }}>
      {list.map((x, i) => <Typography key={i} variant="body2" color="text.secondary">{x.structure}: {x.note}</Typography>)}
    </Box>
  );
}

const SHARES = ['50/50', '60/40', '40/30/30', '25/25/25/25'];

/** b244: new draft versions of the structures that put the whole year in the first instalment, with the chosen items split. */
function SplitStructuresDialog({ yearId, year, onClose }: { yearId: number; year: string; onClose: () => void }) {
  const qc = useQueryClient();
  const plan = useQuery({ queryKey: ['staff', 'all-in-first', yearId], gcTime: 0,
    queryFn: () => api<AllInFirst>(`/api/finance/fee-structures/all-in-first?academicYearId=${yearId}`, staff) });
  const [chosen, setChosen] = useState<number[] | null>(null);
  const [shares, setShares] = useState('50/50');
  const picked = chosen ?? plan.data?.items.filter((i) => i.category === 'TUITION').map((i) => i.feeItemId) ?? [];
  const parts = shares.split(/[/,\s]+/).filter(Boolean).map(Number);
  const valid = parts.length >= 2 && parts.length <= 4 && parts.every((x) => x > 0) && Math.abs(parts.reduce((a, b) => a + b, 0) - 100) < 0.001;
  const split = useMutation({
    mutationFn: () => api<BulkResult>('/api/finance/fee-structures/split', { method: 'POST', ...staff, body: { academicYearId: yearId, feeItemIds: picked, shares: parts } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'fee-structures'] }),
  });
  const d = plan.data;
  const toMake = d ? d.allInFirst - d.withDraft : 0;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Split fee structures into instalments — {year}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={plan.error ?? split.error} />
        {plan.isLoading && <LinearProgress sx={{ my: 1 }} />}
        {split.data ? (
          <>
            <Alert severity="success">{split.data.done} new draft version{split.data.done === 1 ? '' : 's'} made. Nothing is used until approved: another member of the
              Bursar&apos;s office opens Fee setup › Fee structures and uses <strong>Approve all drafts</strong>, then <strong>Apply instalments to invoices</strong> so
              the invoices already issued follow them.</Alert>
            <Skipped list={split.data.skipped} />
          </>
        ) : d && (
          <Stack spacing={2}>
            <Typography variant="body2" color="text.secondary">
              {d.allInFirst} of the {d.approved} approved fee structures put the whole year&apos;s fees in the first instalment{d.withDraft ? ` (${d.withDraft} already ${d.withDraft === 1 ? 'has a draft' : 'have drafts'} waiting and ${d.withDraft === 1 ? 'is' : 'are'} left out)` : ''}.
              Each gets a new draft version with the items ticked here split into instalments; the other items stay in the first instalment and the year&apos;s totals do not change.
            </Typography>
            <Box>
              <Typography variant="subtitle2">Fee items to split</Typography>
              {d.items.map((i) => (
                <FormControlLabel key={i.feeItemId} sx={{ display: 'flex' }} label={<>{i.name} <Typography component="span" variant="caption" color="text.secondary">· {humanise(i.category)} · in {i.structures} structure{i.structures === 1 ? '' : 's'}</Typography></>}
                  control={<Checkbox size="small" checked={picked.includes(i.feeItemId)}
                    onChange={(e) => setChosen(e.target.checked ? [...picked, i.feeItemId] : picked.filter((x) => x !== i.feeItemId))} />} />
              ))}
            </Box>
            <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
              <TextField fullWidth={false} size="small" label="Shares (%)" value={shares} onChange={(e) => setShares(e.target.value)} sx={{ width: 160 }}
                error={!valid} helperText={valid ? `${parts.length} instalments` : '2 to 4 parts adding up to 100'} />
              {SHARES.map((x) => <Chip key={x} label={x} size="small" variant={shares === x ? 'filled' : 'outlined'} onClick={() => setShares(x)} />)}
            </Stack>
          </Stack>
        )}
        {split.isPending && <LinearProgress sx={{ mt: 2 }} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{split.data ? 'Close' : 'Cancel'}</Button>
        {!split.data && <Button variant="contained" disabled={!toMake || !picked.length || !valid || split.isPending} onClick={() => split.mutate()}>
          Make {toMake} draft{toMake === 1 ? '' : 's'}</Button>}
      </DialogActions>
    </Dialog>
  );
}

/** b244: every approved structure of the year applied to its annual invoices already issued (b243), preview first. */
function ApplyAllDialog({ yearId, year, onClose }: { yearId: number; year: string; onClose: () => void }) {
  const qc = useQueryClient();
  const url = `/api/finance/fee-structures/apply-instalments?academicYearId=${yearId}`;
  const preview = useQuery({ queryKey: ['staff', 'replan-all', yearId], gcTime: 0, queryFn: () => api<BulkResult>(url, { method: 'POST', ...staff }) });
  const apply = useMutation({
    mutationFn: () => api<BulkResult>(`${url}&apply=true`, { method: 'POST', ...staff }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'gate-impact'] }),
  });
  const d = apply.data ?? preview.data;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Apply instalments to invoices — {year}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Every annual invoice already issued for {year} takes the instalments of its programme&apos;s approved fee structure. Each invoice keeps its total;
          what a student has paid fills the earliest instalment first. Nobody is billed again.
        </Typography>
        <ErrorAlert error={preview.error ?? apply.error} />
        {(preview.isLoading || apply.isPending) && <LinearProgress sx={{ my: 1 }} />}
        {d && (apply.data
          ? <Alert severity="success">{d.invoicesChanged} invoice{d.invoicesChanged === 1 ? '' : 's'} in {d.done} fee structure{d.done === 1 ? '' : 's'} now follow the instalments.</Alert>
          : <Typography><strong>{d.invoicesChanged}</strong> invoice{d.invoicesChanged === 1 ? '' : 's'} in {d.done} fee structure{d.done === 1 ? '' : 's'} would change{d.skipped.length ? `; ${d.skipped.length} left as they are:` : '.'}</Typography>)}
        {d && <Skipped list={d.skipped} />}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{apply.data ? 'Close' : 'Cancel'}</Button>
        {!apply.data && <Button variant="contained" disabled={!d || !d.invoicesChanged || apply.isPending} onClick={() => apply.mutate()}>
          {d?.invoicesChanged ? `Apply to ${d.invoicesChanged} invoice${d.invoicesChanged === 1 ? '' : 's'}` : 'Nothing to change'}</Button>}
      </DialogActions>
    </Dialog>
  );
}

function GatesTab() {
  const qc = useQueryClient();
  const { isBursar } = useRoles();
  const gates = useQuery({ queryKey: ['staff', 'gates'], queryFn: () => api<ClearanceGateRule[]>('/api/finance/clearance-gates', staff) });
  const [edits, setEdits] = useState<Record<string, ClearanceGateRule>>({});
  const [looking, setLooking] = useState<string>('REGISTRATION');
  const save = useMutation({
    mutationFn: (g: ClearanceGateRule) => api<ClearanceGateRule[]>(`/api/finance/clearance-gates/${g.gate}`, { method: 'PUT', ...staff, body: g }),
    onSuccess: (d, g) => { qc.setQueryData(['staff', 'gates'], d); setEdits((e) => { const n = { ...e }; delete n[g.gate]; return n; }); },
  });
  if (gates.isLoading) return <Loading />;
  return (
    <Card>
      <CardContent sx={{ pb: 0 }}>
        <Typography variant="body2" color="text.secondary">What must be paid of the year's fees before each step. A rule can require a share of the annual fees, the whole first instalment, or both.</Typography>
      </CardContent>
      <TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Step</TableCell><TableCell>Enabled</TableCell><TableCell>Minimum paid</TableCell><TableCell>First instalment</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {gates.data?.map((g0) => {
            const g = edits[g0.gate] ?? g0;
            const set = (p: Partial<ClearanceGateRule>) => setEdits({ ...edits, [g0.gate]: { ...g, ...p } });
            return (
              <TableRow key={g.gate}>
                <TableCell>
                  <Typography component="div">{humanise(g.gate)} {g.appliedNow ? <Chip size="small" color="primary" variant="outlined" label="In use" /> : <Chip size="small" variant="outlined" label="Applies when the module is in use" />}</Typography>
                  <Typography variant="caption" color="text.secondary">{GATE_TEXT[g.gate]}</Typography>
                </TableCell>
                <TableCell><Switch checked={g.enabled} disabled={!isBursar} onChange={(e) => set({ enabled: e.target.checked })} /></TableCell>
                <TableCell sx={{ width: 140 }}><TextField fullWidth={false} size="small" value={g.minPercentPaid} disabled={!isBursar || !g.enabled}
                  onChange={(e) => set({ minPercentPaid: Math.min(100, Number(e.target.value.replace(/[^\d.]/g, '')) || 0) })}
                  slotProps={{ input: { endAdornment: <InputAdornment position="end">%</InputAdornment> } }} /></TableCell>
                <TableCell><FormControlLabel control={<Checkbox checked={g.firstInstalmentRequired} disabled={!isBursar || !g.enabled} onChange={(e) => set({ firstInstalmentRequired: e.target.checked })} />} label="Required" /></TableCell>
                <TableCell align="right">
                  <Stack direction="row" spacing={1} justifyContent="flex-end">
                    <Button size="small" variant={looking === g.gate ? 'outlined' : 'text'} onClick={() => setLooking(g.gate)}>Who clears</Button>
                    {isBursar && edits[g0.gate] && <Button size="small" variant="contained" disabled={save.isPending} onClick={() => save.mutate(g)}>Save</Button>}
                  </Stack>
                </TableCell>
              </TableRow>
            );
          })}
        </TableBody>
      </Table></TableContainer>
      <CardContent><ErrorAlert error={save.error} /></CardContent>
      {(() => {
        const g0 = gates.data?.find((x) => x.gate === looking);
        if (!g0) return null;
        const g = edits[g0.gate] ?? g0;
        // b232: without an Examination rule, the year's fees must be paid in full to sit an examination
        const off = !g.enabled || (Number(g.minPercentPaid) === 0 && !g.firstInstalmentRequired);
        const exam = g.gate === 'EXAMINATION' && off;
        return <GateImpact step={humanise(g.gate)} minPercent={exam ? 100 : off ? 0 : g.minPercentPaid} firstInstalment={!off && g.firstInstalmentRequired}
          edited={!!edits[g0.gate]} isBursar={isBursar} note={exam ? 'With no Examination rule, the year\'s fees must be paid in full to sit an examination: that is what is counted.' : undefined} />;
      })()}
    </Card>
  );
}

/** b242: how many current students the rule (as edited, before saving) would clear now, against plain alternatives and per programme. */
function GateImpact({ step, minPercent, firstInstalment, edited, note, isBursar }: { step: string; minPercent: number; firstInstalment: boolean; edited: boolean; note?: string; isBursar: boolean }) {
  const [splitting, setSplitting] = useState(false);
  const q = useQuery({
    queryKey: ['staff', 'gate-impact', minPercent, firstInstalment],
    queryFn: () => api<ClearanceImpact>(`/api/finance/clearance-gates/impact?minPercent=${minPercent}&firstInstalment=${firstInstalment}`, staff),
  });
  const d = q.data;
  const full = d?.programmes.filter((p) => (p.firstInstalmentPercent ?? 0) >= 100) ?? [];
  return (
    <CardContent sx={{ borderTop: 1, borderColor: 'divider' }}>
      <Typography variant="subtitle1" fontWeight={700}>Who {step.toLowerCase()} clears{edited ? ' with the rule as changed (not saved yet)' : ''}</Typography>
      <ErrorAlert error={q.error} />
      {q.isLoading && <LinearProgress sx={{ my: 1 }} />}
      {d && (
        <>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
            {d.academicYear} fees, {d.students} current students (admitted or studying), as paid today{d.noInvoice ? `; ${d.noInvoice} have no fees invoice yet and are not cleared` : ''}.
            {note ? ` ${note}` : ''}
          </Typography>
          <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
            <Chip color="primary" label={`This rule: ${d.rule.cleared} cleared · ${d.rule.notCleared} not`} sx={{ fontWeight: 700 }} />
            {d.others.map((o) => <Chip key={o.label} variant="outlined" label={`${o.label}: ${o.cleared} cleared`} />)}
          </Stack>
          {full.length > 0 && firstInstalment && (
            <Alert severity="warning" sx={{ mb: 2 }} action={isBursar && <Button color="inherit" size="small" sx={{ whiteSpace: 'nowrap' }} onClick={() => setSplitting(true)}>Split into instalments</Button>}>
              {full.length === 1 ? 'One programme puts' : `${full.length} programmes put`} the whole year&apos;s fees in the first instalment (marked below), so there
              &quot;the first instalment&quot; means paying everything. Split their fee structures into instalments, or ask for a share of the fees instead.
            </Alert>
          )}
          {splitting && <SplitStructuresDialog yearId={d.academicYearId} year={d.academicYear} onClose={() => setSplitting(false)} />}
          <TableContainer><Table size="small">
            <TableHead><TableRow>
              <TableCell>Programme</TableCell><TableCell align="right">Students</TableCell><TableCell align="right">Fees for the year</TableCell>
              <TableCell align="right">In the first instalment</TableCell><TableCell align="right">Cleared by this rule</TableCell>
              <TableCell align="right">With 50% only</TableCell><TableCell align="right">Paid in full</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {d.programmes.map((p) => (
                <TableRow key={p.code}>
                  <TableCell><Typography variant="body2">{p.name}</Typography><Typography variant="caption" color="text.secondary">{[pcodeOnly(p.code), p.noInvoice ? `${p.noInvoice} not billed` : ''].filter(Boolean).join(' · ')}</Typography></TableCell>
                  <TableCell align="right">{p.students}</TableCell>
                  <TableCell align="right">{p.typicalFees == null ? '—' : formatTzs(p.typicalFees)}</TableCell>
                  <TableCell align="right" sx={{ color: (p.firstInstalmentPercent ?? 0) >= 100 ? 'warning.main' : undefined, fontWeight: (p.firstInstalmentPercent ?? 0) >= 100 ? 700 : undefined }}>
                    {p.firstInstalmentPercent == null ? '—' : `${p.firstInstalmentPercent}%`}</TableCell>
                  <TableCell align="right" sx={{ fontWeight: 700 }}>{p.clearedByRule}</TableCell>
                  <TableCell align="right">{p.clearedByHalf}</TableCell>
                  <TableCell align="right">{p.paidInFull}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table></TableContainer>
        </>
      )}
    </CardContent>
  );
}

// ============================================================ reports

function Tile({ label, value, tone, small }: { label: string; value: ReactNode; tone?: 'success' | 'warning' | 'error'; small?: boolean }) {
  return (
    <Grid size={{ xs: 6, md: 'grow' }}>
      <Card sx={{ height: '100%' }}><CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: small ? 17 : 22, whiteSpace: 'nowrap', color: tone ? `${tone}.main` : undefined }}>{value}</Typography>
      </CardContent></Card>
    </Grid>
  );
}

function CollectionsTab() {
  const today = new Date();
  const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  const [from, setFrom] = useState(iso(new Date(today.getFullYear(), today.getMonth(), 1)));
  const [to, setTo] = useState(iso(today));
  const [dlError, setDlError] = useState<unknown>(null);
  const report = useQuery({
    queryKey: ['staff', 'collections', from, to], enabled: !!from && !!to,
    queryFn: () => api<CollectionsReport>(`/api/finance/reports/collections?from=${from}&to=${to}`, staff),
  });
  const r = report.data;
  return (
    <>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }} alignItems={{ sm: 'center' }}>
        <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <Box sx={{ flex: 1 }} />
        <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/finance/reports/collections.csv?from=${from}&to=${to}`, 'staff', `collections-${from}-to-${to}.csv`).catch(setDlError)}>CSV</Button>
      </Stack>
      <ErrorAlert error={report.error ?? dlError} />
      {report.isLoading && <Loading />}
      {r && (
        <Stack spacing={2.5}>
          <Grid container spacing={1.5}>
            <Tile label="Collected" value={formatTzs(r.total)} tone="success" />
            <Tile label="Payments" value={r.payments} />
            <Tile label="Held as credit" value={formatTzs(r.credit)} />
          </Grid>
          <Grid container spacing={2.5}>
            <Grid size={{ xs: 12, md: 7 }}>
              <Card><CardContent><Typography variant="h6" sx={{ mb: 1 }}>By fee item</Typography>
                <AmountTable rows={r.byFeeItem} total={r.total} />
              </CardContent></Card>
            </Grid>
            <Grid size={{ xs: 12, md: 5 }}>
              <Card><CardContent><Typography variant="h6" sx={{ mb: 1 }}>By day</Typography>
                <AmountTable rows={r.byDay} total={r.total} dates />
              </CardContent></Card>
            </Grid>
          </Grid>
        </Stack>
      )}
    </>
  );
}

function AmountTable({ rows, total, dates }: { rows: CollectionsReport['byFeeItem']; total: number; dates?: boolean }) {
  if (!rows.length) return <Typography color="text.secondary">No payments in this period.</Typography>;
  return (
    <Table size="small">
      <TableBody>
        {rows.map((a) => (
          <TableRow key={a.key}>
            <TableCell>{dates ? formatDate(a.label) : a.label}{!dates && <Typography variant="caption" color="text.secondary" display="block">{a.key}</Typography>}</TableCell>
            <TableCell align="right">{a.count}</TableCell>
            <TableCell align="right">{formatTzs(a.amount)}</TableCell>
            <TableCell align="right" sx={{ color: 'text.secondary', width: 60 }}>{total ? `${Math.round((a.amount / total) * 100)}%` : ''}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

function DebtorsTab() {
  const { years, yearId, setYearId } = useYears();
  const [dlError, setDlError] = useState<unknown>(null);
  // b221: optionally only the invoices issued between two days
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const dates = `${from ? `&from=${from}` : ''}${to ? `&to=${to}` : ''}`;
  const report = useQuery({
    queryKey: ['staff', 'debtors', yearId, from, to], enabled: yearId != null,
    queryFn: () => api<DebtorsReport>(`/api/finance/reports/debtors?academicYearId=${yearId}${dates}`, staff),
  });
  const r = report.data;
  return (
    <>
      <Stack direction="row" spacing={1.5} useFlexGap flexWrap="wrap" sx={{ mb: 2 }} alignItems="center">
        <TextField fullWidth={false} select size="small" label="Academic year" value={yearId ?? ''} onChange={(e) => setYearId(Number(e.target.value))} sx={{ minWidth: 200 }}>
          {years.data?.map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
        </TextField>
        <TextField fullWidth={false} size="small" type="date" label="Invoiced from" value={from} onChange={(e) => setFrom(e.target.value)}
          sx={{ width: 170 }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: to || undefined } }} />
        <TextField fullWidth={false} size="small" type="date" label="Invoiced to" value={to} onChange={(e) => setTo(e.target.value)}
          sx={{ width: 170 }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { min: from || undefined } }} />
        <Box sx={{ flex: 1 }} />
        <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/finance/reports/debtors.csv?academicYearId=${yearId}${dates}`, 'staff', 'debtors.csv').catch(setDlError)}>CSV</Button>
      </Stack>
      <ErrorAlert error={report.error ?? dlError} />
      {report.isLoading && <Loading />}
      {r && (
        <Stack spacing={2.5}>
          <Grid container spacing={1.5}>
            <Tile small label="Owed in total" value={formatTzs(r.totalBalance)} tone={r.totalBalance ? 'warning' : undefined} />
            {r.byBucket.map((b) => <Tile small key={b.key} label={`${b.label} (${b.count})`} value={formatTzs(b.amount)} tone={b.key === 'OVER_90' && b.amount ? 'error' : undefined} />)}
          </Grid>
          <Card><TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Payer</TableCell><TableCell>Invoice</TableCell><TableCell align="right">Billed</TableCell><TableCell align="right">Paid</TableCell>
              <TableCell align="right">Balance</TableCell><TableCell>Due</TableCell><TableCell>Ageing</TableCell></TableRow></TableHead>
            <TableBody>
              {r.rows.map((d) => (
                <TableRow key={d.invoiceId}>
                  <TableCell>{d.payerName}<Typography variant="caption" color="text.secondary" display="block">{d.registrationNo ?? 'Applicant (not yet handed over)'}{d.phone ? ` · ${d.phone}` : ''}</Typography></TableCell>
                  <TableCell>{d.invoiceNo}<Typography variant="caption" color="text.secondary" display="block">{d.description}</Typography></TableCell>
                  <TableCell align="right">{formatTzs(d.total)}</TableCell>
                  <TableCell align="right">{formatTzs(d.paid)}</TableCell>
                  <TableCell align="right"><strong>{formatTzs(d.balance)}</strong></TableCell>
                  <TableCell>{formatDate(d.dueDate)}</TableCell>
                  <TableCell><Chip size="small" color={d.bucket === 'NOT_DUE' ? 'default' : d.bucket === 'OVER_90' ? 'error' : 'warning'}
                    label={d.bucket === 'NOT_DUE' ? 'Not yet due' : `${d.daysOverdue} days overdue`} /></TableCell>
                </TableRow>
              ))}
              {!r.rows.length && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 2 }}>Nobody owes fees for this academic year.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table></TableContainer></Card>
        </Stack>
      )}
    </>
  );
}

// ============================================================ shared: a student's fees (used on the student record)

export function StatusChip({ status }: { status: string }) {
  return <Chip size="small" color={statusColour(status)} label={humanise(status)} />;
}
