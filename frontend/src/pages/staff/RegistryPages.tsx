import { useInstitution } from '../../components/InstitutionContext';
import FilterBar from '../../components/FilterBar';
import { AdmissionsWaiting, useImportsWaiting, useRegistrationsWaiting } from '../../components/WaitingFor';
import EarlierResults from '../../components/EarlierResults';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import BadgeIcon from '@mui/icons-material/Badge';
import DownloadIcon from '@mui/icons-material/Download';
import EditIcon from '@mui/icons-material/EditOutlined';
import SmsIcon from '@mui/icons-material/SmsOutlined';
import ContactDetailsDialog from './ContactDetailsDialog';
import LockIcon from '@mui/icons-material/LockOutlined';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import NumbersIcon from '@mui/icons-material/Numbers';
import SearchIcon from '@mui/icons-material/Search';
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle,
  FormControlLabel, InputAdornment, MenuItem, Stack, Table, TableCell, TableContainer, TableHead,
  TablePagination, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState, type ReactNode } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime, formatTzs } from '../../api/client';
import type {
  Clearance, HandoverOverview, Page, Programme, RegistrySettings, Statement, StudentDetail, StudentSummary,
} from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle, humanise, statusColour, snStart } from '../../components/common';
import { StudentExamCard } from './ExamRecordsPages';
import { useRoles } from './MarksPages';
import { ChangeRequestsButton } from './ChangeRequests';
import { IdCardBatchDialog, StudentIdCard, StudentStatusCard } from './StatusAndCards';
import NinCard from '../../components/NinCard';
import { JobProgress, useJob } from '../../components/JobProgress';
import HealthCoverCard from '../../components/HealthCoverCard';
import { StudentTransferCard } from './TransferPages';
import { StaffLink } from '../../components/StaffLink';
import { useGepg } from '../../components/HowToPay';
import NactvetNumbersDialog from './NactvetNumbersDialog';
import NactvetResultsDialog from './NactvetResultsDialog';
import PortalAccessDialog, { PortalAccessCard } from './PortalAccessDialog';

import FamilyLinksCard from './FamilyLinksCard';
import { pcode } from '../../components/programmeCodes';
import { IntakeSelect, YearSelect } from '../../components/YearIntakeFilter';
import { maskRegistration, registrationError } from '../../components/qualificationRules';
import { RemarkField } from '../../components/RemarkField';
import ProgrammeFilter from '../../components/ProgrammeFilter';
const staff = { realm: 'staff' as const };
const REGISTRY_ROLES = ['INSTITUTION_ADMIN', 'REGISTRAR'];

function useCanRegister() {
  const { user } = useSession();
  return !!user('staff')?.roles.some((r) => REGISTRY_ROLES.includes(r));
}

// ============================================================ hand-over (BP-05 step 1)

