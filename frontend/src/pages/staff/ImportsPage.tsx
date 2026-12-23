import DownloadIcon from '@mui/icons-material/Download';
import { PercentBar } from '../../components/JobProgress';
import UploadIcon from '@mui/icons-material/UploadFile';
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, LinearProgress, MenuItem, Stack, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography, FormControlLabel,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { api, download, formatDateTime, uploadForm } from '../../api/client';
import type { AdmissionWindow } from '../../api/types';
import { NoPublishedWindow, windowItems } from './selectionWindows';
import { useSession } from '../../auth/session';
import { ROLE_LABEL } from '../../auth/access';
import { Clamp, ErrorAlert, Loading, PageTitle } from '../../components/common';
import { useInstitution } from '../../components/InstitutionContext';

const staff = { realm: 'staff' as const };
type Kind = 'STUDENTS' | 'RESULTS' | 'BALANCES' | 'SELECTIONS' | 'DETAILS' | 'GRADUATES' | 'PAYMENTS';
/** b228: approved by the Bursar, then the Internal Auditor */
const twoStep = (k: Kind) => k === 'BALANCES' || k === 'PAYMENTS';
interface Batch {
  id: number; batchNo: string; kind: Kind; fileName: string; status: 'VALIDATED' | 'APPROVED' | 'APPLIED' | 'DISCARDED'; totalRows: number; errorRows: number;
  errors: { row: number; field: string; message: string }[]; notes: string[]; windowId?: number; externalBody?: string; checkEligibility?: boolean; uploadedByName: string;
  uploadedAt: string; decidedByName?: string; decidedAt?: string; signOffNote?: string; summary?: Record<string, unknown>; preview: Record<string, string>[];
  /** b131: where the applicants of a signed-off selections file stand after the eligibility check */
  standing?: { pending: number; eligible: number; notEligible: number; notChecked: number } | null;
  /** b218: opening balances - the Bursar's approval, before the Internal Auditor's final approval */
  approvedByName?: string; approvedAt?: string; approvalNote?: string;
}

/**
 * b270: the students who lack a phone, an email or their next of kin, each list as a Student details file ready to fill in: their
 * registration number, name, programme and year to find them, and empty columns for what is missing. Rows left empty are skipped.
 */
function MissingDetails() {
  const q = useQuery({ queryKey: ['imports', 'student-details', 'missing'],
    queryFn: () => api<{ students: number; noPhone: number; noEmail: number; noNextOfKin: number }>('/api/imports/student-details/missing', staff) });
  const [err, setErr] = useState<unknown>(null);
  const d = q.data;
  if (!d || !d.students) return null;
  const item = (label: string, n: number, missing: string, file: string) => (
    <Stack direction="row" spacing={1} alignItems="center" key={missing}>
      <Typography variant="body2" sx={{ minWidth: 190 }}><b>{n.toLocaleString()}</b> {label}</Typography>
      <Button size="small" startIcon={<DownloadIcon />} disabled={!n}
        onClick={() => { setErr(null); download(`/api/imports/student-details/to-fill.xlsx?missing=${missing}`, 'staff', file).catch(setErr); }}>
        List to fill in
      </Button>
    </Stack>
  );
  return (
    <Box sx={{ mb: 2, p: 2, borderRadius: 2, bgcolor: d.noPhone ? 'rgba(237, 108, 2, 0.06)' : 'action.hover', border: 1, borderColor: d.noPhone ? 'warning.light' : 'divider' }}>
      <Typography variant="subtitle2">Students missing details · {d.students.toLocaleString()} current students</Typography>
      <Typography variant="caption" color="text.secondary" display="block" sx={{ mb: 1 }}>
        {d.noPhone ? 'Without a phone, no SMS reaches a student: fee reminders, results, their portal sign-in and password reset. ' : ''}
        Download a list, fill in what you know (one row per student, already named), and upload it here. Rows left empty are skipped.
      </Typography>
      <Stack spacing={0.5}>
        {item('without a phone', d.noPhone, 'PHONE', 'students-missing-phone.xlsx')}
        {item('without an email', d.noEmail, 'EMAIL', 'students-missing-email.xlsx')}
        {item('without a next of kin', d.noNextOfKin, 'NEXT_OF_KIN', 'students-missing-next-of-kin.xlsx')}
      </Stack>
      <ErrorAlert error={err} />
    </Box>
  );
}

