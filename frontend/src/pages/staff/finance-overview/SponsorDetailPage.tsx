// Part of the FinanceOverviewPages pages (split from FinanceOverviewPages.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DownloadIcon from '@mui/icons-material/Download';
import UploadIcon from '@mui/icons-material/UploadFile';
import { Alert, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Typography, FormControlLabel, Switch } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime, formatTzs, upload } from '../../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../../components/common';
import { useRoles } from '../MarksPages';
import { StaffLink } from '../../../components/StaffLink';
import { useGepg } from '../../../components/HowToPay';
import { pcode } from '../../../components/programmeCodes';
import { Adjustment, BURSAR, BURSARY, FinanceSettings, KIND_LABEL, KIND_NAME, Scheme, SponsorRow, pct, schemeText, staff, today } from './shared';
import { Kpi, SponsorDialog } from './FinanceOverviewPage';
import { AdjustmentDialog, DecideDialog, PaidDialog } from './AdjustmentDialog';

interface SponsorshipView { id: number; studentId: number; registrationNo: string; studentName: string; programmeCode: string; academicYear: string; coveragePercent: number;
  capAmount?: number; feeItemCodes: string[]; reference?: string; status: 'ACTIVE' | 'ENDED'; share: number; invoiced: number; paid: number; outstanding: number; note?: string }

interface SponsorInvoice { id: number; invoiceNo: string; description: string; total: number; paid: number; balance: number; status: string; controlNo?: string;
  controlNoExpiresAt?: string; createdAt: string; students: number }

interface SponsorDetail { sponsor: SponsorRow; years: { id: number; code: string }[]; academicYearId?: number; sponsorships: SponsorshipView[]; invoices: SponsorInvoice[];
  shares: number; invoiced: number; paid: number; balance: number; notYetInvoiced: number; canManage: boolean }

