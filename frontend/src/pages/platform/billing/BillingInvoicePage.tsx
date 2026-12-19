// Part of the BillingPages pages (split from BillingPages.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import DownloadIcon from '@mui/icons-material/DownloadOutlined';
import PlayIcon from '@mui/icons-material/PlayArrowOutlined';
import SearchIcon from '@mui/icons-material/Search';
import { Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, FormControlLabel, IconButton, InputAdornment, Link, MenuItem, Radio, RadioGroup, Stack, Tab, Table, TableCell, TableContainer, TableHead, TablePagination, TableRow, Tabs, TextField, ToggleButton, ToggleButtonGroup, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import MenuPlansTab from '../MenuPlansTab';
import { useEffect, useState, type ReactNode } from 'react';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, download, formatDateTime } from '../../../api/client';
import { ErrorAlert, Loading, PageTitle, snStart } from '../../../components/common';
import { KIND_LABEL, LINE_KIND, METHOD_LABEL, PROVIDERS, day, period, tzs, type Aging, type InvoiceRow, type InvoiceView, type Line, type PaymentRow, type Usage } from '../../../components/billing/billing';
import { tr } from '../../../locale/ui';
import { AgingBar, InvoiceStatusChip, PaymentTable } from '../../../components/billing/BillingParts';
import { PayMethodsCard, ServicesTab, SmsBundlesTab, StatementImportDialog } from '../BillingSmsPages';
import { platform, type InstitutionRow } from '../shared';
import { SettingsTab } from './BillingCard';
import { today } from './shared';

/** Msingi billing: what institutions owe Msingi, invoices, payments and Msingi's details on invoices. */
export function BillingPage() {
  const [params, setParams] = useSearchParams();
  const tab = params.get('tab') ?? 'overview';
  const setTab = (v: string) => { const p = new URLSearchParams(params); p.set('tab', v); setParams(p, { replace: true }); };
  return (
    <>
      <PageTitle title="Billing" subtitle="What institutions pay Msingi for CIMS: contracts, invoices, payments and reminders." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2.5 }} variant="scrollable" allowScrollButtonsMobile>
        <Tab value="overview" label="Overview" />
        <Tab value="invoices" label="Invoices" />
        <Tab value="payments" label="Payments" />
        <Tab value="settings" label="Invoice details" />
        <Tab value="sms" label="SMS bundles" />
        <Tab value="services" label="Services" />
        <Tab value="plans" label="Menu plans" />
      </Tabs>
      {tab === 'overview' && <OverviewTab />}
      {tab === 'invoices' && <InvoicesTab />}
      {tab === 'payments' && <PaymentsTab />}
      {tab === 'settings' && <><SettingsTab /><PayMethodsCard /></>}
      {tab === 'sms' && <SmsBundlesTab />}
      {tab === 'services' && <ServicesTab />}
      {tab === 'plans' && <MenuPlansTab />}
    </>
  );
}

// ------------------------------------------------------------------ overview

interface Overview {
  year: number; invoiced: number; collected: number; outstanding: number; overdue: number; drafts: number; contracts: number; aging: Aging;
  institutions: { tenantId: number; code: string; name: string; tenantStatus: string; contractStatus?: string; annualFee?: number; outstanding: number;
    overdue: number; oldestOverdueDays?: number; credit: number; lastPaymentAt?: string; drafts: number }[];
}

function Figure({ label, value, sub, tone }: { label: string; value: string; sub?: ReactNode; tone?: 'error' | 'success' }) {
  return (
    <Card sx={{ height: '100%' }}>
      <CardContent>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography sx={{ fontFamily: 'Sora', fontSize: 26, fontWeight: 700, color: tone ? `${tone}.main` : 'text.primary' }}>{value}</Typography>
        {sub && <Typography variant="caption" color="text.secondary">{sub}</Typography>}
      </CardContent>
    </Card>
  );
}

