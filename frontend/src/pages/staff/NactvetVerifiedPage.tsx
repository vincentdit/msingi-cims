import { IndexNo } from '../../components/IndexNo';
import CloudDownloadIcon from '@mui/icons-material/CloudDownload';
import DownloadIcon from '@mui/icons-material/Download';
import FactCheckIcon from '@mui/icons-material/FactCheck';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import InfoIcon from '@mui/icons-material/InfoOutlined';
import GroupAddIcon from '@mui/icons-material/GroupAdd';
import ReplayIcon from '@mui/icons-material/Replay';
import SearchIcon from '@mui/icons-material/Search';
import SmsIcon from '@mui/icons-material/SmsOutlined';
import StopIcon from '@mui/icons-material/StopCircleOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, InputAdornment, LinearProgress, MenuItem, Stack, Table, TableCell,
  Switch, TableContainer, TableHead, TablePagination, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, download, formatDate, formatDateTime } from '../../api/client';
import type { Programme } from '../../api/types';
import { ROLES } from '../../auth/access';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle, snStart } from '../../components/common';
import { NactvetDetailsDialog } from '../../components/NactvetDetails';
import NactvetCorrectionDialog, { BulkCorrectionDialog } from './NactvetCorrectionDialog';

const staff = { realm: 'staff' as const };
const BASE = '/api/admission/nactvet-verified';

interface Options { years: string[]; intakes: string[]; linked: boolean; jobs: string; store: string; cache: string; nightly: boolean }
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
  outcome: 'VERIFIED' | 'QUERIED' | 'REJECTED' | 'PENDING'; applicationId?: number; applicationRef?: string; registrationNo?: string; nactvetRegNo?: string;
  registeredAtNactvet: boolean; regState: 'NOT_SENT' | 'SENT' | 'REGISTERED' | 'FAILED'; regAnswer?: string; regSentAt?: string; missing: string[];
  nactvetRegYear?: string | null; registeredOtherYear?: boolean;   // b286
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
  { value: 'OTHER_YEAR', label: 'Registered under another year' },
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