export function SponsorDetailPage() {
  const gepg = useGepg();
  const { id } = useParams();
  const can = useRoles();
  const qc = useQueryClient();
  const [yearId, setYearId] = useState<number | ''>('');
  const [adding, setAdding] = useState(false);
  const [importing, setImporting] = useState(false);
  const [editing, setEditing] = useState(false);
  const [remitting, setRemitting] = useState<SponsorInvoice | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [err, setErr] = useState<unknown>(null);
  const q = useQuery({ queryKey: ['staff', 'sponsor', id, yearId], queryFn: () => api<SponsorDetail>(`/api/finance/sponsors/${id}${yearId ? `?academicYearId=${yearId}` : ''}`, staff) });
  const d = q.data;
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff'] });
  const invoice = useMutation({
    mutationFn: () => api<{ invoiceNo: string; students: number; amount: number; skipped: string[] }>(`/api/finance/sponsors/${id}/invoices`, { ...staff, method: 'POST', body: { academicYearId: d!.academicYearId } }),
    onSuccess: (r) => { setNotice(`Invoice ${r.invoiceNo} for ${r.students} student(s), ${formatTzs(r.amount)}.${r.skipped.length ? ` Not included: ${r.skipped.join('; ')}.` : ''}`); refresh(); },
  });
  const end = useMutation({ mutationFn: (sid: number) => api(`/api/finance/sponsorships/${sid}/end`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const control = useMutation({ mutationFn: (iid: number) => api(`/api/finance/sponsor-invoices/${iid}/control-number`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const officer = can(['SPONSOR_OFFICER']) && !can([...BURSARY, 'MANAGEMENT_VIEWER', 'AUDITOR']);
  return (
    <>
      {!officer && <Button component={StaffLink} to="/staff/sponsors" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Sponsors</Button>}
      <ErrorAlert error={q.error ?? invoice.error ?? end.error ?? control.error ?? err} />
      {q.isLoading && <Loading />}
      {d && (
        <>
          <PageTitle title={d.sponsor.name} subtitle={`${d.sponsor.code} · ${KIND_LABEL[d.sponsor.kind]}${d.sponsor.contactName ? ` · ${d.sponsor.contactName}` : ''}${d.sponsor.contactPhone ? ` · ${d.sponsor.contactPhone}` : ''}`}
            action={(
              <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" justifyContent="flex-end">
                <TextField fullWidth={false} select size="small" label="Academic year" value={yearId || d.academicYearId || ''} onChange={(e) => setYearId(Number(e.target.value))} sx={{ minWidth: 150 }}>
                  {d.years.map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
                </TextField>
                <Button startIcon={<DownloadIcon />} onClick={() => download(`/api/finance/sponsors/${id}/statement.xlsx?academicYearId=${d.academicYearId}`, 'staff', `sponsor-statement-${d.sponsor.code}.xlsx`).catch(setErr)}>Statement</Button>
                {d.canManage && <Button onClick={() => setEditing(true)}>Edit</Button>}
                {d.canManage && <Button variant="contained" onClick={() => invoice.mutate()} disabled={invoice.isPending || d.notYetInvoiced <= 0}>Invoice the sponsor</Button>}
              </Stack>
            )} />
          {notice && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setNotice(null)}>{notice}</Alert>}
          <Grid container spacing={2} sx={{ mb: 2.5 }}>
            <Kpi label="Students" value={d.sponsorships.filter((x) => x.status === 'ACTIVE').length} />
            <Kpi label="Sponsor's shares" value={formatTzs(d.shares)} hint={d.notYetInvoiced > 0 ? `${formatTzs(d.notYetInvoiced)} not invoiced yet` : 'Nothing left to invoice'} />
            <Kpi label="Invoiced" value={formatTzs(d.invoiced)} />
            <Kpi label="Paid" value={formatTzs(d.paid)} />
            <Kpi label="Owed" value={formatTzs(d.balance)} tone={d.balance > 0 ? 'warning.main' : undefined} />
          </Grid>
          <Card sx={{ mb: 2.5 }}>
            <CardContent sx={{ pb: 0 }}>
              <Stack direction="row" justifyContent="space-between" alignItems="center">
                <Typography variant="h6">Sponsored students</Typography>
                {d.canManage && <Stack direction="row" spacing={1}>
                  <Button size="small" startIcon={<UploadIcon />} onClick={() => setImporting(true)}>Import list</Button>
                  <Button size="small" startIcon={<AddIcon />} onClick={() => setAdding(true)}>Add student</Button>
                </Stack>}
              </Stack>
            </CardContent>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow>
                  <TableCell>Student</TableCell><TableCell>Covers</TableCell><TableCell align="right">Share</TableCell>
                  <TableCell align="right">Invoiced</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Outstanding</TableCell>{d.canManage && <TableCell />}
                </TableRow></TableHead>
                <TableBody>
                  {d.sponsorships.map((x) => (
                    <TableRow key={x.id} sx={{ opacity: x.status === 'ENDED' ? 0.55 : 1 }}>
                      <TableCell>
                        <Typography variant="body2" sx={{ fontWeight: 600 }}>{x.studentName}</Typography>
                        <Typography variant="caption" color="text.secondary">{x.registrationNo} · {pcode(x.programmeCode)}{x.reference ? ` · ref ${x.reference}` : ''}</Typography>
                        {x.note && <Typography variant="caption" color="warning.main" display="block">{x.note}</Typography>}
                      </TableCell>
                      <TableCell>
                        <Typography variant="body2">{pct(x.coveragePercent)} of {x.feeItemCodes.length ? x.feeItemCodes.join(', ') : 'all fees'}</Typography>
                        {x.capAmount && <Typography variant="caption" color="text.secondary">up to {formatTzs(x.capAmount)}</Typography>}
                        {x.status === 'ENDED' && <Chip size="small" label="Ended" sx={{ ml: 1, height: 20 }} />}
                      </TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(x.share)}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(x.invoiced)}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(x.paid)}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(x.outstanding)}</TableCell>
                      {d.canManage && <TableCell align="right">{x.status === 'ACTIVE' && <Button size="small" color="inherit" onClick={() => end.mutate(x.id)}>End</Button>}</TableCell>}
                    </TableRow>
                  ))}
                  {!d.sponsorships.length && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 1 }}>No students sponsored this year.</Typography></TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
          <Card>
            <CardContent sx={{ pb: 0 }}><Typography variant="h6">Sponsor invoices</Typography></CardContent>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow>
                  <TableCell>Invoice</TableCell><TableCell align="right">Total</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Balance</TableCell>
                  <TableCell>{gepg ? 'Control number' : 'Payment reference'}</TableCell><TableCell />
                </TableRow></TableHead>
                <TableBody>
                  {d.invoices.map((i) => (
                    <TableRow key={i.id}>
                      <TableCell>
                        <Typography variant="body2" sx={{ fontWeight: 600 }}>{i.invoiceNo}</Typography>
                        <Typography variant="caption" color="text.secondary">{i.description} · {formatDate(i.createdAt)}</Typography>
                      </TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(i.total)}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(i.paid)}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{i.status === 'PAID' ? <Chip size="small" color="success" label="Paid" /> : formatTzs(i.balance)}</TableCell>
                      <TableCell sx={{ fontFamily: 'ui-monospace, Menlo, Consolas, monospace' }}>
                        {i.controlNo ?? (i.status !== 'PAID' && <Button size="small" onClick={() => control.mutate(i.id)} disabled={control.isPending}>{gepg ? 'Get control number' : 'Get payment reference'}</Button>)}
                      </TableCell>
                      <TableCell align="right">{d.canManage && i.status !== 'PAID' && <Button size="small" onClick={() => setRemitting(i)}>Record bank payment</Button>}</TableCell>
                    </TableRow>
                  ))}
                  {!d.invoices.length && <TableRow><TableCell colSpan={6}><Typography color="text.secondary" sx={{ py: 1 }}>No sponsor invoices this year.</Typography></TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
            <CardContent><Typography variant="caption" color="text.secondary">{gepg ? 'As the sponsor pays (by GePG control number or bank transfer), each' : 'As the sponsor pays (by payment reference or bank transfer), each'} student's share moves onto that student's invoice. Until then, the share invoiced to the sponsor counts towards the student's clearance.</Typography></CardContent>
          </Card>
          {adding && d.academicYearId && <SponsorshipDialog sponsorId={d.sponsor.id} yearId={d.academicYearId} onClose={() => setAdding(false)} onDone={refresh} />}
          {importing && d.academicYearId && <ImportDialog sponsorId={d.sponsor.id} yearId={d.academicYearId} onClose={() => setImporting(false)} onDone={refresh} />}
          {editing && <SponsorDialog sponsor={d.sponsor} onClose={() => setEditing(false)} />}
          {remitting && <RemittanceDialog invoice={remitting} onClose={() => setRemitting(null)} onDone={() => { setRemitting(null); setNotice('Bank payment recorded and moved onto the students\' invoices.'); refresh(); }} />}
        </>
      )}
    </>
  );
}