const KINDS: { kind: Kind; label: string; roles: string[]; intro: string }[] = [
  { kind: 'STUDENTS', label: 'Students', roles: ['INSTITUTION_ADMIN', 'REGISTRAR'],
    intro: 'Students already at the institution before CIMS. Leave registration_no empty to have CIMS give the college number in its format (Students › Numbering); put NACTVET\'s number in nactvet_reg_no. Each gets a student portal sign-in by registration number or NACTVET number; they set a password with "Forgot password" and their phone.' },
  { kind: 'DETAILS', label: 'Student details', roles: ['INSTITUTION_ADMIN', 'REGISTRAR'],
    intro: 'Fills in details of students already in CIMS, by registration number: NACTVET registration number, Form Four index number and year (NACTVET, HESLB and NHIF need them), AVN, phone, address and next of kin. An empty cell leaves the detail as it is.' },
  { kind: 'RESULTS', label: 'Earlier results', roles: ['INSTITUTION_ADMIN', 'REGISTRAR', 'EXAMINATIONS_OFFICER'],
    intro: 'Results from before CIMS, one row per module, with the semester GPA and decision repeated on each row of the semester. Shown with the student\'s record and on the student portal.' },
  { kind: 'GRADUATES', label: 'Past graduates', roles: ['INSTITUTION_ADMIN', 'REGISTRAR'],
    intro: 'Graduates from before CIMS, one row per graduate, after their student records (and results) are imported: graduation year and ceremony date, award, classification, CGPA, certificate number and AVN. Each year becomes an approved list "Past graduates <year>", so tracer studies, alumni and the AVN check cover them; no certificate is printed.' },
  { kind: 'BALANCES', label: 'Opening balances', roles: ['INSTITUTION_ADMIN', 'BURSAR', 'ACCOUNTANT', 'AUDITOR'],
    intro: 'What each student owed (positive) or had paid in excess (negative) when the institution moved to CIMS, with the old system\'s payment reference (receipt or transaction number) and payment method (Mobile money, M-Pesa, Tigo Pesa, Airtel Money, HaloPesa, T-Pesa, Bank, Cash, Cheque, GePG or Other) where known. The Bursar approves the file, then the Internal Auditor gives the final approval; only then does a balance owed become an invoice and a credit get used against the next invoice.' },
  { kind: 'PAYMENTS', label: 'Payments made outside CIMS', roles: ['INSTITUTION_ADMIN', 'BURSAR', 'ACCOUNTANT', 'AUDITOR'],
    intro: 'Payments students made outside CIMS (at the bank, by mobile money or in cash, before CIMS or through channels it does not hear from), one row per payment: a student can have several. Give the registration number, amount, the day it was paid (DD/MM/YYYY), how it was paid (NMB, CRDB, M-Pesa, Cash…) and the reference (bank or mobile money transaction number, or receipt). Each reference is taken once. The Bursar approves the file, then the Internal Auditor gives the final approval; only then is each payment set against what the student owes, oldest invoice first, with anything more held as credit for the next invoice. No SMS is sent for these payments.' },
  { kind: 'SELECTIONS', label: 'External selections', roles: ['INSTITUTION_ADMIN', 'ADMISSIONS_OFFICER'],
    intro: 'Students selected for the institution by another body (TAMISEMI for government institutions, the Ministry of Health, a sponsor…). They join the admission window as selected, go to NACTVET verification and receive offers like other applicants; they are told by SMS to sign up with their index number.' },
];

/**
 * b445: at a school: no NACTVET numbers, AVNs, past graduates' awards or selections by other bodies; the rest in a school's words.
 */
const SCHOOL_INTRO: Partial<Record<Kind, string>> = {
  STUDENTS: 'Pupils already at the school before CIMS, with their class. Leave registration_no empty to have CIMS give the school number in its format (Students › Numbering). Parents and guardians sign in to the family portal with a code sent to the phone given for them.',
  DETAILS: 'Fills in details of pupils already in CIMS, by registration number: date of birth, phone, address, parent or guardian. An empty cell leaves the detail as it is.',
  RESULTS: 'Results from before CIMS, one row per subject, as the school\'s reports gave them. Shown with the pupil\'s record.',
};
const NOT_AT_SCHOOL: Kind[] = ['GRADUATES', 'SELECTIONS'];

/** Bringing data in from files: checked first, applied after another person signs off (BR-39, BR-08). */
export default function ImportsPage() {
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  const school = useInstitution().kind === 'SCHOOL';
  const mine = KINDS.filter((k) => k.roles.some((r) => roles.includes(r)) && !(school && NOT_AT_SCHOOL.includes(k.kind)))
    .map((k) => (school && SCHOOL_INTRO[k.kind] ? { ...k, intro: SCHOOL_INTRO[k.kind]! } : k));
  const [kind, setKind] = useState<Kind>(mine[0]?.kind ?? 'STUDENTS');
  const k = mine.find((x) => x.kind === kind) ?? mine[0];
  if (!k) return <Alert severity="info">Imports are not part of your role.</Alert>;
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Data import" subtitle="Bring records in from a CSV or Excel file. Every row is checked first; nothing changes until someone else signs the file off." />
      <Tabs value={k.kind} onChange={(_, v) => setKind(v)} sx={{ mb: 2.5 }} variant="scrollable" allowScrollButtonsMobile>
        {mine.map((x) => <Tab key={x.kind} value={x.kind} label={x.label} />)}
      </Tabs>
      <KindPanel key={k.kind} k={k} />
    </Container>
  );
}

