import { IndexNo } from '../../components/IndexNo';
import CloudDownloadIcon from '@mui/icons-material/CloudDownload';
import DownloadIcon from '@mui/icons-material/Download';
import FactCheckIcon from '@mui/icons-material/FactCheck';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import GroupAddIcon from '@mui/icons-material/GroupAdd';
import ReplayIcon from '@mui/icons-material/Replay';
import SearchIcon from '@mui/icons-material/Search';
import SmsIcon from '@mui/icons-material/SmsOutlined';
import StopIcon from '@mui/icons-material/StopCircleOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, InputAdornment, LinearProgress, MenuItem, Stack, Table, TableCell,
  TableContainer, TableHead, TablePagination, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Fragment, useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, download, formatDate, formatDateTime } from '../../api/client';
import type { Programme } from '../../api/types';
import { ROLES } from '../../auth/access';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle, snStart } from '../../components/common';
import { NactvetDetailsDialog } from '../../components/NactvetDetails';

const staff = { realm: 'staff' as const };
const BASE = '/api/admission/nactvet-verified';

interface Options { years: string[]; intakes: string[]; linked: boolean; jobs: string; store: string; cache: string }
interface Pull {
  id: number; kind: 'FEEDBACK' | 'ENROLMENT' | 'REGISTER'; academicYear: string; intake: string; intakeSent?: string;
  status: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'STOPPED'; nextPage: number; totalPages?: number; totalRecords?: number; read: number; ours: number;
  created: number; changed: number; matched?: number; message?: string; requestedByName: string; requestedAt: string; finishedAt?: string;
}
interface Summary {
  academicYear: string; intake: string; total: number; verified: number; queried: number; rejected: number; pending: number;
  matched: number; students: number; registered: number; missing: number; ready: number; needDetails: number; sent: number;
  lastPulledAt?: string; lastCheckedAt?: string;
}
interface Row {
  id: number; academicYear: string; intake: string; indexNumber?: string; verificationId?: string; fullName: string; sex?: string; dateOfBirth?: string;
  programme?: string; verificationStatus?: string; eligibility?: string; multipleSelection?: string; remarks?: string;
  outcome: 'VERIFIED' | 'QUERIED' | 'REJECTED' | 'PENDING'; applicationRef?: string; registrationNo?: string; nactvetRegNo?: string;
  registeredAtNactvet: boolean; regState: 'NOT_SENT' | 'SENT' | 'REGISTERED' | 'FAILED'; regAnswer?: string; regSentAt?: string; missing: string[];
}
interface RowPage { content: Row[]; totalElements: number; page: number; size: number }

const OUTCOMES: { value: string; label: string }[] = [
  { value: '', label: 'Any outcome' },
  { value: 'VERIFIED', label: 'Approved and eligible' },
  { value: 'MISSING', label: 'Approved, not yet registered at NACTVET' },
  { value: 'REGISTERED', label: 'Approved and registered at NACTVET' },
  { value: 'QUERIED', label: 'Queried' },
  { value: 'REJECTED', label: 'Not verified' },
  { value: 'PENDING', label: 'Not decided yet' },
];
const REGISTRATION: { value: string; label: string }[] = [
  { value: '', label: 'Any' },
  { value: 'READY', label: 'Ready to register' },
  { value: 'NEEDS_DETAILS', label: 'Needs particulars' },
  { value: 'SENT', label: 'Sent, waiting for NACTVET' },
  { value: 'FAILED', label: 'Not taken by NACTVET' },
];
const OUTCOME_CHIP: Record<Row['outcome'], { label: string; color: 'success' | 'warning' | 'error' | 'default' }> = {
  VERIFIED: { label: 'Approved', color: 'success' }, QUERIED: { label: 'Queried', color: 'warning' },
  REJECTED: { label: 'Not verified', color: 'error' }, PENDING: { label: 'Not decided', color: 'default' },
};
const PULL_CHIP: Record<Pull['status'], 'default' | 'info' | 'success' | 'error' | 'warning'> = {
  QUEUED: 'default', RUNNING: 'info', DONE: 'success', FAILED: 'error', STOPPED: 'warning',
};
const KIND: Record<Pull['kind'], string> = { FEEDBACK: 'Pull results', ENROLMENT: 'Check at NACTVET', REGISTER: 'Register' };
const intakeName = (i: string) => (i === 'SEPT' ? 'September' : i === 'MARCH' ? 'March' : i);
const n = (v?: number) => (v ?? 0).toLocaleString();

/** What a job did, in its own words. */
function result(p: Pull) {
  if (p.kind === 'ENROLMENT') return `${n(p.ours)} enrolled at NACTVET · ${n(p.changed)} newly found registered${p.matched != null ? ` · ${n(p.matched)} registered in all` : ''}`;
  if (p.kind === 'REGISTER') return `${n(p.totalRecords)} ready · ${n(p.ours)} sent${p.changed ? ` · ${n(p.changed)} not taken` : ''}`;
  return `${n(p.read)} read · ${n(p.ours)} this college · ${n(p.created)} new · ${n(p.changed)} changed${p.matched != null ? ` · ${n(p.matched)} linked` : ''}`;
}

