import AddIcon from '@mui/icons-material/Add';
import DownloadIcon from '@mui/icons-material/Download';
import UploadIcon from '@mui/icons-material/UploadFile';
import VerifiedIcon from '@mui/icons-material/Verified';
import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import {
  Alert, Autocomplete, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton,
  MenuItem, Stack, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { api, download, formatDate, uploadForm } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { StaffLink } from '../../components/StaffLink';
import { BalancesTable, LeaveRequestsCard, NewLeaveDialog, type Balance, type LeaveRequest, type LeaveType } from './LeavePage';
import { useRoles } from './MarksPages';
import { RemarkField } from '../../components/RemarkField';
import { ownDepartments } from '../../components/departments';
import { TITLES, birthFromNin, categoryFromJob, fromQualifications, sexFromTitle, splitTitle } from './staffPredict';

const staff = { realm: 'staff' as const };

interface StaffSummary {
  id: number; staffNo: string; title?: string; fullName: string; gender?: 'M' | 'F'; jobTitle?: string; category?: string; employment?: string; department?: string;
  departmentId?: number; campus?: string; highestQualification?: string; phone?: string; status: string; contractEndsOn?: string; hasAccount: boolean;
  missing: string[];
}
interface Qualification { id: number; level: string; award: string; institution: string; year: number; fileName?: string; verifiedByName?: string; verifiedAt?: string }
interface StaffDetail {
  id: number; staffNo: string; title?: string; fullName: string; gender?: 'M' | 'F'; dateOfBirth?: string; nationality: string; nin?: string; phone?: string;
  email?: string; jobTitle?: string; category?: string; employment?: string; departmentId?: number; department?: string; campusId?: number; campus?: string;
  firstAppointedOn?: string; contractEndsOn?: string; highestQualification?: string; specialisation?: string; tutorRegNo?: string; status: string;
  leftOn?: string; leftReason?: string; userId?: number; username?: string; qualifications: Qualification[];
}
interface Overview {
  active: number; academic: number; female: number; contractsEnding: number; withoutQualification: number; endingSoon: StaffSummary[];
  missingDetails: number; accountsWithoutRecord: number;
}
interface Account { id: number; fullName: string; username: string; jobTitle?: string; linkedStaffId?: number }
interface Option { id: number; name: string; code?: string }

export const CATEGORY: Record<string, string> = { ACADEMIC: 'Academic (tutors)', ADMINISTRATIVE: 'Administrative', TECHNICAL: 'Technical', SUPPORT: 'Support' };
export const EMPLOYMENT: Record<string, string> = { PERMANENT: 'Permanent', CONTRACT: 'Contract', PART_TIME: 'Part-time', VOLUNTEER: 'Volunteer' };
export const QUALIFICATION: Record<string, string> = {
  PHD: 'PhD', MASTERS: 'Masters', POSTGRADUATE_DIPLOMA: 'Postgraduate diploma', BACHELOR: 'Bachelor', ADVANCED_DIPLOMA: 'Advanced diploma', DIPLOMA: 'Diploma',
  CERTIFICATE: 'Certificate', NONE: 'None',
};
const LEFT: Record<string, string> = { RESIGNED: 'Resigned', RETIRED: 'Retired', CONTRACT_ENDED: 'Contract ended', DISMISSED: 'Dismissed', TRANSFERRED: 'Transferred', DECEASED: 'Deceased', OTHER: 'Other' };

function useOptions() {
  const departments = useQuery({ queryKey: ['staff', 'departments'], queryFn: () => api<Option[]>('/api/academic/departments', staff) });
  const campuses = useQuery({ queryKey: ['staff', 'campuses'], queryFn: () => api<Option[]>('/api/academic/campuses', staff).catch(() => [] as Option[]) });
  return { departments: (departments.data ?? []) as (Option & { placeholder?: boolean; active?: boolean })[], campuses: campuses.data ?? [] };
}

/** Human resources (FR-HR-01..04): staff records, leave to approve and the leave rules. */
export function HrPage() {
  const [tab, setTab] = useState('staff');
  const canWrite = useRoles()(['INSTITUTION_ADMIN', 'HR_OFFICER']);
  const ov = useQuery({ queryKey: ['staff', 'hr', 'overview'], queryFn: () => api<Overview>('/api/hr/overview', staff) });
  const qcHr = useQueryClient();
  const [uploadingMissing, setUploadingMissing] = useState(false);
  const bringIn = useMutation({ mutationFn: () => api<{ added: number }>('/api/hr/staff/from-accounts', { ...staff, method: 'POST' }),
    onSuccess: () => qcHr.invalidateQueries({ queryKey: ['staff', 'hr'] }) });
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Human resources" subtitle="Staff records and qualifications, leave, and the staffing figures for NACTVET."
        action={<Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download('/api/hr/staffing-return', 'staff', 'staffing-return.xlsx')}>Staffing return</Button>} />
      {ov.data && (
        <Grid container spacing={1.5} sx={{ mb: 2 }}>
          {[['Staff', ov.data.active], ['Academic', ov.data.academic], ['Women', ov.data.female], ['Contracts ending in 60 days', ov.data.contractsEnding],
            ['Tutors without a qualification recorded', ov.data.withoutQualification]].map(([l, v]) => (
            <Grid key={l} size={{ xs: 6, sm: 4, md: 2.4 }}><Card><CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
              <Typography variant="caption" color="text.secondary">{l}</Typography>
              <Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 22 }}>{v}</Typography>
            </CardContent></Card></Grid>
          ))}
        </Grid>
      )}
      {!!ov.data?.endingSoon.length && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          {`Contracts ending soon: ${ov.data.endingSoon.map((s) => `${s.fullName} (${formatDate(s.contractEndsOn)})`).join(', ')}.`}
        </Alert>
      )}
      {canWrite && !!ov.data?.accountsWithoutRecord && (
        <Alert severity="info" sx={{ mb: 2 }} action={<Button color="inherit" size="small" disabled={bringIn.isPending} onClick={() => bringIn.mutate()}>Bring them in</Button>}>
          {`${ov.data.accountsWithoutRecord} staff account(s) in CIMS have no staff record yet. Bring them in: each gets a staff record with the name, phone, email and job title of the account and the next staff number; you then fill in the missing details.`}
        </Alert>
      )}
      <ErrorAlert error={bringIn.error} />
      {canWrite && !!ov.data?.missingDetails && (
        <Alert severity="warning" sx={{ mb: 2, '& .MuiAlert-action': { alignItems: 'center', pt: 0 } }} action={
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
            <Button color="inherit" size="small" variant="outlined" startIcon={<DownloadIcon />} sx={{ whiteSpace: 'nowrap' }}
              onClick={() => download('/api/hr/staff/missing-details.xlsx', 'staff', 'staff-missing-details.xlsx')}>1. Download (Excel)</Button>
            <Button color="inherit" size="small" variant="outlined" startIcon={<UploadIcon />} sx={{ whiteSpace: 'nowrap' }}
              onClick={() => setUploadingMissing(true)}>2. Upload the filled file</Button>
          </Stack>}>
          {`${ov.data.missingDetails} staff record(s) have details missing (gender, category or employment). Download the file with just these staff, fill the red cells (each has a drop-down list), save it and upload it here. You can also write Yes under Create sign-in account for those who need one.`}
        </Alert>
      )}
      {uploadingMissing && <ImportStaffDialog missing onClose={() => { setUploadingMissing(false); qcHr.invalidateQueries({ queryKey: ['staff', 'hr'] }); }} />}
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }} variant="scrollable">
        <Tab value="staff" label="Staff" />
        <Tab value="leave" label="Leave requests" />
        <Tab value="rules" label="Leave types and holidays" />
      </Tabs>
      {tab === 'staff' && <StaffList canWrite={canWrite} />}
      {tab === 'leave' && <LeaveRequestsCard hr />}
      {tab === 'rules' && <LeaveRules canWrite={canWrite} />}
    </Container>
  );
}

