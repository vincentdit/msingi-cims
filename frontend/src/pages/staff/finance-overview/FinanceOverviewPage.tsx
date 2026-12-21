// Part of the FinanceOverviewPages pages (split from FinanceOverviewPages.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import ArrowForwardIcon from '@mui/icons-material/ArrowForward';
import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import DownloadIcon from '@mui/icons-material/Download';
import ErrorIcon from '@mui/icons-material/Error';
import InfoIcon from '@mui/icons-material/Info';
import WarningIcon from '@mui/icons-material/Warning';
import { Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, IconButton, LinearProgress, MenuItem, Stack, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState, type ReactNode } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { api, download, formatDate, formatTzs } from '../../../api/client';
import { BarList, ColumnChart } from '../../../components/charts';
import { ErrorAlert, Loading, PageTitle } from '../../../components/common';
import { useRoles } from '../MarksPages';
import { StaffLink } from '../../../components/StaffLink';
import { useGepg } from '../../../components/HowToPay';
import { pcode } from '../../../components/programmeCodes';
import { useInstitution } from '../../../components/InstitutionContext';
import { BURSAR, BURSARY, KIND_LABEL, SponsorRow, pct, staff, today } from './shared';

const SEV_ICON = { success: <CheckCircleIcon color="success" />, info: <InfoIcon color="info" />, warning: <WarningIcon color="warning" />, error: <ErrorIcon color="error" /> };

const short = (n: number) => (n >= 1_000_000 ? `${(n / 1_000_000).toFixed(n >= 10_000_000 ? 0 : 1)}M` : n >= 1000 ? `${Math.round(n / 1000)}k` : String(n));

// ============================================================ the Bursar's dashboard and the Accountant's desk

interface Amount { key: string; label: string; amount: number; count: number }

interface Milestone { dueDate: string; percent: number; expected: number; passed: boolean }

interface FinanceDashboard {
  years: { id: number; code: string }[]; academicYearId?: number; academicYear?: string; billed: number; paid: number; sponsorPending: number; waived: number; writtenOff: number;
  outstanding: number; percent: number; targets: Milestone[]; currentTarget?: Milestone; onTrack?: boolean;
  programmes: { programmeId?: number; code: string; name?: string; yearOfStudy: number; invoices: number; billed: number; paid: number; sponsorPending: number; balance: number; percent: number }[];
  ageing: Amount[]; topDebtors: { invoiceNo: string; payerName: string; registrationNo?: string; phone?: string; balance: number; daysOverdue: number }[];
  monthly: Amount[]; byPurpose: Amount[]; cashThisMonth: number; cashToday: number;
  work: { reconciliationExceptions: number; lastSignedOffMonth?: string; lastMonthSignedOff: boolean; adjustmentsOpen: number; adjustmentsOpenAmount: number;
    adjustmentsForMe: number; refundsToPay: number; sponsorInvoicesOpen: number; sponsorOutstanding: number; sponsorNotInvoiced: number; controlNumberFailures: number };
  next: { severity: keyof typeof SEV_ICON; text: string; link?: string }[];
}

export function Kpi({ label, value, hint, tone }: { label: string; value: ReactNode; hint?: ReactNode; tone?: string }) {
  return (
    <Grid size={{ xs: 6, md: 'grow' }}>
      <Card sx={{ height: '100%' }}>
        <CardContent>
          <Typography variant="caption" color="text.secondary">{label}</Typography>
          <Typography variant="h5" sx={{ fontWeight: 700 }} color={tone}>{value}</Typography>
          {hint && <Typography variant="caption" color="text.secondary">{hint}</Typography>}
        </CardContent>
      </Card>
    </Grid>
  );
}