function KindPanel({ k }: { k: (typeof KINDS)[number] }) {
  const qc = useQueryClient();
  const { user } = useSession();
  const list = useQuery({ queryKey: ['imports', k.kind], queryFn: () => api<Batch[]>(`/api/imports?kind=${k.kind}`, staff),
    refetchInterval: (x) => (x.state.data?.some((b) => b.standing?.pending) ? 10_000 : false) });
  const windows = useQuery({ queryKey: ['staff', 'windows'], enabled: k.kind === 'SELECTIONS', queryFn: () => api<AdmissionWindow[]>('/api/admission/windows', staff) });
  const bodies = useQuery({ queryKey: ['imports', 'bodies'], enabled: k.kind === 'SELECTIONS', queryFn: () => api<string[]>('/api/imports/external-bodies', staff) });
  const [windowId, setWindowId] = useState('');
  const [programmeId, setProgrammeId] = useState('');
  const [body, setBody] = useState('');
  const [checkEligibility, setCheckEligibility] = useState(true);
  const windowProgrammes = (windows.data ?? []).find((w) => String(w.id) === String(windowId))?.programmes ?? [];
  const [tplError, setTplError] = useState<unknown>(null);
  useEffect(() => { if (!body && bodies.data?.length) setBody(bodies.data[0]); }, [bodies.data, body]);
  // b124: discarded files, and files with problems a later upload of the same kind replaced, are history: hidden unless asked for
  const [showAll, setShowAll] = useState(false);
  const all = list.data ?? [];
  const replaced = (b: Batch) => b.status === 'VALIDATED' && b.errorRows > 0 && all.some((o) => o.id > b.id);
  const newest = all.reduce((m, b) => Math.max(m, b.id), 0);
  const live = all.filter((b) => b.id === newest ? b.status !== 'DISCARDED' : b.status !== 'DISCARDED' && !replaced(b));
  const shown = showAll ? all : live;
  const hidden = all.length - live.length;
  const [open, setOpen] = useState<Batch | null>(null);
  const input = useRef<HTMLInputElement>(null);
  // b128: what happens after Upload and check is said at the button - the file chosen, the upload, the check - and so is a failure
  const [chosen, setChosen] = useState<{ name: string; size: number } | null>(null);
  const up = useMutation({
    onMutate: (f: File) => { setChosen({ name: f.name, size: f.size }); },
    mutationFn: (f: File) => {
      const form = new FormData(); form.append('file', f);
      const q = k.kind === 'SELECTIONS' ? `?windowId=${windowId}&externalBody=${body}&checkEligibility=${checkEligibility}` : '';
      return uploadForm<Batch>(`/api/imports/${k.kind}${q}`, 'staff', form, 'POST');
    },
    onSuccess: (b) => { qc.invalidateQueries({ queryKey: ['imports', k.kind] }); setOpen(b); },
  });
  const ready = k.kind !== 'SELECTIONS' || !!windowId;
  const myRoles = user('staff')?.roles ?? [];
  // b218: the Internal Auditor approves opening balances; the Bursar's office uploads them
  const canUpload = k.roles.some((r) => r !== 'AUDITOR' && myRoles.includes(r));
  const [badType, setBadType] = useState(false);
  return (
    <Stack spacing={2.5}>
      <Card><CardContent>
        <Typography variant="body2" sx={{ mb: 2 }}>{k.intro}</Typography>
        {k.kind === 'SELECTIONS' && windows.data && <NoPublishedWindow windows={windows.data} />}
        {k.kind === 'DETAILS' && <MissingDetails />}
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} alignItems={{ md: 'center' }}>
          {k.kind !== 'SELECTIONS' && (
            <Button startIcon={<DownloadIcon />} onClick={() => download(`/api/imports/templates/${k.kind}`, 'staff', `${k.kind.toLowerCase()}-template.csv`)}>Template</Button>
          )}
          {k.kind === 'SELECTIONS' && (
            <>
              <TextField fullWidth={false} select size="small" label="Admission window" value={windowId} onChange={(e) => { setWindowId(e.target.value); setProgrammeId(''); }} sx={{ minWidth: 260 }}>
                {windowItems(windows.data)}
              </TextField>
              <TextField fullWidth={false} select size="small" label="Selected by" value={body} onChange={(e) => setBody(e.target.value)} sx={{ minWidth: 200 }}>
                {(bodies.data ?? []).map((b) => <MenuItem key={b} value={b}>{b.replace(/_/g, ' ')}</MenuItem>)}
              </TextField>
              <Tooltip title="At sign-off, read their results from NECTA and earlier awards from NACTVET and test them against the programme's entry requirements: only eligible ones go to NACTVET verification. The others are corrected under Admissions › Selected by other bodies.">
                <FormControlLabel control={<Checkbox checked={checkEligibility} onChange={(e) => setCheckEligibility(e.target.checked)} />}
                  label="Check eligibility before NACTVET" sx={{ whiteSpace: 'nowrap' }} />
              </Tooltip>
            </>
          )}
          {canUpload && <Button variant="contained" startIcon={<UploadIcon />} disabled={!ready || up.isPending} component="label">
            {up.isPending ? 'Checking…' : 'Upload and check'}
            {/* in the button, not hidden: every browser hands the chosen file back (b128) */}
            <input ref={input} type="file" accept=".csv,.xlsx,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
              style={{ position: 'absolute', width: 1, height: 1, opacity: 0, overflow: 'hidden', clip: 'rect(0 0 0 0)' }}
              onClick={() => { up.reset(); setBadType(false); }}
              onChange={(e) => {
                const f = e.target.files?.[0];
                e.target.value = '';
                if (!f) return;
                if (!/\.(xlsx|csv)$/i.test(f.name)) { setChosen({ name: f.name, size: f.size }); setBadType(true); return; }
                setBadType(false);
                up.mutate(f);
              }} />
          </Button>}
          {!ready && k.kind === 'SELECTIONS' && <Typography variant="caption" color="text.secondary">Choose the admission window first.</Typography>}
        </Stack>
        {(up.isPending || up.isSuccess || badType) && (
          <Alert severity={badType ? 'error' : up.isSuccess ? 'success' : 'info'} sx={{ mt: 1.5 }} icon={up.isPending ? false : undefined}>
            {badType ? `${chosen?.name} is not an Excel (.xlsx) or CSV file. Save it as .xlsx and choose it again.`
              : up.isSuccess ? `${chosen?.name} is checked: it is open below.`
                : `Uploading and checking ${chosen?.name} (${Math.max(1, Math.round((chosen?.size ?? 0) / 1024))} KB): every row is checked against CIMS. A few hundred rows take up to a minute.`}
            {up.isPending && <LinearProgress sx={{ mt: 1 }} />}
          </Alert>
        )}
        <Box sx={{ mt: up.error ? 1.5 : 0 }}><ErrorAlert error={up.error} /></Box>
        {k.kind === 'SELECTIONS' && (
          <Box sx={{ mt: 2, p: 2, borderRadius: 2, bgcolor: 'action.hover' }}>
            <Typography variant="subtitle2" sx={{ mb: 0.5 }}>Excel sheet to fill in</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
              Every column an applicant fills in when applying online: personal details, residence, next of kin, schools, Form Four and Form Six
              index numbers (their results come from NECTA) and an earlier NTA award, with lists to choose from. Make it for the whole window,
              or for one programme when the selection came by programme: the Programme column then fills itself.
            </Typography>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }}>
              <TextField fullWidth={false} select size="small" label="For programme" value={programmeId} disabled={!windowId}
                onChange={(e) => setProgrammeId(e.target.value)} sx={{ minWidth: 300 }} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">All the window's programmes</MenuItem>
                {windowProgrammes.map((p) => <MenuItem key={p.programmeId} value={String(p.programmeId)}>{p.programmeName}</MenuItem>)}
              </TextField>
              <Tooltip title={windowId ? '' : 'Choose the admission window first'}>
                <span>
                  <Button variant="outlined" startIcon={<DownloadIcon />} disabled={!windowId}
                    onClick={() => {
                      setTplError(null);
                      const name = programmeId ? windowProgrammes.find((p) => String(p.programmeId) === programmeId)?.programmeName ?? 'programme' : 'all-programmes';
                      download(`/api/imports/templates/SELECTIONS/xlsx?windowId=${windowId}${programmeId ? `&programmeId=${programmeId}` : ''}`, 'staff',
                        `selected-applicants-${name.replace(/[^A-Za-z0-9]+/g, '-').toLowerCase()}.xlsx`).catch(setTplError);
                    }}>Excel sheet</Button>
                </span>
              </Tooltip>
              <Button size="small" startIcon={<DownloadIcon />} onClick={() => download('/api/imports/templates/SELECTIONS', 'staff', 'selections-template.csv')}>CSV instead</Button>
            </Stack>
            <ErrorAlert error={tplError} />
          </Box>
        )}
      </CardContent></Card>
      <Card>
        {list.isLoading ? <Loading /> : (<>
          <TableContainer>
            <Table size="small">
              <TableHead><TableRow><TableCell>File</TableCell><TableCell>Rows</TableCell><TableCell>Uploaded</TableCell><TableCell>Status</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {shown.map((b) => (
                  <TableRow key={b.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(b)}>
                    <TableCell><b>{b.batchNo}</b> · {b.fileName}{b.externalBody ? ` · ${b.externalBody}` : ''}{b.checkEligibility ? ' · eligibility checked before NACTVET' : ''}</TableCell>
                    <TableCell>{b.totalRows}{b.errorRows ? <Chip size="small" color="error" label={`${b.errorRows} with problems`} sx={{ ml: 1 }} /> : null}</TableCell>
                    <TableCell>{b.uploadedByName}, {formatDateTime(b.uploadedAt)}</TableCell>
                    <TableCell><StatusChip b={b} /></TableCell>
                    <TableCell align="right"><Button size="small">Open</Button></TableCell>
                  </TableRow>
                ))}
                {list.data?.length === 0 && <TableRow><TableCell colSpan={5}><Typography color="text.secondary" sx={{ py: 2 }}>Nothing imported yet.</Typography></TableCell></TableRow>}
                {list.data?.length !== 0 && shown.length === 0 && <TableRow><TableCell colSpan={5}><Typography color="text.secondary" sx={{ py: 2 }}>Nothing waiting or applied.</Typography></TableCell></TableRow>}
              </TableBody>
            </Table>
          </TableContainer>
          {hidden > 0 && (
            <Box sx={{ px: 2, py: 1, display: 'flex', alignItems: 'center', gap: 1, borderTop: 1, borderColor: 'divider' }}>
              <Typography variant="caption" color="text.secondary" sx={{ flexGrow: 1 }}>
                {showAll ? 'Showing every file, with those discarded or replaced by a later upload.'
                  : `${hidden} file(s) discarded or replaced by a later upload are hidden. They stay in the audit trail.`}
              </Typography>
              <Button size="small" onClick={() => setShowAll(!showAll)}>{showAll ? 'Hide them' : 'Show them'}</Button>
            </Box>
          )}
        </>)}
      </Card>
      {open && <BatchDialog batch={open} me={user('staff')?.fullName} roles={user('staff')?.roles ?? []} onClose={() => setOpen(null)} onChanged={setOpen} />}
    </Stack>
  );
}