/**
 * The college's applicants as NACTVET's verification lists them, with each one's student verification id (SVID), and their
 * registration at NACTVET: check who NACTVET has registered, complete the particulars it needs, register the rest.
 */
export default function NactvetVerifiedPage() {
  const qc = useQueryClient();
  const roles = useSession().user('staff')?.roles ?? [];
  const office = roles.some((r) => r === ROLES.ADMIN || r === ROLES.ADMISSIONS || r === ROLES.REGISTRAR);
  const registry = roles.some((r) => r === ROLES.ADMIN || r === ROLES.REGISTRAR);
  const [toRegistry, setToRegistry] = useState<Summary | null>(null);
  const options = useQuery({ queryKey: ['staff', 'nactvet-verified', 'options'], queryFn: () => api<Options>(`${BASE}/options`, staff) });
  const pulls = useQuery({
    queryKey: ['staff', 'nactvet-verified', 'pulls'], queryFn: () => api<Pull[]>(`${BASE}/pulls?limit=12`, staff),
    refetchInterval: (q) => (q.state.data?.some((p) => p.status === 'QUEUED' || p.status === 'RUNNING') ? 2000 : false),
  });
  const busy = !!pulls.data?.some((p) => p.status === 'QUEUED' || p.status === 'RUNNING');
  const summary = useQuery({ queryKey: ['staff', 'nactvet-verified', 'summary'], queryFn: () => api<Summary[]>(`${BASE}/summary`, staff) });
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });

  // when the background jobs finish, the figures and list are read again
  const [wasBusy, setWasBusy] = useState(false);
  useEffect(() => {
    if (wasBusy && !busy) qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified'] });
    setWasBusy(busy);
  }, [busy]); // eslint-disable-line react-hooks/exhaustive-deps

  const [years, setYears] = useState<string[]>([]);
  const [intakes, setIntakes] = useState<string[]>(['SEPT', 'MARCH']);
  useEffect(() => {
    if (options.data && !years.length) setYears([options.data.years[0]]);
  }, [options.data]); // eslint-disable-line react-hooks/exhaustive-deps
  const toggle = (list: string[], v: string) => (list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);
  const [notice, setNotice] = useState<string | null>(null);
  const refreshJobs = () => qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified', 'pulls'] });

  const start = useMutation({
    mutationFn: () => api<Pull[]>(`${BASE}/pulls`, { ...staff, method: 'POST', body: { years, intakes } }), onSuccess: refreshJobs,
  });
  const stop = useMutation({ mutationFn: () => api(`${BASE}/pulls/stop`, { ...staff, method: 'POST' }), onSuccess: refreshJobs });
  const resume = useMutation({ mutationFn: (id: number) => api<Pull>(`${BASE}/pulls/${id}/resume`, { ...staff, method: 'POST' }), onSuccess: refreshJobs });
  const check = useMutation({
    mutationFn: (s: Summary) => api<Pull>(`${BASE}/checks`, { ...staff, method: 'POST', body: { year: s.academicYear, intake: s.intake } }), onSuccess: refreshJobs,
  });
  const register = useMutation({
    mutationFn: (s: Summary) => api<Pull>(`${BASE}/registrations`, { ...staff, method: 'POST', body: { year: s.academicYear, intake: s.intake } }),
    onSuccess: refreshJobs,
  });
  const ask = useMutation({
    mutationFn: (s: Summary) => api<{ asked: number }>(`${BASE}/biodata/ask`, { ...staff, method: 'POST', body: { year: s.academicYear, intake: s.intake } }),
    onSuccess: (r) => {
      setNotice(r.asked ? `${r.asked} applicant(s) and student(s) were asked by SMS to complete their particulars in their portal.`
        : 'Nobody to ask: those who need particulars have no CIMS account or mobile number, or were asked in the last day. Complete them here.');
      qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified'] });
    },
  });

  // the list
  const [year, setYear] = useState('');
  const [intake, setIntake] = useState('');
  const [outcome, setOutcome] = useState('');
  const [registration, setRegistration] = useState('');
  const [match, setMatch] = useState('');
  const [programmeId, setProgrammeId] = useState('');
  const [q, setQ] = useState('');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [details, setDetails] = useState<number | null>(null);
  const [trying, setTrying] = useState<Row | null>(null);
  useEffect(() => { const t = setTimeout(() => { setSearch(q.trim()); setPage(0); }, 300); return () => clearTimeout(t); }, [q]);
  const params = new URLSearchParams();
  if (year) params.set('year', year);
  if (intake) params.set('intake', intake);
  if (outcome) params.set('outcome', outcome);
  if (registration) params.set('registration', registration);
  if (match) params.set('match', match);
  if (programmeId) params.set('programmeId', programmeId);
  if (search) params.set('q', search);
  const listParams = new URLSearchParams(params);
  listParams.set('page', String(page));
  listParams.set('size', String(size));
  const rows = useQuery({
    queryKey: ['staff', 'nactvet-verified', 'rows', listParams.toString()],
    queryFn: () => api<RowPage>(`${BASE}?${listParams}`, staff),
  });
  const [dlError, setDlError] = useState<unknown>(null);
  const filtered = !!(year || intake || outcome || registration || match || programmeId || search);
  const show = (y: string, i: string, o: string, r = '') => { setYear(y); setIntake(i); setOutcome(o); setRegistration(r); setMatch(''); setPage(0); };

  // b124: only the latest job of each kind, year and intake (and any still going); earlier ones on request
  const [allPulls, setAllPulls] = useState(false);
  const pullKey = (p: { kind: string; academicYear: string; intake: string }) => `${p.kind}|${p.academicYear}|${p.intake}`;
  const latestPull = new Map<string, number>();
  for (const p of pulls.data ?? []) if ((latestPull.get(pullKey(p)) ?? 0) < p.id) latestPull.set(pullKey(p), p.id);
  const livePulls = (pulls.data ?? []).filter((p) => p.status === 'QUEUED' || p.status === 'RUNNING' || latestPull.get(pullKey(p)) === p.id);
  const shownPulls = allPulls ? pulls.data ?? [] : livePulls;
  const olderPulls = (pulls.data?.length ?? 0) - livePulls.length;
  if (options.isLoading) return <Loading />;
  const o = options.data;

  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="NACTVET verification results"
        subtitle="The college's applicants as NACTVET's verification lists them, with each approved applicant's student verification id (SVID), and their registration at NACTVET. NACTVET gives a registration number only when it registers a student, so CIMS checks at NACTVET before registering anyone." />
      <ErrorAlert error={options.error ?? start.error ?? stop.error ?? resume.error ?? check.error ?? register.error ?? ask.error ?? dlError} />
      {notice && <Alert severity="info" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}
      {o && !o.linked && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          This college is not linked to its NACTVET institution record yet, so CIMS cannot tell its applicants from other colleges' in NACTVET's list.
          Msingi links it in the console (Institutions › this college).
        </Alert>
      )}

      {office && o && (
        <Card sx={{ mb: 2.5 }}>
          <CardContent>
            <Typography variant="h6" sx={{ mb: 0.5 }}>Pull from NACTVET</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              Choose the application years and intakes. NACTVET answers with the whole country page by page, so a year can take a few minutes;
              you can leave this page and come back. A job that stops part way carries on from where it stopped.
            </Typography>
            <Grid container spacing={2} alignItems="center">
              <Grid size={{ xs: 12, md: 7 }}>
                <Typography variant="caption" color="text.secondary" display="block" sx={{ mb: 0.5 }}>Application year (the year the intake starts)</Typography>
                <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
                  {o.years.map((y) => (
                    <Chip key={y} label={y} clickable disabled={busy} color={years.includes(y) ? 'primary' : 'default'}
                      variant={years.includes(y) ? 'filled' : 'outlined'} onClick={() => setYears(toggle(years, y))} />
                  ))}
                </Stack>
              </Grid>
              <Grid size={{ xs: 12, md: 3 }}>
                <Typography variant="caption" color="text.secondary" display="block" sx={{ mb: 0.5 }}>Intake</Typography>
                <Stack direction="row" spacing={1}>
                  {o.intakes.map((i) => (
                    <Chip key={i} label={intakeName(i)} clickable disabled={busy} color={intakes.includes(i) ? 'primary' : 'default'}
                      variant={intakes.includes(i) ? 'filled' : 'outlined'} onClick={() => setIntakes(toggle(intakes, i))} />
                  ))}
                </Stack>
              </Grid>
              <Grid size={{ xs: 12, md: 2 }} sx={{ display: 'flex', justifyContent: { md: 'flex-end' } }}>
                {busy ? (
                  <Button variant="outlined" color="warning" startIcon={<StopIcon />} disabled={stop.isPending} onClick={() => stop.mutate()}>Stop</Button>
                ) : (
                  <Tooltip title={!o.linked ? 'The college is not linked to NACTVET yet' : !years.length || !intakes.length ? 'Choose a year and an intake' : ''}>
                    <span>
                      <Button variant="contained" startIcon={<CloudDownloadIcon />} disabled={!o.linked || !years.length || !intakes.length || start.isPending}
                        onClick={() => start.mutate()}>
                        Pull{years.length * intakes.length > 1 ? ` (${years.length * intakes.length})` : ''}
                      </Button>
                    </span>
                  </Tooltip>
                )}
              </Grid>
            </Grid>
          </CardContent>
        </Card>
      )}

      {!!pulls.data?.length && (
        <Card sx={{ mb: 2.5 }}>
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Year and intake</TableCell><TableCell>Job</TableCell><TableCell>Status</TableCell><TableCell sx={{ minWidth: 240 }}>Progress and result</TableCell>
                  <TableCell>By</TableCell><TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {shownPulls.map((p) => {
                  const done = Math.max(0, p.nextPage - 1);
                  const pct = p.totalPages ? Math.min(100, Math.round((done / p.totalPages) * 100)) : 0;
                  return (
                    <TableRow key={p.id}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{p.academicYear} · {intakeName(p.intake)}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{KIND[p.kind]}</TableCell>
                      <TableCell><Chip size="small" color={PULL_CHIP[p.status]} label={p.status === 'QUEUED' ? 'Waiting' : p.status === 'RUNNING' ? 'Working' : p.status.charAt(0) + p.status.slice(1).toLowerCase()} /></TableCell>
                      <TableCell>
                        {p.status === 'RUNNING' && (
                          <Box sx={{ mb: 0.5 }}>
                            <LinearProgress variant={p.totalPages ? 'determinate' : 'indeterminate'} value={pct} sx={{ height: 6, borderRadius: 3 }} />
                            <Typography variant="caption" color="text.secondary">
                              {p.totalPages ? `${p.kind === 'REGISTER' ? 'Batch' : 'Page'} ${done} of ${p.totalPages}` : 'Starting'}
                            </Typography>
                          </Box>
                        )}
                        {p.status !== 'QUEUED' && <Typography variant="body2">{result(p)}</Typography>}
                        {p.message && <Typography variant="caption" color={p.status === 'FAILED' ? 'error' : 'text.secondary'} display="block">{p.message}</Typography>}
                      </TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}><Typography variant="body2">{p.requestedByName}</Typography>
                        <Typography variant="caption" color="text.secondary">{formatDateTime(p.requestedAt)}</Typography></TableCell>
                      <TableCell align="right">
                        {office && (p.status === 'FAILED' || p.status === 'STOPPED') && !busy && latestPull.get(pullKey(p)) === p.id && (
                          <Button size="small" startIcon={<ReplayIcon />} disabled={resume.isPending} onClick={() => resume.mutate(p.id)}>Resume</Button>
                        )}
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          </TableContainer>
          {olderPulls > 0 && (
            <Box sx={{ px: 2, py: 1, display: 'flex', alignItems: 'center', gap: 1, borderTop: 1, borderColor: 'divider' }}>
              <Typography variant="caption" color="text.secondary" sx={{ flexGrow: 1 }}>
                {allPulls ? 'Showing every job.' : `${olderPulls} earlier job(s) for the same year, intake and kind are hidden. They stay in the audit trail.`}
              </Typography>
              <Button size="small" onClick={() => setAllPulls(!allPulls)}>{allPulls ? 'Hide them' : 'Show them'}</Button>
            </Box>
          )}
        </Card>
      )}

      {!!summary.data?.length && (
        <Card sx={{ mb: 2.5 }}>
          <CardContent sx={{ pb: 1 }}>
            <Typography variant="h6">By year and intake</Typography>
            <Typography variant="body2" color="text.secondary">
              Click a figure to list those applicants. To register: <strong>Check at NACTVET</strong> (who it has registered), complete the particulars of
              those who need them (or <strong>Ask by SMS</strong> so applicants complete them in their portal), then <strong>Register</strong>.
            </Typography>
          </CardContent>
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Year and intake</TableCell><TableCell align="right">Applicants</TableCell><TableCell align="right">Approved</TableCell>
                  <TableCell align="right">Registered</TableCell><TableCell align="right">Ready</TableCell><TableCell align="right">Need particulars</TableCell>
                  <TableCell align="right">Sent</TableCell><TableCell align="right">Queried</TableCell><TableCell align="right">Not verified</TableCell>
                  <TableCell align="right">Not decided</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {summary.data.map((s) => {
                  const fig = (v: number, oc: string, reg = '', tone?: 'success.main' | 'warning.main' | 'error.main') => (
                    <Button size="small" disabled={!v} onClick={() => show(s.academicYear, s.intake, oc, reg)}
                      sx={{ minWidth: 0, px: 1, fontWeight: 600, color: v && tone ? tone : undefined }}>{v.toLocaleString()}</Button>
                  );
                  return (
                    <Fragment key={s.academicYear + s.intake}>
                    <TableRow sx={office ? { '& > td': { borderBottom: 0 } } : undefined}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{s.academicYear} · {intakeName(s.intake)}
                        <Typography variant="caption" color="text.secondary" display="block">{s.matched.toLocaleString()} of {s.total.toLocaleString()} linked in CIMS</Typography>
                        <Typography variant="caption" color="text.secondary" display="block">
                          Checked at NACTVET: {s.lastCheckedAt ? formatDateTime(s.lastCheckedAt) : 'not yet'}
                        </Typography>
                      </TableCell>
                      <TableCell align="right">{fig(s.total, '')}</TableCell>
                      <TableCell align="right">{fig(s.verified, 'VERIFIED', '', 'success.main')}</TableCell>
                      <TableCell align="right">{fig(s.registered, 'REGISTERED')}</TableCell>
                      <TableCell align="right">{fig(s.ready, 'MISSING', 'READY', 'success.main')}</TableCell>
                      <TableCell align="right">{fig(s.needDetails, 'MISSING', 'NEEDS_DETAILS', 'warning.main')}</TableCell>
                      <TableCell align="right">{fig(s.sent, 'MISSING', 'SENT')}</TableCell>
                      <TableCell align="right">{fig(s.queried, 'QUERIED', '', 'warning.main')}</TableCell>
                      <TableCell align="right">{fig(s.rejected, 'REJECTED', '', 'error.main')}</TableCell>
                      <TableCell align="right">{fig(s.pending, 'PENDING')}</TableCell>
                    </TableRow>
                    {office && (
                      <TableRow>
                        <TableCell colSpan={10} sx={{ pt: 0 }}>
                          <Stack direction="row" spacing={0.5} justifyContent="flex-end" useFlexGap flexWrap="wrap">
                            <Tooltip title="Read NACTVET's list of the college's enrolled students: who it has registered, with their registration numbers">
                              <span><Button size="small" startIcon={<FactCheckIcon />} disabled={busy || !s.verified} onClick={() => check.mutate(s)}>Check</Button></span>
                            </Tooltip>
                            <Tooltip title={s.needDetails ? 'Ask by SMS those with a CIMS account to complete their particulars in their portal' : 'Nobody needs particulars'}>
                              <span><Button size="small" startIcon={<SmsIcon />} disabled={!s.needDetails || ask.isPending} onClick={() => ask.mutate(s)}>Ask</Button></span>
                            </Tooltip>
                            {registry && (
                              <Tooltip title={s.registered > s.students ? 'Make CIMS students of those NACTVET has registered who are not students in CIMS yet' : 'Everyone NACTVET registered is a CIMS student'}>
                                <span><Button size="small" startIcon={<GroupAddIcon />} disabled={busy || s.registered <= s.students} onClick={() => setToRegistry(s)}>
                                  To students
                                </Button></span>
                              </Tooltip>
                            )}
                            <Tooltip title={s.ready ? 'Send their particulars and register them at NACTVET by SVID (after a check at NACTVET in the last day)' : 'Nobody is ready to register'}>
                              <span><Button size="small" variant="contained" startIcon={<HowToRegIcon />} disabled={busy || !s.ready} onClick={() => register.mutate(s)}>
                                Register{s.ready ? ` (${s.ready})` : ''}
                              </Button></span>
                            </Tooltip>
                          </Stack>
                        </TableCell>
                      </TableRow>
                    )}
                    </Fragment>
                  );
                })}
              </TableBody>
            </Table>
          </TableContainer>
        </Card>
      )}

      <Card>
        <CardContent sx={{ pb: 1 }}>
          <Grid container spacing={1.5}>
            <Grid size={{ xs: 12, md: 8 }}>
              <TextField fullWidth size="small" placeholder="Search by name, index number, SVID or NACTVET registration number" value={q} onChange={(e) => setQ(e.target.value)}
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
            </Grid>
            <Grid size={{ xs: 12, md: 4 }} sx={{ display: 'flex', justifyContent: 'flex-end', gap: 1 }}>
              {filtered && <Button onClick={() => { show('', '', ''); setProgrammeId(''); setQ(''); }}>Clear filters</Button>}
              <Button variant="outlined" startIcon={<DownloadIcon />} disabled={!rows.data?.totalElements}
                onClick={() => download(`${BASE}/export.csv?${params}`, 'staff', 'nactvet-verification-results.csv').catch(setDlError)}>Export CSV</Button>
            </Grid>
            <Grid size={{ xs: 6, md: 1.5 }}>
              <TextField select fullWidth size="small" label="Year" value={year} onChange={(e) => { setYear(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All years</MenuItem>
                {o?.years.map((y) => <MenuItem key={y} value={y}>{y}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, md: 1.5 }}>
              <TextField select fullWidth size="small" label="Intake" value={intake} onChange={(e) => { setIntake(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All intakes</MenuItem>
                {o?.intakes.map((i) => <MenuItem key={i} value={i}>{intakeName(i)}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 12, md: 3 }}>
              <TextField select fullWidth size="small" label="Outcome" value={outcome} onChange={(e) => { setOutcome(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                {OUTCOMES.map((x) => <MenuItem key={x.value} value={x.value}>{x.label}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 12, md: 2 }}>
              <TextField select fullWidth size="small" label="Registration" value={registration} onChange={(e) => { setRegistration(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                {REGISTRATION.map((x) => <MenuItem key={x.value} value={x.value}>{x.label}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 12, md: 1.5 }}>
              <TextField select fullWidth size="small" label="In CIMS" value={match} onChange={(e) => { setMatch(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any</MenuItem>
                <MenuItem value="MATCHED">Linked to an applicant</MenuItem>
                <MenuItem value="UNMATCHED">Not found in CIMS</MenuItem>
                <MenuItem value="STUDENT">Already a student</MenuItem>
              </TextField>
            </Grid>
            <Grid size={{ xs: 12, md: 2.5 }}>
              <TextField select fullWidth size="small" label="Programme" value={programmeId} onChange={(e) => { setProgrammeId(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All programmes</MenuItem>
                {programmes.data?.map((p) => <MenuItem key={p.id} value={String(p.id)}>{p.name}</MenuItem>)}
              </TextField>
            </Grid>
          </Grid>
        </CardContent>
        <ErrorAlert error={rows.error} />
        {rows.isLoading ? <Loading /> : (
          <>
            <TableContainer>
              <Table style={snStart(page * size)} size="small" sx={{ '& td': { verticalAlign: 'top', py: 1.25 } }}>
                <TableHead>
                  <TableRow>
                    <TableCell sx={{ width: '28%' }}>Applicant</TableCell>
                    <TableCell sx={{ width: '26%' }}>Programme</TableCell>
                    <TableCell sx={{ width: '26%' }}>NACTVET says</TableCell>
                    <TableCell sx={{ width: '20%' }}>In CIMS and at NACTVET</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody paged={false}>
                  {rows.data?.content.map((r) => (
                    <TableRow key={r.id} hover>
                      <TableCell>
                        <Typography variant="body2" fontWeight={600}>{r.fullName || '—'}</Typography>
                        <Typography variant="caption" color="text.secondary" display="block">
                          {[r.sex, r.dateOfBirth ? formatDate(r.dateOfBirth) : null, `${r.academicYear} ${intakeName(r.intake)}`].filter(Boolean).join(' · ')}
                        </Typography>
                        <Stack direction="row" spacing={1.5} useFlexGap flexWrap="wrap" sx={{ mt: 0.5 }}>
                          <Box>
                            <Typography variant="caption" color="text.secondary" display="block" lineHeight={1.2}>CSEE index</Typography>
                            <Typography variant="body2" component="div"><IndexNo value={r.indexNumber} /></Typography>
                          </Box>
                          {r.verificationId && r.verificationId !== r.indexNumber && (
                            <Box>
                              <Typography variant="caption" color="text.secondary" display="block" lineHeight={1.2}>SVID</Typography>
                              <Typography variant="body2" sx={{ fontFamily: 'monospace' }}>{r.verificationId}</Typography>
                            </Box>
                          )}
                        </Stack>
                      </TableCell>
                      <TableCell>
                        {r.programme ? <Typography variant="body2">{r.programme}</Typography>
                          : <Typography variant="caption" color="text.secondary">Not in NACTVET's catalogue here</Typography>}
                      </TableCell>
                      <TableCell>
                        <Chip size="small" color={OUTCOME_CHIP[r.outcome].color} label={OUTCOME_CHIP[r.outcome].label} />
                        {[r.eligibility, r.verificationStatus && r.verificationStatus !== r.eligibility && !['approved', 'rejected', 'verified', 'not verified'].includes(r.verificationStatus.toLowerCase()) ? r.verificationStatus : null].filter(Boolean).map((t) => (
                          <Typography key={t} variant="caption" color="text.secondary" display="block" sx={{ mt: 0.5 }}>{t}</Typography>
                        ))}
                        {r.remarks && r.remarks !== r.eligibility && (
                          <Typography variant="body2" sx={{ mt: 0.5, color: r.outcome === 'VERIFIED' ? 'text.secondary' : r.outcome === 'REJECTED' ? 'error.main' : 'warning.dark', overflowWrap: 'anywhere' }}>
                            {r.remarks}
                          </Typography>
                        )}
                        {r.multipleSelection && <Typography variant="caption" color="warning.dark" display="block" sx={{ mt: 0.5 }}>Multiple selection: {r.multipleSelection}</Typography>}
                      </TableCell>
                      <TableCell>
                        <Typography variant="caption" color="text.secondary" display="block" lineHeight={1.2}>In CIMS</Typography>
                        {r.registrationNo ? <Typography variant="body2">Student {r.registrationNo}</Typography>
                          : r.applicationRef ? <Typography variant="body2">Applicant {r.applicationRef}</Typography>
                            : <Typography variant="body2" color="text.secondary">Not found</Typography>}
                        {r.outcome === 'VERIFIED' && (
                          <>
                            <Typography variant="caption" color="text.secondary" display="block" lineHeight={1.2} sx={{ mt: 1 }}>Registration at NACTVET</Typography>
                            <Box sx={{ mt: 0.25 }}><Registration r={r} onDetails={() => setDetails(r.id)} onTry={office ? () => setTrying(r) : undefined} /></Box>
                          </>
                        )}
                      </TableCell>
                    </TableRow>
                  ))}
                  {!rows.data?.content.length && (
                    <TableRow>
                      <TableCell colSpan={4} sx={{ py: 4 }}>
                        <Typography color="text.secondary">
                          {filtered ? 'No applicants match these filters.' : 'Nothing pulled from NACTVET yet. Choose the years and intakes above and click Pull.'}
                        </Typography>
                      </TableCell>
                    </TableRow>
                  )}
                </TableBody>
              </Table>
            </TableContainer>
            <TablePagination component="div" count={rows.data?.totalElements ?? 0} page={page} rowsPerPage={size} rowsPerPageOptions={[25, 50, 100]}
              onPageChange={(_, p) => setPage(p)} onRowsPerPageChange={(e) => { setSize(Number(e.target.value)); setPage(0); }} />
          </>
        )}
      </Card>
      {o && (
        <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1.5 }}>
          Background jobs: {o.jobs === 'KAFKA' ? 'Kafka' : "this server's workers"} · What is sent to NACTVET is kept in {o.store === 'MINIO' ? 'MinIO' : 'the database'}
          {' '}· National pages shared through {o.cache === 'REDIS' ? 'Redis' : "this server's memory"}.
        </Typography>
      )}
      <NactvetDetailsDialog id={details} open={details != null} onClose={() => setDetails(null)} canEdit={office} />
      {trying && <TryDialog r={trying} onClose={() => setTrying(null)} />}
      {toRegistry && <ToStudentsDialog s={toRegistry} onClose={() => setToRegistry(null)} />}
    </Container>
  );
}

/** Where an approved applicant stands at NACTVET, with the way to their particulars while they are not registered. */
function Registration({ r, onDetails, onTry }: { r: Row; onDetails: () => void; onTry?: () => void }) {
  if (r.outcome !== 'VERIFIED') return <>—</>;
  if (r.registeredAtNactvet) {
    return (
      <Stack direction="row" spacing={0.5} alignItems="center" useFlexGap flexWrap="wrap">
        <Chip size="small" color="success" label="Registered" />
        {r.nactvetRegNo && <Typography variant="body2" sx={{ fontFamily: 'monospace', overflowWrap: 'anywhere' }}>{r.nactvetRegNo}</Typography>}
      </Stack>
    );
  }
  const chip = r.regState === 'SENT'
    ? <Tooltip title={`Sent ${r.regSentAt ? formatDateTime(r.regSentAt) : ''}${r.regAnswer ? ` · NACTVET: ${r.regAnswer}` : ''}. Check at NACTVET for the registration number.`}>
        <Chip size="small" color="info" variant="outlined" label="Sent, waiting" /></Tooltip>
    : r.regState === 'FAILED'
      ? <Tooltip title={r.regAnswer ?? ''}><Chip size="small" color="error" variant="outlined" label="Not taken" /></Tooltip>
      : r.missing.length
        ? <Tooltip title={`Missing: ${r.missing.join(', ')}`}><Chip size="small" color="warning" variant="outlined" label={`Needs ${r.missing.length} detail${r.missing.length > 1 ? 's' : ''}`} /></Tooltip>
        : <Chip size="small" color="success" label="Ready" />;
  return (
    <>
      <Stack direction="row" spacing={0.5} alignItems="center" useFlexGap flexWrap="wrap">
        {chip}
        {r.regState !== 'SENT' && <Button size="small" onClick={onDetails} sx={{ minWidth: 0 }}>Particulars</Button>}
        {onTry && r.regState !== 'SENT' && !r.missing.length && <Tooltip title="Send this applicant's particulars to NACTVET in each layout CIMS knows, until NACTVET takes them; the layout is then used for everyone">
          <Button size="small" onClick={onTry} sx={{ minWidth: 0 }}>Try with NACTVET</Button></Tooltip>}
      </Stack>
      {r.regState === 'FAILED' && r.regAnswer && <Typography variant="caption" color="error.main" display="block" sx={{ mt: 0.5 }}>{r.regAnswer}</Typography>}
      {r.regState !== 'FAILED' && r.regState !== 'SENT' && r.missing.length > 0
        && <Typography variant="caption" color="warning.dark" display="block" sx={{ mt: 0.5 }}>Missing: {r.missing.join(', ')}</Typography>}
    </>
  );
}

interface StudentsPreview { academicYear: string; intake: string; toMake: number; linked: number; active: number; completed: number; left: string[]; waitingBatchNo?: string }
interface Brought { batchId: number; batchNo: string; rows: number; errorRows: number; linked: number; left: string[] }

/** Applicants NACTVET registered made CIMS students (b111): a Students file of Data import, signed off there by someone else. */
function ToStudentsDialog({ s, onClose }: { s: Summary; onClose: () => void }) {
  const qc = useQueryClient();
  const navigate = useNavigate();
  const intakeName = s.intake === 'MARCH' ? 'March' : 'September';
  const preview = useQuery({
    queryKey: ['staff', 'nactvet-verified', 'students', s.academicYear, s.intake],
    queryFn: () => api<StudentsPreview>(`${BASE}/students?year=${s.academicYear}&intake=${s.intake}`, staff),
  });
  const bring = useMutation({
    mutationFn: () => api<Brought>(`${BASE}/students`, { ...staff, method: 'POST', body: { year: s.academicYear, intake: s.intake } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified'] }),
  });
  const p = preview.data;
  const b = bring.data;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Make CIMS students: {s.academicYear} · {intakeName}</DialogTitle>
      <DialogContent>
        {preview.isLoading && <Loading />}
        <ErrorAlert error={preview.error ?? bring.error} />
        {p && !b && (
          <Stack spacing={1.5}>
            <Typography variant="body2">
              Applicants NACTVET has registered who are not students in CIMS yet become students, with NACTVET's registration number as both
              their registration number and their NACTVET number. Names, sex and date of birth come from NACTVET; phone, email and next of kin
              from the particulars CIMS holds.
            </Typography>
            {p.linked > 0 && <Alert severity="success">{p.linked} already in CIMS as students (same NACTVET number) were linked now.</Alert>}
            {p.toMake > 0 ? (
              <Alert severity="info">
                {p.toMake} to become students: {p.active} as active students in their year of study
                {p.completed > 0 ? `, ${p.completed} as Completed (their programme should have ended; graduate them or correct their status in Registry)` : ''}.
              </Alert>
            ) : <Alert severity="info">Nobody left to make a student.</Alert>}
            {p.left.map((l) => <Alert key={l} severity="warning">{l}</Alert>)}
            {p.waitingBatchNo && <Alert severity="warning">They are already in Data import file {p.waitingBatchNo}: sign it off or discard it there.</Alert>}
            <Typography variant="body2" color="text.secondary">
              This makes a Students file under Administration › Data import. Nobody becomes a student until someone other than you checks and signs it off there.
            </Typography>
          </Stack>
        )}
        {b && (
          <Stack spacing={1.5}>
            <Alert severity="success">
              Data import file {b.batchNo} made with {b.rows} student(s){b.linked ? `; ${b.linked} already in CIMS were linked` : ''}. Ask someone else to check
              and sign it off under Administration › Data import.
            </Alert>
            {b.left.map((l) => <Alert key={l} severity="warning">{l}</Alert>)}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {b ? <Button variant="contained" onClick={() => navigate('/staff/imports')}>Open Data import</Button>
          : <Button variant="contained" startIcon={<GroupAddIcon />} disabled={!p || !p.toMake || !!p.waitingBatchNo || bring.isPending} onClick={() => bring.mutate()}>
            Make the Data import file{p?.toMake ? ` (${p.toMake})` : ''}
          </Button>}
      </DialogActions>
    </Dialog>
  );
}

interface Trial { id: number; name: string; verificationId: string; chosen?: string; outcome: string; attempts: { format: string; intake: string; answer: string; crashed: boolean; accepted: boolean }[] }
const LAYOUT: Record<string, string> = {
  ARRAY_WRAPPED: 'List, each student under "particulars"', ARRAY_FLAT: 'List, student fields directly',
  OBJECT_WRAPPED: 'Single request, each student under "particulars"', OBJECT_FLAT: 'Single request, student fields directly',
};

/** b250: one applicant's particulars tried with NACTVET in each layout until NACTVET takes them; the layout found is kept for Register. */
function TryDialog({ r, onClose }: { r: Row; onClose: () => void }) {
  const qc = useQueryClient();
  const go = useMutation({
    mutationFn: () => api<Trial>(`${BASE}/${r.id}/try-biodata`, { ...staff, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified'] }),
  });
  const t = go.data;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Try with NACTVET</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Sends only this applicant&apos;s particulars to NACTVET, in each layout CIMS knows (gender as F/M, nationality as Tanzanian, empty text for
          what is blank), until NACTVET takes them or gives a reason. The layout it takes is used for every Register from then on. Nobody is registered here.
        </Typography>
        <ErrorAlert error={go.error} />
        {go.isPending && <LinearProgress sx={{ my: 1 }} />}
        {t && (
          <Stack spacing={1}>
            <Alert severity={t.chosen ? 'success' : 'warning'}>{t.outcome}</Alert>
            {t.attempts.map((a, i) => (
              <Box key={a.format + a.intake}>
                <Typography variant="body2" fontWeight={600}>{i + 1}. {LAYOUT[a.format] ?? a.format}, intake &quot;{a.intake}&quot; {a.accepted ? '· taken' : a.crashed ? '· NACTVET failed' : '· NACTVET answered'}</Typography>
                <Typography variant="caption" color="text.secondary" sx={{ overflowWrap: 'anywhere' }}>{a.answer}</Typography>
              </Box>
            ))}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{t ? 'Close' : 'Cancel'}</Button>
        {!t && <Button variant="contained" disabled={go.isPending} onClick={() => go.mutate()}>Try {r.fullName}</Button>}
      </DialogActions>
    </Dialog>
  );
}