/** b260: what NACTVET said besides the outcome, without the words that only repeat it ("Eligible", "Verified and Approved", "No multiple selection"). */
const SAME = /^(eligible|eligible for the programme|verified|approved|verified and approved|in progress|rejected|not verified)$/i;
function said(r: Row): { text: string; tone: string }[] {
  const out: { text: string; tone: string }[] = [];
  const add = (t: string | undefined | null, tone: string) => {
    const v = (t ?? '').trim();
    if (v && !SAME.test(v) && !out.some((x) => x.text.toLowerCase() === v.toLowerCase())) out.push({ text: v, tone });
  };
  add(r.eligibility, 'text.secondary');
  add(r.verificationStatus, 'text.secondary');
  add(r.remarks, r.outcome === 'VERIFIED' ? 'text.secondary' : r.outcome === 'REJECTED' ? 'error.main' : 'warning.dark');
  if (r.multipleSelection && !/^no multiple/i.test(r.multipleSelection.trim())) add(`Multiple selection: ${r.multipleSelection}`, 'warning.dark');
  return out;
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
  // b274: the lists refreshed every night by CIMS
  const nightly = useMutation({
    mutationFn: (on: boolean) => api<Options>(`${BASE}/nightly`, { ...staff, method: 'PUT', body: { on } }),
    onSuccess: (v) => qc.setQueryData(['staff', 'nactvet-verified', 'options'], v),
  });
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
  const [correcting, setCorrecting] = useState<number | null>(null);
  const [bulk, setBulk] = useState(false);   // b268: all corrections at once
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
    <Container maxWidth="xl" disableGutters>
      <PageTitle title="NACTVET verification results"
        subtitle="The college's applicants as NACTVET verified them, with each one's SVID and their registration at NACTVET." />
      <ErrorAlert error={options.error ?? start.error ?? stop.error ?? resume.error ?? check.error ?? register.error ?? ask.error ?? dlError} />
      {notice && <Alert severity="info" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}
      {o && !o.linked && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          This college is not linked to its NACTVET institution record yet, so CIMS cannot tell its applicants from other colleges' in NACTVET's list.
          Msingi links it in the console (Institutions › this college).
        </Alert>
      )}

      {/* b259: a tidy page: the pull as one bar, then the figures by year and intake beside the jobs, then the applicants */}
      {office && o && (
        <Card sx={{ mb: 2 }}>
          <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
            <Stack direction={{ xs: 'column', md: 'row' }} spacing={{ xs: 1.5, md: 3 }} alignItems={{ md: 'center' }}>
              <Stack direction="row" spacing={0.5} alignItems="center" sx={{ minWidth: 180 }}>
                <Typography variant="subtitle1" fontWeight={700}>Pull from NACTVET</Typography>
                <Tooltip title="NACTVET answers with the whole country page by page, so a year can take a few minutes; you can leave this page and come back. A job that stops part way carries on from where it stopped.">
                  <InfoIcon fontSize="small" color="action" />
                </Tooltip>
              </Stack>
              <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap" sx={{ flexGrow: 1 }}>
                <Typography variant="caption" color="text.secondary" sx={{ mr: 0.5 }}>Year</Typography>
                {o.years.map((y) => (
                  <Chip key={y} size="small" label={y} clickable disabled={busy} color={years.includes(y) ? 'primary' : 'default'}
                    variant={years.includes(y) ? 'filled' : 'outlined'} onClick={() => setYears(toggle(years, y))} />
                ))}
                <Box sx={{ width: 12 }} />
                <Typography variant="caption" color="text.secondary" sx={{ mr: 0.5 }}>Intake</Typography>
                {o.intakes.map((i) => (
                  <Chip key={i} size="small" label={intakeName(i)} clickable disabled={busy} color={intakes.includes(i) ? 'primary' : 'default'}
                    variant={intakes.includes(i) ? 'filled' : 'outlined'} onClick={() => setIntakes(toggle(intakes, i))} />
                ))}
              </Stack>
              <Tooltip title="Every night CIMS pulls the results of the years and intakes it is working on, and checks NACTVET's registrations of those sent. Nothing is recorded or sent to applicants: you find the lists fresh in the morning.">
                <FormControlLabel sx={{ mr: 0, whiteSpace: 'nowrap' }} label={<Typography variant="body2">Refresh every night</Typography>}
                  control={<Switch size="small" checked={o.nightly} disabled={nightly.isPending || !o.linked} onChange={(e) => nightly.mutate(e.target.checked)} />} />
              </Tooltip>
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
            </Stack>
          </CardContent>
        </Card>
      )}

      {(!!summary.data?.length || !!pulls.data?.length) && (
        <Grid container spacing={2} sx={{ mb: 2 }}>
          {!!summary.data?.length && (
            <Grid size={{ xs: 12, lg: pulls.data?.length ? 7.5 : 12 }}>
              <Card sx={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
                <Box sx={{ px: 2, pt: 1.5, pb: 1 }}>
                  <Stack direction="row" spacing={0.5} alignItems="center">
                    <Typography variant="subtitle1" fontWeight={700}>By year and intake</Typography>
                    <Tooltip title="Click a figure to list those applicants. To register: Check at NACTVET (who it has registered), complete the particulars of those who need them (or Ask by SMS so applicants complete them in their portal), then Register.">
                      <InfoIcon fontSize="small" color="action" />
                    </Tooltip>
                  </Stack>
                  <Typography variant="caption" color="text.secondary">Check at NACTVET → complete the particulars (or Ask) → Register. Click a figure to list those applicants.</Typography>
                </Box>
                <Box sx={{ overflowY: 'auto', maxHeight: { lg: 460 }, px: 1.5, pb: 1.5 }}>
                  <Stack spacing={1}>
                    {summary.data.map((s) => {
                      const fig = (label: string, v: number, oc: string, reg = '', tone?: string) => (
                        <Box key={label} onClick={v ? () => show(s.academicYear, s.intake, oc, reg) : undefined}
                          sx={{ px: 1, py: 0.5, borderRadius: 1, cursor: v ? 'pointer' : 'default', '&:hover': v ? { bgcolor: 'action.hover' } : undefined }}>
                          <Typography variant="caption" color="text.secondary" display="block" noWrap lineHeight={1.3}>{label}</Typography>
                          <Typography variant="subtitle1" fontWeight={700} lineHeight={1.3} sx={{ color: v ? tone ?? 'text.primary' : 'text.disabled' }}>{v.toLocaleString()}</Typography>
                        </Box>
                      );
                      return (
                        <Box key={s.academicYear + s.intake} sx={{ border: 1, borderColor: 'divider', borderRadius: 1.5, p: 1 }}>
                          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }} sx={{ px: 1, mb: 0.5 }}>
                            <Box sx={{ flexGrow: 1, minWidth: 0 }}>
                              <Typography variant="body2" fontWeight={700} component="span">{s.academicYear} · {intakeName(s.intake)}</Typography>
                              <Typography variant="caption" color="text.secondary" display="block" noWrap>
                                {s.matched.toLocaleString()} of {s.total.toLocaleString()} linked in CIMS · checked {s.lastCheckedAt ? formatDateTime(s.lastCheckedAt) : 'not yet'}
                              </Typography>
                            </Box>
                            {office && (
                              <Stack direction="row" spacing={0.25} useFlexGap flexWrap={{ xs: 'wrap', sm: 'nowrap' }} sx={{ flexShrink: 0 }}>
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
                                  <span><Button size="small" variant="contained" disableElevation startIcon={<HowToRegIcon />} disabled={busy || !s.ready} onClick={() => register.mutate(s)}>
                                    Register{s.ready ? ` (${s.ready})` : ''}
                                  </Button></span>
                                </Tooltip>
                              </Stack>
                            )}
                          </Stack>
                          <Box sx={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(78px, 1fr))' }}>
                            {fig('Applicants', s.total, '')}
                            {fig('Approved', s.verified, 'VERIFIED', '', 'success.main')}
                            {fig('Registered', s.registered, 'REGISTERED', '', 'primary.main')}
                            {fig('Ready', s.ready, 'MISSING', 'READY', 'success.main')}
                            {fig('Incomplete', s.needDetails, 'MISSING', 'NEEDS_DETAILS', 'warning.main')}
                            {fig('Sent', s.sent, 'MISSING', 'SENT', 'info.main')}
                            {fig('Queried', s.queried, 'QUERIED', '', 'warning.main')}
                            {fig('Rejected', s.rejected, 'REJECTED', '', 'error.main')}
                            {fig('Pending', s.pending, 'PENDING')}
                          </Box>
                        </Box>
                      );
                    })}
                  </Stack>
                </Box>
              </Card>
            </Grid>
          )}
          {!!pulls.data?.length && (
            <Grid size={{ xs: 12, lg: summary.data?.length ? 4.5 : 12 }}>
              <Card sx={{ height: '100%', display: 'flex', flexDirection: 'column' }}>
                <Stack direction="row" alignItems="center" sx={{ px: 2, pt: 1.5, pb: 1 }}>
                  <Typography variant="subtitle1" fontWeight={700} sx={{ flexGrow: 1 }}>Jobs</Typography>
                  {olderPulls > 0 && (
                    <Tooltip title={allPulls ? 'Show only the latest job of each kind' : `${olderPulls} earlier job(s) for the same year, intake and kind are hidden. They stay in the audit trail.`}>
                      <Button size="small" onClick={() => setAllPulls(!allPulls)}>{allPulls ? 'Latest only' : `Show all (${olderPulls} more)`}</Button>
                    </Tooltip>
                  )}
                </Stack>
                <Box sx={{ overflowY: 'auto', maxHeight: { lg: 460 }, px: 2, pb: 1 }}>
                  {shownPulls.map((p, idx) => {
                    const done = Math.max(0, p.nextPage - 1);
                    const pct = p.totalPages ? Math.min(100, Math.round((done / p.totalPages) * 100)) : 0;
                    return (
                      <Box key={p.id} sx={{ py: 1, borderTop: idx ? 1 : 0, borderColor: 'divider' }}>
                        <Stack direction="row" spacing={1} alignItems="center">
                          <Typography variant="body2" fontWeight={600} sx={{ flexGrow: 1 }} noWrap>
                            {KIND[p.kind]} <Typography component="span" variant="body2" color="text.secondary">· {p.academicYear} {intakeName(p.intake)}</Typography>
                          </Typography>
                          <Chip size="small" color={PULL_CHIP[p.status]} label={p.status === 'QUEUED' ? 'Waiting' : p.status === 'RUNNING' ? 'Working' : p.status.charAt(0) + p.status.slice(1).toLowerCase()} />
                        </Stack>
                        {p.status === 'RUNNING' && (
                          <Box sx={{ my: 0.5 }}>
                            <LinearProgress variant={p.totalPages ? 'determinate' : 'indeterminate'} value={pct} sx={{ height: 5, borderRadius: 3 }} />
                            <Typography variant="caption" color="text.secondary">
                              {p.totalPages ? `${p.kind === 'REGISTER' ? 'Batch' : 'Page'} ${done} of ${p.totalPages}` : 'Starting'}
                            </Typography>
                          </Box>
                        )}
                        {p.status !== 'QUEUED' && <Typography variant="body2" color="text.secondary">{result(p)}</Typography>}
                        {p.message && <Typography variant="caption" color={p.status === 'FAILED' ? 'error' : 'text.secondary'} display="block">{p.message}</Typography>}
                        <Stack direction="row" alignItems="center">
                          <Typography variant="caption" color="text.secondary" sx={{ flexGrow: 1 }}>{p.requestedByName} · {formatDateTime(p.requestedAt)}</Typography>
                          {office && (p.status === 'FAILED' || p.status === 'STOPPED') && !busy && latestPull.get(pullKey(p)) === p.id && (
                            <Button size="small" startIcon={<ReplayIcon />} disabled={resume.isPending} onClick={() => resume.mutate(p.id)}>Resume</Button>
                          )}
                        </Stack>
                      </Box>
                    );
                  })}
                </Box>
              </Card>
            </Grid>
          )}
        </Grid>
      )}

      {/* b260: the applicants as a tidy list: filters on one line, each applicant in four short columns, NACTVET's repeated words left out */}
      <Card>
        <Box sx={{ px: 2, pt: 1.5, pb: 1.5 }}>
          <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1.5 }}>
            <Typography variant="subtitle1" fontWeight={700}>Applicants</Typography>
            {rows.data && <Chip size="small" label={rows.data.totalElements.toLocaleString()} />}
            <Box sx={{ flexGrow: 1 }} />
            {filtered && <Button size="small" onClick={() => { show('', '', ''); setProgrammeId(''); setQ(''); }}>Clear filters</Button>}
            {office && (
              <Tooltip title={`Send the corrections of everyone NACTVET did not verify or found not eligible${year || intake ? ' in the year and intake chosen' : ''}, each on its own`}>
                <Button size="small" variant="outlined" onClick={() => setBulk(true)}>Send corrections</Button>
              </Tooltip>
            )}
            <Button size="small" variant="outlined" startIcon={<DownloadIcon />} disabled={!rows.data?.totalElements}
              onClick={() => download(`${BASE}/export.csv?${params}`, 'staff', 'nactvet-verification-results.csv').catch(setDlError)}>Export CSV</Button>
          </Stack>
          <Grid container spacing={1}>
            <Grid size={{ xs: 12, md: 3.5 }}>
              <TextField fullWidth size="small" placeholder="Search name, index, SVID or reg. no." value={q} onChange={(e) => setQ(e.target.value)}
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
            </Grid>
            <Grid size={{ xs: 6, sm: 4, md: 1.25 }}>
              <TextField select fullWidth size="small" label="Year" value={year} onChange={(e) => { setYear(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All years</MenuItem>
                {o?.years.map((y) => <MenuItem key={y} value={y}>{y}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, sm: 4, md: 1.25 }}>
              <TextField select fullWidth size="small" label="Intake" value={intake} onChange={(e) => { setIntake(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All intakes</MenuItem>
                {o?.intakes.map((i) => <MenuItem key={i} value={i}>{intakeName(i)}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, sm: 4, md: 1.75 }}>
              <TextField select fullWidth size="small" label="Outcome" value={outcome} onChange={(e) => { setOutcome(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                {OUTCOMES.map((x) => <MenuItem key={x.value} value={x.value}>{x.label}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, sm: 4, md: 1.5 }}>
              <TextField select fullWidth size="small" label="Registration" value={registration} onChange={(e) => { setRegistration(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                {REGISTRATION.map((x) => <MenuItem key={x.value} value={x.value}>{x.label}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, sm: 4, md: 1.25 }}>
              <TextField select fullWidth size="small" label="In CIMS" value={match} onChange={(e) => { setMatch(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any</MenuItem>
                <MenuItem value="MATCHED">Linked to an applicant</MenuItem>
                <MenuItem value="UNMATCHED">Not found in CIMS</MenuItem>
                <MenuItem value="STUDENT">Already a student</MenuItem>
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, sm: 4, md: 1.5 }}>
              <TextField select fullWidth size="small" label="Programme" value={programmeId} onChange={(e) => { setProgrammeId(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All programmes</MenuItem>
                {programmes.data?.map((p) => <MenuItem key={p.id} value={String(p.id)}>{p.name}</MenuItem>)}
              </TextField>
            </Grid>
          </Grid>
        </Box>
        <ErrorAlert error={rows.error} />
        {rows.isLoading ? <Loading /> : (
          <>
            <TableContainer>
              <Table style={snStart(page * size)} size="small" sx={{ '& td': { verticalAlign: 'top', py: 1 }, '& th': { py: 0.75 } }}>
                <TableHead>
                  <TableRow>
                    <TableCell sx={{ width: '27%' }}>Applicant</TableCell>
                    <TableCell sx={{ width: '25%' }}>Programme</TableCell>
                    <TableCell sx={{ width: '22%' }}>NACTVET says</TableCell>
                    <TableCell sx={{ width: '26%' }}>In CIMS · at NACTVET</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody paged={false}>
                  {rows.data?.content.map((r) => {
                    const notes = said(r);
                    return (
                      <TableRow key={r.id} hover>
                        <TableCell>
                          <Typography variant="body2" fontWeight={600}>{r.fullName || '—'}</Typography>
                          <Typography variant="caption" color="text.secondary" display="block">
                            {[r.sex, r.dateOfBirth ? formatDate(r.dateOfBirth) : null, `${r.academicYear} ${intakeName(r.intake)}`].filter(Boolean).join(' · ')}
                          </Typography>
                          <Stack direction="row" spacing={1.5} alignItems="baseline" useFlexGap flexWrap="wrap" sx={{ mt: 0.25 }}>
                            <Typography variant="body2" component="div"><Typography component="span" variant="caption" color="text.secondary">Index </Typography><IndexNo value={r.indexNumber} /></Typography>
                            {r.verificationId && r.verificationId !== r.indexNumber && (
                              <Typography variant="body2"><Typography component="span" variant="caption" color="text.secondary">SVID </Typography>
                                <Box component="span" sx={{ fontFamily: 'monospace' }}>{r.verificationId}</Box></Typography>
                            )}
                          </Stack>
                        </TableCell>
                        <TableCell>
                          {r.programme ? <Typography variant="body2">{r.programme}</Typography>
                            : <Typography variant="caption" color="text.secondary">Not in NACTVET's catalogue here</Typography>}
                        </TableCell>
                        <TableCell>
                          <Chip size="small" color={OUTCOME_CHIP[r.outcome].color} label={OUTCOME_CHIP[r.outcome].label} />
                          {notes.map((t) => (
                            <Typography key={t.text} variant="caption" display="block" sx={{ mt: 0.5, overflowWrap: 'anywhere', color: t.tone }}>{t.text}</Typography>
                          ))}
                          {/* b267: not verified or not eligible: corrected in CIMS, the particulars go to NACTVET's error correction */}
                          {office && r.outcome !== 'VERIFIED' && r.applicationId && (
                            <Button size="small" sx={{ mt: 0.5, ml: -0.75 }} onClick={() => setCorrecting(r.applicationId!)}>Send correction</Button>
                          )}
                        </TableCell>
                        <TableCell>
                          <Typography variant="body2" sx={{ mb: r.outcome === 'VERIFIED' ? 0.75 : 0 }}>
                            {r.registrationNo ? <>Student <b>{r.registrationNo}</b></>
                              : r.applicationRef ? <>Applicant <Box component="span" sx={{ color: 'text.secondary' }}>{r.applicationRef}</Box></>
                                : <Box component="span" sx={{ color: 'text.disabled' }}>Not found in CIMS</Box>}
                          </Typography>
                          {r.outcome === 'VERIFIED' && <Registration r={r} onDetails={() => setDetails(r.id)} onTry={office ? () => setTrying(r) : undefined} />}
                        </TableCell>
                      </TableRow>
                    );
                  })}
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
      {bulk && <BulkCorrectionDialog year={year || undefined} intake={intake || undefined} onClose={() => setBulk(false)} />}
      {correcting != null && <NactvetCorrectionDialog applicationId={correcting} onClose={() => setCorrecting(null)} />}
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
        {r.registeredOtherYear
          ? <Tooltip title={`NACTVET registered this applicant under ${r.nactvetRegYear}, not under the year of this list (${r.academicYear} ${r.intake === 'MARCH' ? 'March' : 'September'}). If they started with this list's intake, ask NACTVET to move the registration.`}>
              <Chip size="small" color="warning" label={`Registered · ${r.nactvetRegYear}`} /></Tooltip>
          : <Chip size="small" color="success" label={r.nactvetRegYear ? `Registered · ${r.nactvetRegYear}` : 'Registered'} />}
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
        {onTry && r.regState !== 'SENT' && !r.missing.length && <Tooltip title="Send this applicant's particulars to NACTVET the way NACTVET's own working request does, and see NACTVET's answer">
          <Button size="small" onClick={onTry} sx={{ minWidth: 0, whiteSpace: 'nowrap' }}>Try</Button></Tooltip>}
      </Stack>
      {r.regState === 'FAILED' && r.regAnswer && <Typography variant="caption" color="error.main" display="block" sx={{ mt: 0.5, overflowWrap: 'anywhere' }}>{r.regAnswer}</Typography>}
      {r.regState !== 'FAILED' && r.regState !== 'SENT' && r.missing.length > 0 && (
        <Tooltip title={`Missing: ${r.missing.join(', ')}`}>
          <Typography variant="caption" color="warning.dark" display="-webkit-box"
            sx={{ mt: 0.5, WebkitLineClamp: 2, WebkitBoxOrient: 'vertical', overflow: 'hidden' }}>Missing: {r.missing.join(', ')}</Typography>
        </Tooltip>
      )}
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

/** b250, b255: one applicant's particulars sent to NACTVET as its own working request writes them, with NACTVET's answer. */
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
          Sends only this applicant&apos;s particulars to NACTVET, as NACTVET&apos;s own working request writes them (the year as listed, the intake as
          SEPT or MARCH, the college&apos;s NACTVET user account, gender as F/M, empty text for what is blank). Register sends everyone the same way.
          Nobody is registered here.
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