function StatusChip({ b }: { b: Batch }) {
  const st = b.standing;
  if (b.status === 'APPLIED' && st) {
    // b131: the selections file's check, at a glance
    if (st.pending) return <Chip size="small" color="info" label={`Applied · being checked (${st.pending})`} />;
    if (st.notEligible) return <Chip size="small" color="error" label={`Applied · ${st.notEligible} to fix`} />;
  }
  if (b.status === 'APPLIED') return <Chip size="small" color="success" label="Applied" />;
  if (b.status === 'DISCARDED') return <Chip size="small" label="Discarded" />;
  if (b.status === 'APPROVED') return <Tooltip arrow title={`Approved by the Bursar (${b.approvedByName}); the Internal Auditor gives the final approval`}><Chip size="small" color="info" label="Waiting for the Internal Auditor" /></Tooltip>;
  if (twoStep(b.kind) && !b.errorRows) return <Tooltip arrow title="The Bursar approves it, then the Internal Auditor gives the final approval"><Chip size="small" color="warning" label="Waiting for the Bursar" /></Tooltip>;
  return b.errorRows ? <Chip size="small" color="error" label="Has problems" />
    : <Tooltip arrow title={`Signed off by: ${signers(b.kind)} (not the person who uploaded it)`}><Chip size="small" color="warning" label="Waiting for sign-off" /></Tooltip>;
}

