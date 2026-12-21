// Part of the FinancePages pages (split from FinancePages.tsx in b419, review R-10).
import { useWords } from '../../../components/schoolWords';
import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import ReceiptLongIcon from '@mui/icons-material/ReceiptLong';
import { Alert, Box, Button, Card, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, InputAdornment, LinearProgress, MenuItem, Stack, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDate, formatDateTime, formatTzs } from '../../../api/client';
import type { FeeItem, FeeStructure, Programme } from '../../../api/types';
import { JobProgress, useJob, useJobAction } from '../../../components/JobProgress';
import { ErrorAlert, Loading, PageTitle, humanise } from '../../../components/common';
import { useInstitution } from '../../../components/InstitutionContext';
import InstalmentsTab from '../InstalmentsTab';
import PaymentMethodsTab from '../PaymentMethodsTab';
import { NamedListTab, useCategories } from '../StructurePages';
import ReconciliationTab from '../ReconciliationTab';
import { IntakeSelect } from '../../../components/YearIntakeFilter';
import { RemarkField } from '../../../components/RemarkField';
import { useSearchParams } from 'react-router-dom';
import { WaiversPage } from '../FinanceOverviewPages';
import ChargesTab from '../ChargesTab';
import BankStatementTab from '../BankStatementTab';
import { PaymentHistoryTab, ProgrammeReportsTab } from '../StudentAccountsTabs';
import { BulkResult, staff, useRoles, useYears } from './shared';
import { ApplyAllDialog, ApplyInstalmentsDialog, CollectionsTab, DebtorsTab, GatesTab, ItemsTab, SplitStructuresDialog } from './ItemsTab';

type TabKey = 'structures' | 'items' | 'categories' | 'instalments' | 'gates' | 'collections' | 'history' | 'reports' | 'debtors' | 'reconciliation' | 'methods' | 'charges' | 'waivers' | 'statements';

const SETUP_TABS: TabKey[] = ['structures', 'items', 'categories', 'instalments', 'gates', 'methods'];

const COLLECTION_TABS: TabKey[] = ['collections', 'history', 'reports', 'debtors', 'reconciliation', 'statements', 'charges', 'waivers'];

/**
 * Bursar's office (BP-06), in two pages (b196): fee setup (fee structures, items, categories, instalments, clearance rules, payment
 * methods) and collections (what came in, debtors, reconciliation, one-off charges, waivers, refunds, write-offs and transfers).
 */
export default function FinancePage({ section = 'setup' }: { section?: 'setup' | 'collections' }) {
  const w = useWords(); // b440: a school's words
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
          : w('Fee structures approved by the Bursar, fee items, student categories, instalments, clearance rules and the college’s mobile money and bank accounts.')} />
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
          <Tab key="reports" value="reports" label={w('Programme reports')} />,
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

function StructuresTab() {
  const w = useWords(); // b440: a school's words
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
  const approveAll = useJobAction<BulkResult>(() => `/api/finance/fee-structures/approve-drafts?academicYearId=${yearId}`, {
    onDone: (r) => { refresh(); setNotice(`${r.done} draft${r.done === 1 ? '' : 's'} approved.`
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
      {approveAll.bar}
      {runJob.job && runJob.job.state !== 'DONE' && <Box sx={{ mb: 2 }}><JobProgress job={runJob.job} note="You can leave this page; the billing run carries on." /></Box>}
      {notice && <Alert severity="success" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}
      <Card>
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>{w('Programme')}</TableCell><TableCell align="center">Year</TableCell><TableCell align="center">Version</TableCell><TableCell>Status</TableCell>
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
                placeholder={w('e.g. Entered for the wrong programme')} slotProps={{ htmlInput: { maxLength: 300 } }} />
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
