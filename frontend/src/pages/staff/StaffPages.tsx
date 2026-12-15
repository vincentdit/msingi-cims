import FilterBar from '../../components/FilterBar';
import { IndexNo } from '../../components/IndexNo';
import AddIcon from '@mui/icons-material/Add';
import CampaignIcon from '@mui/icons-material/Campaign';
import EditIcon from '@mui/icons-material/Edit';
import SearchIcon from '@mui/icons-material/Search';
import {
  Alert, Box, Button, Card, Checkbox, FormControlLabel, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, Divider, Drawer,
  IconButton, InputAdornment, MenuItem, Stack, Table, TableCell, TableContainer, TableHead, TablePagination, TableRow,
  TextField, Typography, TableSortLabel, Tab, Tabs,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import CloseIcon from '@mui/icons-material/Close';
import DownloadIcon from '@mui/icons-material/Download';
import PrintIcon from '@mui/icons-material/Print';
import { homeFor } from '../../components/StaffLayout';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate, useParams } from 'react-router-dom';
import RefreshIcon from '@mui/icons-material/Refresh';
import { api, download, formatDate, formatDateTime, formatTzs } from '../../api/client';
import { useJobAction } from '../../components/JobProgress';
import type {
  AdmissionWindow, ApplicantRow, ApplicationDetail, ApplicationSummary, Department, Page, Programme, TokenResponse, WindowProgramme, WindowStats,
} from '../../api/types';
import { useSession } from '../../auth/session';
import { Clamp, ErrorAlert, Loading, PageTitle, humanise, statusColour, snStart } from '../../components/common';
import { useInstitution } from '../../components/InstitutionContext';
import { SignInMessage } from '../../components/SignInLook';
import { InstitutionBrandPanel, InstitutionSignInPage, LanguageToggle, SignInCard, signInButtonSx, signInFieldsSx, type Perk } from '../../components/SignInShell';
import ArrowForwardIcon from '@mui/icons-material/ArrowForward';
import HowToRegOutlinedIcon from '@mui/icons-material/HowToRegOutlined';
import LockOutlinedIcon from '@mui/icons-material/LockOutlined';
import PaymentsOutlinedIcon from '@mui/icons-material/PaymentsOutlined';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import ShieldOutlinedIcon from '@mui/icons-material/ShieldOutlined';
import { EligibilityDetail } from '../applicant/steps';
import JoiningInstructionsCard from './JoiningInstructionsCard';
import ProgrammeOfferDialog from './ProgrammeOfferDialog';
import AdvertDialog from './AdvertDialog';
import BrochureDialog from './BrochureDialog';
import ProgrammePhotoCard from './ProgrammePhotoCard';
import HeslbPicker from './HeslbPicker';
import { ApplicationDocumentsSection, WindowDocumentsCard } from './ApplicationDocuments';
import { CHECK_COLOUR, CHECK_LABEL, CheckButtons, describe } from './QualificationChecks';
import { CampusPicker, CampusesTab, DepartmentsTab, NamedListTab, useCampuses, useProgrammeCampuses } from './StructurePages';
import { WindowFormDialog, WindowHistoryCard, WindowLifecycle, WindowStateChip, useWindowRoles } from './WindowAdmin';
import { StaffLink } from '../../components/StaffLink';
import { PasswordField } from '../../components/PasswordFields';
import { IntakeSelect, YearSelect } from '../../components/YearIntakeFilter';

const staff = { realm: 'staff' as const };

// ---------------------------------------------------------------- Login
export function StaffLoginPage() {
  const { signIn } = useSession();
  const navigate = useNavigate();
  const { i18n } = useTranslation();   // re-renders the page in the chosen language
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [mfa, setMfa] = useState<TokenResponse['mfa'] | null>(null);
  const [code, setCode] = useState('');
  const [smsSent, setSmsSent] = useState(false);
  const idleOut = new URLSearchParams(window.location.search).get('idle') === '1';
  const done = (t: TokenResponse) => {
    if (t.mfa) { setMfa(t.mfa); setCode(''); setSmsSent(false); return; }
    signIn('staff', t);
    navigate(t.user.mustChangePassword || t.user.mfaSetupRequired ? '/staff/password' : homeFor(t.user.roles));
  };
  const m = useMutation({
    mutationFn: () => api<TokenResponse>('/api/auth/login', { method: 'POST', body: { username, password } }),
    onSuccess: done,
  });
  const verify = useMutation({
    mutationFn: () => api<TokenResponse>('/api/auth/mfa/verify', { method: 'POST', body: { challenge: mfa!.challenge, code: code.trim() } }),
    onSuccess: done,
  });
  const sms = useMutation({
    mutationFn: () => api('/api/auth/mfa/sms', { method: 'POST', body: { challenge: mfa!.challenge } }),
    onSuccess: () => setSmsSent(true),
  });
  const perks: Perk[] = [
    { icon: <HowToRegOutlinedIcon fontSize="small" />, text: 'Admissions, students, teaching and examinations in one place' },
    { icon: <PaymentsOutlinedIcon fontSize="small" />, text: 'Fees, payments, hostels and reports' },
    { icon: <ShieldOutlinedIcon fontSize="small" />, text: 'You see only the menus of your roles' },
  ];
  void i18n;
  return (
    <InstitutionSignInPage below={<Button component={StaffLink} to="/" sx={{ color: 'inherit' }}>Back to admission portal</Button>}>
      <SignInCard panel={<InstitutionBrandPanel portal="CIMS back-office" perks={perks} />} corner={<LanguageToggle />}
        title={mfa ? 'Two-step sign-in' : 'Staff sign-in'}
        subtitle={mfa ? (smsSent ? 'We sent a code by SMS to the phone on your account. Type it here.' : 'Open your authenticator app and type the 6-digit code for CIMS.')
          : 'Sign in with the username and password the Institution Administrator gave you.'}>
        {!mfa && <SignInMessage sx={{ mb: 2 }} />}
        {idleOut && !mfa && <Alert severity="info" sx={{ mb: 2 }}>You were signed out after a time with no activity.</Alert>}
        {!mfa ? (
          <form onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
            <Stack spacing={2.25} sx={signInFieldsSx}>
              <TextField label="Username" value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" required autoFocus
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><PersonOutlineIcon color="action" /></InputAdornment> } }} />
              <PasswordField label="Password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required fullWidth
                helperText="Forgot it? Ask the Institution Administrator to reset it."
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><LockOutlinedIcon color="action" /></InputAdornment> } }} />
              <ErrorAlert error={m.error} />
              <Button type="submit" variant="contained" size="large" disabled={m.isPending} endIcon={!m.isPending && <ArrowForwardIcon />} sx={signInButtonSx}>
                {m.isPending ? 'Signing in…' : 'Sign in'}
              </Button>
            </Stack>
          </form>
        ) : (
          <form onSubmit={(e) => { e.preventDefault(); verify.mutate(); }}>
            <Stack spacing={2.25} sx={signInFieldsSx}>
              <TextField label="Code" value={code} onChange={(e) => setCode(e.target.value)} autoComplete="one-time-code" autoFocus required
                slotProps={{ htmlInput: { maxLength: 9, style: { letterSpacing: 6, fontSize: 22 } } }} helperText="Lost your phone? Type one of your recovery codes." />
              <ErrorAlert error={verify.error ?? sms.error} />
              <Button type="submit" variant="contained" size="large" disabled={verify.isPending || code.trim().length < 6} sx={signInButtonSx}>Continue</Button>
              {mfa.smsAvailable && <Button onClick={() => sms.mutate()} disabled={sms.isPending}>{smsSent ? 'Send the SMS again' : 'Send me a code by SMS instead'}</Button>}
              <Button onClick={() => { setMfa(null); setPassword(''); }}>Back</Button>
            </Stack>
          </form>
        )}
      </SignInCard>
    </InstitutionSignInPage>
  );
}

