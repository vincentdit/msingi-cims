import CloudDownloadIcon from '@mui/icons-material/CloudDownload';
import DownloadIcon from '@mui/icons-material/Download';
import ReplayIcon from '@mui/icons-material/Replay';
import SearchIcon from '@mui/icons-material/Search';
import StopIcon from '@mui/icons-material/StopCircleOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, Container, InputAdornment, LinearProgress, MenuItem, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TablePagination, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download, formatDate, formatDateTime } from '../../api/client';
import type { Programme } from '../../api/types';
import { ROLES } from '../../auth/access';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';

const staff = { realm: 'staff' as const };
const BASE = '/api/admission/nactvet-verified';

interface Options { years: string[]; intakes: string[]; linked: boolean }
interface Pull {
  id: number; academicYear: string; intake: string; intakeSent?: string; status: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'STOPPED';
  nextPage: number; totalPages?: number; totalRecords?: number; read: number; ours: number; created: number; changed: number; matched?: number;
  message?: string; requestedByName: string; requestedAt: string; startedAt?: string; finishedAt?: string;
}
interface Summary {
  academicYear: string; intake: string; total: number; verified: number; queried: number; rejected: number; pending: number;
  matched: number; students: number; registered: number; missing: number; lastPulledAt?: string;
}
interface Row {
  id: number; academicYear: string; intake: string; indexNumber?: string; verificationId?: string; fullName: string; sex?: string; dateOfBirth?: string;
  programme?: string; nactvetProgrammeId?: string; verificationStatus?: string; eligibility?: string; multipleSelection?: string; remarks?: string;
  outcome: 'VERIFIED' | 'QUERIED' | 'REJECTED' | 'PENDING'; applicantId?: number; applicationId?: number; applicationRef?: string;
  studentId?: number; registrationNo?: string; nactvetRegNo?: string; registeredAtNactvet: boolean;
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
const OUTCOME_CHIP: Record<Row['outcome'], { label: string; color: 'success' | 'warning' | 'error' | 'default' }> = {
  VERIFIED: { label: 'Approved', color: 'success' }, QUERIED: { label: 'Queried', color: 'warning' },
  REJECTED: { label: 'Not verified', color: 'error' }, PENDING: { label: 'Not decided', color: 'default' },
};
const PULL_CHIP: Record<Pull['status'], 'default' | 'info' | 'success' | 'error' | 'warning'> = {
  QUEUED: 'default', RUNNING: 'info', DONE: 'success', FAILED: 'error', STOPPED: 'warning',
};
const intakeName = (i: string) => (i === 'SEPT' ? 'September' : i === 'MARCH' ? 'March' : i);

/**
 * The college's applicants as NACTVET's verification lists them, with each one's student verification id (SVID), pulled from
 * NACTVET by the college for the years and intakes it chooses.
 */
export default function NactvetVerifiedPage() {
  const qc = useQueryClient();
  const roles = useSession().user('staff')?.roles ?? [];
  const office = roles.some((r) => r === ROLES.ADMIN || r === ROLES.ADMISSIONS || r === ROLES.REGISTRAR);
  const options = useQuery({ queryKey: ['staff', 'nactvet-verified', 'options'], queryFn: () => api<Options>(`${BASE}/options`, staff) });
  const pulls = useQuery({
    queryKey: ['staff', 'nactvet-verified', 'pulls'], queryFn: () => api<Pull[]>(`${BASE}/pulls?limit=12`, staff),
    refetchInterval: (q) => (q.state.data?.some((p) => p.status === 'QUEUED' || p.status === 'RUNNING') ? 2000 : false),
  });
  const busy = !!pulls.data?.some((p) => p.status === 'QUEUED' || p.status === 'RUNNING');
  const summary = useQuery({ queryKey: ['staff', 'nactvet-verified', 'summary'], queryFn: () => api<Summary[]>(`${BASE}/summary`, staff) });
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });

  // when the background pulls finish, the figures and list are read again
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

  const start = useMutation({
    mutationFn: () => api<Pull[]>(`${BASE}/pulls`, { ...staff, method: 'POST', body: { years, intakes } }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified', 'pulls'] }),
  });
  const stop = useMutation({
    mutationFn: () => api(`${BASE}/pulls/stop`, { ...staff, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified', 'pulls'] }),
  });
  const resume = useMutation({
    mutationFn: (id: number) => api<Pull>(`${BASE}/pulls/${id}/resume`, { ...staff, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'nactvet-verified', 'pulls'] }),
  });

  // the list
  const [year, setYear] = useState('');
  const [intake, setIntake] = useState('');
  const [outcome, setOutcome] = useState('');
  const [match, setMatch] = useState('');
  const [programmeId, setProgrammeId] = useState('');
  const [q, setQ] = useState('');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  useEffect(() => { const t = setTimeout(() => { setSearch(q.trim()); setPage(0); }, 300); return () => clearTimeout(t); }, [q]);
  const params = new URLSearchParams();
  if (year) params.set('year', year);
  if (intake) params.set('intake', intake);
  if (outcome) params.set('outcome', outcome);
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
  const filtered = !!(year || intake || outcome || match || programmeId || search);
  const show = (y: string, i: string, o: string) => { setYear(y); setIntake(i); setOutcome(o); setMatch(''); setPage(0); };

  if (options.isLoading) return <Loading />;
  const o = options.data;

  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="NACTVET verification results"
        subtitle="The college's applicants as NACTVET's verification lists them, with each verified applicant's student verification id (SVID). Pull them from NACTVET for the years and intakes you need; CIMS keeps only this college's applicants and links them to their applications and students." />
      <ErrorAlert error={options.error ?? start.error ?? stop.error ?? resume.error ?? dlError} />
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
              you can leave this page and come back. A pull that stops part way carries on from where it stopped.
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
                  <TableCell>Year and intake</TableCell><TableCell>Status</TableCell><TableCell sx={{ minWidth: 160 }}>Progress</TableCell>
                  <TableCell align="right">Read</TableCell><TableCell align="right">This college</TableCell><TableCell align="right">New</TableCell>
                  <TableCell align="right">Changed</TableCell><TableCell align="right">Linked</TableCell><TableCell>By</TableCell><TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {pulls.data.map((p) => {
                  const pagesDone = Math.max(0, p.nextPage - 1);
                  const pct = p.totalPages ? Math.min(100, Math.round((pagesDone / p.totalPages) * 100)) : 0;
                  return (
                    <TableRow key={p.id}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{p.academicYear} · {intakeName(p.intake)}</TableCell>
                      <TableCell><Chip size="small" color={PULL_CHIP[p.status]} label={p.status === 'QUEUED' ? 'Waiting' : p.status === 'RUNNING' ? 'Reading' : p.status.charAt(0) + p.status.slice(1).toLowerCase()} /></TableCell>
                      <TableCell>
                        {p.status === 'RUNNING' || p.status === 'QUEUED' ? (
                          <Box>
                            <LinearProgress variant={p.totalPages ? 'determinate' : 'indeterminate'} value={pct} sx={{ height: 6, borderRadius: 3 }} />
                            <Typography variant="caption" color="text.secondary">{p.totalPages ? `Page ${pagesDone} of ${p.totalPages}` : 'Starting'}</Typography>
                          </Box>
                        ) : (
                          <Typography variant="caption" color={p.status === 'FAILED' ? 'error' : 'text.secondary'}>
                            {p.message ?? (p.finishedAt ? formatDateTime(p.finishedAt) : '')}
                          </Typography>
                        )}
                      </TableCell>
                      <TableCell align="right">{p.read.toLocaleString()}</TableCell>
                      <TableCell align="right">{p.ours.toLocaleString()}</TableCell>
                      <TableCell align="right">{p.created.toLocaleString()}</TableCell>
                      <TableCell align="right">{p.changed.toLocaleString()}</TableCell>
                      <TableCell align="right">{p.matched == null ? '—' : p.matched.toLocaleString()}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}><Typography variant="body2">{p.requestedByName}</Typography>
                        <Typography variant="caption" color="text.secondary">{formatDateTime(p.requestedAt)}</Typography></TableCell>
                      <TableCell align="right">
                        {office && (p.status === 'FAILED' || p.status === 'STOPPED') && !busy && (
                          <Button size="small" startIcon={<ReplayIcon />} disabled={resume.isPending} onClick={() => resume.mutate(p.id)}>Resume</Button>
                        )}
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          </TableContainer>
        </Card>
      )}

      {!!summary.data?.length && (
        <Card sx={{ mb: 2.5 }}>
          <CardContent sx={{ pb: 1 }}>
            <Typography variant="h6">By year and intake</Typography>
            <Typography variant="body2" color="text.secondary">Click a figure to list those applicants.</Typography>
          </CardContent>
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Year and intake</TableCell><TableCell align="right">Applicants</TableCell><TableCell align="right">Approved</TableCell>
                  <TableCell align="right">Not yet registered</TableCell><TableCell align="right">Registered</TableCell><TableCell align="right">Queried</TableCell>
                  <TableCell align="right">Not verified</TableCell><TableCell align="right">Not decided</TableCell><TableCell align="right">Linked in CIMS</TableCell>
                  <TableCell>Last pulled</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {summary.data.map((s) => {
                  const n = (v: number, oc: string, tone?: 'success.main' | 'warning.main' | 'error.main') => (
                    <Button size="small" disabled={!v} onClick={() => show(s.academicYear, s.intake, oc)}
                      sx={{ minWidth: 0, px: 1, fontWeight: 600, color: v && tone ? tone : undefined }}>{v.toLocaleString()}</Button>
                  );
                  return (
                    <TableRow key={s.academicYear + s.intake}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{s.academicYear} · {intakeName(s.intake)}</TableCell>
                      <TableCell align="right">{n(s.total, '')}</TableCell>
                      <TableCell align="right">{n(s.verified, 'VERIFIED', 'success.main')}</TableCell>
                      <TableCell align="right">{n(s.missing, 'MISSING', 'warning.main')}</TableCell>
                      <TableCell align="right">{n(s.registered, 'REGISTERED')}</TableCell>
                      <TableCell align="right">{n(s.queried, 'QUERIED', 'warning.main')}</TableCell>
                      <TableCell align="right">{n(s.rejected, 'REJECTED', 'error.main')}</TableCell>
                      <TableCell align="right">{n(s.pending, 'PENDING')}</TableCell>
                      <TableCell align="right">{s.matched.toLocaleString()} of {s.total.toLocaleString()}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{s.lastPulledAt ? formatDate(s.lastPulledAt) : '—'}</TableCell>
                    </TableRow>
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
              <TextField fullWidth size="small" placeholder="Search by name, index number or SVID" value={q} onChange={(e) => setQ(e.target.value)}
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
            </Grid>
            <Grid size={{ xs: 12, md: 4 }} sx={{ display: 'flex', justifyContent: 'flex-end', gap: 1 }}>
              {filtered && <Button onClick={() => { setYear(''); setIntake(''); setOutcome(''); setMatch(''); setProgrammeId(''); setQ(''); setPage(0); }}>Clear filters</Button>}
              <Button variant="outlined" startIcon={<DownloadIcon />} disabled={!rows.data?.totalElements}
                onClick={() => download(`${BASE}/export.csv?${params}`, 'staff', 'nactvet-verification-results.csv').catch(setDlError)}>Export CSV</Button>
            </Grid>
            <Grid size={{ xs: 6, md: 2 }}>
              <TextField select fullWidth size="small" label="Year" value={year} onChange={(e) => { setYear(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All years</MenuItem>
                {o?.years.map((y) => <MenuItem key={y} value={y}>{y}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, md: 2 }}>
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
              <TextField select fullWidth size="small" label="In CIMS" value={match} onChange={(e) => { setMatch(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any</MenuItem>
                <MenuItem value="MATCHED">Linked to an applicant</MenuItem>
                <MenuItem value="UNMATCHED">Not found in CIMS</MenuItem>
                <MenuItem value="STUDENT">Already a student</MenuItem>
              </TextField>
            </Grid>
            <Grid size={{ xs: 12, md: 3 }}>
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
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>Applicant</TableCell><TableCell>Index number</TableCell><TableCell>SVID</TableCell><TableCell>Programme</TableCell>
                    <TableCell>NACTVET says</TableCell><TableCell>In CIMS</TableCell><TableCell>Registered at NACTVET</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {rows.data?.content.map((r) => (
                    <TableRow key={r.id} hover>
                      <TableCell>
                        <Typography variant="body2" fontWeight={600}>{r.fullName || '—'}</Typography>
                        <Typography variant="caption" color="text.secondary">
                          {[r.sex, r.dateOfBirth ? formatDate(r.dateOfBirth) : null, `${r.academicYear} ${intakeName(r.intake)}`].filter(Boolean).join(' · ')}
                        </Typography>
                      </TableCell>
                      <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{r.indexNumber ?? '—'}</TableCell>
                      <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{r.verificationId ?? '—'}</TableCell>
                      <TableCell sx={{ maxWidth: 260 }}>{r.programme ?? <Typography variant="caption" color="text.secondary">Not in NACTVET's catalogue here</Typography>}</TableCell>
                      <TableCell>
                        <Tooltip title={[r.verificationStatus, r.eligibility, r.multipleSelection && `Multiple selection: ${r.multipleSelection}`, r.remarks].filter(Boolean).join(' · ')}>
                          <Chip size="small" color={OUTCOME_CHIP[r.outcome].color} label={OUTCOME_CHIP[r.outcome].label} />
                        </Tooltip>
                        {r.remarks && <Typography variant="caption" color="text.secondary" display="block" sx={{ maxWidth: 220 }} noWrap>{r.remarks}</Typography>}
                      </TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>
                        {r.registrationNo ? <Typography variant="body2">{r.registrationNo}</Typography>
                          : r.applicationRef ? <Typography variant="body2">{r.applicationRef}</Typography>
                            : <Typography variant="caption" color="text.secondary">Not found</Typography>}
                        {r.registrationNo && <Typography variant="caption" color="text.secondary">Student</Typography>}
                      </TableCell>
                      <TableCell>
                        {r.outcome !== 'VERIFIED' ? '—'
                          : r.registeredAtNactvet ? <Chip size="small" variant="outlined" color="success" label={r.nactvetRegNo ?? 'Registered'} />
                            : <Chip size="small" variant="outlined" color="warning" label="Not yet" />}
                      </TableCell>
                    </TableRow>
                  ))}
                  {!rows.data?.content.length && (
                    <TableRow>
                      <TableCell colSpan={7} sx={{ py: 4 }}>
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
    </Container>
  );
}