function BatchDialog({ batch, me, roles = [], onClose, onChanged }: { batch: Batch; me?: string; roles?: string[]; onClose: () => void; onChanged?: (b: Batch) => void }) {
  const qc = useQueryClient();
  const [note, setNote] = useState('');
  const done = () => { qc.invalidateQueries({ queryKey: ['imports', batch.kind] }); onClose(); };
  // b126: signing off runs in the background; the bar shows how far it has got and what it is doing
  const [watching, setWatching] = useState(false);
  const progress = useQuery({
    queryKey: ['imports', 'progress', batch.id], enabled: batch.status === 'VALIDATED' || batch.status === 'APPROVED',
    queryFn: () => api<Progress>(`/api/imports/batches/${batch.id}/progress`, staff),
    refetchInterval: (q) => (watching || q.state.data?.state === 'RUNNING' ? 1000 : false),
  });
  const running = progress.data?.state === 'RUNNING';
  const apply = useMutation({
    mutationFn: () => api<Progress>(`/api/imports/batches/${batch.id}/sign-off`, { ...staff, method: 'POST', body: { note } }),
    onSuccess: (p) => { setWatching(true); qc.setQueryData(['imports', 'progress', batch.id], p); },
  });
  useEffect(() => {
    const st = progress.data?.state;
    if (!watching || (st !== 'DONE' && st !== 'FAILED')) return;
    setWatching(false);
    qc.invalidateQueries({ queryKey: ['imports', batch.kind] });
    if (st === 'DONE') { const t = setTimeout(onClose, 1500); return () => clearTimeout(t); }
  }, [progress.data?.state, watching]); // eslint-disable-line react-hooks/exhaustive-deps
  const discard = useMutation({ mutationFn: () => api(`/api/imports/batches/${batch.id}/discard`, { ...staff, method: 'POST', body: { note } }), onSuccess: done });
  // b464: checked again as it stands, after something in CIMS changed (a later file signed off): its problems are brought up to date
  const recheck = useMutation({
    mutationFn: () => api<Batch>(`/api/imports/batches/${batch.id}/check`, { ...staff, method: 'POST' }),
    onSuccess: (b) => { qc.invalidateQueries({ queryKey: ['imports', batch.kind] }); onChanged?.(b); },
  });
  // b218: opening balances in two steps - the Bursar approves, the Internal Auditor gives the final approval and applies them
  const balances = twoStep(batch.kind);
  const payments = batch.kind === 'PAYMENTS';
  const approve = useMutation({ mutationFn: () => api<Batch>(`/api/imports/batches/${batch.id}/approve`, { ...staff, method: 'POST', body: { note } }), onSuccess: done });
  const bursarStep = balances && batch.status === 'VALIDATED' && batch.errorRows === 0;
  const auditStep = balances && batch.status === 'APPROVED';
  const canApprove = bursarStep && roles.includes('BURSAR');
  const canFinal = auditStep && roles.includes('AUDITOR') && me !== batch.approvedByName;
  const open = batch.status === 'VALIDATED' || batch.status === 'APPROVED';
  const cols = batch.preview.length ? Object.keys(batch.preview[0]).filter((c) => c !== '_row') : [];
  const own = me === batch.uploadedByName;
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{batch.batchNo} · {batch.fileName} <StatusChip b={batch} /></DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          {batch.totalRows} rows · uploaded by {batch.uploadedByName}, {formatDateTime(batch.uploadedAt)}
          {batch.approvedByName ? ` · approved by the Bursar (${batch.approvedByName}), ${formatDateTime(batch.approvedAt)}` : ''}
          {batch.decidedByName ? ` · ${batch.status === 'APPLIED' ? (balances ? 'final approval by the Internal Auditor (' + batch.decidedByName + ')' : 'signed off by ' + batch.decidedByName) : 'discarded by ' + batch.decidedByName}, ${formatDateTime(batch.decidedAt)}` : ''}
        </Typography>
        {batch.approvalNote && <Alert severity="info" sx={{ mb: 1.5 }}><strong>Bursar:</strong> {batch.approvalNote}</Alert>}
        {batch.signOffNote && <Alert severity="info" sx={{ mb: 1.5 }}>{batch.signOffNote}</Alert>}
        {batch.summary && <Summary summary={batch.summary} batchNo={batch.batchNo} />}
        {batch.kind === 'SELECTIONS' && batch.status === 'APPLIED' && <ToFix batch={batch} />}
        {batch.notes.map((n) => <Alert key={n} severity="info" sx={{ mb: 1 }}>{n}</Alert>)}
        {batch.errors.length > 0 && (
          <Box sx={{ mb: 2 }}>
            <Stack direction="row" justifyContent="space-between" alignItems="center">
              <Typography variant="subtitle1" color="error.main">{batch.errorRows} row{batch.errorRows === 1 ? "" : "s"} with problems — correct the file and upload it again</Typography>
              <Button size="small" startIcon={<DownloadIcon />} onClick={() => download(`/api/imports/batches/${batch.id}/errors.csv`, 'staff', `problems-${batch.batchNo}.csv`)}>Problems (CSV)</Button>
            </Stack>
            <Table size="small"><TableHead><TableRow><TableCell>Row</TableCell><TableCell>Column</TableCell><TableCell>Problem</TableCell></TableRow></TableHead>
              <TableBody>{batch.errors.slice(0, 100).map((e, i) => <TableRow key={i}><TableCell>{e.row}</TableCell><TableCell>{e.field}</TableCell><TableCell><Clamp text={e.message} /></TableCell></TableRow>)}</TableBody>
            </Table>
          </Box>
        )}
        <Typography variant="subtitle2" sx={{ mb: 0.5 }}>First rows of the file</Typography>
        <TableContainer sx={{ maxHeight: 280 }}>
          <Table size="small" stickyHeader>
            <TableHead><TableRow><TableCell>Row</TableCell>{cols.map((c) => <TableCell key={c}>{c}</TableCell>)}</TableRow></TableHead>
            <TableBody>{batch.preview.map((r) => <TableRow key={r._row}><TableCell>{r._row}</TableCell>{cols.map((c) => <TableCell key={c}>{r[c] ?? ''}</TableCell>)}</TableRow>)}</TableBody>
          </Table>
        </TableContainer>
        {balances && open && batch.errorRows === 0 && (
          <Alert severity={canApprove || canFinal ? 'info' : 'warning'} sx={{ mt: 2 }}>
            {bursarStep ? (own ? 'A Bursar other than you approves this file; the Internal Auditor then gives the final approval.'
              : canApprove ? (payments ? 'Check each payment (amount, day, method and reference) against the bank or mobile money statement or the receipt book, then approve. The Internal Auditor gives the final approval before anything is applied.' : 'Check the balances, payment references and methods against the old system, then approve. The Internal Auditor gives the final approval before anything is applied.')
                : 'Waiting for the Bursar\'s approval; the Internal Auditor then gives the final approval.')
              : canFinal ? (payments ? 'Approved by the Bursar. Your final approval records the payments against what each student owes, oldest invoice first; anything more is held as credit.' : 'Approved by the Bursar. Your final approval applies the balances: invoices are raised and credits recorded.')
                : 'Approved by the Bursar; waiting for the Internal Auditor\'s final approval (not the person who uploaded or approved it).'}
          </Alert>
        )}
        {open && batch.errorRows === 0 && (balances ? (canApprove && !own) || (canFinal && !own) : !own) && (
          <TextField fullWidth sx={{ mt: 2 }} label={balances ? 'Note (optional; the reason when rejecting)' : 'Sign-off note (optional)'} value={note} onChange={(e) => setNote(e.target.value)}
            placeholder={payments ? 'e.g. Agreed with the NMB statement for October-November' : balances ? 'e.g. Agreed with the 2025/2026 ledger' : 'e.g. Checked against the 2025 class register'} />
        )}
        {!balances && batch.status === 'VALIDATED' && batch.errorRows === 0 && own && (
          <Alert severity="warning" sx={{ mt: 2 }}>{`Someone other than you must sign this file off: a ${signers(batch.kind)}, signed in with their own account.`}</Alert>
        )}
        {(running || watching || progress.data?.state === 'DONE' || progress.data?.state === 'FAILED') && progress.data && progress.data.state !== 'NONE' && (
          <SignOffProgress p={progress.data} />
        )}
        {recheck.isSuccess && (
          <Alert severity={batch.errorRows ? 'warning' : 'success'} sx={{ mt: 2 }}>
            {batch.errorRows ? `Checked again: ${batch.errorRows} row(s) still have problems.` : 'Checked again: no problems now. The file can be signed off.'}
          </Alert>
        )}
        <ErrorAlert error={apply.error ?? discard.error ?? approve.error ?? recheck.error} />
      </DialogContent>
      <DialogActions>
        {open && (!balances || roles.some((r) => ['BURSAR', 'AUDITOR', 'ACCOUNTANT', 'INSTITUTION_ADMIN'].includes(r))) && (batch.status === 'VALIDATED' || canFinal) && (
          <Button color="inherit" onClick={() => discard.mutate()} disabled={discard.isPending || running || watching}>{auditStep ? 'Reject' : 'Discard'}</Button>
        )}
        {batch.status === 'VALIDATED' && batch.errorRows > 0 && !balances && (
          <Button color="inherit" onClick={() => recheck.mutate()} disabled={recheck.isPending}>{recheck.isPending ? 'Checking…' : 'Check again'}</Button>
        )}
        <Box sx={{ flex: 1 }} />
        <Button onClick={onClose}>Close</Button>
        {canApprove && !own && (
          <Button variant="contained" onClick={() => approve.mutate()} disabled={approve.isPending}>Approve (Bursar)</Button>
        )}
        {(balances ? canFinal && !own : batch.status === 'VALIDATED' && batch.errorRows === 0 && !own) && progress.data?.state !== 'DONE' && (
          <Button variant="contained" onClick={() => apply.mutate()} disabled={apply.isPending || running || watching}>
            {running || watching ? 'Signing off…' : progress.data?.state === 'FAILED' ? 'Sign off again' : balances ? 'Final approval and apply' : 'Sign off and apply'}
          </Button>
        )}
      </DialogActions>
    </Dialog>
  );
}