function StaffList({ canWrite }: { canWrite: boolean }) {
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [q, setQ] = useState('');
  const [status, setStatus] = useState('ACTIVE');
  const [category, setCategory] = useState('');
  const [adding, setAdding] = useState(false);
  const [importing, setImporting] = useState(false);
  const list = useQuery({ queryKey: ['staff', 'hr', 'list', q, status, category],
    queryFn: () => api<StaffSummary[]>(`/api/hr/staff?q=${encodeURIComponent(q)}&status=${status}${category ? `&category=${category}` : ''}`, staff) });
  return (
    <Card><CardContent>
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} sx={{ mb: 2 }}>
        <TextField size="small" fullWidth label="Name, staff number or job title" value={q} onChange={(e) => setQ(e.target.value)} />
        <TextField fullWidth={false} select size="small" label="Category" value={category} onChange={(e) => setCategory(e.target.value)} sx={{ minWidth: 180 }}>
          <MenuItem value="">All</MenuItem>{Object.entries(CATEGORY).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </TextField>
        <TextField fullWidth={false} select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="ACTIVE">Working</MenuItem><MenuItem value="LEFT">Left</MenuItem><MenuItem value="ALL">All</MenuItem>
        </TextField>
        {canWrite && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setAdding(true)} sx={{ whiteSpace: 'nowrap' }}>Add</Button>}
        {canWrite && <Button startIcon={<UploadIcon />} onClick={() => setImporting(true)}>Import</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      {list.isLoading && <Loading />}
      {list.data?.length === 0 && <Typography color="text.secondary">No staff records yet.</Typography>}
      {!!list.data?.length && (
        <TableContainer>
          <Table size="small" sx={{ minWidth: 720 }}>
            <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Job</TableCell><TableCell>Department</TableCell><TableCell>Employment</TableCell><TableCell>Qualification</TableCell></TableRow></TableHead>
            <TableBody>
              {list.data.map((s) => (
                <TableRow key={s.id} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/staff/hr/${s.id}`)}>
                  <TableCell><Typography variant="body2" sx={{ fontWeight: 600 }}>{`${s.title ? `${s.title} ` : ''}${s.fullName}`}</Typography>
                    <Typography variant="caption" color="text.secondary">{`${s.staffNo}${s.hasAccount ? '' : ' · no CIMS account'}`}</Typography>
                    {!!s.missing?.length && <Typography variant="caption" color="warning.main" component="div">{`Missing: ${s.missing.join(', ')}`}</Typography>}</TableCell>
                  <TableCell>{s.jobTitle ?? '—'}<Typography variant="caption" color="text.secondary" component="div">{s.category ? CATEGORY[s.category] : ''}</Typography></TableCell>
                  <TableCell>{s.department ?? '—'}</TableCell>
                  <TableCell>{s.employment ? EMPLOYMENT[s.employment] : '—'}{s.contractEndsOn && <Typography variant="caption" color="text.secondary" component="div">{`to ${formatDate(s.contractEndsOn)}`}</Typography>}</TableCell>
                  <TableCell>{s.highestQualification ? QUALIFICATION[s.highestQualification] : '—'}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {adding && <StaffDialog onClose={() => setAdding(false)} onSaved={(d) => { setAdding(false); navigate(`/staff/hr/${d.id}`); }} />}
      {importing && <ImportStaffDialog onClose={() => { setImporting(false); qc.invalidateQueries({ queryKey: ['staff', 'hr'] }); }} />}
    </CardContent></Card>
  );
}

/**
 * b324: the staff record, in sections, filling in what it can work out: the sex from the title, the date of birth from the NIDA number,
 * the category from the job title, the department from the CIMS account (its department role, or the modules taught), the highest
 * qualification and specialisation from the qualifications recorded. A filled-in value is marked "Suggested" until it is changed or saved.
 * The title is chosen from a list (or typed); a title typed in the full name ("Dr. Amina Juma") moves to the Title field.
 */
function StaffDialog({ current, onClose, onSaved }: { current?: StaffDetail; onClose: () => void; onSaved: (d: StaffDetail) => void }) {
  const { departments, campuses } = useOptions();
  const accounts = useQuery({ queryKey: ['staff', 'hr', 'accounts'], queryFn: () => api<Account[]>('/api/hr/accounts', staff) });
  const [f, setF] = useState<Partial<StaffDetail>>(current ?? { nationality: 'Tanzanian' });
  // what was filled in by CIMS (and why), until the person changes it
  const [why, setWhy] = useState<Partial<Record<keyof StaffDetail, string>>>({});
  // fields the person set (even to empty): never filled in again
  const [touched, setTouched] = useState<Set<keyof StaffDetail>>(new Set());
  const suggestion = useQuery({
    queryKey: ['staff', 'hr', 'suggested-department', f.userId], enabled: !!f.userId && !f.departmentId,
    queryFn: () => api<{ departmentId?: number; department?: string; reason?: string }>(`/api/hr/suggested-department?userId=${f.userId}`, staff),
  });
  // fill the empty fields CIMS can work out
  useEffect(() => {
    const next: Partial<StaffDetail> = {};
    const reasons: Partial<Record<keyof StaffDetail, string>> = {};
    const g = sexFromTitle(f.title);
    const free = (k: keyof StaffDetail) => !f[k] && !touched.has(k);
    if (free('gender') && g) { next.gender = g; reasons.gender = `from the title ${f.title}`; }
    const dob = birthFromNin(f.nin);
    if (free('dateOfBirth') && dob) { next.dateOfBirth = dob; reasons.dateOfBirth = 'from the NIDA number'; }
    const cat = categoryFromJob(f.jobTitle);
    if (free('category') && cat) { next.category = cat; reasons.category = 'from the job title'; }
    if (free('employment')) { next.employment = 'PERMANENT'; reasons.employment = 'the usual'; }
    const q = fromQualifications(current?.qualifications);
    if (free('highestQualification') && q.highest) { next.highestQualification = q.highest; reasons.highestQualification = 'from the qualifications recorded'; }
    if (free('specialisation') && q.specialisation) { next.specialisation = q.specialisation; reasons.specialisation = 'from the highest qualification'; }
    const s = suggestion.data;
    if (free('departmentId') && s?.departmentId && ownDepartments(departments).some((d) => d.id === s.departmentId)) {
      next.departmentId = s.departmentId; reasons.departmentId = s.reason ?? 'from the CIMS account';
    }
    if (Object.keys(next).length) {
      setF((x) => ({ ...x, ...next }));
      setWhy((w) => ({ ...w, ...reasons }));
    }
  }, [f.title, f.nin, f.jobTitle, f.gender, f.dateOfBirth, f.category, f.employment, f.highestQualification, f.specialisation, f.departmentId, suggestion.data, departments, current, touched]);
  const save = useMutation({
    mutationFn: () => api<StaffDetail>(current ? `/api/hr/staff/${current.id}` : '/api/hr/staff', { ...staff, method: current ? 'PUT' : 'POST', body: f }),
    onSuccess: onSaved,
  });
  const set = (k: keyof StaffDetail, v: unknown) => {
    setF((x) => ({ ...x, [k]: v === '' ? undefined : v }));
    setTouched((t) => (t.has(k) ? t : new Set(t).add(k)));
    setWhy((w) => { const n = { ...w }; delete n[k]; return n; });
  };
  const hint = (k: keyof StaffDetail, help?: string) => why[k]
    ? <Box component="span" sx={{ display: 'inline-flex', alignItems: 'center', gap: 0.5, color: 'info.main' }}><AutoAwesomeIcon sx={{ fontSize: 14 }} />Suggested {why[k]}</Box>
    : help;
  const field = (k: keyof StaffDetail, label: string, size: { xs?: number; sm: number }, extra?: object, help?: string) => (
    <Grid size={{ xs: size.xs ?? 12, sm: size.sm }}><TextField fullWidth label={label} value={(f[k] as string | number | undefined) ?? ''}
      onChange={(e) => set(k, e.target.value)} helperText={hint(k, help)} {...extra} /></Grid>
  );
  const date = (k: keyof StaffDetail, label: string, sm: number) => field(k, label, { sm }, { type: 'date', slotProps: { inputLabel: { shrink: true } } });
  const section = (title: string) => (
    <Grid size={12}><Typography variant="overline" color="text.secondary" sx={{ display: 'block', borderBottom: 1, borderColor: 'divider', lineHeight: 2, mt: 0.5 }}>{title}</Typography></Grid>
  );
  const titles = f.title && !TITLES.includes(f.title) ? [...TITLES, f.title] : TITLES;
  const academic = f.category === 'ACADEMIC';
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{current ? 'Edit the staff record' : 'Add a member of staff'}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
          Fields marked <AutoAwesomeIcon sx={{ fontSize: 14, verticalAlign: 'text-bottom', color: 'info.main' }} /> Suggested were filled in by CIMS: check them, change any that are wrong, then save.
        </Typography>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          {section('The person')}
          {field('staffNo', 'Staff number', { sm: 3 }, {}, current ? undefined : 'Empty: the next number')}
          <Grid size={{ xs: 12, sm: 2 }}>
            <Autocomplete freeSolo options={titles} value={f.title ?? ''} onInputChange={(_, v) => set('title', v.trim())}
              renderInput={(p) => <TextField {...p} label="Title" />} />
          </Grid>
          <Grid size={{ xs: 12, sm: 7 }}><TextField fullWidth label="Full name" value={f.fullName ?? ''}
            onChange={(e) => set('fullName', e.target.value)}
            onBlur={() => { const [t, n] = splitTitle(f.fullName); if (t && !f.title) setF((x) => ({ ...x, title: t, fullName: n })); }}
            helperText="First, middle and last name, as on their certificates" /></Grid>
          <Grid size={{ xs: 12, sm: 3 }}><TextField select fullWidth label="Sex" value={f.gender ?? ''} onChange={(e) => set('gender', e.target.value)} helperText={hint('gender')}>
            <MenuItem value="F">Female</MenuItem><MenuItem value="M">Male</MenuItem></TextField></Grid>
          {date('dateOfBirth', 'Date of birth', 4)}
          {field('nationality', 'Nationality', { sm: 5 })}
          {field('nin', 'NIDA number', { sm: 6 }, { placeholder: 'YYYYMMDD-XXXXX-XXXXX-XX' }, 'Gives the date of birth')}
          {section('Contact')}
          {field('phone', 'Mobile number', { sm: 5 }, { placeholder: '255…' })}
          {field('email', 'Email', { sm: 7 }, { type: 'email' })}
          {section('Work')}
          {field('jobTitle', 'Job title', { sm: 6 })}
          <Grid size={{ xs: 12, sm: 3 }}><TextField select fullWidth label="Category" value={f.category ?? ''} onChange={(e) => set('category', e.target.value)} helperText={hint('category')}>
            {Object.entries(CATEGORY).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}</TextField></Grid>
          <Grid size={{ xs: 12, sm: 3 }}><TextField select fullWidth label="Employment" value={f.employment ?? ''} onChange={(e) => set('employment', e.target.value)} helperText={hint('employment')}>
            {Object.entries(EMPLOYMENT).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}</TextField></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField select fullWidth label="Department" value={f.departmentId ?? ''} helperText={hint('departmentId', 'The college\'s own departments')}
            onChange={(e) => set('departmentId', e.target.value === '' ? '' : Number(e.target.value))}>
            <MenuItem value="">None (an office)</MenuItem>{ownDepartments(departments, f.departmentId).map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}</TextField></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField select fullWidth label="Campus" value={f.campusId ?? ''} onChange={(e) => set('campusId', e.target.value === '' ? '' : Number(e.target.value))}>
            <MenuItem value="">None</MenuItem>{campuses.map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}</TextField></Grid>
          {date('firstAppointedOn', 'First appointed', 6)}
          {(f.employment === 'CONTRACT' || f.contractEndsOn) && date('contractEndsOn', 'Contract ends', 6)}
          {section('Qualifications')}
          <Grid size={{ xs: 12, sm: 4 }}><TextField select fullWidth label="Highest qualification" value={f.highestQualification ?? ''} onChange={(e) => set('highestQualification', e.target.value)}
            helperText={hint('highestQualification')}>
            <MenuItem value="">Not recorded</MenuItem>{Object.entries(QUALIFICATION).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}</TextField></Grid>
          {field('specialisation', 'Specialisation', { sm: academic ? 4 : 8 })}
          {academic && field('tutorRegNo', 'Tutor registration number', { sm: 4 }, {}, 'NACTVET tutor registration')}
          {section('CIMS account')}
          <Grid size={12}><TextField select fullWidth label="CIMS account (for leave requests in CIMS)" value={f.userId ?? ''} onChange={(e) => set('userId', e.target.value === '' ? '' : Number(e.target.value))}
            helperText="Linking the account also suggests the department">
            <MenuItem value="">No account</MenuItem>
            {(accounts.data ?? []).filter((a) => !a.linkedStaffId || a.linkedStaffId === current?.id).map((a) => <MenuItem key={a.id} value={a.id}>{`${a.fullName} (${a.username})`}</MenuItem>)}
          </TextField></Grid>
        </Grid>
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !f.fullName?.trim()} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function ImportStaffDialog({ onClose, missing }: { onClose: () => void; missing?: boolean }) {
  const [file, setFile] = useState<File | null>(null);
  const go = useMutation({ mutationFn: () => { const f = new FormData(); f.append('file', file!); return uploadForm<{ added: number; updated: number; skipped: number; accountsSent: number; problems: string[] }>('/api/hr/staff/import', 'staff', f, 'POST'); } });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{missing ? 'Upload the filled missing details' : 'Import staff'}</DialogTitle>
      <DialogContent>
        {missing ? <Typography variant="body2" sx={{ mb: 2 }}>
          Choose the staff-missing-details file you filled and click Import. Each row updates the person with the same staff number: the cells you filled
          are saved, empty cells change nothing. Rows CIMS could not take are listed below with the reason; correct them and upload again.
        </Typography> : <>
        <Typography variant="body2" sx={{ mb: 1 }}>
          Download the template, fill one person per row and import it. Required for a new person: Full name, Gender, Category (Academic, Administrative, Technical,
          Support) and Employment (Permanent, Contract, Part-time, Volunteer; a contract also needs Contract ends). An empty Staff no takes the next number; a Staff no
          already in CIMS updates that person. Dates as yyyy-mm-dd.
        </Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          The template has drop-down lists and a How to fill sheet. Email and Phone are near the end, then Create sign-in account: Yes makes a CIMS account
          (username firstname.lastname) and sends the username and a temporary password, working for 30 minutes, by SMS and email (Institution Administrator only).
        </Typography></>}
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
          {!missing && <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download('/api/hr/staff/template.xlsx', 'staff', 'staff-import-template.xlsx')}>Template (Excel)</Button>}
          <Button component="label" variant="outlined" startIcon={<UploadIcon />}>{file ? file.name : 'Choose the file'}
            <input hidden type="file" accept=".csv,.xlsx" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Button>
        </Stack>
        <ErrorAlert error={go.error} />
        {go.data && (
          <Alert severity={go.data.problems.length ? 'warning' : 'success'} sx={{ mt: 2 }}>
            {`${go.data.added} added, ${go.data.updated} updated, ${go.data.skipped} skipped${go.data.accountsSent ? `; ${go.data.accountsSent} sign-in account(s) made and sent` : ''}.`}
            <Box sx={{ maxHeight: 260, overflowY: 'auto' }}>{go.data.problems.map((p) => <div key={p}>{p}</div>)}</Box>
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={!file || go.isPending || !!go.data} onClick={() => go.mutate()}>Import</Button>
      </DialogActions>
    </Dialog>
  );
}

/** One member of staff: the record, qualifications and leave. */
export function StaffMemberPage() {
  const id = Number(useParams().id);
  const qc = useQueryClient();
  const canWrite = useRoles()(['INSTITUTION_ADMIN', 'HR_OFFICER']);
  const isAdmin = useRoles()(['INSTITUTION_ADMIN']);
  const q = useQuery({ queryKey: ['staff', 'hr', 'member', id], queryFn: () => api<StaffDetail>(`/api/hr/staff/${id}`, staff) });
  const year = new Date().getFullYear();
  const balances = useQuery({ queryKey: ['staff', 'hr', 'balances', id, year], queryFn: () => api<Balance[]>(`/api/hr/staff/${id}/leave-balances?year=${year}`, staff) });
  const history = useQuery({ queryKey: ['staff', 'hr', 'history', id], queryFn: () => api<LeaveRequest[]>(`/api/hr/staff/${id}/leave`, staff) });
  const types = useQuery({ queryKey: ['staff', 'leave', 'types'], queryFn: () => api<LeaveType[]>('/api/leave/types', staff) });
  const [editing, setEditing] = useState(false);
  const [leaving, setLeaving] = useState(false);
  const [qual, setQual] = useState(false);
  const [recording, setRecording] = useState(false);
  const [adjusting, setAdjusting] = useState(false);
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff', 'hr'] });
  const verify = useMutation({ mutationFn: (qid: number) => api(`/api/hr/qualifications/${qid}/verify`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const removeQ = useMutation({ mutationFn: (qid: number) => api(`/api/hr/qualifications/${qid}`, { ...staff, method: 'DELETE' }), onSuccess: refresh });
  const back = useMutation({ mutationFn: () => api(`/api/hr/staff/${id}/left`, { ...staff, method: 'PUT', body: { reason: null } }), onSuccess: refresh });
  const sendIn = useMutation({ mutationFn: () => api<{ username: string; bySms: boolean; byEmail: boolean }>(`/api/admin/users/${q.data!.userId}/send-sign-in`, { ...staff, method: 'POST' }) });
  const s = q.data;
  if (q.isLoading) return <Loading />;
  if (!s) return <ErrorAlert error={q.error} />;
  const row = (label: string, value?: string | null) => (
    <Grid size={{ xs: 12, sm: 6, md: 4 }}><Typography variant="caption" color="text.secondary">{label}</Typography><Typography variant="body2">{value || '—'}</Typography></Grid>
  );
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title={`${s.title ? `${s.title} ` : ''}${s.fullName}`} subtitle={`${s.staffNo} · ${s.jobTitle ?? (s.category ? CATEGORY[s.category] : '')}${s.department ? ` · ${s.department}` : ''}`}
        action={<Button component={StaffLink} to="/staff/hr">All staff</Button>} />
      {s.status === 'LEFT' && <Alert severity="info" sx={{ mb: 2 }} action={canWrite && <Button color="inherit" size="small" onClick={() => back.mutate()}>Back at work</Button>}>
        {`Left on ${formatDate(s.leftOn)} (${LEFT[s.leftReason ?? 'OTHER']}).`}</Alert>}
      <Stack spacing={2}>
        <Card><CardContent>
          <Stack direction="row" alignItems="center" sx={{ mb: 1.5 }}>
            <Typography variant="h6" sx={{ flexGrow: 1 }}>Record</Typography>
            {canWrite && <Button size="small" onClick={() => setEditing(true)}>Edit</Button>}
            {canWrite && s.status === 'ACTIVE' && <Button size="small" color="warning" onClick={() => setLeaving(true)}>Left the institution</Button>}
          </Stack>
          <Grid container spacing={1.5}>
            {row('Sex', s.gender ? (s.gender === 'F' ? 'Female' : 'Male') : 'Not recorded')}
            {row('Date of birth', s.dateOfBirth && formatDate(s.dateOfBirth))}
            {row('Nationality', s.nationality)}
            {row('Mobile', s.phone)}
            {row('Email', s.email)}
            {row('NIDA number', s.nin)}
            {row('Employment', `${s.employment ? EMPLOYMENT[s.employment] : 'Not recorded'}${s.contractEndsOn ? `, to ${formatDate(s.contractEndsOn)}` : ''}`)}
            {row('First appointed', s.firstAppointedOn && formatDate(s.firstAppointedOn))}
            {row('Campus', s.campus)}
            {row('Highest qualification', s.highestQualification && QUALIFICATION[s.highestQualification])}
            {row('Specialisation', s.specialisation)}
            {row('Tutor registration', s.tutorRegNo)}
            {row('CIMS account', s.username ?? 'None: leave is recorded by HR')}
          </Grid>
          {isAdmin && s.userId && s.status === 'ACTIVE' && (s.phone || s.email) && (
            <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 1.5 }}>
              <Button size="small" variant="outlined" disabled={sendIn.isPending || !!sendIn.data} onClick={() => sendIn.mutate()}>
                {sendIn.data ? `Sign-in details sent by ${sendIn.data.bySms && sendIn.data.byEmail ? 'SMS and email' : sendIn.data.bySms ? 'SMS' : 'email'}` : 'Send sign-in details'}
              </Button>
              <Typography variant="caption" color="text.secondary">The username and a new temporary password, working for 30 minutes, by SMS and email.</Typography>
            </Stack>
          )}
          <ErrorAlert error={sendIn.error} />
        </CardContent></Card>

        <Card><CardContent>
          <Stack direction="row" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="h6" sx={{ flexGrow: 1 }}>Qualifications</Typography>
            {canWrite && <Button size="small" startIcon={<AddIcon />} onClick={() => setQual(true)}>Add</Button>}
          </Stack>
          <ErrorAlert error={verify.error ?? removeQ.error} />
          {s.qualifications.length === 0 && <Typography variant="body2" color="text.secondary">None recorded.</Typography>}
          <Stack spacing={1}>
            {s.qualifications.map((x) => (
              <Box key={x.id} sx={{ display: 'flex', gap: 1, alignItems: 'center', p: 1.25, border: 1, borderColor: 'divider', borderRadius: 1 }}>
                <Box sx={{ flexGrow: 1 }}>
                  <Typography variant="body2" sx={{ fontWeight: 600 }}>{x.award}</Typography>
                  <Typography variant="caption" color="text.secondary">{`${QUALIFICATION[x.level] ?? x.level} · ${x.institution} · ${x.year}`}</Typography>
                </Box>
                {x.verifiedAt ? <Chip size="small" color="success" icon={<VerifiedIcon />} label={`Checked by ${x.verifiedByName}`} />
                  : canWrite && <Button size="small" onClick={() => verify.mutate(x.id)}>Mark as checked</Button>}
                {x.fileName && <Button size="small" startIcon={<DownloadIcon />} onClick={() => download(`/api/hr/qualifications/${x.id}/file`, 'staff', x.fileName!)}>Certificate</Button>}
                {canWrite && <IconButton size="small" aria-label="Remove" onClick={() => { if (window.confirm('Remove this qualification?')) removeQ.mutate(x.id); }}><DeleteIcon fontSize="small" /></IconButton>}
              </Box>
            ))}
          </Stack>
        </CardContent></Card>

        <Card><CardContent>
          <Stack direction="row" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="h6" sx={{ flexGrow: 1 }}>{`Leave in ${year}`}</Typography>
            {canWrite && s.status === 'ACTIVE' && <Button size="small" onClick={() => setAdjusting(true)}>Adjust a balance</Button>}
            {canWrite && s.status === 'ACTIVE' && <Button size="small" variant="outlined" onClick={() => setRecording(true)}>Record leave</Button>}
          </Stack>
          <ErrorAlert error={balances.error ?? history.error} />
          <BalancesTable balances={balances.data ?? []} />
          {!!history.data?.length && (
            <TableContainer sx={{ mt: 2 }}>
              <Table size="small"><TableHead><TableRow><TableCell>Leave</TableCell><TableCell>Dates</TableCell><TableCell align="right">Days</TableCell><TableCell>Status</TableCell></TableRow></TableHead>
                <TableBody>{history.data.map((r) => (
                  <TableRow key={r.id}><TableCell>{r.leaveType}</TableCell><TableCell>{`${formatDate(r.startOn)} – ${formatDate(r.endOn)}`}</TableCell>
                    <TableCell align="right">{r.days}</TableCell><TableCell>{STATUS[r.status]}{r.decidedByName ? ` · ${r.decidedByName}` : ''}</TableCell></TableRow>
                ))}</TableBody></Table>
            </TableContainer>
          )}
        </CardContent></Card>
      </Stack>
      {editing && <StaffDialog current={s} onClose={() => setEditing(false)} onSaved={() => { setEditing(false); refresh(); }} />}
      {leaving && <LeftDialog id={id} onClose={() => setLeaving(false)} onDone={() => { setLeaving(false); refresh(); }} />}
      {qual && <QualificationDialog id={id} onClose={() => setQual(false)} onDone={() => { setQual(false); refresh(); }} />}
      {recording && <NewLeaveDialog types={(types.data ?? []).filter((t) => t.active && (!t.onlyGender || t.onlyGender === s.gender))}
        path={`/api/hr/staff/${id}/leave`} title={`Record leave for ${s.fullName}`} onClose={() => setRecording(false)}
        onDone={() => { setRecording(false); refresh(); }} />}
      {adjusting && <AdjustDialog id={id} types={types.data ?? []} onClose={() => setAdjusting(false)} onDone={() => { setAdjusting(false); refresh(); }} />}
    </Container>
  );
}

const STATUS: Record<string, string> = { SUBMITTED: 'Waiting', APPROVED: 'Approved', REJECTED: 'Not approved', CANCELLED: 'Cancelled' };

function LeftDialog({ id, onClose, onDone }: { id: number; onClose: () => void; onDone: () => void }) {
  const [on, setOn] = useState(new Date().toISOString().slice(0, 10));
  const [reason, setReason] = useState('RESIGNED');
  const go = useMutation({ mutationFn: () => api(`/api/hr/staff/${id}/left`, { ...staff, method: 'PUT', body: { leftOn: on, reason } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Left the institution</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField type="date" label="Last day" value={on} onChange={(e) => setOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField select label="Reason" value={reason} onChange={(e) => setReason(e.target.value)}>{Object.entries(LEFT).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}</TextField>
          <Typography variant="caption" color="text.secondary">Waiting leave requests are cancelled. Disable the person's CIMS account in Users & roles.</Typography>
          <ErrorAlert error={go.error} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" color="warning" disabled={go.isPending} onClick={() => go.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}

function QualificationDialog({ id, onClose, onDone }: { id: number; onClose: () => void; onDone: () => void }) {
  const [f, setF] = useState({ level: 'BACHELOR', award: '', institution: '', year: '' });
  const [file, setFile] = useState<File | null>(null);
  const go = useMutation({
    mutationFn: () => { const d = new FormData(); Object.entries(f).forEach(([k, v]) => d.append(k, v)); if (file) d.append('file', file); return uploadForm(`/api/hr/staff/${id}/qualifications`, 'staff', d, 'POST'); },
    onSuccess: onDone,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Add a qualification</DialogTitle>
      <DialogContent>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          <Grid size={{ xs: 12, sm: 5 }}><TextField select fullWidth label="Level" value={f.level} onChange={(e) => setF({ ...f, level: e.target.value })}>
            {Object.entries(QUALIFICATION).filter(([k]) => k !== 'NONE').map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}</TextField></Grid>
          <Grid size={{ xs: 12, sm: 7 }}><TextField fullWidth label="Award (e.g. BSc Computer Science)" value={f.award} onChange={(e) => setF({ ...f, award: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, sm: 8 }}><TextField fullWidth label="Awarded by" value={f.institution} onChange={(e) => setF({ ...f, institution: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth type="number" label="Year" value={f.year} onChange={(e) => setF({ ...f, year: e.target.value })} /></Grid>
          <Grid size={12}>
            <Button component="label" variant="outlined" startIcon={<UploadIcon />}>{file ? file.name : 'Attach the certificate (PDF or picture)'}
              <input hidden type="file" accept=".pdf,.jpg,.jpeg,.png" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Button>
          </Grid>
        </Grid>
        <ErrorAlert error={go.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={go.isPending || !f.award || !f.institution || !f.year} onClick={() => go.mutate()}>Add</Button></DialogActions>
    </Dialog>
  );
}

function AdjustDialog({ id, types, onClose, onDone }: { id: number; types: LeaveType[]; onClose: () => void; onDone: () => void }) {
  const [f, setF] = useState({ leaveTypeId: types.find((t) => t.code === 'ANNUAL')?.id ?? types[0]?.id, year: new Date().getFullYear(), days: '', reason: 'Days carried forward' });
  const go = useMutation({ mutationFn: () => api(`/api/hr/staff/${id}/leave-adjustments`, { ...staff, method: 'POST', body: { ...f, days: Number(f.days) } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Adjust a leave balance</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField select label="Leave" value={f.leaveTypeId ?? ''} onChange={(e) => setF({ ...f, leaveTypeId: Number(e.target.value) })}>
            {types.filter((t) => t.daysPerYear != null).map((t) => <MenuItem key={t.id} value={t.id}>{t.name}</MenuItem>)}</TextField>
          <TextField type="number" label="Year" value={f.year} onChange={(e) => setF({ ...f, year: Number(e.target.value) })} />
          <TextField type="number" label="Days to add (negative to take away)" value={f.days} onChange={(e) => setF({ ...f, days: e.target.value })} />
          <RemarkField field="hr.balance" label="Reason" value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} />
          <ErrorAlert error={go.error} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={go.isPending || !f.days} onClick={() => go.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}

function LeaveRules({ canWrite }: { canWrite: boolean }) {
  const qc = useQueryClient();
  const year = new Date().getFullYear();
  const [y, setY] = useState(year);
  const types = useQuery({ queryKey: ['staff', 'leave', 'types'], queryFn: () => api<LeaveType[]>('/api/leave/types', staff) });
  const holidays = useQuery({ queryKey: ['staff', 'leave', 'holidays', y], queryFn: () => api<{ id?: number; day: string; name: string; fixed: boolean }[]>(`/api/leave/holidays?year=${y}`, staff) });
  const [edit, setEdit] = useState<Partial<LeaveType> | null>(null);
  const [h, setH] = useState({ day: '', name: '' });
  const saveType = useMutation({
    mutationFn: () => api<LeaveType[]>(edit?.id ? `/api/leave/types/${edit.id}` : '/api/leave/types', { ...staff, method: edit?.id ? 'PUT' : 'POST', body: edit }),
    onSuccess: (d) => { qc.setQueryData(['staff', 'leave', 'types'], d); setEdit(null); },
  });
  const addHoliday = useMutation({ mutationFn: () => api('/api/leave/holidays', { ...staff, method: 'POST', body: h }),
    onSuccess: () => { setH({ day: '', name: '' }); qc.invalidateQueries({ queryKey: ['staff', 'leave', 'holidays'] }); } });
  const removeHoliday = useMutation({ mutationFn: (id: number) => api(`/api/leave/holidays/${id}`, { ...staff, method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'leave', 'holidays'] }) });
  return (
    <Grid container spacing={2}>
      <Grid size={{ xs: 12, md: 7 }}>
        <Card><CardContent>
          <Stack direction="row" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="h6" sx={{ flexGrow: 1 }}>Leave types</Typography>
            {canWrite && <Button size="small" startIcon={<AddIcon />} onClick={() => setEdit({ active: true, calendarDays: false })}>Add</Button>}
          </Stack>
          <TableContainer><Table size="small">
            <TableHead><TableRow><TableCell>Leave</TableCell><TableCell align="right">Days a year</TableCell><TableCell>Counted in</TableCell><TableCell>For</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>{(types.data ?? []).map((t) => (
              <TableRow key={t.id} sx={{ opacity: t.active ? 1 : 0.5 }}>
                <TableCell>{t.name}</TableCell><TableCell align="right">{t.daysPerYear ?? 'As granted'}</TableCell>
                <TableCell>{t.calendarDays ? 'Calendar days' : 'Working days'}</TableCell>
                <TableCell>{t.onlyGender === 'F' ? 'Women' : t.onlyGender === 'M' ? 'Men' : 'Everyone'}</TableCell>
                <TableCell align="right">{canWrite && <Button size="small" onClick={() => setEdit(t)}>Edit</Button>}</TableCell>
              </TableRow>
            ))}</TableBody>
          </Table></TableContainer>
          <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1 }}>
            Set to the Employment and Labour Relations Act at the start; change them to your institution's scheme of service.
          </Typography>
        </CardContent></Card>
      </Grid>
      <Grid size={{ xs: 12, md: 5 }}>
        <Card><CardContent>
          <Stack direction="row" alignItems="center" sx={{ mb: 1 }}>
            <Typography variant="h6" sx={{ flexGrow: 1 }}>Public holidays</Typography>
            <TextField select size="small" value={y} onChange={(e) => setY(Number(e.target.value))}>{[year - 1, year, year + 1].map((v) => <MenuItem key={v} value={v}>{v}</MenuItem>)}</TextField>
          </Stack>
          <Stack spacing={0.5}>
            {(holidays.data ?? []).map((x) => (
              <Stack key={x.day} direction="row" alignItems="center" spacing={1}>
                <Typography variant="body2" sx={{ width: 110 }}>{formatDate(x.day)}</Typography>
                <Typography variant="body2" sx={{ flexGrow: 1 }}>{x.name}</Typography>
                {!x.fixed && canWrite && <IconButton size="small" aria-label="Remove" onClick={() => removeHoliday.mutate(x.id!)}><DeleteIcon fontSize="small" /></IconButton>}
              </Stack>
            ))}
          </Stack>
          {canWrite && (
            <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
              <TextField size="small" type="date" value={h.day} onChange={(e) => setH({ ...h, day: e.target.value })} />
              <TextField size="small" label="e.g. Eid el-Fitr" value={h.name} onChange={(e) => setH({ ...h, name: e.target.value })} sx={{ flexGrow: 1 }} />
              <Button variant="outlined" disabled={!h.day || !h.name || addHoliday.isPending} onClick={() => addHoliday.mutate()}>Add</Button>
            </Stack>
          )}
          <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1 }}>The fixed national days are always counted; add Good Friday, Easter Monday, Eid and Maulid each year.</Typography>
          <ErrorAlert error={addHoliday.error ?? removeHoliday.error} />
        </CardContent></Card>
      </Grid>
      {edit && (
        <Dialog open onClose={() => setEdit(null)} fullWidth maxWidth="xs">
          <DialogTitle>{edit.id ? 'Edit leave type' : 'Add a leave type'}</DialogTitle>
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              <TextField label="Name" value={edit.name ?? ''} onChange={(e) => setEdit({ ...edit, name: e.target.value })} />
              <TextField type="number" label="Days a year (empty: as granted)" value={edit.daysPerYear ?? ''} onChange={(e) => setEdit({ ...edit, daysPerYear: e.target.value === '' ? undefined : Number(e.target.value) })} />
              <TextField select label="For" value={edit.onlyGender ?? ''} onChange={(e) => setEdit({ ...edit, onlyGender: (e.target.value || undefined) as LeaveType['onlyGender'] })}>
                <MenuItem value="">Everyone</MenuItem><MenuItem value="F">Women</MenuItem><MenuItem value="M">Men</MenuItem></TextField>
              <FormControlLabel control={<Checkbox checked={!!edit.calendarDays} onChange={(e) => setEdit({ ...edit, calendarDays: e.target.checked })} />} label="Count calendar days (weekends and holidays included)" />
              <FormControlLabel control={<Checkbox checked={edit.active !== false} onChange={(e) => setEdit({ ...edit, active: e.target.checked })} />} label="In use" />
              <ErrorAlert error={saveType.error} />
            </Stack>
          </DialogContent>
          <DialogActions><Button onClick={() => setEdit(null)}>Cancel</Button><Button variant="contained" disabled={saveType.isPending} onClick={() => saveType.mutate()}>Save</Button></DialogActions>
        </Dialog>
      )}
    </Grid>
  );
}