function SponsorshipDialog({ sponsorId, yearId, onClose, onDone }: { sponsorId: number; yearId: number; onClose: () => void; onDone: () => void }) {
  const [regNo, setRegNo] = useState('');
  const [percent, setPercent] = useState('100');
  const [cap, setCap] = useState('');
  const [items, setItems] = useState('');
  const [ref, setRef] = useState('');
  const save = useMutation({
    mutationFn: () => api(`/api/finance/sponsors/${sponsorId}/sponsorships`, { ...staff, method: 'POST', body: { registrationNo: regNo.trim(), academicYearId: yearId,
      coveragePercent: Number(percent), capAmount: cap ? Number(cap) : undefined, feeItemCodes: items ? items.split(',').map((x) => x.trim()).filter(Boolean) : [], reference: ref || undefined } }),
    onSuccess: () => { onDone(); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Add a sponsored student</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Grid container spacing={1.5} sx={{ mt: 0.5 }}>
          <Grid size={12}><TextField fullWidth size="small" label="Registration number" value={regNo} onChange={(e) => setRegNo(e.target.value)} /></Grid>
          <Grid size={{ xs: 6 }}><TextField fullWidth size="small" type="number" label="Share (%)" value={percent} onChange={(e) => setPercent(e.target.value)} slotProps={{ htmlInput: { min: 1, max: 100 } }} /></Grid>
          <Grid size={{ xs: 6 }}><TextField fullWidth size="small" type="number" label="Up to (TZS, optional)" value={cap} onChange={(e) => setCap(e.target.value)} /></Grid>
          <Grid size={12}><TextField fullWidth size="small" label="Fee items covered (codes, optional)" placeholder="e.g. TUITION, EXAM" helperText="Leave empty for every fee item" value={items} onChange={(e) => setItems(e.target.value)} /></Grid>
          <Grid size={12}><TextField fullWidth size="small" label="Reference (optional)" placeholder="e.g. loan or form IV index number" value={ref} onChange={(e) => setRef(e.target.value)} /></Grid>
        </Grid>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={() => save.mutate()} disabled={!regNo.trim() || !percent || save.isPending}>Add</Button></DialogActions>
    </Dialog>
  );
}

function ImportDialog({ sponsorId, yearId, onClose, onDone }: { sponsorId: number; yearId: number; onClose: () => void; onDone: () => void }) {
  const [text, setText] = useState('registrationNo,coveragePercent,capAmount,reference\n');
  const [result, setResult] = useState<{ created: number; skipped: number; errors: { row: number; message: string }[] } | null>(null);
  const [err, setErr] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const send = async () => {
    setBusy(true);
    setErr(null);
    try {
      const file = new File([text], 'list.csv', { type: 'text/csv' });
      const r = await upload<{ created: number; skipped: number; errors: { row: number; message: string }[] }>(`/api/finance/sponsors/${sponsorId}/import?academicYearId=${yearId}`, 'staff', file);
      setResult(r);
      onDone();
    } catch (e) {
      setErr(e);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Import a beneficiary list</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>Paste the list (e.g. HESLB's beneficiaries) as CSV, or load a file. Columns: registration number, share %, cap amount (optional), reference (optional).</Typography>
        <Button component="label" size="small" startIcon={<UploadIcon />} sx={{ mb: 1 }}>Load a CSV file<input hidden type="file" accept=".csv,text/csv" onChange={async (e) => {
          const f = e.target.files?.[0];
          if (f) setText(await f.text());
        }} /></Button>
        <TextField fullWidth multiline minRows={8} value={text} onChange={(e) => setText(e.target.value)} slotProps={{ htmlInput: { style: { fontFamily: 'ui-monospace, Menlo, Consolas, monospace', fontSize: 13 } } }} />
        <ErrorAlert error={err} />
        {result && (
          <Alert severity={result.errors.length ? 'warning' : 'success'} sx={{ mt: 1.5 }}>
            {result.created} added, {result.skipped} already on the list.
            {result.errors.map((e) => <div key={e.row}>Row {e.row}: {e.message}</div>)}
          </Alert>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button><Button variant="contained" onClick={send} disabled={busy || text.trim().split('\n').length < 2}>Import</Button></DialogActions>
    </Dialog>
  );
}

function RemittanceDialog({ invoice, onClose, onDone }: { invoice: SponsorInvoice; onClose: () => void; onDone: () => void }) {
  const [amount, setAmount] = useState(String(invoice.balance));
  const [ref, setRef] = useState('');
  const [on, setOn] = useState(today());
  const save = useMutation({ mutationFn: () => api(`/api/finance/sponsor-invoices/${invoice.id}/remittances`, { ...staff, method: 'POST', body: { amount: Number(amount), reference: ref.trim(), paidOn: on } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Bank payment for {invoice.invoiceNo}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField size="small" type="number" label="Amount (TZS)" value={amount} onChange={(e) => setAmount(e.target.value)} helperText={`Balance ${formatTzs(invoice.balance)}`} />
          <TextField size="small" label="Bank reference" value={ref} onChange={(e) => setRef(e.target.value)} />
          <TextField size="small" type="date" label="Paid on" value={on} onChange={(e) => setOn(e.target.value)} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: today() } }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={() => save.mutate()} disabled={!ref.trim() || !Number(amount) || save.isPending}>Record</Button></DialogActions>
    </Dialog>
  );
}

const ORIGIN_LABEL: Record<NonNullable<Adjustment['origin']>, string> = {
  STATUS_CHANGE: 'Raised after a status change', HOSTEL_CHANGE: 'Raised after a hostel bed change', HOSTEL_CHECKOUT: 'Raised at hostel check-out',
  HOSTEL_CANCEL: 'Raised when a paid hostel bed was cancelled', CLEARANCE: 'Caution money, raised when clearance was complete',
};

const ADJ_STATUS: Record<Adjustment['status'], { label: string; colour: 'default' | 'info' | 'warning' | 'success' | 'error' }> = {
  PENDING: { label: 'Waiting for the Bursar', colour: 'warning' }, ENDORSED: { label: 'Waiting for the Principal', colour: 'info' },
  FEE_DUE: { label: 'Approved · waiting for payment', colour: 'warning' },
  APPROVED: { label: 'Approved', colour: 'success' }, REJECTED: { label: 'Rejected', colour: 'error' }, PAID: { label: 'Paid out', colour: 'success' },
};

export function WaiversPage({ embedded = false }: { embedded?: boolean } = {}) {
  const can = useRoles();
  const qc = useQueryClient();
  const [tab, setTab] = useState<'open' | 'all' | 'schemes'>('open');
  const [creating, setCreating] = useState(false);
  const [deciding, setDeciding] = useState<{ a: Adjustment; approve: boolean } | null>(null);
  const [paying, setPaying] = useState<Adjustment | null>(null);
  const list = useQuery({ queryKey: ['staff', 'adjustments', tab], enabled: tab !== 'schemes', queryFn: () => api<Adjustment[]>(`/api/finance/adjustments${tab === 'open' ? '?open=true' : ''}`, staff) });
  const settings = useQuery({ queryKey: ['staff', 'finance-settings'], queryFn: () => api<FinanceSettings>('/api/finance/settings', staff) });
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff'] });
  const applyNow = useMutation({ mutationFn: (id: number) => api(`/api/finance/adjustments/${id}/apply`, { ...staff, method: 'POST' }), onSuccess: refresh });
  return (
    <>
      {(() => {
        const subtitle = `Waivers, discounts, scholarships, refunds, write-offs and payment transfers: requested by the bursary with evidence; approved by the Bursar, and by the Principal as well above ${settings.data ? formatTzs(settings.data.approvalThreshold) : 'the threshold'}.`
          + (settings.data?.payerInvoiceRequired ? ' Once approved, the payer named in the request (a sponsor or a parent, not the student) is invoiced the amount; the request is applied to the student when it is paid.' : '');
        const action = <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
          {can(BURSAR) && settings.data && <ThresholdButton value={settings.data} onDone={refresh} />}
          {can(BURSARY) && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setCreating(true)}>New request</Button>}
        </Stack>;
        return embedded
          ? <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'center' }} spacing={2} sx={{ mb: 1.5 }}>
              <Typography variant="body2" color="text.secondary">{subtitle}</Typography>{action}</Stack>
          : <PageTitle title="Waivers, refunds and transfers" subtitle={subtitle} action={action} />;
      })()}
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab value="open" label="Waiting" /><Tab value="all" label="All" /><Tab value="schemes" label="Discount and scholarship schemes" />
      </Tabs>
      <ErrorAlert error={list.error ?? applyNow.error} />
      {list.isLoading && <Loading />}
      {tab === 'schemes' && <SchemesTab canEdit={can(BURSAR)} />}
      {tab !== 'schemes' && list.data && (
        <TableContainer component={Card}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Request</TableCell><TableCell>Student</TableCell><TableCell align="right">Amount</TableCell><TableCell>Stage</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>
              {list.data.map((a) => (
                <TableRow key={a.id}>
                  <TableCell sx={{ maxWidth: 360 }}>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{KIND_NAME[a.kind]} · {a.adjustmentNo}</Typography>
                    {a.schemeName && <Typography variant="caption" display="block">Scheme: {a.schemeName}</Typography>}
                    {a.origin && <Chip size="small" variant="outlined" color="info" label={ORIGIN_LABEL[a.origin]} sx={{ my: 0.25 }} />}
                    <Typography variant="caption" color="text.secondary" display="block">{a.reason}</Typography>
                    {a.kind === 'TRANSFER' && <Typography variant="caption" display="block">Receipt {a.receiptNo}: from {a.invoiceNo} to {a.targetInvoiceNo} ({a.targetPayerName})</Typography>}
                    <Typography variant="caption" color="text.secondary">Evidence: {a.evidenceRef}{a.invoiceNo && a.kind !== 'TRANSFER' ? ` · invoice ${a.invoiceNo}` : ''} · by {a.requestedByName}, {formatDateTime(a.requestedAt)}</Typography>
                  </TableCell>
                  <TableCell><Typography variant="body2">{a.studentName}</Typography><Typography variant="caption" color="text.secondary">{a.registrationNo}</Typography></TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(a.amount)}{a.needsSecondLevel && <Typography variant="caption" color="text.secondary" display="block">two levels</Typography>}</TableCell>
                  <TableCell>
                    <Chip size="small" color={ADJ_STATUS[a.status].colour} label={ADJ_STATUS[a.status].label} variant={a.status === 'PENDING' || a.status === 'ENDORSED' || a.status === 'FEE_DUE' ? 'outlined' : 'filled'} />
                    {a.firstByName && <Typography variant="caption" display="block" color="text.secondary">{a.status === 'REJECTED' && !a.secondByName ? 'Rejected' : 'Approved'} by {a.firstByName}</Typography>}
                    {a.secondByName && <Typography variant="caption" display="block" color="text.secondary">{a.status === 'REJECTED' ? 'Rejected' : 'Approved'} by {a.secondByName}</Typography>}
                    {a.documentNo && <Typography variant="caption" display="block">{a.kind === 'REFUND' ? 'Voucher' : a.kind === 'TRANSFER' ? 'Transfer' : a.kind === 'WRITE_OFF' ? 'Write-off' : 'Credit note'} {a.documentNo}</Typography>}
                    {a.decisionNote && <Typography variant="caption" display="block" color="text.secondary">“{a.decisionNote}”</Typography>}
                    {a.paidReference && <Typography variant="caption" display="block" color="text.secondary">Paid: {a.paidReference}</Typography>}
                    {a.fee != null && <Typography variant="caption" display="block">{a.feePayerType && a.feePayerType !== 'STUDENT' ? `Invoiced to ${a.feePayerName}` : 'Fee'}: {formatTzs(a.fee)} · {a.feeInvoiceNo}{a.feePaid ? ' · paid' : a.feeControlNo ? ` · pay with ${a.feeControlNo}` : ''}</Typography>}
                    {a.applyError && <Typography variant="caption" display="block" color="error.main">Not applied: {a.applyError}</Typography>}
                  </TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    {a.canApprove && <Button size="small" variant="contained" onClick={() => setDeciding({ a, approve: true })}>Approve</Button>}
                    {a.canReject && <Button size="small" color="error" onClick={() => setDeciding({ a, approve: false })}>{a.status === 'FEE_DUE' ? 'Withdraw' : 'Reject'}</Button>}
                    {a.canApplyNow && <Button size="small" variant="contained" disabled={applyNow.isPending} onClick={() => applyNow.mutate(a.id)}>Apply now</Button>}
                    {a.canMarkPaid && <Button size="small" onClick={() => setPaying(a)}>Record payment</Button>}
                  </TableCell>
                </TableRow>
              ))}
              {!list.data.length && <TableRow><TableCell colSpan={5}><Typography color="text.secondary" sx={{ py: 1 }}>{tab === 'open' ? 'Nothing is waiting.' : 'No waivers or refunds yet.'}</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {creating && <AdjustmentDialog onClose={() => setCreating(false)} onDone={() => { setCreating(false); refresh(); }} />}
      {deciding && <DecideDialog a={deciding.a} approve={deciding.approve} onClose={() => setDeciding(null)} onDone={() => { setDeciding(null); refresh(); }} />}
      {paying && <PaidDialog a={paying} onClose={() => setPaying(null)} onDone={() => { setPaying(null); refresh(); }} />}
    </>
  );
}

/** Discount and scholarship schemes the Bursar offers (FR-FIN-08). */
function SchemesTab({ canEdit }: { canEdit: boolean }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'fee-schemes'], queryFn: () => api<Scheme[]>('/api/finance/fee-schemes', staff) });
  const empty = { id: 0, code: '', name: '', kind: 'DISCOUNT' as Scheme['kind'], basis: 'PERCENT' as Scheme['basis'], value: '', feeCategory: '', description: '', active: true };
  const [f, setF] = useState<typeof empty | null>(null);
  const save = useMutation({
    mutationFn: (x: typeof empty) => api(x.id ? `/api/finance/fee-schemes/${x.id}` : '/api/finance/fee-schemes', { ...staff, method: x.id ? 'PUT' : 'POST',
      body: { code: x.code, name: x.name, kind: x.kind, basis: x.basis, value: Number(x.value), feeCategory: x.feeCategory || null, description: x.description || null, active: x.active } }),
    onSuccess: () => { setF(null); qc.invalidateQueries({ queryKey: ['staff', 'fee-schemes'] }); },
  });
  return (
    <>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1.5 }}>
        <Typography variant="body2" color="text.secondary">A scheme works out the amount: a percentage of a fee category (e.g. 10% of tuition) or a fixed sum. Each grant is still approved like a waiver.</Typography>
        {canEdit && <Button variant="contained" startIcon={<AddIcon />} sx={{ flexShrink: 0, ml: 2 }} onClick={() => setF(empty)}>New scheme</Button>}
      </Stack>
      <ErrorAlert error={q.error} />
      <TableContainer component={Card}><Table size="small">
        <TableHead><TableRow><TableCell>Scheme</TableCell><TableCell>Kind</TableCell><TableCell>Gives</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {q.data?.map((x) => (
            <TableRow key={x.id} hover={canEdit} sx={{ cursor: canEdit ? 'pointer' : 'default' }}
              onClick={() => canEdit && setF({ ...x, value: String(x.value), feeCategory: x.feeCategory ?? '', description: x.description ?? '' })}>
              <TableCell><Typography variant="body2" sx={{ fontWeight: 600 }}>{x.name}</Typography><Typography variant="caption" color="text.secondary">{x.code}{x.description ? ` · ${x.description}` : ''}</Typography></TableCell>
              <TableCell>{KIND_NAME[x.kind]}</TableCell><TableCell>{schemeText(x)}</TableCell>
              <TableCell align="right">{!x.active && <Chip size="small" label="Inactive" />}</TableCell>
            </TableRow>
          ))}
          {q.data?.length === 0 && <TableRow><TableCell colSpan={4}><Typography color="text.secondary">No schemes yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table></TableContainer>
      <Dialog open={!!f} onClose={() => setF(null)} fullWidth maxWidth="sm">
        <DialogTitle>{f?.id ? f.name : 'New scheme'}</DialogTitle>
        {f && (
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              <Stack direction="row" spacing={1}>
                <TextField fullWidth={false} size="small" label="Code" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} sx={{ width: 150 }} />
                <TextField size="small" fullWidth label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
              </Stack>
              <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap', '& > .MuiFormControl-root': { flex: '1 1 130px' } }}>
                <TextField select size="small" fullWidth label="Kind" value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value as Scheme['kind'] })}>
                  <MenuItem value="DISCOUNT">Discount</MenuItem><MenuItem value="SCHOLARSHIP">Scholarship</MenuItem>
                </TextField>
                <TextField select size="small" fullWidth label="Basis" value={f.basis} onChange={(e) => setF({ ...f, basis: e.target.value as Scheme['basis'] })}>
                  <MenuItem value="PERCENT">Percentage</MenuItem><MenuItem value="FIXED">Fixed amount</MenuItem>
                </TextField>
                <TextField size="small" fullWidth type="number" label={f.basis === 'PERCENT' ? 'Percent' : 'Amount (TZS)'} value={f.value} onChange={(e) => setF({ ...f, value: e.target.value })} />
              </Stack>
              <TextField select size="small" label="Applies to" value={f.feeCategory} onChange={(e) => setF({ ...f, feeCategory: e.target.value })}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">The whole invoice</MenuItem>
                {['TUITION', 'REGISTRATION', 'EXAMINATION', 'ACCOMMODATION', 'OTHER'].map((c) => <MenuItem key={c} value={c}>{c.charAt(0) + c.slice(1).toLowerCase()} fees only</MenuItem>)}
              </TextField>
              <TextField size="small" label="Description (optional)" value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} />
              <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Offered" />
              <ErrorAlert error={save.error} />
            </Stack>
          </DialogContent>
        )}
        <DialogActions><Button onClick={() => setF(null)}>Cancel</Button>
          <Button variant="contained" disabled={!f?.code || !f?.name.trim() || !Number(f?.value) || save.isPending} onClick={() => f && save.mutate(f)}>Save</Button></DialogActions>
      </Dialog>
    </>
  );
}