/**
 * What to fix (b129), for the person who uploaded the file: every row with where its applicant stands after the eligibility check and,
 * in words, what to correct; the cells concerned are coloured.
 */
function ToFix({ batch }: { batch: Batch }) {
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const get = () => {
    setBusy(true); setError(null);
    download(`/api/imports/batches/${batch.id}/to-fix.xlsx`, 'staff', `what-to-fix-${batch.batchNo}.xlsx`).catch(setError).finally(() => setBusy(false));
  };
  return (
    <Box sx={{ mb: 1.5 }}>
      <Alert severity={batch.standing?.notEligible ? 'warning' : 'info'}
        action={<Button color="inherit" size="small" startIcon={<DownloadIcon />} disabled={busy} onClick={get}>What to fix (Excel)</Button>}>
        {batch.standing && (
          <Typography variant="body2" fontWeight={600} sx={{ mb: 0.5 }}>
            {batch.standing.pending
              ? `Eligibility check running: ${batch.standing.pending} still to check. You will be told by email or SMS when it finishes.`
              : batch.standing.notChecked
                ? `Eligibility check finished: ${batch.standing.eligible} eligible, ${batch.standing.notEligible} to fix, ${batch.standing.notChecked} not checked.`
                : `Eligibility check finished: ${batch.standing.eligible} eligible, ${batch.standing.notEligible} to fix.`}
          </Typography>
        )}
        The file again, each row with where its applicant stands after the eligibility check and what to correct; the cells concerned are coloured.
      </Alert>
      <ErrorAlert error={error} />
    </Box>
  );
}