function OverviewTab() {
  const qc = useQueryClient();
  const year = new Date().getFullYear();
  const [y, setY] = useState(year);
  const q = useQuery({ queryKey: ['platform', 'billing', 'overview', y], queryFn: () => api<Overview>(`/api/platform/billing/overview?year=${y}`, platform) });
  const run = useMutation({
    mutationFn: () => api<{ prepared: number; issued: number; reminders: number; suspended: number }>('/api/platform/billing/run', { ...platform, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['platform', 'billing'] }),
  });
  if (!q.data) return q.error ? <ErrorAlert error={q.error} /> : <Loading />;
  const o = q.data;
  return (
    <Stack spacing={2.5}>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} justifyContent="space-between" alignItems={{ sm: 'center' }}>
        <TextField fullWidth={false} select size="small" label="Year" value={y} onChange={(e) => setY(Number(e.target.value))} sx={{ width: 140 }}>
          {[year, year - 1, year - 2].map((v) => <MenuItem key={v} value={v}>{v}</MenuItem>)}
        </TextField>
        <Tooltip title={tr('The job runs every morning by itself: it prepares the invoices that fell due and sends reminders.')}>
          <span><Button variant="outlined" startIcon={<PlayIcon />} disabled={run.isPending} onClick={() => run.mutate()}>Run billing now</Button></span>
        </Tooltip>
      </Stack>
      {run.data && (
        <Alert severity="success" onClose={() => run.reset()}>
          {`Prepared ${run.data.prepared} invoices, issued ${run.data.issued}, sent ${run.data.reminders} reminders.`}
          {run.data.suspended > 0 && ` ${run.data.suspended} suspended for non-payment.`}
        </Alert>
      )}
      <ErrorAlert error={run.error} />
      {o.drafts > 0 && (
        <Alert severity="info" action={<Button color="inherit" component={RouterLink} to="/platform/billing?tab=invoices&status=draft">Review</Button>}>
          {`${o.drafts} draft invoices are waiting to be checked and issued.`}
        </Alert>
      )}
      <Grid container spacing={2.5}>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}><Figure label={`Invoiced in ${o.year}`} value={`TZS ${tzs(o.invoiced)}`} sub={`${o.contracts} contracts in force`} /></Grid>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}><Figure label={`Received in ${o.year}`} value={`TZS ${tzs(o.collected)}`} tone="success" /></Grid>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}><Figure label="Still to be paid" value={`TZS ${tzs(o.outstanding)}`} /></Grid>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}><Figure label="Overdue" value={`TZS ${tzs(o.overdue)}`} tone={o.overdue > 0 ? 'error' : undefined} /></Grid>
      </Grid>
      <Card>
        <CardContent>
          <Typography variant="h6" sx={{ mb: 1.5 }}>Unpaid, by age</Typography>
          <AgingBar aging={o.aging} />
        </CardContent>
      </Card>
      <Card>
        <CardContent>
          <Typography variant="h6" sx={{ mb: 1 }}>Institutions</Typography>
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Institution</TableCell><TableCell>Contract</TableCell><TableCell align="right">To be paid</TableCell>
                  <TableCell align="right">Overdue</TableCell><TableCell align="right">Credit</TableCell><TableCell>Last payment</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {o.institutions.map((r) => (
                  <TableRow key={r.tenantId} hover>
                    <TableCell>
                      <Link component={RouterLink} to={`/platform/institutions/${r.tenantId}`} fontWeight={600}>{r.name}</Link>
                      <Typography variant="caption" color="text.secondary" component="div">
                        <Box component="span" sx={{ fontFamily: 'monospace' }}>{r.code}</Box>
                        {r.tenantStatus === 'SUSPENDED' && <Chip size="small" color="error" label="Suspended" sx={{ ml: 1, height: 18 }} />}
                        {r.drafts > 0 && <Chip size="small" variant="outlined" label={`${r.drafts} drafts`} sx={{ ml: 1, height: 18 }} />}
                      </Typography>
                    </TableCell>
                    <TableCell>{r.contractStatus ? (r.annualFee ? `TZS ${tzs(r.annualFee)} a year` : 'In force') : <Typography variant="body2" color="text.secondary">No contract</Typography>}</TableCell>
                    <TableCell align="right">{tzs(r.outstanding)}</TableCell>
                    <TableCell align="right" sx={r.overdue > 0 ? { color: 'error.main', fontWeight: 700 } : undefined}>
                      {tzs(r.overdue)}{r.oldestOverdueDays ? <Typography variant="caption" component="div">{`${r.oldestOverdueDays} days`}</Typography> : null}
                    </TableCell>
                    <TableCell align="right">{tzs(r.credit)}</TableCell>
                    <TableCell>{r.lastPaymentAt ? formatDateTime(r.lastPaymentAt) : '—'}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        </CardContent>
      </Card>
    </Stack>
  );
}

// ------------------------------------------------------------------ invoices

const VIEWS = [{ value: 'all', label: 'All' }, { value: 'draft', label: 'Drafts' }, { value: 'open', label: 'Unpaid' }, { value: 'overdue', label: 'Overdue' },
  { value: 'paid', label: 'Paid' }, { value: 'cancelled', label: 'Cancelled' }];

function InvoicesTab() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const status = params.get('status') ?? 'all';
  const tenantId = params.get('tenantId') ?? '';
  const [q, setQ] = useState('');
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [preparing, setPreparing] = useState(false);
  useEffect(() => { const h = setTimeout(() => { setQuery(q); setPage(0); }, 300); return () => clearTimeout(h); }, [q]);
  const list = useQuery({
    queryKey: ['platform', 'billing', 'invoices', status, tenantId, query, page],
    queryFn: () => api<{ rows: InvoiceRow[]; total: number }>(`/api/platform/billing/invoices?status=${status}&page=${page}&size=25`
      + (tenantId ? `&tenantId=${tenantId}` : '') + (query ? `&q=${encodeURIComponent(query)}` : ''), platform),
  });
  const setParam = (k: string, v: string) => { const p = new URLSearchParams(params); if (v) p.set(k, v); else p.delete(k); setParams(p, { replace: true }); setPage(0); };
  return (
    <Card>
      <CardContent>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} justifyContent="space-between" sx={{ mb: 2 }}>
          <Stack spacing={1.5}>
            <ToggleButtonGroup size="small" exclusive value={status} onChange={(_, v) => v && setParam('status', v)} sx={{ flexWrap: 'wrap' }}>
              {VIEWS.map((v) => <ToggleButton key={v.value} value={v.value} sx={{ textTransform: 'none' }}>{v.label}</ToggleButton>)}
            </ToggleButtonGroup>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
              <TextField fullWidth={false} size="small" placeholder="Invoice number, institution or reference" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 320 }}
                InputProps={{ startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> }} inputProps={{ 'aria-label': tr('Search invoices') }} />
              {tenantId && <Chip label="One institution" onDelete={() => setParam('tenantId', '')} sx={{ alignSelf: 'center' }} />}
            </Stack>
          </Stack>
          <Box><Button variant="contained" startIcon={<AddIcon />} onClick={() => setPreparing(true)}>New invoice</Button></Box>
        </Stack>
        {list.isLoading ? <Loading /> : (
          <TableContainer>
            <Table style={snStart(page * 25)} size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Invoice</TableCell><TableCell>Institution</TableCell><TableCell>For</TableCell><TableCell align="right">Total</TableCell>
                  <TableCell align="right">To pay</TableCell><TableCell>Due</TableCell><TableCell>Status</TableCell>
                </TableRow>
              </TableHead>
              <TableBody paged={false}>
                {list.data?.rows.map((r) => (
                  <TableRow key={r.id} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/platform/billing/invoices/${r.id}`)}>
                    <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{r.invoiceNo ?? <Typography variant="body2" color="text.secondary">Draft</Typography>}</TableCell>
                    <TableCell>{r.institutionName}</TableCell>
                    <TableCell>
                      {KIND_LABEL[r.kind]}
                      <Typography variant="caption" color="text.secondary" component="div">{period(r.periodFrom, r.periodTo)}</Typography>
                    </TableCell>
                    <TableCell align="right">{tzs(r.total)}</TableCell>
                    <TableCell align="right">{r.status === 'CANCELLED' || r.status === 'DRAFT' ? '—' : tzs(r.balance)}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{day(r.dueDate)}</TableCell>
                    <TableCell><InvoiceStatusChip status={r.status} overdue={r.daysOverdue} /></TableCell>
                  </TableRow>
                ))}
                {list.data?.rows.length === 0 && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 2 }}>No invoices here.</Typography></TableCell></TableRow>}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        {(list.data?.total ?? 0) > 25 && (
          <TablePagination component="div" count={list.data?.total ?? 0} page={page} rowsPerPage={25} rowsPerPageOptions={[25]} onPageChange={(_, p) => setPage(p)} />
        )}
        <ErrorAlert error={list.error} />
      </CardContent>
      {preparing && <PrepareDialog tenantId={tenantId ? Number(tenantId) : undefined} onClose={() => setPreparing(false)}
        onDone={(v) => navigate(`/platform/billing/invoices/${v.invoice.id}`)} />}
    </Card>
  );
}

function InstitutionPicker({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const list = useQuery({ queryKey: ['platform', 'institutions'], queryFn: () => api<InstitutionRow[]>('/api/platform/institutions', platform) });
  return (
    <TextField select label="Institution" required value={value} onChange={(e) => onChange(e.target.value)} fullWidth>
      {list.data?.map((i) => <MenuItem key={i.id} value={String(i.id)}>{i.name} · {i.code}</MenuItem>)}
    </TextField>
  );
}

/** Prepares a draft: the licence year, a usage period (with what was used), or an empty invoice for other work. */
export function PrepareDialog({ tenantId, onClose, onDone }: { tenantId?: number; onClose: () => void; onDone: (v: InvoiceView) => void }) {
  const [tenant, setTenant] = useState(tenantId ? String(tenantId) : '');
  const [kind, setKind] = useState<'LICENCE' | 'USAGE' | 'OTHER'>('USAGE');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const usage = useQuery({
    queryKey: ['platform', 'billing', 'usage', tenant, from, to], enabled: kind === 'USAGE' && !!tenant && !!from && !!to && to >= from,
    queryFn: () => api<Usage>(`/api/platform/billing/usage/${tenant}?from=${from}&to=${to}`, platform),
  });
  const prepare = useMutation({
    mutationFn: () => api<InvoiceView>('/api/platform/billing/invoices', { ...platform, method: 'POST',
      body: { tenantId: Number(tenant), kind, from: from || null, to: to || null } }),
    onSuccess: onDone,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>New invoice</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {!tenantId && <InstitutionPicker value={tenant} onChange={setTenant} />}
          <RadioGroup value={kind} onChange={(e) => setKind(e.target.value as typeof kind)}>
            <FormControlLabel value="USAGE" control={<Radio />} label="Usage for a period (students and applications)" />
            <FormControlLabel value="LICENCE" control={<Radio />} label="The next licence year (with the set-up fee if not yet invoiced)" />
            <FormControlLabel value="OTHER" control={<Radio />} label="Other work, typed in by hand" />
          </RadioGroup>
          {kind !== 'LICENCE' && (
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField label="From" type="date" value={from} onChange={(e) => setFrom(e.target.value)} InputLabelProps={{ shrink: true }} fullWidth required={kind === 'USAGE'} />
              <TextField label="To" type="date" value={to} onChange={(e) => setTo(e.target.value)} InputLabelProps={{ shrink: true }} fullWidth required={kind === 'USAGE'} />
            </Stack>
          )}
          {usage.data && (
            <Alert severity="info" icon={false}>
              <Typography fontWeight={600}>{`Used in ${period(usage.data.from, usage.data.to)}`}</Typography>
              <Typography variant="body2">{`${usage.data.activeStudents} active students · ${usage.data.paidApplications} applications with the fee paid · TZS ${tzs(usage.data.applicationFeesCollected)} application fees received`}</Typography>
            </Alert>
          )}
          <Typography variant="body2" color="text.secondary">The invoice is saved as a draft: check it, change the lines if needed, then issue it.</Typography>
          <ErrorAlert error={prepare.error ?? usage.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!tenant || prepare.isPending || (kind === 'USAGE' && (!from || !to))} onClick={() => prepare.mutate()}>Prepare draft</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ one invoice

export function BillingInvoicePage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const key = ['platform', 'billing', 'invoice', id];
  const q = useQuery({ queryKey: key, queryFn: () => api<InvoiceView>(`/api/platform/billing/invoices/${id}`, platform) });
  const [lines, setLines] = useState<Line[] | null>(null);
  const [notes, setNotes] = useState('');
  const [vat, setVat] = useState('');
  const [dialog, setDialog] = useState<null | 'cancel' | 'pay'>(null);
  useEffect(() => {
    if (q.data) { setLines(q.data.lines.map((l) => ({ ...l }))); setNotes(q.data.notes ?? ''); setVat(String(q.data.vatPercent)); }
  }, [q.data]);
  const done = (v: InvoiceView) => { qc.setQueryData(key, v); qc.invalidateQueries({ queryKey: ['platform', 'billing'] }); setDialog(null); };
  const save = useMutation({ mutationFn: () => api<InvoiceView>(`/api/platform/billing/invoices/${id}`, { ...platform, method: 'PUT',
    body: { lines, notes, vatPercent: vat === '' ? null : Number(vat) } }), onSuccess: done });
  const act = useMutation({ mutationFn: (path: string) => api<InvoiceView>(`/api/platform/billing/invoices/${id}/${path}`, { ...platform, method: 'POST' }), onSuccess: done });
  if (!q.data || !lines) return q.error ? <ErrorAlert error={q.error} /> : <Loading />;
  const v = q.data;
  const r = v.invoice;
  const draft = r.status === 'DRAFT';
  const open = r.status === 'ISSUED' || r.status === 'PARTLY_PAID';
  const changed = draft && (JSON.stringify(lines) !== JSON.stringify(v.lines) || notes !== (v.notes ?? '') || vat !== String(v.vatPercent));
  const subtotal = lines.reduce((s, l) => s + Math.round((l.kind === 'DISCOUNT' ? -Math.abs(l.unitPrice) : l.unitPrice) * l.quantity), 0);
  const vatAmount = Math.round((subtotal * Number(vat || 0)) / 100);
  return (
    <>
      <Button startIcon={<ArrowBackIcon />} onClick={() => navigate('/platform/billing?tab=invoices')} sx={{ mb: 1 }}>Invoices</Button>
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" alignItems={{ md: 'flex-start' }} spacing={1.5} sx={{ mb: 2.5 }}>
        <Box>
          <Typography variant="h5" component="h1">{r.invoiceNo ? `Invoice ${r.invoiceNo}` : 'Draft invoice'}</Typography>
          <Typography color="text.secondary">
            <Link component={RouterLink} to={`/platform/institutions/${r.tenantId}`}>{r.institutionName}</Link>
            {' · '}{KIND_LABEL[r.kind]}{r.periodFrom ? ` · ${period(r.periodFrom, r.periodTo)}` : ''}{r.generated ? ` · ${tr('prepared by CIMS')}` : ''}
          </Typography>
        </Box>
        <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
          <InvoiceStatusChip status={r.status} overdue={r.daysOverdue} />
          <Button startIcon={<DownloadIcon />} onClick={() => download(`/api/platform/billing/invoices/${r.id}/pdf`, 'platform', `invoice-${r.invoiceNo ?? r.id}.pdf`)}>PDF</Button>
          {open && <Button variant="outlined" onClick={() => setDialog('pay')}>Record payment</Button>}
          {open && <Button onClick={() => act.mutate('remind')} disabled={act.isPending}>Send reminder</Button>}
          {draft && <Button variant="contained" disabled={changed || act.isPending || subtotal <= 0} onClick={() => act.mutate('issue')}>Issue and send</Button>}
          {r.status !== 'CANCELLED' && r.status !== 'PAID' && <Button color="error" onClick={() => setDialog('cancel')}>{draft ? 'Discard' : 'Cancel invoice'}</Button>}
        </Stack>
      </Stack>
      {draft && changed && <Alert severity="info" sx={{ mb: 2 }}>Save your changes before issuing.</Alert>}
      {r.status === 'CANCELLED' && <Alert severity="warning" sx={{ mb: 2 }}>{`Cancelled: ${v.cancelledReason ?? ''}`}</Alert>}
      <ErrorAlert error={act.error ?? save.error} />
      <Grid container spacing={2.5}>
        <Grid size={{ xs: 12, md: 8 }}>
          <Card>
            <CardContent>
              <Typography variant="h6" sx={{ mb: 1 }}>Charges</Typography>
              <TableContainer>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      {draft && <TableCell sx={{ width: 140 }}>Kind</TableCell>}
                      <TableCell>Description</TableCell><TableCell align="right" sx={{ width: 100 }}>Quantity</TableCell>
                      <TableCell align="right" sx={{ width: 140 }}>Unit (TZS)</TableCell><TableCell align="right" sx={{ width: 120 }}>Amount</TableCell>
                      {draft && <TableCell sx={{ width: 40 }} />}
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {lines.map((l, i) => {
                      const set = (patch: Partial<Line>) => setLines(lines.map((x, j) => (j === i ? { ...x, ...patch } : x)));
                      const amount = Math.round((l.kind === 'DISCOUNT' ? -Math.abs(l.unitPrice) : l.unitPrice) * l.quantity);
                      return draft ? (
                        <TableRow key={i}>
                          <TableCell>
                            <TextField select size="small" value={l.kind} onChange={(e) => set({ kind: e.target.value })} fullWidth inputProps={{ 'aria-label': tr('Kind') }}>
                              {Object.entries(LINE_KIND).map(([k, label]) => <MenuItem key={k} value={k}>{label}</MenuItem>)}
                            </TextField>
                          </TableCell>
                          <TableCell><TextField size="small" value={l.description} onChange={(e) => set({ description: e.target.value })} fullWidth multiline inputProps={{ 'aria-label': tr('Description'), maxLength: 300 }} /></TableCell>
                          <TableCell><TextField size="small" type="number" value={l.quantity} onChange={(e) => set({ quantity: Number(e.target.value) })} inputProps={{ 'aria-label': tr('Quantity'), min: 0 }} /></TableCell>
                          <TableCell><TextField size="small" type="number" value={l.unitPrice} onChange={(e) => set({ unitPrice: Number(e.target.value) })} inputProps={{ 'aria-label': tr('Unit price'), min: 0 }} /></TableCell>
                          <TableCell align="right" sx={amount < 0 ? { color: 'error.main' } : undefined}>{tzs(amount)}</TableCell>
                          <TableCell><IconButton size="small" onClick={() => setLines(lines.filter((_, j) => j !== i))} aria-label={tr('Remove the line')}><DeleteIcon fontSize="small" /></IconButton></TableCell>
                        </TableRow>
                      ) : (
                        <TableRow key={i}>
                          <TableCell>{l.description}</TableCell><TableCell align="right">{l.quantity}</TableCell>
                          <TableCell align="right">{tzs(l.unitPrice)}</TableCell><TableCell align="right">{tzs(l.amount)}</TableCell>
                        </TableRow>
                      );
                    })}
                    {lines.length === 0 && <TableRow><TableCell colSpan={6}><Typography color="text.secondary">No charges yet.</Typography></TableCell></TableRow>}
                  </TableBody>
                </Table>
              </TableContainer>
              {draft && <Button size="small" startIcon={<AddIcon />} sx={{ mt: 1 }} onClick={() => setLines([...lines, { kind: 'OTHER', description: '', quantity: 1, unitPrice: 0 }])}>Add a line</Button>}
              <Divider sx={{ my: 1.5 }} />
              <Stack spacing={0.5} sx={{ ml: 'auto', maxWidth: 320 }}>
                <Total label="Subtotal" value={draft ? subtotal : v.subtotal} />
                <Stack direction="row" justifyContent="space-between" alignItems="center">
                  {draft ? <TextField fullWidth={false} size="small" label="VAT %" type="number" value={vat} onChange={(e) => setVat(e.target.value)} sx={{ width: 100 }} />
                    : <Typography color="text.secondary">{`VAT ${v.vatPercent}%`}</Typography>}
                  <Typography>{tzs(draft ? vatAmount : v.vatAmount)}</Typography>
                </Stack>
                <Total label="Total" value={draft ? subtotal + vatAmount : r.total} strong />
                {!draft && r.paidAmount > 0 && <Total label="Paid" value={r.paidAmount} />}
                {!draft && r.status !== 'CANCELLED' && <Total label="To pay" value={r.balance} strong />}
              </Stack>
              {draft ? (
                <TextField label="Note on the invoice" value={notes} onChange={(e) => setNotes(e.target.value)} multiline minRows={2} fullWidth sx={{ mt: 2 }} inputProps={{ maxLength: 1000 }} />
              ) : v.notes && <Typography sx={{ mt: 2, whiteSpace: 'pre-wrap' }} color="text.secondary">{v.notes}</Typography>}
              {draft && <Stack direction="row" justifyContent="flex-end" sx={{ mt: 2 }}><Button variant="outlined" disabled={!changed || save.isPending} onClick={() => save.mutate()}>Save draft</Button></Stack>}
            </CardContent>
          </Card>
        </Grid>
        <Grid size={{ xs: 12, md: 4 }}>
          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Detail label="Issued" value={r.issueDate ? `${day(r.issueDate)}${v.issuedByName ? ` · ${v.issuedByName}` : ''}` : '—'} />
              <Detail label="Due" value={day(r.dueDate)} />
              <Detail label="Payment reference" value={r.paymentReference ?? 'Given when issued'} mono />
              <Detail label="Prepared by" value={v.createdByName ?? '—'} />
            </CardContent>
          </Card>
          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Typography variant="subtitle1" fontWeight={600} sx={{ mb: 1 }}>Payments</Typography>
              {v.payments.length === 0 && <Typography variant="body2" color="text.secondary">None yet.</Typography>}
              {v.payments.map((p) => (
                <Stack key={p.paymentId} direction="row" justifyContent="space-between" sx={{ py: 0.5, borderTop: 1, borderColor: 'divider' }}>
                  <Box>
                    <Typography variant="body2" sx={{ fontFamily: 'monospace' }}>{p.receiptNo}</Typography>
                    <Typography variant="caption" color="text.secondary">{formatDateTime(p.paidAt)} · {METHOD_LABEL[p.method]}</Typography>
                  </Box>
                  <Typography variant="body2" fontWeight={600}>{tzs(p.amount)}</Typography>
                </Stack>
              ))}
            </CardContent>
          </Card>
          {v.reminders.length > 0 && (
            <Card>
              <CardContent>
                <Typography variant="subtitle1" fontWeight={600} sx={{ mb: 1 }}>Reminders sent</Typography>
                {v.reminders.map((m, i) => (
                  <Box key={i} sx={{ py: 0.5, borderTop: 1, borderColor: 'divider' }}>
                    <Typography variant="body2">{REMINDER_LABEL[m.kind] ?? m.kind}</Typography>
                    <Typography variant="caption" color="text.secondary">{formatDateTime(m.createdAt)}{m.sentTo ? ` · ${m.sentTo}` : ''}</Typography>
                  </Box>
                ))}
              </CardContent>
            </Card>
          )}
        </Grid>
      </Grid>
      {dialog === 'cancel' && <ReasonDialog title={draft ? 'Discard this draft?' : 'Cancel this invoice?'} required={!draft} busy={act.isPending}
        text={draft ? 'The draft is removed from the list of invoices to issue.' : 'The institution is no longer asked to pay it. Payments already applied to it are kept as credit for the next invoice.'}
        action={draft ? 'Discard' : 'Cancel invoice'} onClose={() => setDialog(null)}
        onConfirm={(reason) => api<InvoiceView>(`/api/platform/billing/invoices/${id}/cancel`, { ...platform, method: 'POST', body: { reason } }).then(done)} />}
      {dialog === 'pay' && <RecordPaymentDialog tenantId={r.tenantId} invoiceId={r.id} amount={r.balance} onClose={() => setDialog(null)}
        onDone={() => { setDialog(null); q.refetch(); qc.invalidateQueries({ queryKey: ['platform', 'billing'] }); }} />}
    </>
  );
}

const REMINDER_LABEL: Record<string, string> = {
  DUE_SOON: 'Due soon', OVERDUE: 'Overdue', SUSPENSION_DUE: 'Final notice', SUSPENDED: 'Suspended for non-payment', MANUAL: 'Reminder sent by hand',
};

function Total({ label, value, strong }: { label: string; value: number; strong?: boolean }) {
  return (
    <Stack direction="row" justifyContent="space-between">
      <Typography color={strong ? 'text.primary' : 'text.secondary'} fontWeight={strong ? 700 : 400}>{label}</Typography>
      <Typography fontWeight={strong ? 700 : 400}>{strong ? `TZS ${tzs(value)}` : tzs(value)}</Typography>
    </Stack>
  );
}

function Detail({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <Stack direction="row" justifyContent="space-between" spacing={2} sx={{ py: 0.4 }}>
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography variant="body2" sx={{ textAlign: 'right', ...(mono ? { fontFamily: 'monospace' } : {}) }}>{value}</Typography>
    </Stack>
  );
}

function ReasonDialog({ title, text, action, required, busy, onClose, onConfirm }: {
  title: string; text: string; action: string; required?: boolean; busy?: boolean; onClose: () => void; onConfirm: (reason: string) => Promise<unknown>;
}) {
  const [reason, setReason] = useState('');
  const [error, setError] = useState<unknown>(null);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <Typography sx={{ mb: 2 }}>{text}</Typography>
        <TextField label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} fullWidth required={required} multiline inputProps={{ maxLength: 300 }} />
        <ErrorAlert error={error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Back</Button>
        <Button color="error" variant="contained" disabled={busy || (required && !reason.trim())} onClick={() => onConfirm(reason).catch(setError)}>{action}</Button>
      </DialogActions>
    </Dialog>
  );
}

// ------------------------------------------------------------------ payments

function PaymentsTab() {
  const qc = useQueryClient();
  const [q, setQ] = useState('');
  const [query, setQuery] = useState('');
  const [recording, setRecording] = useState(false);
  const [importing, setImporting] = useState(false);
  const [reversing, setReversing] = useState<PaymentRow | null>(null);
  useEffect(() => { const h = setTimeout(() => setQuery(q), 300); return () => clearTimeout(h); }, [q]);
  const list = useQuery({ queryKey: ['platform', 'billing', 'payments', query], queryFn: () => api<PaymentRow[]>(`/api/platform/billing/payments?q=${encodeURIComponent(query)}`, platform) });
  return (
    <Card>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} justifyContent="space-between" sx={{ mb: 2 }}>
          <TextField fullWidth={false} size="small" placeholder="Receipt, reference or institution" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 300 }}
            InputProps={{ startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> }} inputProps={{ 'aria-label': tr('Search payments') }} />
          <Stack direction="row" spacing={1}>
            <Button variant="outlined" onClick={() => setImporting(true)}>Import bank statement</Button>
            <Button variant="contained" startIcon={<AddIcon />} onClick={() => setRecording(true)}>Record payment</Button>
          </Stack>
        </Stack>
        <PaymentTable rows={list.data} loading={list.isLoading} realm="platform" onReverse={setReversing} showInstitution />
        <ErrorAlert error={list.error} />
      </CardContent>
      {importing && <StatementImportDialog onClose={() => setImporting(false)} onDone={() => qc.invalidateQueries({ queryKey: ['platform', 'billing'] })} />}
      {recording && <RecordPaymentDialog onClose={() => setRecording(false)} onDone={() => { setRecording(false); qc.invalidateQueries({ queryKey: ['platform', 'billing'] }); }} />}
      {reversing && <ReasonDialog title={`Reverse ${reversing.receiptNo}?`} required action="Reverse payment"
        text="Use this for a payment recorded by mistake or a cheque that bounced. Its amount comes off the invoices it paid."
        onClose={() => setReversing(null)}
        onConfirm={(reason) => api(`/api/platform/billing/payments/${reversing.id}/reverse`, { ...platform, method: 'POST', body: { reason } })
          .then(() => { setReversing(null); qc.invalidateQueries({ queryKey: ['platform', 'billing'] }); })} />}
    </Card>
  );
}

/** A payment Msingi received (bank transfer, mobile money, cheque or cash), applied to an invoice or to the oldest. */
export function RecordPaymentDialog({ tenantId, invoiceId, amount, onClose, onDone }: {
  tenantId?: number; invoiceId?: number; amount?: number; onClose: () => void; onDone: () => void;
}) {
  const [f, setF] = useState({ tenant: tenantId ? String(tenantId) : '', invoice: invoiceId ? String(invoiceId) : '', amount: amount ? String(amount) : '',
    paidOn: today(), method: 'BANK', provider: '', reference: '', note: '' });
  const open = useQuery({ queryKey: ['platform', 'billing', 'invoices', 'open', f.tenant], enabled: !!f.tenant,
    queryFn: () => api<{ rows: InvoiceRow[] }>(`/api/platform/billing/invoices?status=open&tenantId=${f.tenant}&size=100`, platform) });
  const save = useMutation({
    mutationFn: () => api<PaymentRow>('/api/platform/billing/payments', { ...platform, method: 'POST', body: {
      tenantId: Number(f.tenant), invoiceId: f.invoice ? Number(f.invoice) : null, amount: Number(f.amount), paidOn: f.paidOn, method: f.method,
      provider: f.provider || null, reference: f.reference || null, note: f.note || null } }),
    onSuccess: onDone,
  });
  const set = (k: keyof typeof f) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const providers = PROVIDERS.filter((p) => (f.method === 'MOBILE_MONEY' ? p.kind === 'MOBILE_MONEY' : p.kind === 'BANK'));
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Record a payment</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {!tenantId && <InstitutionPicker value={f.tenant} onChange={(v) => setF({ ...f, tenant: v, invoice: '' })} />}
          <TextField select label="Apply to" value={f.invoice} onChange={set('invoice')} helperText="What is left over pays the oldest unpaid invoices, then is kept as credit">
            <MenuItem value="">The oldest unpaid invoices</MenuItem>
            {open.data?.rows.map((i) => <MenuItem key={i.id} value={String(i.id)}>{`${i.invoiceNo} · TZS ${tzs(i.balance)} to pay`}</MenuItem>)}
          </TextField>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField label="Amount (TZS)" type="number" required value={f.amount} onChange={set('amount')} fullWidth inputProps={{ min: 1 }} />
            <TextField label="Paid on" type="date" required value={f.paidOn} onChange={set('paidOn')} fullWidth InputLabelProps={{ shrink: true }} inputProps={{ max: today() }} />
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select label="How" value={f.method} onChange={(e) => setF({ ...f, method: e.target.value, provider: '' })} fullWidth>
              {Object.entries(METHOD_LABEL).map(([k, l]) => <MenuItem key={k} value={k}>{l}</MenuItem>)}
            </TextField>
            {(f.method === 'BANK' || f.method === 'MOBILE_MONEY' || f.method === 'CHEQUE') && (
              <TextField select label={f.method === 'MOBILE_MONEY' ? 'Service' : 'Bank'} value={f.provider} onChange={set('provider')} fullWidth>
                <MenuItem value="">—</MenuItem>
                {providers.map((p) => <MenuItem key={p.code} value={p.code}>{p.label}</MenuItem>)}
              </TextField>
            )}
          </Stack>
          <TextField label="Reference" value={f.reference} onChange={set('reference')} placeholder="Bank or mobile money transaction reference" inputProps={{ maxLength: 80 }} />
          <TextField label="Note" value={f.note} onChange={set('note')} multiline inputProps={{ maxLength: 500 }} />
          <Typography variant="body2" color="text.secondary">The institution gets a receipt by email.</Typography>
          <ErrorAlert error={save.error} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.tenant || !(Number(f.amount) > 0) || save.isPending} onClick={() => save.mutate()}>Record payment</Button>
      </DialogActions>
    </Dialog>
  );
}