/** The approval threshold and (b247) whether every request is first paid for by a payer other than the student. */
function ThresholdButton({ value, onDone }: { value: FinanceSettings; onDone: () => void }) {
  const [open, setOpen] = useState(false);
  const [v, setV] = useState(String(value.approvalThreshold));
  const [payer, setPayer] = useState(!!value.payerInvoiceRequired);
  const save = useMutation({
    mutationFn: () => api('/api/finance/settings', { ...staff, method: 'PUT', body: { approvalThreshold: Number(v), payerInvoiceRequired: payer } }),
    onSuccess: () => { setOpen(false); onDone(); },
  });
  return (
    <>
      <Button onClick={() => setOpen(true)}>Settings</Button>
      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>Waivers, refunds and transfers: settings</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Above this amount, a request approved by the Bursar also needs the Principal's approval.</Typography>
          <ErrorAlert error={save.error} />
          <TextField fullWidth size="small" type="number" label="Threshold (TZS)" value={v} onChange={(e) => setV(e.target.value)} />
          <FormControlLabel sx={{ mt: 2 }} control={<Switch checked={payer} onChange={(e) => setPayer(e.target.checked)} />} label="Every request is paid for by a payer before it is applied" />
          <Typography variant="body2" color="text.secondary">
            Each waiver, discount, scholarship, refund, write-off or payment transfer names who pays for it: a sponsor or another payer such as a parent, never the
            student. Once approved, that payer is invoiced the whole amount with a payment number; when it is paid, the request is applied to the student's account.
            Requests CIMS raises itself (after a status or hostel change) are applied on approval.
          </Typography>
        </DialogContent>
        <DialogActions><Button onClick={() => setOpen(false)}>Cancel</Button>
          <Button variant="contained" onClick={() => save.mutate()} disabled={v === '' || save.isPending}>Save</Button></DialogActions>
      </Dialog>
    </>
  );
}