/** Accepted applicants of a window become students with registration numbers. */
export function HandoverPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const canRegister = useCanRegister();
  const ov = useQuery({ queryKey: ['staff', 'handover', id], queryFn: () => api<HandoverOverview>(`/api/registry/windows/${id}/handover`, staff) });
  const [selected, setSelected] = useState<number[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [numbering, setNumbering] = useState(false);
  // b225: in the background, with a progress bar and its percentage
  const handoverJob = useJob<{ created: number; students: { registrationNo?: string }[] }>((r) => {
      const nos = r.students.map((x) => x.registrationNo).filter(Boolean);
      setNotice(`${r.created} student record(s) created${nos.length ? `: ${nos[0]}${nos.length > 1 ? ` … ${nos[nos.length - 1]}` : ''}` : ''}. `
        + 'Each student was sent their registration number and reporting details by SMS.');
      setSelected([]);
      qc.invalidateQueries({ queryKey: ['staff'] });
  });
  const handover = { isPending: handoverJob.running, error: handoverJob.error,
    mutate: (ids: number[]) => handoverJob.start(`/api/registry/windows/${id}/handover`, { body: { applicationIds: ids } }) };

  if (ov.isLoading) return <Loading />;
  const d = ov.data;
  if (!d) return <ErrorAlert error={ov.error} />;
  const pending = d.rows.filter((r) => !r.studentId);
  const toggle = (appId: number) => setSelected((s) => (s.includes(appId) ? s.filter((x) => x !== appId) : [...s, appId]));

  return (
    <Container maxWidth="lg" disableGutters>
      <Button component={StaffLink} to={`/staff/windows/${id}`} startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>{d.windowName}</Button>
      <PageTitle title="Registration hand-over"
        subtitle="Applicants who accepted their offer become students: their record is created from the application, with a registration number. They complete registration when they report with their original documents."
        action={canRegister && pending.length > 0 && (
          <Button variant="contained" startIcon={<HowToRegIcon />} sx={{ whiteSpace: 'nowrap' }} disabled={handover.isPending}
            onClick={() => handover.mutate(selected)}>
            {selected.length ? `Hand over ${selected.length} selected` : `Hand over all (${pending.length})`}
          </Button>
        )} />
      {handoverJob.job && handoverJob.job.state !== 'DONE' && <Box sx={{ mb: 2 }}><JobProgress job={handoverJob.job} note="You can leave this page; the records are created all together, or none if anything fails." /></Box>}
      <ErrorAlert error={handover.error} />
      {notice && <Alert severity="success" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}

      <Grid container spacing={1.5} sx={{ mb: 2 }}>
        <Tile label="Accepted offers" value={d.accepted} />
        <Tile label="Handed over" value={d.handedOver} tone="success" />
        <Tile label="Waiting" value={d.pending} tone={d.pending ? 'warning' : undefined} />
        <Grid size={{ xs: 12, sm: 3 }}>
          <Card sx={{ height: '100%' }}><CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
            <Typography variant="body2" color="text.secondary">Registration numbers</Typography>
            <Typography sx={{ fontFamily: 'monospace', fontWeight: 700, fontSize: 18, mt: 0.5 }}>{d.registrationNoExample}</Typography>
            <Typography variant="caption" color="text.secondary" sx={{ fontFamily: 'monospace', display: 'block', overflowWrap: 'anywhere' }}>{d.registrationNoPattern}</Typography>
            <Button size="small" startIcon={<NumbersIcon />} sx={{ ml: -0.5 }} onClick={() => setNumbering(true)}>Numbering</Button>
          </CardContent></Card>
        </Grid>
      </Grid>

      <Card>
        {!d.rows.length
          ? <CardContent><Typography color="text.secondary">No applicant has accepted an offer in this window yet.</Typography></CardContent>
          : (
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    {canRegister && <TableCell padding="checkbox">
                      <Checkbox size="small" disabled={!pending.length} checked={!!pending.length && selected.length === pending.length}
                        indeterminate={selected.length > 0 && selected.length < pending.length}
                        onChange={(e) => setSelected(e.target.checked ? pending.map((r) => r.applicationId) : [])} inputProps={{ 'aria-label': 'Select all waiting' }} />
                    </TableCell>}
                    <TableCell>Reference</TableCell><TableCell>Applicant</TableCell><TableCell>Programme</TableCell>
                    <TableCell>Accepted</TableCell><TableCell>Admission letter</TableCell><TableCell>Registration no.</TableCell><TableCell>Status</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {d.rows.map((r) => (
                    <TableRow key={r.applicationId} hover selected={selected.includes(r.applicationId)}>
                      {canRegister && <TableCell padding="checkbox">
                        {!r.studentId && <Checkbox size="small" checked={selected.includes(r.applicationId)} onChange={() => toggle(r.applicationId)}
                          inputProps={{ 'aria-label': `Select ${r.applicantName}` }} />}
                      </TableCell>}
                      <TableCell>{r.referenceNo}</TableCell>
                      <TableCell>{r.applicantName}
                        {r.nactvetPending && <Tooltip title="Accepted the place while NACTVET verifies: Admissions and the Registrar follow NACTVET's answer on NACTVET verification & offers.">
                          <Chip size="small" variant="outlined" color="warning" sx={{ ml: 1 }} label="NACTVET pending" /></Tooltip>}</TableCell>
                      <TableCell>{r.programmeName}</TableCell>
                      <TableCell>{formatDate(r.acceptedAt)}</TableCell>
                      <TableCell>{r.letterNo ?? <Typography variant="body2" color="text.secondary">Not issued</Typography>}</TableCell>
                      <TableCell>{r.studentId
                        ? <Typography component={StaffLink} to={`/staff/students/${r.studentId}`} sx={{ fontFamily: 'monospace', fontWeight: 600, color: 'primary.main', textDecoration: 'none' }}>{r.registrationNo}</Typography>
                        : '—'}</TableCell>
                      <TableCell>{r.studentStatus
                        ? <Chip size="small" color={statusColour(r.studentStatus)} label={humanise(r.studentStatus)} />
                        : <Chip size="small" variant="outlined" color="warning" label="Waiting" />}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )}
      </Card>
      <NumberingDialog open={numbering} onClose={() => setNumbering(false)} canEdit={canRegister} />
    </Container>
  );
}

// ============================================================ registration number settings (FR-REG-02)

const TOKENS: [string, string][] = [
  ['{INST}', 'Institution code'], ['{PROG}', 'Programme code'], ['{FAMILY}', 'NTA or NVA'], ['{LEVEL}', 'Award level'],
  ['{YEAR}', 'Entry year, e.g. 2027'], ['{YY}', 'Entry year, e.g. 27'], ['{INTAKE}', 'S (September) or M (March)'], ['{SEQ:4}', 'Running number, 3–6 digits'],
];

function NumberingDialog({ open, onClose, canEdit }: { open: boolean; onClose: () => void; canEdit: boolean }) {
  const qc = useQueryClient();
  const settings = useQuery({ queryKey: ['staff', 'registry-settings'], queryFn: () => api<RegistrySettings>('/api/registry/settings', staff), enabled: open });
  const [pattern, setPattern] = useState('');
  useEffect(() => { if (open && settings.data) setPattern(settings.data.registrationNoPattern); }, [open, settings.data]);
  const preview = useQuery({
    queryKey: ['staff', 'registry-preview', pattern], enabled: open && canEdit && !!pattern.trim(), retry: false,
    queryFn: () => api<RegistrySettings>('/api/registry/settings/preview', { method: 'POST', ...staff, body: { pattern } }),
  });
  const save = useMutation({
    mutationFn: () => api<RegistrySettings>('/api/registry/settings', { method: 'PUT', ...staff, body: { pattern } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff'] }); onClose(); },
  });
  const changed = settings.data && pattern.trim() !== settings.data.registrationNoPattern;
  const school = useInstitution().kind === 'SCHOOL';   // b460: a school's pupils have no NACTVET number
  return (
    <Dialog open={open} onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Registration number format</DialogTitle>
      <DialogContent>
        {settings.isLoading && <Loading />}
        {settings.data && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              {school ? 'Applies to pupils enrolled from requests for places or brought in by Data import from now on. Numbers already given never change and are never reused. The running number restarts for each distinct prefix — include'
                : "Applies to students handed over or brought in by Data import (from NACTVET or a file) from now on. Every student also keeps NACTVET's registration number as their NACTVET number. Numbers already given never change and are never reused. The running number restarts for each distinct prefix — include"} {'{PROG}'} to number each programme separately.
            </Typography>
            <TextField label="Pattern" fullWidth value={pattern} onChange={(e) => setPattern(e.target.value)} disabled={!canEdit}
              inputProps={{ style: { fontFamily: 'monospace' }, maxLength: 80 }} />
            <Box sx={{ mt: 1.5, minHeight: 48 }}>
              {preview.data && <Alert severity="success" icon={false}>Example: <strong style={{ fontFamily: 'monospace' }}>{preview.data.example}</strong></Alert>}
              {preview.error && <ErrorAlert error={preview.error} />}
              {!canEdit && <Alert severity="info" icon={false}>Example: <strong style={{ fontFamily: 'monospace' }}>{settings.data.example}</strong></Alert>}
            </Box>
            <Table size="small" sx={{ mt: 1 }}>
              <TableBody>
                {TOKENS.map(([t, d]) => (
                  <TableRow key={t}>
                    <TableCell sx={{ fontFamily: 'monospace', width: 110 }}>
                      {canEdit ? <Button size="small" sx={{ fontFamily: 'monospace', minWidth: 0, p: 0 }} onClick={() => setPattern((p) => p + t)}>{t}</Button> : t}
                    </TableCell>
                    <TableCell>{d}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <ErrorAlert error={save.error} />
            {canEdit && <CollegeNumbers open={open} />}
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{canEdit ? 'Cancel' : 'Close'}</Button>
        {canEdit && <Button variant="contained" disabled={!changed || !preview.data || save.isPending} onClick={() => save.mutate()}>Save</Button>}
      </DialogActions>
    </Dialog>
  );
}

/** b222: students brought in from NACTVET with NACTVET's number as their registration number get a college number in this format. */
function CollegeNumbers({ open }: { open: boolean }) {
  const qc = useQueryClient();
  const [sure, setSure] = useState(false);
  const preview = useQuery({ queryKey: ['staff', 'college-numbers'], enabled: open, retry: false,
    queryFn: () => api<{ students: number; withIdCard: number; examples: { name: string; nactvetRegNo: string; programme: string }[] }>('/api/registry/college-numbers', staff) });
  // b225: in the background, with a progress bar and its percentage
  const [given, setGiven] = useState<{ students: number; first: { name: string; nactvetRegNo: string; registrationNo: string }[] } | null>(null);
  const job = useJob<{ students: number; first: { name: string; nactvetRegNo: string; registrationNo: string }[] }>((r) => {
    setGiven(r); setSure(false); qc.invalidateQueries({ queryKey: ['staff'] });
  });
  const give = { data: given, isPending: job.running, error: job.error, mutate: () => job.start('/api/registry/college-numbers') };
  const p = preview.data;
  if (give.data) {
    return (
      <Alert severity="success" sx={{ mt: 2 }}>
        {give.data.students} students now have a college registration number; their NACTVET number is unchanged and still signs in to the portal.
        <Table size="small" sx={{ mt: 1 }}><TableBody>{give.data.first.slice(0, 5).map((c) => (
          <TableRow key={c.nactvetRegNo}><TableCell>{c.name}</TableCell><TableCell sx={{ fontFamily: 'monospace' }}>{c.nactvetRegNo}</TableCell>
            <TableCell sx={{ fontFamily: 'monospace' }}>{c.registrationNo}</TableCell></TableRow>))}</TableBody></Table>
      </Alert>
    );
  }
  if (job.job && job.job.state === 'RUNNING') return <JobProgress job={job.job} note="All together or none: you can close this window; the numbering carries on." />;
  if (!p || p.students === 0) return null;
  return (
    <Alert severity="warning" sx={{ mt: 2 }}>
      <strong>{p.students} students</strong> have NACTVET's registration number as their college number (e.g. {p.examples.slice(0, 2).map((e) => `${e.name} ${e.nactvetRegNo}`).join(', ')}).
      Give them college numbers in the format above, numbered by programme, entry year and intake, in name order. NACTVET's number stays their NACTVET number,
      and they can sign in to the portal with either.
      {p.withIdCard > 0 && ` ${p.withIdCard} of them have an ID card: print new cards for them afterwards.`}
      <Box sx={{ mt: 1 }}>
        {!sure ? <Button size="small" variant="outlined" color="inherit" onClick={() => setSure(true)}>Give college numbers</Button> : (
          <Stack direction="row" spacing={1} alignItems="center">
            <Typography variant="body2">This cannot be undone. Give {p.students} students their college numbers?</Typography>
            <Button size="small" variant="contained" color="warning" disabled={give.isPending} onClick={() => give.mutate()}>{give.isPending ? 'Numbering…' : 'Yes, give them'}</Button>
            <Button size="small" color="inherit" onClick={() => setSure(false)}>No</Button>
          </Stack>
        )}
      </Box>
      <ErrorAlert error={give.error} />
      {job.job?.state === 'FAILED' && <JobProgress job={job.job} />}
    </Alert>
  );
}

// ============================================================ student register

const STATUSES = ['ADMITTED', 'ACTIVE', 'POSTPONED', 'SUSPENDED', 'DISCONTINUED', 'WITHDRAWN', 'COMPLETED', 'GRADUATED'];

export function StudentsPage() {
  const navigate = useNavigate();
  const [q, setQ] = useState('');
  const [search, setSearch] = useState('');
  const [programmeId, setProgrammeId] = useState('');
  const [status, setStatus] = useState('');
  const [yearId, setYearId] = useState('');
  const [intakeId, setIntakeId] = useState('');
  const [nactvet, setNactvet] = useState('');   // b277: HAS / NONE
  const [missing, setMissing] = useState('');   // b280: PHONE / EMAIL / NEXT_OF_KIN; b282: NIN
  const [page, setPage] = useState(0);
  const [numbering, setNumbering] = useState(false);
  const [cards, setCards] = useState(false);
  const [nactvetNumbers, setNactvetNumbers] = useState(false);
  const [portalAccess, setPortalAccess] = useState(false);
  const [nactvetResults, setNactvetResults] = useState(false);
  const [dlError, setDlError] = useState<unknown>(null);
  const [xlsxBusy, setXlsxBusy] = useState(false);
  const canSms = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR', 'ADMISSIONS_OFFICER', 'DEPUTY_PRINCIPAL_ACADEMIC']);   // b281
  const canRegister = useCanRegister();
  useEffect(() => { const t = setTimeout(() => { setSearch(q); setPage(0); }, 300); return () => clearTimeout(t); }, [q]);
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const seesRequests = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR', 'DEPUTY_PRINCIPAL_ACADEMIC', 'MANAGEMENT_VIEWER']);
  // b452: a school's pupils have no NACTVET number or results, and (in a primary school) no portal of their own
  const school = useInstitution().kind === 'SCHOOL';
  const canNactvet = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR']);
  const canNactvetResults = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR', 'EXAMINATIONS_OFFICER']);
  const stats = useQuery({ queryKey: ['staff', 'student-stats'], queryFn: () => api<Record<string, number>>('/api/registry/students/stats', staff) });
  const params = new URLSearchParams({ page: String(page), size: '25' });
  if (search) params.set('q', search);
  if (programmeId) params.set('programmeId', programmeId);
  if (status) params.set('status', status);
  if (yearId) params.set('academicYearId', yearId);
  if (intakeId) params.set('intakeId', intakeId);
  if (nactvet) params.set('nactvet', nactvet);
  if (missing) params.set('missing', missing);
  // b283: how many of the listed students miss each detail (the list's filters, without the two "missing" ones)
  const cparams = new URLSearchParams(params); ['page', 'size', 'nactvet', 'missing'].forEach((k) => cparams.delete(k));
  const completeness = useQuery({ queryKey: ['staff', 'students', 'completeness', cparams.toString()],
    queryFn: () => api<Record<string, number>>(`/api/registry/students/completeness?${cparams}`, staff) });
  const list = useQuery({ queryKey: ['staff', 'students', params.toString()], queryFn: () => api<Page<StudentSummary>>(`/api/registry/students?${params}`, staff) });
  const programmeName = programmes.data?.find((p) => String(p.id) === programmeId)?.name;

  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Students" subtitle="One record per student from admission to graduation."
        action={<Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" justifyContent="flex-end" sx={{ '& .MuiButton-root': { whiteSpace: 'nowrap' } }}>
          {seesRequests && <ChangeRequestsButton canDecide={canRegister} />}
          {canRegister && <Button variant="outlined" startIcon={<BadgeIcon />} onClick={() => setCards(true)}>ID cards</Button>}
          {!school && canNactvet && <Button variant="outlined" onClick={() => setNactvetNumbers(true)}>NACTVET numbers</Button>}
          {!school && canNactvet && <Button variant="outlined" onClick={() => setPortalAccess(true)}>Portal sign-in</Button>}
          {!school && canNactvetResults && <Button variant="outlined" onClick={() => setNactvetResults(true)}>Results from NACTVET</Button>}
          <Button variant="outlined" startIcon={<NumbersIcon />} onClick={() => setNumbering(true)}>Numbering</Button>
        </Stack>} />
      <ErrorAlert error={list.error ?? dlError} />
      <StudentsWaiting />
      {stats.data && (
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
          {STATUSES.filter((s) => stats.data[s]).map((s) => (
            <Chip key={s} clickable color={status === s ? 'primary' : 'default'} variant={status === s ? 'filled' : 'outlined'}
              label={`${humanise(s)}: ${stats.data[s]}`} onClick={() => { setStatus(status === s ? '' : s); setPage(0); }} />
          ))}
        </Stack>
      )}
      {completeness.data && completeness.data.students > 0 && (
        <Card variant="outlined" sx={{ mb: 2 }}>
          <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
            <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} alignItems={{ md: 'center' }}>
              <Typography variant="body2" color="text.secondary" sx={{ whiteSpace: 'nowrap' }}>
                Of these {completeness.data.students.toLocaleString()} students:
              </Typography>
              <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
                {([['PHONE', 'no phone', 'all have a phone', 'missing'], ['EMAIL', 'no email', 'all have an email', 'missing'],
                   ['NEXT_OF_KIN', 'no next of kin', 'all have next of kin', 'missing'], ['NIN', 'no NIN', 'all have a NIN', 'missing'],
                   ['NACTVET', 'no NACTVET number', 'all have a NACTVET number', 'nactvet']] as const).filter(([k]) => !school || (k !== 'NACTVET' && k !== 'NIN')).map(([k, label, allLabel, kind]) => {
                  const n = completeness.data[k] ?? 0;
                  const on = kind === 'missing' ? missing === k : nactvet === 'NONE';
                  const pct = Math.round((100 * n) / completeness.data.students);
                  return (
                    <Chip key={k} size="small" clickable={!!n || on}
                      color={on ? 'primary' : n ? 'warning' : 'success'} variant={on ? 'filled' : 'outlined'}
                      label={n ? `${n.toLocaleString()} ${label} (${pct}%)` : allLabel}
                      onClick={!n && !on ? undefined : () => {
                        if (kind === 'missing') setMissing(on ? '' : k); else setNactvet(on ? '' : 'NONE');
                        setPage(0);
                      }} />
                  );
                })}
              </Stack>
            </Stack>
          </CardContent>
        </Card>
      )}
      <Card>
        <CardContent sx={{ pb: 1 }}>
          <FilterBar>
              <TextField className="filter-search-row" fullWidth size="small" placeholder={school ? 'Search by name, registration number or phone' : 'Search by name, registration number, NACTVET number or phone'} value={q} onChange={(e) => setQ(e.target.value)}
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
              <ProgrammeFilter sx={{ flex: '2 1 300px' }} programmes={programmes.data} value={programmeId} onChange={(v) => { setProgrammeId(v); setPage(0); }} />
              <YearSelect label="Joined in" value={yearId} onChange={(v) => { setYearId(v); setIntakeId(''); setPage(0); }} />
              <IntakeSelect yearId={yearId} value={intakeId} onChange={(v) => { setIntakeId(v); setPage(0); }} />
              <TextField select fullWidth size="small" label="Status" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any status</MenuItem>
                {STATUSES.map((s) => <MenuItem key={s} value={s}>{humanise(s)}</MenuItem>)}
              </TextField>
              {!school && <TextField select fullWidth size="small" label="NACTVET number" value={nactvet} onChange={(e) => { setNactvet(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any</MenuItem>
                <MenuItem value="HAS">Has a number</MenuItem>
                <MenuItem value="NONE">No number yet</MenuItem>
              </TextField>}
              <TextField select fullWidth size="small" label="Missing details" value={missing} onChange={(e) => { setMissing(e.target.value); setPage(0); }}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any</MenuItem>
                <MenuItem value="PHONE">No phone</MenuItem>
                <MenuItem value="EMAIL">No email</MenuItem>
                <MenuItem value="NEXT_OF_KIN">No next of kin</MenuItem>
                <MenuItem value="NIN">No NIN</MenuItem>
              </TextField>
              {/* b278: the list as filtered, as Excel */}
              <Button size="small" startIcon={<DownloadIcon />} disabled={!list.data?.totalElements || xlsxBusy}
                onClick={() => {
                  const p = new URLSearchParams(params); p.delete('page'); p.delete('size'); setXlsxBusy(true); setDlError(null);
                  download(`/api/registry/students/list.xlsx?${p}`, 'staff', `students${programmeName ? `-${programmeName}` : ''}.xlsx`)
                    .catch(setDlError).finally(() => setXlsxBusy(false));
                }}>
                {xlsxBusy ? 'Preparing…' : `Download this list (Excel${list.data ? `, ${list.data.totalElements}` : ''})`}
              </Button>
              {(missing === 'EMAIL' || missing === 'NEXT_OF_KIN' || missing === 'NIN') && canSms && !!list.data?.totalElements && (
                <Button size="small" startIcon={<SmsIcon />} onClick={() => {
                  const p = new URLSearchParams({ tab: 'send', missing });
                  if (programmeId) p.set('programmeId', programmeId);
                  if (status) p.set('status', status);
                  navigate(`/staff/messages?${p}`);
                }}>
                  Ask them by SMS
                </Button>
              )}
              {programmeId && (
                <Button size="small" startIcon={<DownloadIcon />}
                  onClick={() => download(`/api/registry/programmes/${programmeId}/class-list`, 'staff', `class-list-${programmeName}.csv`).catch(setDlError)}>
                  Class list of {programmeName}
                </Button>
              )}
          </FilterBar>
        </CardContent>
        {list.isLoading ? <Loading /> : (
          <>
            <TableContainer>
              <Table style={snStart(page * 25)} size="small">
                <TableHead><TableRow>
                  <TableCell>Registration no.</TableCell>{!school && <TableCell>NACTVET reg. no.</TableCell>}<TableCell>Name</TableCell><TableCell>Sex</TableCell><TableCell>Programme</TableCell>
                  <TableCell>Intake</TableCell>{!school && <TableCell align="center">Year</TableCell>}<TableCell>Status</TableCell>
                </TableRow></TableHead>
                <TableBody paged={false}>
                  {list.data?.content.map((s) => (
                    <TableRow key={s.id} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/staff/students/${s.id}`)}>
                      <TableCell sx={{ fontFamily: 'monospace', fontWeight: 600 }}>{s.registrationNo}</TableCell>
                      {!school && <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>
                        {s.nactvetRegNo ?? <Typography component="span" variant="caption" color="text.disabled">—</Typography>}
                      </TableCell>}
                      <TableCell>{s.fullName}</TableCell>
                      <TableCell>{s.sex}</TableCell>
                      <TableCell>{s.programmeName}</TableCell>
                      <TableCell>{s.academicYear} · {s.intake}</TableCell>
                      {!school && <TableCell align="center">{s.yearOfStudy}</TableCell>}
                      <TableCell><Chip size="small" color={statusColour(s.status)} label={humanise(s.status)} /></TableCell>
                    </TableRow>
                  ))}
                  {!list.data?.content.length && (
                    <TableRow><TableCell colSpan={8}><Typography color="text.secondary" sx={{ py: 2 }}>
                      {school ? 'No pupils yet. Pupils appear here when the school enrols a child from Requests for places, or brings its pupils in with Data import.'
                        : 'No students found. Students appear here once Registry hands over accepted applicants from an admission window.'}
                    </Typography></TableCell></TableRow>
                  )}
                </TableBody>
              </Table>
            </TableContainer>
            <TablePagination component="div" count={list.data?.totalElements ?? 0} page={page} onPageChange={(_, p) => setPage(p)}
              rowsPerPage={25} rowsPerPageOptions={[25]} />
          </>
        )}
      </Card>
      {nactvetNumbers && <NactvetNumbersDialog onClose={() => setNactvetNumbers(false)} />}
      {portalAccess && <PortalAccessDialog onClose={() => setPortalAccess(false)} />}
      {nactvetResults && <NactvetResultsDialog onClose={() => setNactvetResults(false)} programmes={programmes.data ?? []} yearId={yearId} intakeId={intakeId}
        programmeId={programmeId} />}
      <NumberingDialog open={numbering} onClose={() => setNumbering(false)} canEdit={canRegister} />
      {canRegister && <IdCardBatchDialog open={cards} onClose={() => setCards(false)} programmes={programmes.data ?? []} />}
    </Container>
  );
}

// ============================================================ student record and first registration (BP-05 steps 4–5)

export function StudentDetailPage() {
  const school = useInstitution().kind === 'SCHOOL';   // b452: a pupil has no NACTVET number, award or portal of their own
  const { id } = useParams();
  const navigate = useNavigate();   // b289
  const qc = useQueryClient();
  const canRegister = useCanRegister();
  const canSeeFees = useRoles()(['INSTITUTION_ADMIN', 'BURSAR', 'ACCOUNTANT', 'MANAGEMENT_VIEWER', 'AUDITOR', 'REGISTRAR']);
  const canSeeNin = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR', 'ADMISSIONS_OFFICER']);
  const canEditNin = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR']);
  const canSeeFamily = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR', 'BURSAR', 'ACCOUNTANT']);
  const canSeeHealth = useRoles()(['INSTITUTION_ADMIN', 'REGISTRAR', 'BURSAR', 'ACCOUNTANT', 'MANAGEMENT_VIEWER', 'DEPUTY_PRINCIPAL_ACADEMIC', 'AUDITOR']);
  const st = useQuery({ queryKey: ['staff', 'student', id], queryFn: () => api<StudentDetail>(`/api/registry/students/${id}`, staff) });
  const [docs, setDocs] = useState<{ item: string; verified: boolean }[]>([]);
  const [remarks, setRemarks] = useState('');
  const [notice, setNotice] = useState<string | null>(null);
  const [editContacts, setEditContacts] = useState(false);   // b279
  const [confirm, setConfirm] = useState(false);
  useEffect(() => {
    if (st.data?.firstRegistration) { setDocs(st.data.firstRegistration.documents); setRemarks(st.data.firstRegistration.remarks ?? ''); }
  }, [st.data]);
  const done = (d: StudentDetail) => { qc.setQueryData(['staff', 'student', id], d); qc.invalidateQueries({ queryKey: ['staff', 'student', id, 'clearance'] }); qc.invalidateQueries({ queryKey: ['staff', 'students'] }); qc.invalidateQueries({ queryKey: ['staff', 'student-stats'] }); };
  const save = useMutation({
    mutationFn: () => api<StudentDetail>(`/api/registry/students/${id}/first-registration`, { method: 'PUT', ...staff, body: { documents: docs, remarks } }),
    onSuccess: (d) => { done(d); setNotice('Checklist saved.'); },
  });
  const approve = useMutation({
    mutationFn: async () => {
      await api(`/api/registry/students/${id}/first-registration`, { method: 'PUT', ...staff, body: { documents: docs, remarks } });
      return api<StudentDetail>(`/api/registry/students/${id}/first-registration/approve`, { method: 'POST', ...staff });
    },
    onSuccess: (d) => { setConfirm(false); done(d); setNotice('First registration approved. The student is now registered and was told by SMS.'); },
  });

  if (st.isLoading) return <Loading />;
  const d = st.data;
  if (!d) return <ErrorAlert error={st.error} />;
  const s = d.summary;
  const fr = d.firstRegistration;
  const allVerified = docs.length > 0 && docs.every((x) => x.verified);
  const dirty = fr && (JSON.stringify(docs) !== JSON.stringify(fr.documents) || (remarks || '') !== (fr.remarks ?? ''));

  return (
    <Container maxWidth="lg" disableGutters>
      <Button component={StaffLink} to="/staff/students" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Students</Button>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'flex-start' }} spacing={1} sx={{ mb: 3 }}>
        <Box>
          <Typography variant="h5" component="h1">{s.fullName}</Typography>
          <Stack direction="row" spacing={2.5} alignItems="baseline" flexWrap="wrap" useFlexGap>
            <Typography sx={{ fontFamily: 'monospace', fontWeight: 600, fontSize: 18 }}>{s.registrationNo}</Typography>
            {/* b276: NACTVET's registration number beside the college's own */}
            {!school && <Typography component="span" sx={{ fontSize: 15 }}>
              <Box component="span" sx={{ color: 'text.secondary', mr: 0.75 }}>NACTVET</Box>
              {d.nactvetRegNo
                ? <Box component="span" sx={{ fontFamily: 'monospace', fontWeight: 600, fontSize: 18 }}>{d.nactvetRegNo}</Box>
                : d.earlierNactvetRegNo
                  ? <Box component="span" sx={{ fontFamily: 'monospace', color: 'text.secondary' }}>{d.earlierNactvetRegNo} (now with the next-level record)</Box>
                  : <Box component="span" sx={{ color: 'text.secondary' }}>no number yet</Box>}
            </Typography>}
          </Stack>
          {/* b289: the same student at the level before or after */}
          {(d.continuesFrom || d.continuedAs) && (
            <Stack direction="row" spacing={2} sx={{ mt: 0.5 }} flexWrap="wrap" useFlexGap>
              {d.continuesFrom && (
                <Typography variant="body2" color="text.secondary">
                  Continues <Box component="span" role="link" tabIndex={0} sx={{ fontFamily: 'monospace', color: 'primary.main', cursor: 'pointer', fontWeight: 600 }}
                    onClick={() => navigate(`/staff/students/${d.continuesFrom!.id}`)}>{d.continuesFrom.registrationNo}</Box> ({d.continuesFrom.programme})
                </Typography>
              )}
              {d.continuedAs && (
                <Typography variant="body2" color="text.secondary">
                  Went on to <Box component="span" role="link" tabIndex={0} sx={{ fontFamily: 'monospace', color: 'primary.main', cursor: 'pointer', fontWeight: 600 }}
                    onClick={() => navigate(`/staff/students/${d.continuedAs!.id}`)}>{d.continuedAs.registrationNo}</Box> ({d.continuedAs.programme})
                </Typography>
              )}
            </Stack>
          )}
          <Typography color="text.secondary">{s.programmeName} · {s.academicYear} {s.intake} · Year {s.yearOfStudy}</Typography>
        </Box>
        <Chip color={statusColour(s.status)} label={humanise(s.status)} />
      </Stack>
      {notice && <Alert severity="success" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}

      <Grid container spacing={2.5}>
        <Grid size={{ xs: 12, md: 7 }}>
          {fr && (
            <Card sx={{ mb: 2.5 }}>
              <CardContent>
                <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
                  <Typography variant="h6">First registration</Typography>
                  <Chip size="small" color={statusColour(fr.status)} label={fr.status === 'APPROVED' ? 'Approved' : 'Awaiting reporting'} />
                </Stack>
                {fr.status === 'APPROVED' ? (
                  <>
                    <Typography>Approved by <strong>{fr.approvedByName}</strong> on {formatDateTime(fr.approvedAt)}.</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Reported {formatDateTime(fr.reportedAt)}; originals checked by {fr.checkedByName}.</Typography>
                    <Stack spacing={0.5} sx={{ mt: 1.5 }}>
                      {fr.documents.map((x) => <Typography key={x.item} variant="body2">✓ {x.item}</Typography>)}
                    </Stack>
                    {fr.remarks && <Alert severity="info" icon={false} sx={{ mt: 1.5 }}>{fr.remarks}</Alert>}
                  </>
                ) : (
                  <>
                    <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                      When the student reports, tick each original document you have seen. Registration can be approved once all are verified.
                      {fr.reportedAt && <> Reported {formatDateTime(fr.reportedAt)}{fr.checkedByName ? ` (checked by ${fr.checkedByName})` : ''}.</>}
                    </Typography>
                    <Stack>
                      {docs.map((x, i) => (
                        <FormControlLabel key={x.item} disabled={!canRegister} label={x.item}
                          control={<Checkbox checked={x.verified} onChange={(e) => setDocs(docs.map((y, j) => (j === i ? { ...y, verified: e.target.checked } : y)))} />} />
                      ))}
                    </Stack>
                    <RemarkField field="registry.first-registration" context={{ seen: docs.filter((x) => x.verified).map((x) => x.item), missing: docs.filter((x) => !x.verified).map((x) => x.item) }} label="Remarks" fullWidth multiline minRows={2} sx={{ mt: 1 }} value={remarks} disabled={!canRegister}
                      onChange={(e) => setRemarks(e.target.value)} inputProps={{ maxLength: 500 }} />
                    <ErrorAlert error={save.error ?? approve.error} />
                    {canRegister && (
                      <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
                        <Button variant="outlined" disabled={!dirty || save.isPending} onClick={() => save.mutate()}>Save checklist</Button>
                        <Button variant="contained" startIcon={<HowToRegIcon />} disabled={!allVerified || approve.isPending} onClick={() => setConfirm(true)}>
                          Approve registration
                        </Button>
                      </Stack>
                    )}
                  </>
                )}
              </CardContent>
            </Card>
          )}
          <StudentStatusCard studentId={s.id} />
          <StudentTransferCard student={d} />
          <EarlierResults path={`/api/registry/students/${s.id}/earlier-results`} realm="staff" />
          <Section title="Personal details" action={canEditNin && (
            <Button size="small" startIcon={<EditIcon />} onClick={() => setEditContacts(true)}>Edit contacts</Button>)}>
            <Field label="Full name" value={[d.firstName, d.middleName, d.surname].filter(Boolean).join(' ')} />
            <Field label="Sex" value={s.sex === 'F' ? 'Female' : 'Male'} />
            <Field label="Date of birth" value={formatDate(d.dateOfBirth)} />
            <Field label="Nationality" value={d.nationality} />
            <Field label="Phone" value={s.phone} />
            <Field label="Email" value={d.email} />
            <Field label="Address" value={[d.postalAddress, d.district, d.region].filter(Boolean).join(', ')} />
            <Field label="Disability" value={d.disability} />
            <Field label="Next of kin" value={[d.nextOfKinName, d.nextOfKinRelation, d.nextOfKinPhone].filter(Boolean).join(' · ')} />
          </Section>
          {editContacts && <ContactDetailsDialog detail={d} open onClose={() => setEditContacts(false)} />}
        </Grid>
        <Grid size={{ xs: 12, md: 5 }}>
          <StudentIdCard studentId={s.id} regNo={s.registrationNo} />
          {canSeeNin && <NinCard studentId={s.id} canEdit={canEditNin} />}
          {canSeeHealth && <HealthCoverCard studentId={s.id} canEdit={canEditNin} />}
          {canSeeFees && <StudentFeesCard studentId={s.id} />}
          {canSeeFamily && <FamilyLinksCard studentId={s.id} canEdit={canEditNin} />}
          <StudentExamCard studentId={s.id} regNo={s.registrationNo} />
          <Section title="Programme">
            <Field label="Programme" value={pcode(s.programmeCode)} />
            {!school && <Field label="Award" value={d.awardName} />}
            <Field label="Entry" value={`${s.academicYear}, ${s.intake}`} />
            {!school && <Field label="Year of study" value={String(s.yearOfStudy)} />}
          </Section>
          {!school && <NactvetNumberCard studentId={s.id} detail={d} canEdit={canEditNin} />}
          {!school && canEditNin && <PortalAccessCard studentId={s.id} />}
          <Section title="Admission">
            {/* b460: a pupil comes from a request for a place: no application, NACTVET verification or PREM number */}
            {!school && <Field label="Application" value={d.applicationRef} />}
            {!school && <Field label="NACTVET verification" value={d.nactvetVerificationNo} />}
            {!school && <Field label="PREM number (NECTA)" value={d.premNumber} />}
            <Field label="Admission letter" value={d.admissionLetterNo} />
            <Field label="Handed over" value={`${formatDateTime(d.admittedAt)} by ${d.admittedByName}`} />
          </Section>
        </Grid>
      </Grid>

      <Dialog open={confirm} onClose={() => setConfirm(false)} maxWidth="xs" fullWidth>
        <DialogTitle>Approve first registration?</DialogTitle>
        <DialogContent>
          <Typography><strong>{s.fullName}</strong> ({s.registrationNo}) becomes a registered student of {s.programmeName}.</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>All {docs.length} original document(s) have been verified.</Typography>
          <ErrorAlert error={approve.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirm(false)}>Cancel</Button>
          <Button variant="contained" disabled={approve.isPending} onClick={() => approve.mutate()}>Approve</Button>
        </DialogActions>
      </Dialog>
    </Container>
  );
}

/** Fees on the student record: balance, registration clearance and invoices with control numbers (BP-06). */
function StudentFeesCard({ studentId }: { studentId: number }) {
  const gepg = useGepg();
  const statement = useQuery({ queryKey: ['staff', 'student', String(studentId), 'statement'], queryFn: () => api<Statement>(`/api/finance/students/${studentId}/statement`, staff) });
  const clearance = useQuery({ queryKey: ['staff', 'student', String(studentId), 'clearance'], queryFn: () => api<Clearance>(`/api/finance/students/${studentId}/clearance?gate=REGISTRATION`, staff) });
  const st = statement.data;
  const c = clearance.data;
  return (
    <Card sx={{ mb: 2.5 }}>
      <CardContent>
        <Typography variant="h6" sx={{ mb: 1.5 }}>Fees</Typography>
        <ErrorAlert error={statement.error ?? clearance.error} />
        {c && c.enabled && (
          <Alert severity={c.cleared ? 'success' : 'warning'} sx={{ mb: 1.5 }}>
            <strong>{c.cleared ? 'Cleared for registration' : 'Not cleared for registration'}</strong>
            {!c.cleared && c.reason && <Box>{c.reason}</Box>}
          </Alert>
        )}
        {st && (
          <>
            <Box component="dl" sx={{ m: 0, display: 'grid', gridTemplateColumns: '50% 50%', rowGap: 0.5 }}>
              <Field label="Billed" value={formatTzs(st.billed)} />
              <Field label="Paid" value={formatTzs(st.paid)} />
              <Field label="Balance" value={formatTzs(st.balance)} />
              {st.credit > 0 && <Field label="Credit" value={formatTzs(st.credit)} />}
            </Box>
            {st.invoices.map((i) => (
              <Box key={i.id} sx={{ mt: 1.5, pt: 1.5, borderTop: 1, borderColor: 'divider' }}>
                <Stack direction="row" justifyContent="space-between" alignItems="center">
                  <Typography variant="body2"><strong>{i.description}</strong></Typography>
                  <Chip size="small" color={statusColour(i.status)} label={humanise(i.status)} />
                </Stack>
                <Typography variant="body2" color="text.secondary">{i.invoiceNo} · {formatTzs(i.paid)} of {formatTzs(i.total)}</Typography>
                {i.controlNo && i.balance > 0 && <Typography variant="body2">{gepg ? 'Control number' : 'Payment reference'} <strong style={{ fontFamily: 'monospace' }}>{i.controlNo}</strong></Typography>}
              </Box>
            ))}
            {!st.invoices.length && <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>No invoices yet.</Typography>}
          </>
        )}
      </CardContent>
    </Card>
  );
}

function Tile({ label, value, tone }: { label: string; value: number; tone?: 'success' | 'warning' }) {
  return (
    <Grid size={{ xs: 4, sm: 3 }}>
      <Card sx={{ height: '100%' }}><CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 26, color: tone ? `${tone}.main` : undefined }}>{value}</Typography>
      </CardContent></Card>
    </Grid>
  );
}

function Section({ title, children, action }: { title: string; children: ReactNode; action?: ReactNode }) {
  return (
    <Card sx={{ mb: 2.5 }}>
      <CardContent>
        <Stack direction="row" alignItems="center" justifyContent="space-between" sx={{ mb: 1.5 }}>
          <Typography variant="h6">{title}</Typography>
          {action}
        </Stack>
        <Box component="dl" sx={{ m: 0, display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '38% 62%' }, rowGap: 1 }}>{children}</Box>
      </CardContent>
    </Card>
  );
}

/** The student's registration number at NACTVET, used in every call to NACTVET (registration, marks, results). */
function NactvetNumberCard({ studentId, detail, canEdit }: { studentId: number; detail: StudentDetail; canEdit: boolean }) {
  const qc = useQueryClient();
  const [value, setValue] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: () => api<StudentDetail>(`/api/registry/students/${studentId}/nactvet-number`, { ...staff, method: 'PUT', body: { nactvetRegNo: value ?? '' } }),
    onSuccess: (d) => { qc.setQueryData(['staff', 'student', String(studentId)], d); qc.invalidateQueries({ queryKey: ['staff', 'student'] }); setValue(null); },
  });
  const status = detail.nactvetRegStatus;
  return (
    <Card variant="outlined" sx={{ mb: 2 }}>
      <CardContent>
        <Typography variant="subtitle2" gutterBottom>NACTVET</Typography>
        {value === null ? (
          <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
            <Box sx={{ flex: 1, minWidth: 160 }}>
              <Typography variant="caption" color="text.secondary">NACTVET registration number</Typography>
              <Typography sx={{ fontFamily: detail.nactvetRegNo ? 'monospace' : undefined }}>
                {detail.nactvetRegNo || 'Not given: CIMS sends the college registration number'}
              </Typography>
              {status && <Chip size="small" sx={{ mt: 0.5 }} label={`Registration at NACTVET: ${status.toLowerCase()}`}
                color={status === 'REGISTERED' ? 'success' : status === 'QUERIED' ? 'warning' : 'default'} />}
            </Box>
            {detail.nactvetRegNoConfirmed
              ? <Tooltip title="NACTVET knows the student by this number, so it cannot be changed in CIMS. If it is wrong, NACTVET corrects it.">
                  <Chip size="small" icon={<LockIcon />} label="Confirmed by NACTVET" variant="outlined" color="success" />
                </Tooltip>
              : canEdit && <Button size="small" onClick={() => setValue(detail.nactvetRegNo ?? '')}>{detail.nactvetRegNo ? 'Change' : 'Add'}</Button>}
          </Stack>
        ) : (
          <Stack spacing={1}>
            <TextField size="small" label="NACTVET registration number" placeholder="NS9999/0024/2021" value={value} autoFocus
              onChange={(e) => setValue(maskRegistration(e.target.value))} inputProps={{ maxLength: 24, spellCheck: false, style: { fontFamily: 'monospace' } }}
              error={!!value && !!registrationError(value.replace(/\/+$/, ''))} helperText={value ? registrationError(value.replace(/\/+$/, '')) ?? ' ' : ' '} />
            <ErrorAlert error={save.error} />
            <Stack direction="row" spacing={1}>
              <Button size="small" variant="contained" disabled={save.isPending || (!!value && !!registrationError(value.replace(/\/+$/, '')))} onClick={() => save.mutate()}>Save</Button>
              <Button size="small" onClick={() => { setValue(null); save.reset(); }}>Cancel</Button>
            </Stack>
          </Stack>
        )}
        <NactvetStatusBlock studentId={studentId} />
      </CardContent>
    </Card>
  );
}

/** b292: the student as NACTVET has them: enrolment from NACTVET's list, the last status sent, and each semester's results status. */
interface NactvetStatusView {
  nactvetRegNo?: string | null;
  enrolment?: { academicYear: string; intake?: string | null; level?: string | null; programme?: string | null; seenAt?: string | null } | null;
  lastStatus?: { code?: number | null; name?: string | null; state: string; answer?: string | null; by?: string | null; at?: string | null } | null;
  results: { academicYear: string; semester: number; level?: string | null; status: 'CONFIRMED' | 'PENDING' | 'NOT_SUBMITTED'; modules: number; decision?: string | null }[];
}

const RESULT_STATUS: Record<string, { label: string; color: 'success' | 'warning' | 'default' }> = {
  CONFIRMED: { label: 'Confirmed', color: 'success' },
  PENDING: { label: 'Pending', color: 'warning' },
  NOT_SUBMITTED: { label: 'Nothing at NACTVET', color: 'default' },
};

function NactvetStatusBlock({ studentId }: { studentId: number }) {
  const q = useQuery({ queryKey: ['staff', 'student', String(studentId), 'nactvet-status'],
    queryFn: () => api<NactvetStatusView>(`/api/registry/students/${studentId}/nactvet-status`, staff) });
  const v = q.data;
  if (!v) return null;
  const e = v.enrolment;
  return (
    <Box sx={{ mt: 2, pt: 1.5, borderTop: 1, borderColor: 'divider' }}>
      <Typography variant="caption" color="text.secondary">Enrolment at NACTVET</Typography>
      {e ? (
        <>
          <Typography variant="body2">{e.academicYear}{e.intake ? ` · ${e.intake}` : ''}{e.level ? ` · ${e.level}` : ''}</Typography>
          {e.programme && <Typography variant="body2">{e.programme}</Typography>}
          <Typography variant="caption" color="text.secondary" display="block">
            From NACTVET&apos;s enrolment list{e.seenAt ? `, read ${formatDate(e.seenAt)}` : ''}. NACTVET numbers or Check at NACTVET reads it again.
          </Typography>
        </>
      ) : (
        <Typography variant="body2" color="text.secondary">
          Not read yet: NACTVET numbers (Students page) for the student&apos;s year reads it from NACTVET&apos;s enrolment list.
        </Typography>
      )}
      <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1.25 }}>Enrolment status sent to NACTVET</Typography>
      {v.lastStatus ? (
        <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
          <Typography variant="body2">{v.lastStatus.name ?? `Status ${v.lastStatus.code}`}{v.lastStatus.code != null ? ` (${v.lastStatus.code})` : ''}</Typography>
          <Chip size="small" variant="outlined" label={v.lastStatus.state === 'SENT' ? 'taken by NACTVET' : v.lastStatus.state.toLowerCase()}
            color={v.lastStatus.state === 'SENT' ? 'success' : v.lastStatus.state === 'FAILED' ? 'error' : 'default'} />
          <Typography variant="caption" color="text.secondary">{v.lastStatus.at ? formatDate(v.lastStatus.at) : ''}{v.lastStatus.by ? ` · ${v.lastStatus.by}` : ''}</Typography>
        </Stack>
      ) : (
        <Typography variant="body2" color="text.secondary">None sent from CIMS (NACTVET does not give the status back; NACTVET returns sends it).</Typography>
      )}
      <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1.25 }}>Results at NACTVET</Typography>
      {v.results.length ? (
        <Stack spacing={0.5}>
          {v.results.map((r) => (
            <Stack key={`${r.academicYear}-${r.semester}`} direction="row" spacing={1} alignItems="center">
              <Typography variant="body2" sx={{ minWidth: 150 }}>{r.academicYear} · Semester {r.semester}{r.level ? ` · ${r.level}` : ''}</Typography>
              <Chip size="small" color={RESULT_STATUS[r.status].color} variant={r.status === 'NOT_SUBMITTED' ? 'outlined' : 'filled'} label={RESULT_STATUS[r.status].label} />
            </Stack>
          ))}
          <Typography variant="caption" color="text.secondary">From Results from NACTVET; read again to bring in what NACTVET confirms later.</Typography>
        </Stack>
      ) : (
        <Typography variant="body2" color="text.secondary">Not read yet: Results from NACTVET (Students page) for the student&apos;s Joined in year.</Typography>
      )}
    </Box>
  );
}

function Field({ label, value }: { label: string; value?: string | null }) {
  return (
    <Box sx={{ display: 'contents' }}>
      <Typography component="dt" variant="body2" color="text.secondary">{label}</Typography>
      <Typography component="dd" sx={{ m: 0, mb: { xs: 1, sm: 0 } }}>{value || '—'}</Typography>
    </Box>
  );
}

/** b160: applicants on their way to becoming students, and registrations waiting for Registry: who signs each step off. */
function StudentsWaiting() {
  const registrations = useRegistrationsWaiting();
  const files = useImportsWaiting(['STUDENTS', 'DETAILS', 'RESULTS', 'GRADUATES']);
  return <AdmissionsWaiting title="On their way to becoming students, or waiting for Registry" extra={registrations} more={files} />;
}