/** Finance overview: collections against targets, by programme, debtors, cash month by month, and the work waiting in the bursary. */
export function FinanceOverviewPage() {
  const gepg = useGepg();
  const can = useRoles();
  const [yearId, setYearId] = useState<number | ''>('');
  const [targets, setTargets] = useState(false);
  const [postings, setPostings] = useState(false);
  const q = useQuery({ queryKey: ['staff', 'finance-dashboard', yearId], refetchInterval: 60_000,
    queryFn: () => api<FinanceDashboard>(`/api/finance/dashboard${yearId ? `?academicYearId=${yearId}` : ''}`, staff) });
  const d = q.data;
  return (
    <>
      <PageTitle title="Finance overview" subtitle="Collections against targets, what each class owes, debtors, money received and the work waiting in the bursary."
        action={(
          <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" justifyContent="flex-end">
            {d && d.years.length > 0 && (
              <TextField fullWidth={false} select size="small" label="Academic year" value={yearId || d.academicYearId || ''} onChange={(e) => setYearId(Number(e.target.value))} sx={{ minWidth: 170 }}>
                {d.years.map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
              </TextField>
            )}
            {can(BURSAR) && d?.academicYearId && <Button onClick={() => setTargets(true)}>Targets</Button>}
            {can([...BURSARY, 'AUDITOR']) && <Button startIcon={<DownloadIcon />} onClick={() => setPostings(true)}>Postings</Button>}
          </Stack>
        )} />
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {d && (
        <>
          <Grid container spacing={2} sx={{ mb: 2.5 }}>
            <Kpi label={`Annual fees ${d.academicYear ?? ''}`} value={formatTzs(d.billed)} hint={`${d.programmes.reduce((n, p) => n + p.invoices, 0)} invoices`} />
            <Kpi label="Paid" value={pct(d.percent)} hint={formatTzs(d.paid)} tone={d.onTrack === false ? 'warning.main' : d.onTrack ? 'success.main' : undefined} />
            <Kpi label="Still owed" value={formatTzs(d.outstanding)} hint={d.sponsorPending > 0 ? `${formatTzs(d.sponsorPending)} due from sponsors` : 'by students'} />
            <Kpi label="Waived" value={formatTzs(d.waived)} hint={d.writtenOff > 0 ? `Credit notes; ${formatTzs(d.writtenOff)} written off as well` : 'Credit notes on annual fees'} />
            <Kpi label="Received this month" value={formatTzs(d.cashThisMonth)} hint={`Today ${formatTzs(d.cashToday)}`} />
          </Grid>
          <Grid container spacing={2.5}>
            <Grid size={{ xs: 12, lg: 4 }}>
              <Card sx={{ mb: 2.5 }}>
                <CardContent>
                  <Typography variant="h6" sx={{ mb: 1 }}>Next</Typography>
                  <Stack divider={<Divider flexItem />}>
                    {d.next.map((s, i) => (
                      <Stack key={i} direction="row" spacing={1.5} alignItems="center" sx={{ py: 1 }}>
                        {SEV_ICON[s.severity]}
                        <Typography variant="body2" sx={{ flex: 1 }}>{s.text}</Typography>
                        {s.link && <Button size="small" component={StaffLink} to={s.link} endIcon={<ArrowForwardIcon />}>Open</Button>}
                      </Stack>
                    ))}
                  </Stack>
                </CardContent>
              </Card>
              <Card sx={{ mb: 2.5 }}>
                <CardContent>
                  <Typography variant="h6">Collections against targets</Typography>
                  {!d.targets.length ? (
                    <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>No targets set for {d.academicYear}.{can(BURSAR) ? ' Use Targets to set milestones, e.g. 40% by 30 November.' : ''}</Typography>
                  ) : (
                    <>
                      <Box sx={{ position: 'relative', mt: 2.5, mb: 3.5 }}>
                        <LinearProgress variant="determinate" value={Math.min(100, d.percent)} sx={{ height: 12, borderRadius: 6 }}
                          color={d.onTrack === false ? 'warning' : 'success'} />
                        {d.targets.map((m) => (
                          <Tooltip key={m.dueDate} title={`${pct(m.percent)} by ${formatDate(m.dueDate)} (${formatTzs(m.expected)})`}>
                            <Box sx={{ position: 'absolute', left: `${Math.min(100, m.percent)}%`, top: -6, height: 24, borderLeft: '2px solid', borderColor: m.passed ? 'text.primary' : 'text.disabled' }}>
                              <Typography variant="caption" sx={{ position: 'absolute', top: 24, left: m.percent > 92 ? -34 : -14, whiteSpace: 'nowrap', color: m.passed ? 'text.primary' : 'text.secondary' }}>{pct(m.percent)}</Typography>
                            </Box>
                          </Tooltip>
                        ))}
                      </Box>
                      <Typography variant="body2">
                        {pct(d.percent)} paid.{' '}
                        {d.currentTarget ? <>Target {pct(d.currentTarget.percent)} by {formatDate(d.currentTarget.dueDate)}: <strong>{d.onTrack ? 'on track' : 'behind'}</strong>.</> : 'The first milestone has not come yet.'}
                      </Typography>
                      {d.targets.filter((m) => !m.passed).slice(0, 1).map((m) => (
                        <Typography key={m.dueDate} variant="caption" color="text.secondary">Next: {pct(m.percent)} by {formatDate(m.dueDate)} ({formatTzs(m.expected)})</Typography>
                      ))}
                    </>
                  )}
                </CardContent>
              </Card>
              <Card sx={{ mb: 2.5 }}>
                <CardContent>
                  <Typography variant="h6" sx={{ mb: 1.5 }}>Debtors by age</Typography>
                  <BarList rows={d.ageing.map((b) => ({ key: b.key, label: b.label, value: Number(b.amount), display: formatTzs(b.amount), note: `${b.count} invoice(s)` }))} />
                </CardContent>
              </Card>
              <Card>
                <CardContent>
                  <Typography variant="h6" sx={{ mb: 1 }}>Work in the bursary</Typography>
                  <WorkRow label={gepg ? 'GePG reconciliation exceptions' : 'Reconciliation exceptions'} value={d.work.reconciliationExceptions} link="/staff/collections?tab=reconciliation" warn />
                  <WorkRow label="Waivers and refunds waiting" value={d.work.adjustmentsOpen} hint={d.work.adjustmentsOpen ? formatTzs(d.work.adjustmentsOpenAmount) : undefined} link="/staff/collections?tab=waivers" />
                  <WorkRow label="Refunds to pay out" value={d.work.refundsToPay} link="/staff/collections?tab=waivers" />
                  <WorkRow label="Sponsor invoices unpaid" value={d.work.sponsorInvoicesOpen} hint={d.work.sponsorInvoicesOpen ? formatTzs(d.work.sponsorOutstanding) : undefined} link="/staff/sponsors" />
                  <WorkRow label="Sponsors' shares not invoiced" value={d.work.sponsorNotInvoiced > 0 ? formatTzs(d.work.sponsorNotInvoiced) : 0} link="/staff/sponsors" />
                  {gepg && <WorkRow label="Control numbers failed (7 days)" value={d.work.controlNumberFailures} link="/staff/collections?tab=debtors" warn />}
                  <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>
                    Reconciliation last signed off: {d.work.lastSignedOffMonth ? new Date(d.work.lastSignedOffMonth).toLocaleDateString('en-GB', { month: 'long', year: 'numeric' }) : 'never'}
                  </Typography>
                </CardContent>
              </Card>
            </Grid>
            <Grid size={{ xs: 12, lg: 8 }}>
              <Card sx={{ mb: 2.5 }}>
                <CardContent>
                  <Typography variant="h6" sx={{ mb: 1 }}>Money received, last 12 months</Typography>
                  <ColumnChart ariaLabel="Money received per month over the last 12 months" format={(v) => `TZS ${short(v)}`}
                    points={d.monthly.map((m) => ({ key: m.key, label: m.label, value: Number(m.amount), tooltip: `${formatTzs(m.amount)} · ${m.count} payment(s)` }))} />
                  <Typography variant="caption" color="text.secondary">{gepg ? "GePG payments and bank remittances; sponsors' shares moved onto students and waivers are not money received." : "Mobile money and bank payments; sponsors' shares moved onto students and waivers are not money received."}</Typography>
                </CardContent>
              </Card>
              <Card sx={{ mb: 2.5 }}>
                <CardContent sx={{ pb: 0 }}><Typography variant="h6">Annual fees by class</Typography></CardContent>
                <TableContainer>
                  <Table size="small">
                    <TableHead><TableRow>
                      <TableCell>Class</TableCell><TableCell align="right" sx={{ display: { xs: 'none', xl: 'table-cell' } }}>Invoices</TableCell><TableCell align="right">Billed</TableCell>
                      <TableCell align="right">Paid</TableCell><TableCell align="right" sx={{ display: { xs: 'none', md: 'table-cell' } }}>From sponsors</TableCell>
                      <TableCell align="right">Owed</TableCell><TableCell sx={{ minWidth: 110 }}>Paid</TableCell>
                    </TableRow></TableHead>
                    <TableBody>
                      {d.programmes.map((p) => (
                        <TableRow key={`${p.programmeId}-${p.yearOfStudy}`}>
                          <TableCell sx={{ whiteSpace: 'nowrap' }}><Tooltip title={p.name ?? ''}><Typography variant="body2" sx={{ fontWeight: 600 }}>{pcode(p.code)}{p.yearOfStudy ? ` · year ${p.yearOfStudy}` : ''}</Typography></Tooltip>
                            <Typography variant="caption" color="text.secondary">{p.invoices} invoice{p.invoices === 1 ? '' : 's'}</Typography></TableCell>
                          <TableCell align="right" sx={{ display: { xs: 'none', xl: 'table-cell' } }}>{p.invoices}</TableCell>
                          <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(p.billed)}</TableCell>
                          <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(p.paid)}</TableCell>
                          <TableCell align="right" sx={{ whiteSpace: 'nowrap', display: { xs: 'none', md: 'table-cell' } }}>{p.sponsorPending > 0 ? formatTzs(p.sponsorPending) : '—'}</TableCell>
                          <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(p.balance)}</TableCell>
                          <TableCell>
                            <Stack direction="row" spacing={1} alignItems="center">
                              <LinearProgress variant="determinate" value={Math.min(100, Number(p.percent))} sx={{ flexGrow: 1, height: 6, borderRadius: 3 }} />
                              <Typography variant="caption" sx={{ minWidth: 40, textAlign: 'right' }}>{pct(p.percent)}</Typography>
                            </Stack>
                          </TableCell>
                        </TableRow>
                      ))}
                      {!d.programmes.length && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 1 }}>No annual fees billed for {d.academicYear} yet.</Typography></TableCell></TableRow>}
                    </TableBody>
                  </Table>
                </TableContainer>
              </Card>
              <Grid container spacing={2.5}>
                <Grid size={{ xs: 12, md: 6 }}>
                  <Card sx={{ height: '100%' }}>
                    <CardContent>
                      <Typography variant="h6" sx={{ mb: 1.5 }}>Received by purpose (12 months)</Typography>
                      <BarList rows={d.byPurpose.map((b) => ({ key: b.key, label: b.label, value: Number(b.amount), display: formatTzs(b.amount), note: `${b.count} payment(s)` }))} />
                    </CardContent>
                  </Card>
                </Grid>
                <Grid size={{ xs: 12, md: 6 }}>
                  <Card sx={{ height: '100%' }}>
                    <CardContent sx={{ pb: 0 }}><Typography variant="h6">Largest debtors</Typography></CardContent>
                    <Table size="small">
                      <TableBody>
                        {d.topDebtors.map((t) => (
                          <TableRow key={t.invoiceNo}>
                            <TableCell>
                              <Typography variant="body2" sx={{ fontWeight: 600 }}>{t.payerName}</Typography>
                              <Typography variant="caption" color="text.secondary">{t.registrationNo ?? t.invoiceNo}{t.daysOverdue > 0 ? ` · ${t.daysOverdue} days overdue` : ''}</Typography>
                            </TableCell>
                            <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(t.balance)}</TableCell>
                          </TableRow>
                        ))}
                        {!d.topDebtors.length && <TableRow><TableCell><Typography color="text.secondary">Nobody owes annual fees.</Typography></TableCell></TableRow>}
                      </TableBody>
                    </Table>
                  </Card>
                </Grid>
              </Grid>
            </Grid>
          </Grid>
          {targets && d.academicYearId && <TargetsDialog yearId={d.academicYearId} year={d.academicYear ?? ''} onClose={() => setTargets(false)} />}
          {postings && <PostingsDialog onClose={() => setPostings(false)} />}
        </>
      )}
    </>
  );
}