interface Progress { state: 'NONE' | 'RUNNING' | 'DONE' | 'FAILED'; percent: number; stage: string; done: number; total: number; detail?: string; message?: string }

/** Where signing the file off has got to (b126): the percentage, the stage, the row being worked on; the reason when it stopped. */
function SignOffProgress({ p }: { p: Progress }) {
  // b225: the shared progress bar
  const done = p.state === 'DONE';
  return <PercentBar percent={p.percent} title={done ? 'Applied' : p.stage} detail={p.detail} done={p.done} total={p.total} finished={done}
    failed={p.state === 'FAILED' ? (p.message ?? 'Not applied.') : null}
    note="All or nothing: if any row fails, nothing is applied. You can close this window; signing off carries on." />;
}

const SUMMARY_LABELS: Record<string, string> = {
  window: 'Admission window', selectedBy: 'Selected by', applications: 'Applications', newApplicants: 'New applicants',
  teacherQualifications: 'Teacher qualifications', earlierAwardsToCheck: 'Earlier awards to check', eligibilityCheck: 'Eligibility check',
  notFoundAtNecta: 'Not found at NECTA', students: 'Students', accounts: 'Accounts', results: 'Results', balances: 'Balances', payments: 'Payments',
  amountPaid: 'Amount paid', amountInCredit: 'Held as credit',
};
const label = (k: string) => {
  if (SUMMARY_LABELS[k]) return SUMMARY_LABELS[k];
  const words = k.replace(/([A-Z])/g, ' $1').toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
};