// ---------------------------------------------------------------- Dashboard
export function StaffDashboard() {
  const windows = useQuery({ queryKey: ['staff', 'windows'], queryFn: () => api<AdmissionWindow[]>('/api/admission/windows', staff) });
  const current = windows.data?.find((w) => w.state === 'OPEN') ?? windows.data?.find((w) => w.state === 'SCHEDULED') ?? windows.data?.[0];
  const stats = useQuery({
    queryKey: ['staff', 'stats', current?.id], enabled: !!current,
    queryFn: () => api<WindowStats>(`/api/admission/windows/${current!.id}/stats`, staff),
  });
  const recent = useQuery({ queryKey: ['staff', 'recent'], queryFn: () => api<Page<ApplicationSummary>>('/api/admission/applications?size=5', staff) });
  if (windows.isLoading) return <Loading />;
  const tiles = [
    { label: 'Applications started', value: stats.data?.total },
    { label: 'Awaiting fee payment', value: (stats.data?.draft ?? 0) + (stats.data?.paymentPending ?? 0) },
    { label: 'Submitted', value: stats.data?.submitted },
  ];
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Admissions dashboard" subtitle={current ? `${current.name} · ${current.state === 'OPEN' ? `closes ${formatDateTime(current.closesAt)}` : current.state === 'SCHEDULED' ? `opens ${formatDateTime(current.opensAt)}` : current.state === 'CLOSED' ? `closed ${formatDate(current.closesAt)}` : 'draft'}` : 'No admission window yet'} />
      <ErrorAlert error={windows.error ?? stats.error} />
      <Grid container spacing={2} sx={{ mb: 3 }}>
        {tiles.map((t) => (
          <Grid key={t.label} size={{ xs: 12, sm: 4 }}>
            <Card><CardContent>
              <Typography variant="body2" color="text.secondary">{t.label}</Typography>
              <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 34 }}>{t.value ?? '—'}</Typography>
            </CardContent></Card>
          </Grid>
        ))}
      </Grid>
      <Card>
        <CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="h6">Latest applications</Typography>
            <Button component={StaffLink} to="/staff/applications">View all</Button>
          </Stack>
          <ApplicationsTable rows={recent.data?.content ?? []} />
        </CardContent>
      </Card>
    </Container>
  );
}

function ApplicationsTable({ rows, onOpen }: { rows: ApplicationSummary[]; onOpen?: (id: number) => void }) {
  return (
    <TableContainer>
      <Table size="small">
        <TableHead>
          <TableRow><TableCell>Reference</TableCell><TableCell>Applicant</TableCell><TableCell>Phone</TableCell><TableCell>Fee</TableCell><TableCell>Status</TableCell><TableCell>Submitted</TableCell></TableRow>
        </TableHead>
        <TableBody>
          {rows.map((a) => (
            <TableRow key={a.id} hover onClick={() => onOpen?.(a.id)} sx={{ cursor: onOpen ? 'pointer' : 'default' }}>
              <TableCell>{a.referenceNo ?? '—'}</TableCell>
              <TableCell>{a.applicantName}</TableCell>
              <TableCell>{a.phone}</TableCell>
              <TableCell>{a.feePaid ? <Chip size="small" color="success" label="Paid" /> : <Chip size="small" label="Unpaid" />}</TableCell>
              <TableCell><Chip size="small" color={statusColour(a.status)} label={humanise(a.status)} /></TableCell>
              <TableCell>{formatDateTime(a.submittedAt)}</TableCell>
            </TableRow>
          ))}
          {rows.length === 0 && <TableRow><TableCell colSpan={6}><Typography color="text.secondary" sx={{ py: 2 }}>No applications yet.</Typography></TableCell></TableRow>}
        </TableBody>
      </Table>
    </TableContainer>
  );
}

// ---------------------------------------------------------------- Applications
const STATUSES = ['DRAFT', 'PAYMENT_PENDING', 'SUBMITTED', 'UNDER_REVIEW', 'SELECTED', 'NOT_SELECTED', 'PENDING_VERIFICATION', 'QUERIED',
  'NACTVET_REJECTED', 'OFFERED', 'ACCEPTED', 'DECLINED', 'OFFER_LAPSED', 'WITHDRAWN'];