function WorkRow({ label, value, hint, link, warn }: { label: string; value: number | string; hint?: string; link: string; warn?: boolean }) {
  const zero = value === 0;
  return (
    <Stack direction="row" alignItems="center" justifyContent="space-between" sx={{ py: 0.5 }}>
      <Typography variant="body2" color={zero ? 'text.secondary' : undefined}>{label}{hint && <Typography component="span" variant="caption" color="text.secondary"> · {hint}</Typography>}</Typography>
      <Button size="small" component={StaffLink} to={link} color={!zero && warn ? 'warning' : 'primary'} sx={{ minWidth: 0, fontWeight: 700 }}>{value}</Button>
    </Stack>
  );
}

function TargetsDialog({ yearId, year, onClose }: { yearId: number; year: string; onClose: () => void }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'finance-targets', yearId], queryFn: () => api<{ dueDate: string; percent: number }[]>(`/api/finance/targets?academicYearId=${yearId}`, staff) });
  const [rows, setRows] = useState<{ dueDate: string; percent: string }[] | null>(null);
  useEffect(() => { if (q.data && rows == null) setRows(q.data.map((t) => ({ dueDate: t.dueDate, percent: String(t.percent) }))); }, [q.data, rows]);
  const save = useMutation({
    mutationFn: () => api(`/api/finance/targets?academicYearId=${yearId}`, { ...staff, method: 'PUT', body: { targets: (rows ?? []).map((r) => ({ dueDate: r.dueDate, percent: Number(r.percent) })) } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff', 'finance-dashboard'] }); onClose(); },
  });
  const set = (i: number, patch: Partial<{ dueDate: string; percent: string }>) => setRows((rs) => (rs ?? []).map((r, j) => (j === i ? { ...r, ...patch } : r)));
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Collection targets {year}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>The share of the year's annual fees to be collected by each date. Milestones must not go down over time.</Typography>
        <ErrorAlert error={q.error ?? save.error} />
        <Stack spacing={1.5}>
          {(rows ?? []).map((r, i) => (
            <Stack key={i} direction="row" spacing={1} alignItems="center">
              <TextField size="small" type="date" label="By" value={r.dueDate} onChange={(e) => set(i, { dueDate: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
              <TextField fullWidth={false} size="small" type="number" label="% of annual fees" value={r.percent} onChange={(e) => set(i, { percent: e.target.value })} sx={{ width: 160 }}
                slotProps={{ htmlInput: { min: 1, max: 100 } }} />
              <IconButton aria-label="Remove milestone" onClick={() => setRows((rs) => (rs ?? []).filter((_, j) => j !== i))}><DeleteIcon /></IconButton>
            </Stack>
          ))}
        </Stack>
        <Button startIcon={<AddIcon />} sx={{ mt: 1 }} onClick={() => setRows((rs) => [...(rs ?? []), { dueDate: today(), percent: '' }])}>Add milestone</Button>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={() => save.mutate()} disabled={save.isPending || (rows ?? []).some((r) => !r.dueDate || !r.percent)}>Save targets</Button></DialogActions>
    </Dialog>
  );
}

function PostingsDialog({ onClose }: { onClose: () => void }) {
  const first = today().slice(0, 8) + '01';
  const [from, setFrom] = useState(first);
  const [to, setTo] = useState(today());
  const [err, setErr] = useState<unknown>(null);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Postings for the accounting system</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Totals by month, source and fee item (CSV), for MUSE or your accounting system.</Typography>
        <ErrorAlert error={err} />
        <Stack spacing={2}>
          <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button>
        <Button variant="contained" startIcon={<DownloadIcon />} onClick={() => download(`/api/finance/postings.csv?from=${from}&to=${to}`, 'staff', `postings-${from}-to-${to}.csv`).then(onClose).catch(setErr)}>Download</Button></DialogActions>
    </Dialog>
  );
}

export function SponsorsPage() {
  const can = useRoles();
  const navigate = useNavigate();
  const school = useInstitution().kind === 'SCHOOL'; // b445: no loans board for a school
  const [editing, setEditing] = useState<SponsorRow | 'new' | null>(null);
  const q = useQuery({ queryKey: ['staff', 'sponsors'], queryFn: () => api<SponsorRow[]>('/api/finance/sponsors', staff) });
  const officerOnly = can(['SPONSOR_OFFICER']) && !can([...BURSARY, 'MANAGEMENT_VIEWER', 'AUDITOR']);
  if (officerOnly && q.data?.length === 1) return <Navigate to={`/staff/sponsors/${q.data[0].id}`} replace />;
  return (
    <>
      <PageTitle title="Sponsors" subtitle={school ? 'Sponsors such as government, religious bodies, companies and NGOs, the students they sponsor, sponsor invoices and statements.'
        : 'Sponsors such as HESLB, the students they sponsor, sponsor invoices and statements.'}
        action={can(BURSARY) ? <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add sponsor</Button> : undefined} />
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {q.data && (
        <TableContainer component={Card}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Sponsor</TableCell><TableCell sx={{ display: { xs: 'none', md: 'table-cell' } }}>Contact</TableCell>
              <TableCell align="right">Students</TableCell><TableCell align="right">Invoiced</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Owed</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {q.data.map((s) => (
                <TableRow key={s.id} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/staff/sponsors/${s.id}`)}>
                  <TableCell>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{s.name}{!s.active && <Chip size="small" label="Inactive" sx={{ ml: 1, height: 20 }} />}</Typography>
                    <Typography variant="caption" color="text.secondary">{s.code} · {KIND_LABEL[s.kind]}</Typography>
                  </TableCell>
                  <TableCell sx={{ display: { xs: 'none', md: 'table-cell' } }}>
                    <Typography variant="body2">{s.contactName ?? '—'}</Typography>
                    <Typography variant="caption" color="text.secondary">{[s.contactPhone, s.contactEmail].filter(Boolean).join(' · ')}</Typography>
                  </TableCell>
                  <TableCell align="right">{s.students}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(s.invoiced)}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(s.paid)}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(s.balance)}</TableCell>
                </TableRow>
              ))}
              {!q.data.length && <TableRow><TableCell colSpan={6}><Typography color="text.secondary" sx={{ py: 1 }}>No sponsors yet.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {editing && <SponsorDialog sponsor={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  );
}

export function SponsorDialog({ sponsor, onClose }: { sponsor: SponsorRow | null; onClose: () => void }) {
  const qc = useQueryClient();
  const school = useInstitution().kind === 'SCHOOL'; // b445: HESLB lends to students in higher education only
  const [f, setF] = useState({ code: sponsor?.code ?? '', name: sponsor?.name ?? '', kind: sponsor?.kind ?? (school ? 'GOVERNMENT' : 'LOAN_BOARD'), contactName: sponsor?.contactName ?? '',
    contactPhone: sponsor?.contactPhone ?? '', contactEmail: sponsor?.contactEmail ?? '', address: sponsor?.address ?? '', active: sponsor?.active ?? true });
  const set = (k: keyof typeof f, v: string | boolean) => setF((x) => ({ ...x, [k]: v }));
  const save = useMutation({
    mutationFn: () => api(sponsor ? `/api/finance/sponsors/${sponsor.id}` : '/api/finance/sponsors', { ...staff, method: sponsor ? 'PUT' : 'POST',
      body: { ...f, contactName: f.contactName || undefined, contactPhone: f.contactPhone || undefined, contactEmail: f.contactEmail || undefined, address: f.address || undefined } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff'] }); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{sponsor ? `Edit ${sponsor.name}` : 'Add a sponsor'}</DialogTitle>
      <DialogContent>
        <ErrorAlert error={save.error} />
        <Grid container spacing={1.5} sx={{ mt: 0.5 }}>
          <Grid size={{ xs: 4 }}><TextField fullWidth size="small" label="Code" value={f.code} onChange={(e) => set('code', e.target.value.toUpperCase())} /></Grid>
          <Grid size={{ xs: 8 }}><TextField fullWidth size="small" label="Name" value={f.name} onChange={(e) => set('name', e.target.value)} /></Grid>
          <Grid size={{ xs: 6 }}><TextField fullWidth size="small" select label="Kind" value={f.kind} onChange={(e) => set('kind', e.target.value)}>
            {Object.entries(KIND_LABEL).filter(([k]) => !school || k !== 'LOAN_BOARD' || f.kind === k).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}</TextField></Grid>
          <Grid size={{ xs: 6 }}><TextField fullWidth size="small" label="Contact person" value={f.contactName} onChange={(e) => set('contactName', e.target.value)} /></Grid>
          <Grid size={{ xs: 6 }}><TextField fullWidth size="small" label="Phone" value={f.contactPhone} onChange={(e) => set('contactPhone', e.target.value)} /></Grid>
          <Grid size={{ xs: 6 }}><TextField fullWidth size="small" label="Email" value={f.contactEmail} onChange={(e) => set('contactEmail', e.target.value)} /></Grid>
          <Grid size={12}><TextField fullWidth size="small" label="Address" value={f.address} onChange={(e) => set('address', e.target.value)} /></Grid>
          {sponsor && <Grid size={12}><TextField fullWidth size="small" select label="Status" value={f.active ? 'yes' : 'no'} onChange={(e) => set('active', e.target.value === 'yes')}>
            <MenuItem value="yes">Active</MenuItem><MenuItem value="no">Inactive</MenuItem></TextField></Grid>}
        </Grid>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={() => save.mutate()} disabled={!f.code || !f.name || save.isPending}>Save</Button></DialogActions>
    </Dialog>
  );
}