/**
 * What signing off did (b129): the figures as tiles, the words as a line, and each list (numbers NECTA did not have, say) as a table
 * to open, with a CSV of it.
 */
function Summary({ summary, batchNo }: { summary: Record<string, unknown>; batchNo: string }) {
  const [openList, setOpenList] = useState<string | null>(null);
  const entries = Object.entries(summary);
  const numbers = entries.filter(([, v]) => typeof v === 'number');
  const words = entries.filter(([, v]) => typeof v === 'string');
  const lists = entries.filter(([, v]) => Array.isArray(v)) as [string, unknown[]][];
  const csv = (k: string, items: unknown[]) => {
    const blob = new Blob([`${label(k)}\n${items.map((x) => `"${String(x).replace(/"/g, '""')}"`).join('\n')}\n`], { type: 'text/csv' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = `${batchNo}-${k}.csv`;
    a.click();
    URL.revokeObjectURL(a.href);
  };
  return (
    <Box sx={{ mb: 1.5, p: 2, borderRadius: 2, border: 1, borderColor: 'success.light', bgcolor: 'action.hover' }}>
      <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: words.length ? 1.5 : 0 }}>
        {numbers.map(([k, v]) => (
          <Box key={k} sx={{ px: 1.5, py: 1, borderRadius: 1.5, bgcolor: 'background.paper', minWidth: 120 }}>
            <Typography variant="h6" sx={{ lineHeight: 1.2, fontVariantNumeric: 'tabular-nums' }}>{String(v)}</Typography>
            <Typography variant="caption" color="text.secondary">{label(k)}</Typography>
          </Box>
        ))}
        {lists.map(([k, v]) => (
          <Box key={k} sx={{ px: 1.5, py: 1, borderRadius: 1.5, bgcolor: 'background.paper', minWidth: 120, border: v.length ? 1 : 0, borderColor: 'warning.light' }}>
            <Typography variant="h6" sx={{ lineHeight: 1.2, fontVariantNumeric: 'tabular-nums', color: v.length ? 'warning.dark' : undefined }}>{v.length}</Typography>
            <Typography variant="caption" color="text.secondary">{label(k)}</Typography>
          </Box>
        ))}
      </Stack>
      {!!words.length && (
        <Typography variant="body2" color="text.secondary">{words.map(([k, v]) => `${label(k)}: ${String(v)}`).join(' · ')}</Typography>
      )}
      {lists.filter(([, v]) => v.length).map(([k, v]) => (
        <Box key={k} sx={{ mt: 1.5 }}>
          <Stack direction="row" spacing={1} alignItems="center">
            <Button size="small" onClick={() => setOpenList(openList === k ? null : k)}>{openList === k ? `Hide ${label(k).toLowerCase()}` : `Show ${label(k).toLowerCase()} (${v.length})`}</Button>
            <Button size="small" startIcon={<DownloadIcon />} onClick={() => csv(k, v)}>CSV</Button>
          </Stack>
          {openList === k && (
            <TableContainer sx={{ maxHeight: 240, mt: 0.5, bgcolor: 'background.paper', borderRadius: 1 }}>
              <Table size="small" stickyHeader>
                <TableHead><TableRow><TableCell>{label(k)}</TableCell></TableRow></TableHead>
                <TableBody>{v.map((x, i) => <TableRow key={i}><TableCell>{String(x)}</TableCell></TableRow>)}</TableBody>
              </Table>
            </TableContainer>
          )}
          {k === 'notFoundAtNecta' && (
            <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 0.5 }}>
              NECTA has nothing under these numbers and years as given. Correct them under Admissions › Selected by other bodies (What to fix lists them), then check again.
            </Typography>
          )}
        </Box>
      ))}
    </Box>
  );
}

/** b161: the roles that sign a file of this kind off (no names), e.g. "Registrar or Institution Administrator". */
function signers(kind: Kind): string {
  const roles = (KINDS.find((x) => x.kind === kind)?.roles ?? ['INSTITUTION_ADMIN'])
    .slice().sort((a, b) => (a === 'INSTITUTION_ADMIN' ? 1 : b === 'INSTITUTION_ADMIN' ? -1 : 0)).map((r) => ROLE_LABEL[r] ?? r);
  return roles.length > 1 ? `${roles.slice(0, -1).join(', ')} or ${roles[roles.length - 1]}` : roles[0];
}