/** The Admissions Office's applicant search (as NOAS): filters, the list, CSV export, and each application's file. */
export function ApplicationsPage() {
  const empty = { academicYearId: '', intakeId: '', windowId: '', status: '', programmeId: '', firstChoice: false, sex: '', feePaid: '', checksPending: false, from: '', to: '', q: '' };
  const [f, setF] = useState(empty);
  const [text, setText] = useState('');
  const [sort, setSort] = useState('created');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [open, setOpen] = useState<number | null>(null);
  const windows = useQuery({ queryKey: ['staff', 'windows'], queryFn: () => api<AdmissionWindow[]>('/api/admission/windows', staff) });
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const filters = new URLSearchParams(Object.entries(f).filter(([, v]) => v !== '' && v !== false).map(([k, v]) => [k, String(v)]));
  const list = useQuery({ queryKey: ['staff', 'applicants', filters.toString(), sort, page, size],
    queryFn: () => api<Page<ApplicantRow>>(`/api/admission/applicants?${filters}&sort=${sort}&page=${page}&size=${size}`, staff) });
  const exportCsv = useMutation({ mutationFn: () => download(`/api/admission/applicants.csv?${filters}`, 'staff', 'applicants.csv') });
  const set = (patch: Partial<typeof empty>) => { setF({ ...f, ...patch }); setPage(0); };
  const any = filters.toString() !== '';
  return (
    <Container maxWidth="xl" disableGutters>
      <PageTitle title="Applicants" subtitle="Find applicants by name, index number, phone, email or reference, filter the list, export it, and print an application file."
        action={<Button variant="outlined" startIcon={<DownloadIcon />} sx={{ whiteSpace: 'nowrap' }} disabled={exportCsv.isPending || !list.data?.totalElements}
          onClick={() => exportCsv.mutate()}>{exportCsv.isPending ? 'Exporting…' : 'Export CSV'}</Button>} />
      <ErrorAlert error={exportCsv.error} />
      <Card sx={{ mb: 2 }}>
        <CardContent>
          <FilterBar>
              <TextField className="filter-search-row" size="small" fullWidth placeholder="Search by name, index number (S9999/0001), phone, email or reference, then press Enter" value={text}
                onChange={(e) => setText(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') set({ q: text.trim() }); }}
                onBlur={() => text.trim() !== f.q && set({ q: text.trim() })}
                slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> } }} />
              <YearSelect value={f.academicYearId} onChange={(v) => set({ academicYearId: v, intakeId: '', windowId: '' })} />
              <IntakeSelect yearId={f.academicYearId} value={f.intakeId} onChange={(v) => set({ intakeId: v, windowId: '' })} />
              <TextField size="small" fullWidth select label="Admission window" value={f.windowId} onChange={(e) => set({ windowId: e.target.value })} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All windows</MenuItem>
                {windows.data?.filter((w) => (!f.academicYearId || String(w.academicYearId) === f.academicYearId) && (!f.intakeId || String(w.intakeId) === f.intakeId))
                  .map((w) => <MenuItem key={w.id} value={String(w.id)}>{w.name}</MenuItem>)}
              </TextField>
              <TextField className="filter-wide" size="small" fullWidth select label="Programme chosen" value={f.programmeId} onChange={(e) => set({ programmeId: e.target.value })} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any programme</MenuItem>
                {programmes.data?.map((p) => <MenuItem key={p.id} value={String(p.id)}>{p.name}</MenuItem>)}
              </TextField>
              <TextField size="small" fullWidth select label="Application status" value={f.status} onChange={(e) => set({ status: e.target.value })} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any status</MenuItem>
                {STATUSES.map((st) => <MenuItem key={st} value={st}>{humanise(st)}</MenuItem>)}
              </TextField>
              <TextField size="small" fullWidth select label="Sex" value={f.sex} onChange={(e) => set({ sex: e.target.value })} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Any</MenuItem><MenuItem value="F">Female</MenuItem><MenuItem value="M">Male</MenuItem>
              </TextField>
              <TextField size="small" fullWidth select label="Application fee" value={f.feePaid} onChange={(e) => set({ feePaid: e.target.value })} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">Paid or not</MenuItem><MenuItem value="true">Paid</MenuItem><MenuItem value="false">Not paid</MenuItem>
              </TextField>
              <TextField size="small" fullWidth type="date" label="Submitted on or after" value={f.from} onChange={(e) => set({ from: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
              <TextField size="small" fullWidth type="date" label="Submitted on or before" value={f.to} onChange={(e) => set({ to: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} />
          </FilterBar>
          <Box sx={{ mt: 1.5 }}>
              <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                <Chip clickable label="Declared qualifications to check" color={f.checksPending ? 'primary' : 'default'} variant={f.checksPending ? 'filled' : 'outlined'}
                  onClick={() => set({ checksPending: !f.checksPending })} />
                {f.programmeId && <Chip clickable label="First choice only" color={f.firstChoice ? 'primary' : 'default'} variant={f.firstChoice ? 'filled' : 'outlined'}
                  onClick={() => set({ firstChoice: !f.firstChoice })} />}
                <Box sx={{ flex: 1 }} />
                {any && <Button size="small" onClick={() => { setF(empty); setText(''); setPage(0); }}>Clear filters</Button>}
              </Stack>
          </Box>
        </CardContent>
      </Card>
      <Card>
        <ErrorAlert error={list.error} />
        {list.isLoading ? <Loading /> : (
          <TableContainer>
            <Table style={snStart(page * size)} size="small" sx={{ minWidth: 900 }}>
              <TableHead>
                <TableRow>
                  <TableCell>Reference</TableCell>
                  <TableCell sortDirection={sort === 'name' ? 'asc' : false}>
                    <TableSortLabel active={sort === 'name'} onClick={() => setSort('name')}>Applicant</TableSortLabel>
                  </TableCell>
                  <TableCell>CSEE index / year</TableCell><TableCell>First choice</TableCell><TableCell>Fee</TableCell><TableCell>Status</TableCell>
                  <TableCell sortDirection={sort === 'submitted' ? 'desc' : false}>
                    <TableSortLabel active={sort === 'submitted'} direction="desc" onClick={() => setSort('submitted')}>Submitted</TableSortLabel>
                  </TableCell>
                </TableRow>
              </TableHead>
              <TableBody paged={false}>
                {list.data?.content.map((a) => (
                  <TableRow key={a.id} hover onClick={() => setOpen(a.id)} sx={{ cursor: 'pointer' }}>
                    <TableCell>{a.referenceNo ?? <Typography variant="body2" color="text.secondary">Not submitted</Typography>}</TableCell>
                    <TableCell>
                      <Typography variant="body2" sx={{ fontWeight: 600 }}>{a.applicantName}</Typography>
                      <Typography variant="caption" color="text.secondary">{[a.sex === 'F' ? 'Female' : a.sex === 'M' ? 'Male' : null, a.phone, a.region].filter(Boolean).join(' · ')}</Typography>
                    </TableCell>
                    <TableCell><IndexNo value={a.indexNumber} /></TableCell>
                    <TableCell>{a.firstChoice ?? '—'}{a.choices > 1 && <Typography component="span" variant="caption" color="text.secondary"> +{a.choices - 1}</Typography>}</TableCell>
                    <TableCell>{a.feePaid ? <Chip size="small" color="success" label="Paid" /> : <Chip size="small" label="Not paid" />}</TableCell>
                    <TableCell>
                      <Stack direction="row" spacing={0.5} flexWrap="wrap" useFlexGap>
                        <Chip size="small" color={statusColour(a.status)} label={humanise(a.status)} />
                        {a.checksPending > 0 && <Chip size="small" color="warning" variant="outlined" label={`${a.checksPending} to check`} />}
                      </Stack>
                    </TableCell>
                    <TableCell>{a.submittedAt ? formatDateTime(a.submittedAt) : '—'}</TableCell>
                  </TableRow>
                ))}
                {!list.data?.content.length && (
                  <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 2 }}>{any ? 'No applicants match these filters.' : 'No applications yet.'}</Typography></TableCell></TableRow>
                )}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        <TablePagination component="div" count={list.data?.totalElements ?? 0} page={page} rowsPerPage={size}
          onPageChange={(_, p) => setPage(p)} onRowsPerPageChange={(e) => { setSize(Number(e.target.value)); setPage(0); }} rowsPerPageOptions={[25, 50, 100]} />
      </Card>
      <ApplicationDrawer id={open} onClose={() => setOpen(null)} />
    </Container>
  );
}

function ApplicationDrawer({ id, onClose }: { id: number | null; onClose: () => void }) {
  const gepg = (useInstitution().payment?.mode ?? 'GEPG') === 'GEPG';
  const d = useQuery({ queryKey: ['staff', 'application', id], enabled: id != null, queryFn: () => api<ApplicationDetail>(`/api/admission/applications/${id}`, staff) });
  const a = d.data;
  const [printing, setPrinting] = useState(false);
  return (
    <Drawer anchor="right" open={id != null} onClose={onClose} sx={{ '& .MuiDrawer-paper': { width: { xs: '100%', sm: 560 }, p: 3 } }}>
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Typography variant="h6">{a?.application.referenceNo ?? 'Application'}</Typography>
        <Stack direction="row" spacing={1} alignItems="center">
          {a && <Button size="small" variant="outlined" startIcon={<PrintIcon />} disabled={printing}
            onClick={() => { setPrinting(true); download(`/api/admission/applications/${id}/file`, 'staff', `application-${a.application.referenceNo ?? id}.pdf`)
              .finally(() => { setPrinting(false); d.refetch(); }); }}>{printing ? 'Preparing…' : 'Print file'}</Button>}
          <IconButton onClick={onClose} aria-label="Close"><CloseIcon /></IconButton>
        </Stack>
      </Stack>
      {d.isLoading && <Loading />}
      {a && (
        <Stack spacing={2} sx={{ mt: 2 }}>
          <Stack direction="row" spacing={1} alignItems="center">
            <Chip color={statusColour(a.application.status)} label={humanise(a.application.status)} />
            {a.application.amendedAt && <Typography variant="caption" color="text.secondary">Changed by the applicant after submitting · {formatDateTime(a.application.amendedAt)}</Typography>}
          </Stack>
          <Box>
            <Typography variant="subtitle2" color="text.secondary">Applicant</Typography>
            <Typography sx={{ fontWeight: 700 }}>{a.applicant.fullName}</Typography>
            <Typography variant="body2">{a.applicant.phone}{a.applicant.email ? ` · ${a.applicant.email}` : ''}</Typography>
            <Typography variant="body2">{a.applicant.sex === 'F' ? 'Female' : a.applicant.sex === 'M' ? 'Male' : '—'} · Born {formatDate(a.applicant.dateOfBirth)} · {a.applicant.region ?? '—'}</Typography>
            <Typography variant="body2">Next of kin: {a.applicant.nextOfKinName ?? '—'} ({a.applicant.nextOfKinRelation ?? '—'}) {a.applicant.nextOfKinPhone ?? ''}</Typography>
            {a.applicant.premNumber && <Typography variant="body2">{`PREM number (NECTA): ${a.applicant.premNumber}`}</Typography>}
          </Box>
          <Divider />
          <Box>
            <Typography variant="subtitle2" color="text.secondary">Qualifications</Typography>
            {a.qualifications.map((q) => (
              <Box key={q.id} sx={{ mt: 1 }}>
                <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                  <Typography variant="body2" sx={{ fontWeight: 700 }}>{describe(q).head}</Typography>
                  <Chip size="small" color={CHECK_COLOUR[q.checkStatus]} label={q.source === 'MANUAL' ? CHECK_LABEL[q.checkStatus] : `Verified by ${q.source}`} />
                </Stack>
                <Typography variant="body2" color="text.secondary">
                  {[describe(q).rest, q.gpa != null ? `GPA ${q.gpa}` : null, q.classAward, q.division ? `Division ${q.division}` : null].filter(Boolean).join(' · ')}
                </Typography>
                {q.subjects.length > 0 && <Typography variant="caption" color="text.secondary">{q.subjects.map((s) => `${s.name} ${s.grade}`).join(', ')}</Typography>}
                {q.checkNote && <Typography variant="caption" color="error.main" sx={{ display: 'block' }}>{q.checkNote}</Typography>}
                <Box sx={{ mt: 0.5 }}><CheckButtons q={q} applicantName={a.applicant.fullName} onDone={() => d.refetch()} /></Box>
              </Box>
            ))}
          </Box>
          <ApplicationDocumentsSection applicationId={a.application.id} onChange={() => d.refetch()} />
          <Divider />
          <Box>
            <Typography variant="subtitle2" color="text.secondary">Fee</Typography>
            <Typography variant="body2">{a.fee.invoiceNo ?? 'No invoice'} · {formatTzs(a.fee.amount)} · {a.fee.feePaid ? 'Paid' : 'Not paid'}{a.fee.controlNo ? ` · ${gepg ? 'Control no.' : 'Payment reference'} ${a.fee.controlNo}` : ''}</Typography>
          </Box>
          <Divider />
          <Box>
            <Typography variant="subtitle2" color="text.secondary">Programme choices</Typography>
            {a.application.choices.map((c) => (
              <Card key={c.id} sx={{ mt: 1 }}><CardContent>
                <Typography sx={{ fontWeight: 700 }}>{c.order}. {c.programmeName}</Typography>
                <Box sx={{ mt: 1 }}><EligibilityDetail result={c.eligibility} /></Box>
              </CardContent></Card>
            ))}
          </Box>
          <Divider />
          <Box>
            <Typography variant="subtitle2" color="text.secondary">History</Typography>
            <Box component="ol" sx={{ listStyle: 'none', p: 0, m: 0, mt: 1, borderLeft: 2, borderColor: 'divider' }}>
              {a.history.map((h, i) => (
                <Box component="li" key={i} sx={{ pl: 1.5, pb: 1, position: 'relative' }}>
                  <Typography variant="body2" sx={{ fontWeight: 600 }}>{h.label}</Typography>
                  <Typography variant="caption" color="text.secondary">{formatDateTime(h.at)}{h.by ? ` · ${h.by}` : ''}</Typography>
                </Box>
              ))}
              {!a.history.length && <Typography variant="body2" color="text.secondary" sx={{ pl: 1.5 }}>No history recorded.</Typography>}
            </Box>
          </Box>
        </Stack>
      )}
    </Drawer>
  );
}

// ---------------------------------------------------------------- Programmes
export function ProgrammesPage() {
  const { user } = useSession();
  const canEdit = !!user('staff')?.roles.some((r) => r === 'INSTITUTION_ADMIN' || r === 'DEPUTY_PRINCIPAL_ACADEMIC');
  const [tab, setTab] = useState<'programmes' | 'departments' | 'faculties' | 'campuses'>('programmes');
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Programmes and structure" subtitle="NVA and NTA programmes accredited by NACTVET, the departments and faculties that run them, and the campuses they are taught at." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} variant="scrollable" sx={{ mb: 2 }}>
        <Tab value="programmes" label="Programmes" />
        <Tab value="departments" label="Departments" />
        <Tab value="faculties" label="Faculties / schools" />
        <Tab value="campuses" label="Campuses" />
      </Tabs>
      {tab === 'programmes' && <ProgrammesTab canEdit={canEdit} />}
      {tab === 'departments' && <DepartmentsTab canEdit={canEdit} />}
      {tab === 'faculties' && <NamedListTab kind="faculties" canEdit={canEdit} />}
      {tab === 'campuses' && <CampusesTab canEdit={canEdit} />}
    </Container>
  );
}

function ProgrammesTab({ canEdit }: { canEdit: boolean }) {
  const qc = useQueryClient();
  const campuses = useCampuses();
  const pc = useProgrammeCampuses();
  const [campusIds, setCampusIds] = useState<number[]>([]);
  const list = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const depts = useQuery({ queryKey: ['staff', 'departments'], queryFn: () => api<Department[]>('/api/academic/departments', staff) });
  const empty = { id: 0, departmentId: '', code: '', displayCode: '', fromNactvet: false, nactvetProgrammeId: '', nactvetOriginal: '', nactvetCategory: '', name: '', awardFamily: 'NTA', awardLevel: '4', durationSemesters: '2', accreditedCapacity: '', entryLevel: '', active: true };
  const [form, setForm] = useState<typeof empty | null>(null);
  // b227: the NACTVET-linked details are locked unless the NACTVET programme ID is being changed (the link corrected)
  const relinked = !!form && form.fromNactvet && form.nactvetProgrammeId.trim() !== form.nactvetOriginal;
  const locked = !!form && form.fromNactvet && !relinked;
  const edit = (p: Programme) => { setCampusIds(pc.data?.[String(p.id)] ?? []); setForm({ active: p.active !== false, id: p.id, departmentId: String(p.departmentId), code: p.code, displayCode: p.displayCode ?? p.code, fromNactvet: !!p.fromNactvet, nactvetProgrammeId: p.nactvetProgrammeId ?? '', nactvetOriginal: p.nactvetProgrammeId ?? '', nactvetCategory: p.nactvetCategory ?? '', name: p.name,
    awardFamily: p.awardFamily, awardLevel: String(p.awardLevel), durationSemesters: String(p.durationSemesters),
    accreditedCapacity: p.accreditedCapacity ? String(p.accreditedCapacity) : '', entryLevel: p.entryLevelSet ? String(p.entryLevel) : '' }); };
  const save = useMutation({
    mutationFn: async (f: typeof empty) => {
      const saved = await api<Programme>(f.id ? `/api/academic/programmes/${f.id}` : '/api/academic/programmes', { method: f.id ? 'PUT' : 'POST', realm: 'staff', body: {
        ...f, id: undefined, code: f.fromNactvet && f.nactvetProgrammeId.trim() === f.nactvetOriginal ? null : f.code, nactvetCategory: undefined, displayCode: undefined, fromNactvet: undefined, nactvetOriginal: undefined,
        nactvetProgrammeId: f.nactvetProgrammeId.trim(), departmentId: Number(f.departmentId), awardLevel: Number(f.awardLevel), durationSemesters: Number(f.durationSemesters),
        accreditedCapacity: f.accreditedCapacity ? Number(f.accreditedCapacity) : null, entryLevel: f.entryLevel ? Number(f.entryLevel) : null, active: f.active } });
      if ((campuses.data?.length ?? 0) > 1) await api(`/api/academic/programmes/${saved.id}/campuses`, { method: 'PUT', realm: 'staff', body: { campusIds } });
      return saved;
    },
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', 'programme-nactvet'] }); qc.invalidateQueries({ queryKey: ['staff', 'programmes'] }); qc.invalidateQueries({ queryKey: ['staff', 'programme-campuses'] }); qc.invalidateQueries({ queryKey: ['staff', 'campuses'] }); },
  });
  // b229: a programme entered by mistake is deleted while nothing uses it
  const [confirmDelete, setConfirmDelete] = useState(false);
  const remove = useMutation({
    mutationFn: (id: number) => api(`/api/academic/programmes/${id}`, { method: 'DELETE', realm: 'staff' }),
    onSuccess: () => { setForm(null); setConfirmDelete(false); qc.invalidateQueries({ queryKey: ['staff', 'programmes'] }); },
  });
  // b229: NACTVET's programme ID is a long code of letters a-f and digits (not the programme code)
  const badNactvetId = !!form && !!form.nactvetProgrammeId.trim() && !/^[0-9a-fA-F]{20,64}$/.test(form.nactvetProgrammeId.trim());
  const campusNames = (id: number) => {
    const ids = pc.data?.[String(id)] ?? [];
    if (!ids.length) return campuses.data?.find((c) => c.main)?.name ?? '—';
    return ids.map((i) => campuses.data?.find((c) => c.id === i)?.name).filter(Boolean).join(', ');
  };
  const multiCampus = (campuses.data?.length ?? 0) > 1;
  const levels = (f: typeof empty) => (f.awardFamily === 'NVA' ? [1, 2, 3] : [4, 5, 6, 7, 8]).filter((l) => l <= Number(f.awardLevel));
  return (
    <>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1.5 }}>
        <Typography variant="body2" color="text.secondary">Applicants see only programmes that admit at the level their highest qualification leads to.</Typography>
        {canEdit && <Button variant="contained" startIcon={<AddIcon />} onClick={() => { setCampusIds([]); setForm(empty); }} sx={{ flexShrink: 0, ml: 2 }}>New programme</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      <Card><TableContainer>
        <Table size="small">
          <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Programme</TableCell><TableCell>Award</TableCell><TableCell>Admits at</TableCell><TableCell>Department</TableCell>{multiCampus && <TableCell>Campus</TableCell>}<TableCell align="right">Capacity</TableCell></TableRow></TableHead>
          <TableBody>
            {list.data?.map((p) => (
              <TableRow key={p.id} hover={canEdit} sx={{ cursor: canEdit ? 'pointer' : 'default' }} onClick={() => canEdit && edit(p)}>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{p.displayCode || '—'}</TableCell>
                <TableCell>
                  {p.name}
                  {p.nactvetCategory
                    ? <Typography variant="caption" display="block" color="text.secondary">{p.nactvetCategory}</Typography>
                    : !p.nactvetProgrammeId && <Typography variant="caption" display="block" color="warning.main">No NACTVET programme ID</Typography>}
                </TableCell>
                <TableCell>{p.awardName}</TableCell>
                <TableCell>{p.awardFamily} Level {p.entryLevel}</TableCell>
                <TableCell>{p.departmentPlaceholder ? <Typography variant="body2" color="warning.main">Not yet in a department</Typography> : p.departmentName}</TableCell>{multiCampus && <TableCell>{campusNames(p.id)}</TableCell>}<TableCell align="right">{p.accreditedCapacity ?? '—'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer></Card>
      <Dialog open={!!form} onClose={() => setForm(null)} fullWidth maxWidth="sm">
        <DialogTitle>{form?.id ? form.name : 'New programme'}</DialogTitle>
        {form && (
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              <TextField select label="Department" value={form.departmentId} onChange={(e) => setForm({ ...form, departmentId: e.target.value })}>
                {depts.data?.filter((d) => (!d.placeholder && d.active) || String(d.id) === form.departmentId).map((d) =>
                  <MenuItem key={d.id} value={String(d.id)} disabled={d.placeholder}>{d.placeholder ? 'Not yet in a department' : d.name}</MenuItem>)}
              </TextField>
              {locked && (
                <Alert severity="info"
                  action={<Button size="small" color="inherit" variant="outlined" sx={{ whiteSpace: 'nowrap' }}
                    onClick={() => setForm({ ...form, nactvetProgrammeId: '' })}>Unlink from NACTVET</Button>}>
                  This programme is linked to the NACTVET programme shown under From NACTVET, so its name, code, award, duration, capacity and entry level
                  are NACTVET's. If that is a different programme (wrong link), click <strong>Unlink from NACTVET</strong>: every field then opens for
                  correction, and the change is kept when you save. You can always change the department and campuses.
                </Alert>
              )}
              {relinked && (
                <Alert severity="warning"
                  action={<Button size="small" color="inherit" onClick={() => setForm({ ...form, nactvetProgrammeId: form.nactvetOriginal })}>Keep the link</Button>}>
                  {form.nactvetProgrammeId ? 'Linking to another NACTVET programme.' : 'Unlinking from NACTVET.'} Correct the name, code, award, level and the rest
                  below, then save. Give the right NACTVET programme ID if NACTVET registered this programme; leave it empty if not.
                </Alert>
              )}
              <TextField label="Programme name" value={form.name} disabled={locked} onChange={(e) => setForm({ ...form, name: e.target.value })} />
              {/* b227: always editable: a programme linked to the wrong NACTVET programme is unlinked by clearing it (or given the right one) */}
              <TextField label="NACTVET programme ID" value={form.nactvetProgrammeId} onChange={(e) => setForm({ ...form, nactvetProgrammeId: e.target.value.trim() })}
                placeholder="e.g. 1b6c88deba258d0f16439fc782e76a5d62a9d6c0" slotProps={{ htmlInput: { style: { fontFamily: 'monospace' }, maxLength: 64 } }}
                error={badNactvetId}
                helperText={badNactvetId ? "Not a NACTVET programme ID: it is NACTVET's long code of digits and letters a-f (e.g. 2a1169fd77b7...). Put the college's own code under Code, and leave this empty if NACTVET did not register the programme."
                  : relinked
                  ? (form.nactvetProgrammeId ? 'Linking to another NACTVET programme: the details below can be corrected in the same save.' : 'Unlinking from NACTVET: the details below become the college\'s own and can be corrected.')
                  : form.fromNactvet ? 'Linked to the NACTVET programme shown under From NACTVET. If that is not this programme, clear the ID (or give the right one) to unlink it.'
                    : form.nactvetCategory ? `NACTVET category: ${form.nactvetCategory}` : 'As NACTVET lists the programme; the category comes from NACTVET with it'} />
              {locked
                ? <TextField label="Code" value={form.displayCode || '—'} disabled helperText="NACTVET's category code, as NACTVET gives it" />
                : <TextField label="Code" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} helperText="e.g. ODIT" />}
              {!!form.id && <NactvetEntry programmeId={form.id} />}
              <Stack direction="row" spacing={2} sx={{ flexWrap: 'wrap', '& > .MuiFormControl-root': { flex: '1 1 130px' } }}>
                <TextField select label="Award" disabled={locked} value={form.awardFamily} onChange={(e) => setForm({ ...form, awardFamily: e.target.value, awardLevel: e.target.value === 'NVA' ? '1' : '4', entryLevel: '' })}>
                  <MenuItem value="NTA">NTA</MenuItem><MenuItem value="NVA">NVA</MenuItem>
                </TextField>
                <TextField select label="Level" disabled={locked} value={form.awardLevel} onChange={(e) => setForm({ ...form, awardLevel: e.target.value, entryLevel: '' })}>
                  {(form.awardFamily === 'NVA' ? [1, 2, 3] : [4, 5, 6, 7, 8]).map((l) => <MenuItem key={l} value={String(l)}>{l}</MenuItem>)}
                </TextField>
                <TextField label="Semesters" disabled={locked} value={form.durationSemesters} onChange={(e) => setForm({ ...form, durationSemesters: e.target.value })} />
                <TextField label="Capacity" disabled={locked} value={form.accreditedCapacity} onChange={(e) => setForm({ ...form, accreditedCapacity: e.target.value })} />
              </Stack>
              <TextField select label="Admits at" disabled={locked} value={form.entryLevel} onChange={(e) => setForm({ ...form, entryLevel: e.target.value })}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
                helperText="The level applicants enter at, e.g. an Ordinary Diploma (NTA 4–6) admits Form Four leavers at NTA 4. Leave on automatic to work it out from the level and semesters.">
                <MenuItem value="">Automatic</MenuItem>
                {levels(form).map((l) => <MenuItem key={l} value={String(l)}>{form.awardFamily} Level {l}</MenuItem>)}
              </TextField>
              <CampusPicker value={campusIds} onChange={setCampusIds} />
              {!!form.id && list.data?.find((p) => p.id === form.id) && <HeslbPicker key={form.id} programme={list.data.find((p) => p.id === form.id)!} />}
              {!!form.id && <ProgrammePhotoCard programmeId={form.id} name={form.name}
                department={depts.data?.find((d) => String(d.id) === form.departmentId)?.name} />}
              <ErrorAlert error={save.error} />
            </Stack>
          </DialogContent>
        )}
        {form && <Box sx={{ px: 3 }}><ErrorAlert error={remove.error} /></Box>}
        <DialogActions sx={{ justifyContent: 'space-between' }}>
          <Stack direction="row" spacing={1} alignItems="center">
            {form?.id ? (!confirmDelete
              ? <Button color="error" onClick={() => setConfirmDelete(true)}>Delete programme</Button>
              : <>
                  <Typography variant="body2">Delete it for good?</Typography>
                  <Button color="error" variant="contained" size="small" disabled={remove.isPending} onClick={() => form && remove.mutate(form.id)}>Yes, delete</Button>
                  <Button size="small" onClick={() => setConfirmDelete(false)}>No</Button>
                </>) : null}
            {form && <FormControlLabel control={<Checkbox checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />}
              label="Active (offered and listed)" sx={{ ml: 1 }} />}
          </Stack>
          <Stack direction="row" spacing={1}>
            <Button onClick={() => { setForm(null); setConfirmDelete(false); remove.reset(); }}>Cancel</Button>
            <Button variant="contained" onClick={() => form && save.mutate(form)} disabled={save.isPending || badNactvetId}>Save</Button>
          </Stack>
        </DialogActions>
      </Dialog>
    </>
  );
}

interface CatalogueEntry {
  programmeId: string; name: string; programmeCode?: string; level?: string; categoryName?: string; categoryCode?: string; boardName?: string;
  fee?: string; maleCapacity?: number; femaleCapacity?: number; totalCapacity?: number; durationYears?: number; entryRequirement?: string;
  nectaSubjects?: { subject_name?: string; subject_code?: string; minimum_points?: number }[];
  ntaRoutes?: { programme_dip_name?: string; programme_dip_code?: string; minimum_GPA?: string; exam_type?: number }[];
  lastSeenAt?: string;
}

/** What NACTVET's catalogue (institutionprogrammeall) says about the programme, as NACTVET gives it. */
function NactvetEntry({ programmeId }: { programmeId: number }) {
  const q = useQuery({ queryKey: ['staff', 'programme-nactvet', programmeId], queryFn: () => api<CatalogueEntry | null>(`/api/academic/programmes/${programmeId}/nactvet`, staff) });
  const e = q.data;
  if (!e) return null;
  const row = (label: string, value?: string | number | null) => value === undefined || value === null || value === '' ? null : (
    <Stack direction="row" spacing={1}><Typography variant="body2" color="text.secondary" sx={{ minWidth: 150 }}>{label}</Typography><Typography variant="body2">{value}</Typography></Stack>
  );
  return (
    <Card variant="outlined" sx={{ p: 1.5 }}>
      <Typography variant="subtitle2" sx={{ mb: 1 }}>From NACTVET</Typography>
      <Stack spacing={0.5}>
        {row('Registered as', e.name)}
        {row('Category', [e.categoryName, e.categoryCode].filter(Boolean).join(' · '))}
        {row('Level', e.level)}
        {row('Board', e.boardName)}
        {row('Fee (TZS)', e.fee ? Number(e.fee).toLocaleString('en-GB') : undefined)}
        {row('Capacity', e.totalCapacity ? `${e.totalCapacity}${e.maleCapacity || e.femaleCapacity ? ` (male ${e.maleCapacity ?? 0}, female ${e.femaleCapacity ?? 0})` : ''}` : undefined)}
        {row('Entry requirement', e.entryRequirement)}
        {row('CSEE/ACSEE subjects', e.nectaSubjects?.length ? e.nectaSubjects.map((x) => x.subject_name).join(', ') : undefined)}
        {row('From NTA awards', e.ntaRoutes?.length ? e.ntaRoutes.map((x) => `${x.programme_dip_name} (GPA ${x.minimum_GPA})`).join('; ') : undefined)}
        {row('NACTVET programme ID', e.programmeId)}
      </Stack>
    </Card>
  );
}

// ---------------------------------------------------------------- Windows
export function WindowsPage() {
  const list = useQuery({ queryKey: ['staff', 'windows'], queryFn: () => api<AdmissionWindow[]>('/api/admission/windows', staff) });
  const { canEdit } = useWindowRoles();
  const [creating, setCreating] = useState(false);
  const navigate = useNavigate();
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Admission windows" subtitle="Intakes, dates, fees and programmes on offer. Open, close and reopen windows from each window's page."
        action={canEdit && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setCreating(true)}>New window</Button>} />
      <ErrorAlert error={list.error} />
      {list.data && !list.data.length && <Alert severity="info">No admission windows yet.</Alert>}
      <Stack spacing={2}>
        {list.data?.map((w) => (
          <Card key={w.id} component={StaffLink} to={`/staff/windows/${w.id}`} sx={{ textDecoration: 'none' }}>
            <CardContent>
              <Stack direction="row" justifyContent="space-between" spacing={2}>
                <Box>
                  <Typography variant="h6">{w.name}</Typography>
                  <Typography color="text.secondary">{formatDateTime(w.opensAt)} → {formatDateTime(w.closesAt)} · Fee {formatTzs(w.applicationFee)} · Up to {w.maxChoices} choices</Typography>
                </Box>
                <Box><WindowStateChip state={w.state} /></Box>
              </Stack>
            </CardContent>
          </Card>
        ))}
      </Stack>
      {creating && <WindowFormDialog win={null} onClose={() => setCreating(false)} onSaved={(w) => navigate(`/staff/windows/${w.id}`)} />}
    </Container>
  );
}

const CONFIGURE_ROLES = ['INSTITUTION_ADMIN', 'ADMISSIONS_OFFICER', 'DEPUTY_PRINCIPAL_ACADEMIC'];
const DOCUMENT_ROLES = ['INSTITUTION_ADMIN', 'ADMISSIONS_OFFICER', 'DEPUTY_PRINCIPAL_ACADEMIC', 'REGISTRAR'];

export function WindowDetailPage() {
  const { id } = useParams();
  const { user } = useSession();
  const canConfigure = !!user('staff')?.roles.some((r) => CONFIGURE_ROLES.includes(r));
  // the documents applicants upload are personal data: only the offices that handle applications see the list (API rule)
  const canSeeDocuments = !!user('staff')?.roles.some((r) => DOCUMENT_ROLES.includes(r));
  const qc = useQueryClient();
  const w = useQuery({ queryKey: ['staff', 'window', id], queryFn: () => api<AdmissionWindow>(`/api/admission/windows/${id}`, staff) });
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff'] });
  const [editing, setEditing] = useState(false);
  // null: closed; 'new': offering another programme; otherwise the programme being edited
  const [offer, setOffer] = useState<WindowProgramme | 'new' | null>(null);
  const [advert, setAdvert] = useState<WindowProgramme | null>(null);
  // b382: the programmes on offer can be searched and filtered by level and department
  const [pq, setPq] = useState('');
  const [pLevel, setPLevel] = useState('');
  const [pDept, setPDept] = useState('');
  const [brochure, setBrochure] = useState(false);
  // b390: check NACTVET for updates: NACTVET's programme catalogue read afresh, and the programmes given the requirements NACTVET publishes now
  const reread = useJobAction<{ readAt?: string; checked: number; changed: string[]; notInCatalogue: string[] }>(
    () => `/api/admission/windows/${id}/nactvet-rules/check`, { onDone: refresh });
  if (w.isLoading) return <Loading />;
  const win = w.data;
  if (!win) return <ErrorAlert error={w.error} />;
  const all = win.programmes ?? [];
  const levels = [...new Set(all.map((p) => `${p.awardFamily}:${p.awardLevel}`))].sort();
  const departments = [...new Set(all.map((p) => p.department).filter(Boolean))].sort();
  const words = pq.trim().toLowerCase().split(/\s+/).filter(Boolean);
  const shown = all.filter((p) => (!pLevel || `${p.awardFamily}:${p.awardLevel}` === pLevel) && (!pDept || p.department === pDept)
    && words.every((t) => `${p.programmeName} ${p.programmeCode} ${p.awardName} ${p.requirementSummary ?? ''}`.toLowerCase().includes(t)));
  // the steps that work on applications are ready once the window has opened (applications can exist)
  const canEdit = canConfigure && win.status !== 'CLOSED';
  const notOpenYet = win.state === 'DRAFT' || win.state === 'SCHEDULED' ? 'Ready once the window opens for applications.' : undefined;
  // adverts and programme pages are for windows the public can see: open now, or published to open later
  const canAdvertise = win.state === 'OPEN' || win.state === 'SCHEDULED';
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title={win.name} subtitle={`${win.academicYear} · ${win.intake} · ${formatDateTime(win.opensAt)} → ${formatDateTime(win.closesAt)} · Fee ${formatTzs(win.applicationFee)} · Offers open ${win.offerAcceptanceDays} days`}
        action={<Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" justifyContent="flex-end" sx={{ '& .MuiButton-root': { whiteSpace: 'nowrap' } }}>
          <Button variant="outlined" onClick={() => setBrochure(true)} disabled={!win.programmes?.length}>Brochure</Button>
          <Button variant="outlined" component={StaffLink} to={`/staff/windows/${id}/entry-test`}
            disabledReason={win.programmes?.length ? undefined : 'Add a programme to the window first.'}>Test entry rules</Button>
          <Button variant="outlined" component={StaffLink} to={`/staff/windows/${id}/qualification-checks`} disabledReason={notOpenYet}>Qualification checks</Button>
          <Button variant="outlined" component={StaffLink} to={`/staff/windows/${id}/selection`} disabledReason={notOpenYet}>Selection</Button>
          <Button variant="outlined" component={StaffLink} to={`/staff/windows/${id}/verification`} disabledReason={notOpenYet}>NACTVET &amp; offers</Button>
          <Button variant="outlined" component={StaffLink} to={`/staff/windows/${id}/handover`} disabledReason={notOpenYet}>Registration hand-over</Button>
          {canConfigure && win.status !== 'CLOSED' && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setOffer('new')}>Add programme</Button>}
        </Stack>} />
      <WindowLifecycle win={win} onEdit={() => setEditing(true)} />
      <Card>
        <Stack direction="row" alignItems="center" justifyContent="space-between" spacing={1} sx={{ px: 2, pt: 1.5, pb: 1 }} flexWrap="wrap" useFlexGap>
          <Typography variant="subtitle2">Programmes on offer ({shown.length === (win.programmes?.length ?? 0) ? shown.length : `${shown.length} of ${win.programmes?.length ?? 0}`})</Typography>
          {canEdit && !!win.programmes?.length && win.status !== 'CLOSED' && (
            <Button size="small" variant="outlined" startIcon={<RefreshIcon />} disabled={reread.isPending} onClick={() => reread.mutate()}>
              Check NACTVET for updates
            </Button>
          )}
        </Stack>
        {reread.isPending && <Box sx={{ px: 2, pb: 1 }}>{reread.bar}</Box>}
        {reread.job?.state === 'FAILED' && <Box sx={{ px: 2, pb: 1 }}>{reread.bar}</Box>}
        {reread.data && (
          <Alert severity={reread.data.changed.length ? 'success' : 'info'} sx={{ mx: 2, mb: 1 }} onClose={() => reread.reset()}>
            <Typography variant="body2" sx={{ fontWeight: 600 }}>
              {reread.data.changed.length
                ? `${reread.data.changed.length} programme(s) now have NACTVET's updated entry requirements; applicants see them at once.`
                : `No changes: every programme already has the entry requirements NACTVET publishes.`}
            </Typography>
            {reread.data.changed.length > 0 && <Box component="ul" sx={{ m: 0, pl: 2.5 }}>{reread.data.changed.map((n) => <li key={n}>{n}</li>)}</Box>}
            {reread.data.notInCatalogue.length > 0 && (
              <Typography variant="body2" sx={{ mt: 0.5 }}>
                Not in NACTVET's catalogue under this college, so their requirements are as the college set them: {reread.data.notInCatalogue.join(', ')}.
              </Typography>
            )}
            {reread.data.readAt && <Typography variant="caption" color="text.secondary">NACTVET's catalogue read {formatDateTime(reread.data.readAt)}.</Typography>}
          </Alert>
        )}
        <Box sx={{ px: 2 }}><ErrorAlert error={reread.error} /></Box>
        {(win.programmes?.length ?? 0) > 3 && (
          <FilterBar sx={{ px: 2, pb: 1.5, alignItems: 'center' }}>
            <TextField className="filter-search" size="small" fullWidth placeholder="Search programme, award or requirement" value={pq} onChange={(e) => setPq(e.target.value)}
              slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> } }} />
            <TextField size="small" fullWidth select label="Level" value={pLevel} onChange={(e) => setPLevel(e.target.value)} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
              <MenuItem value="">All levels</MenuItem>
              {levels.map((l) => <MenuItem key={l} value={l}>{l.replace(':', ' Level ')}</MenuItem>)}
            </TextField>
            {departments.length > 1 && (
              <TextField size="small" fullWidth select label="Department" value={pDept} onChange={(e) => setPDept(e.target.value)} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All departments</MenuItem>
                {departments.map((d) => <MenuItem key={d} value={d}>{d}</MenuItem>)}
              </TextField>
            )}
            {(pq || pLevel || pDept) && <Button size="small" onClick={() => { setPq(''); setPLevel(''); setPDept(''); }}>Clear</Button>}
          </FilterBar>
        )}
        {/* b181: the list scrolls inside its card, so the cards below stay on the same screen */}
        <TableContainer sx={{ maxHeight: 380 }}>
        <Table size="small" stickyHeader>
          <TableHead><TableRow><TableCell>Programme</TableCell><TableCell>Award</TableCell><TableCell align="right">Places</TableCell><TableCell>Minimum entry requirements</TableCell>{(canEdit || canAdvertise) && <TableCell />}</TableRow></TableHead>
          <TableBody>
            {shown.length === 0 && <TableRow><TableCell colSpan={5}><Typography variant="body2" color="text.secondary">No programme matches the search.</Typography></TableCell></TableRow>}
            {shown.map((p) => (
              <TableRow key={p.id}><TableCell sx={{ minWidth: 200 }}>{p.programmeName}</TableCell><TableCell sx={{ minWidth: 190 }}>{p.awardName}</TableCell><TableCell align="right">{p.capacity}</TableCell>
                <TableCell sx={{ minWidth: 280 }}><Clamp text={p.requirementSummary} /></TableCell>
                {(canEdit || canAdvertise) && <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  {canAdvertise && <Button size="small" startIcon={<CampaignIcon />} onClick={() => setAdvert(p)}>Advert</Button>}
                  {canEdit && <Button size="small" startIcon={<EditIcon />} onClick={() => setOffer(p)}>Edit</Button>}</TableCell>}</TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer></Card>
      <Grid container spacing={2} sx={{ mt: 2 }}>
        <Grid size={{ xs: 12, lg: canSeeDocuments ? 6 : 12 }}><JoiningInstructionsCard win={win} canEdit={canConfigure} /></Grid>
        {canSeeDocuments && <Grid size={{ xs: 12, lg: 6 }}><WindowDocumentsCard windowId={win.id} canEdit={canConfigure} /></Grid>}
      </Grid>
      <WindowHistoryCard windowId={win.id} />
      {editing && <WindowFormDialog win={win} onClose={() => setEditing(false)} onSaved={(x) => { setEditing(false); qc.setQueryData(['staff', 'window', id], x); refresh(); }} />}
      {offer && <ProgrammeOfferDialog win={win} offer={offer === 'new' ? null : offer} programmes={programmes.data ?? []}
        onClose={() => setOffer(null)} onSaved={() => { setOffer(null); refresh(); }} />}
      {brochure && <BrochureDialog win={win} canEdit={canConfigure} onClose={() => setBrochure(false)} />}
      {advert && <AdvertDialog win={win} wp={win.programmes?.find((x) => x.id === advert.id) ?? advert} canEdit={canConfigure} onClose={() => setAdvert(null)} />}
    </Container>
  );
}
