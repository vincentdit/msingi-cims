import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack,
  Switch, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { api, fetchPrivateFile, formatDate, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';

// b447: parents' requests for a place at a school: whether the school takes them, the list, and offering, deciding and enrolling
const staff = { realm: 'staff' as const };

type Status = 'SUBMITTED' | 'OFFERED' | 'WAITLISTED' | 'DECLINED' | 'WITHDRAWN' | 'ENROLLED';
const STATUS: Record<Status, { label: string; colour: 'default' | 'info' | 'success' | 'warning' | 'error' }> = {
  SUBMITTED: { label: 'New', colour: 'info' }, OFFERED: { label: 'Place offered', colour: 'success' }, WAITLISTED: { label: 'Waiting list', colour: 'warning' },
  DECLINED: { label: 'No place', colour: 'error' }, WITHDRAWN: { label: 'Withdrawn', colour: 'default' }, ENROLLED: { label: 'Enrolled', colour: 'success' },
};
const DOC_LABEL: Record<string, string> = {
  BIRTH_CERTIFICATE: 'Birth certificate', TRANSFER_LETTER: 'Transfer letter', SCHOOL_REPORT: 'Latest school report', PHOTO: 'Photo', OTHER: 'Other',
};

interface Settings { open: boolean; academicYearId?: number; academicYear?: string; closesOn?: string; note?: string; updatedByName?: string; updatedAt?: string }
interface Row {
  id: number; referenceNo: string; childName: string; sex: string; dateOfBirth: string; classId: number; className: string; previousSchool?: string;
  parentName: string; parentPhone: string; status: Status; assessmentAt?: string; documents: number; studentId?: number; registrationNo?: string; createdAt: string;
}
interface Detail {
  id: number; referenceNo: string; firstName: string; middleName?: string; surname: string; sex: string; dateOfBirth: string; classId: number;
  className: string; academicYear?: string; previousSchool?: string; previousCentreNo?: string; previousClass?: string; needs?: string;
  parentName: string; parentRelation: string; parentPhone: string; parentEmail?: string; parentOccupation?: string; region?: string;
  district?: string; ward?: string; street?: string; otherContactName?: string; otherContactPhone?: string; message?: string; status: Status;
  assessmentAt?: string; decisionNote?: string; decidedByName?: string; decidedAt?: string; studentId?: number; registrationNo?: string;
  createdAt: string; documents: { id: number; kind: string; fileName: string; contentType: string; sizeBytes: number }[];
}
interface Year { id: number; code: string }

export default function EnrolmentRequestsPage() {
  const [status, setStatus] = useState<string>('SUBMITTED');
  const [q, setQ] = useState('');
  const [open, setOpen] = useState<number | null>(null);
  const list = useQuery({ queryKey: ['enrolment-requests', status, q],
    queryFn: () => api<Row[]>(`/api/enrolment-requests?${new URLSearchParams({ ...(status ? { status } : {}), ...(q.trim() ? { q: q.trim() } : {}) })}`, staff) });
  return (
    <Box>
      <PageTitle title="Requests for places" subtitle="Parents ask for a place for a child on the school's website. Offer a place (with an assessment date if you hold one), put the child on the waiting list or say there is no place: the parent is told by SMS. Enrol an offered child as a pupil of the class." />
      <SettingsCard />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ my: 2 }}>
        <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">All</MenuItem>
          {Object.entries(STATUS).map(([k, v]) => <MenuItem key={k} value={k}>{v.label}</MenuItem>)}
        </TextField>
        <TextField size="small" label="Search" placeholder="Child, parent, phone or reference" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 300 }} />
      </Stack>
      <ErrorAlert error={list.error} onRetry={() => list.refetch()} />
      {list.isLoading ? <Loading /> : (
        <Card><Table size="small">
          <TableHead><TableRow>
            <TableCell>S/N</TableCell><TableCell>Reference</TableCell><TableCell>Child</TableCell><TableCell>Class</TableCell>
            <TableCell>Parent</TableCell><TableCell>Documents</TableCell><TableCell>Received</TableCell><TableCell>Status</TableCell>
          </TableRow></TableHead>
          <TableBody>
            {(list.data ?? []).length === 0 && <TableRow><TableCell colSpan={8} sx={{ py: 3, color: 'text.secondary' }}>No requests here.</TableCell></TableRow>}
            {(list.data ?? []).map((r, i) => (
              <TableRow key={r.id} hover sx={{ cursor: 'pointer' }} onClick={() => setOpen(r.id)}>
                <TableCell>{i + 1}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{r.referenceNo}</TableCell>
                <TableCell>
                  <Typography fontWeight={600}>{r.childName}</Typography>
                  <Typography variant="caption" color="text.secondary">{r.sex === 'F' ? 'Girl' : 'Boy'} · born {formatDate(r.dateOfBirth)}{r.previousSchool ? ` · from ${r.previousSchool}` : ''}</Typography>
                </TableCell>
                <TableCell>{r.className}</TableCell>
                <TableCell>{r.parentName}<Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{r.parentPhone}</Typography></TableCell>
                <TableCell>{r.documents}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(r.createdAt)}</TableCell>
                <TableCell>
                  <Chip size="small" color={STATUS[r.status].colour} label={STATUS[r.status].label} />
                  {r.registrationNo && <Typography variant="caption" sx={{ display: 'block', fontFamily: 'monospace' }}>{r.registrationNo}</Typography>}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table></Card>
      )}
      {open !== null && <RequestDialog id={open} onClose={() => setOpen(null)} />}
    </Box>
  );
}

function SettingsCard() {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['enrolment-requests', 'settings'], queryFn: () => api<Settings>('/api/enrolment-requests/settings', staff) });
  const years = useQuery({ queryKey: ['staff', 'academic-years'], queryFn: () => api<Year[]>('/api/academic/years', staff) });
  const [f, setF] = useState<{ open: boolean; academicYearId: string; closesOn: string; note: string } | null>(null);
  const v = f ?? { open: !!q.data?.open, academicYearId: q.data?.academicYearId ? String(q.data.academicYearId) : '', closesOn: q.data?.closesOn ?? '', note: q.data?.note ?? '' };
  const m = useMutation({
    mutationFn: () => api<Settings>('/api/enrolment-requests/settings', { ...staff, method: 'PUT',
      body: { open: v.open, academicYearId: v.academicYearId ? Number(v.academicYearId) : null, closesOn: v.closesOn || null, note: v.note || null } }),
    onSuccess: () => { setF(null); qc.invalidateQueries({ queryKey: ['enrolment-requests', 'settings'] }); },
  });
  if (q.isLoading) return <Loading />;
  const set = (k: keyof typeof v, val: string | boolean) => setF({ ...v, [k]: val });
  return (
    <Card><CardContent>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
        <Typography variant="subtitle1" fontWeight={700}>Taking requests on the website</Typography>
        <Chip size="small" color={q.data?.open ? 'success' : 'default'} label={q.data?.open ? `Open${q.data.closesOn ? ` until ${formatDate(q.data.closesOn)}` : ''}` : 'Closed'} />
      </Stack>
      <Grid container spacing={2} alignItems="center">
        <Grid size={{ xs: 12, sm: 3 }}>
          <FormControlLabel control={<Switch checked={v.open} onChange={(e) => set('open', e.target.checked)} />} label="Take requests" />
        </Grid>
        <Grid size={{ xs: 12, sm: 3 }}>
          <TextField select fullWidth size="small" label="For the school year" value={v.academicYearId} onChange={(e) => set('academicYearId', e.target.value)}>
            <MenuItem value="">Not chosen</MenuItem>
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}</MenuItem>)}
          </TextField>
        </Grid>
        <Grid size={{ xs: 12, sm: 3 }}>
          <TextField fullWidth size="small" type="date" label="Last day (optional)" value={v.closesOn} onChange={(e) => set('closesOn', e.target.value)}
            slotProps={{ inputLabel: { shrink: true } }} />
        </Grid>
        <Grid size={{ xs: 12, sm: 3 }}>
          <Button variant="contained" disabled={!f || m.isPending} onClick={() => m.mutate()}>Save</Button>
        </Grid>
        <Grid size={12}>
          <TextField fullWidth size="small" multiline minRows={2} label="What parents read on the website (optional)" value={v.note} onChange={(e) => set('note', e.target.value)}
            placeholder="e.g. Assessments are on Saturdays at 9:00. Bring the child's birth certificate." slotProps={{ htmlInput: { maxLength: 1000 } }} />
        </Grid>
      </Grid>
      <ErrorAlert error={m.error} />
      {q.data?.updatedByName && <Typography variant="caption" color="text.secondary">Last changed by {q.data.updatedByName}, {formatDateTime(q.data.updatedAt)}</Typography>}
    </CardContent></Card>
  );
}

function RequestDialog({ id, onClose }: { id: number; onClose: () => void }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['enrolment-requests', 'one', id], queryFn: () => api<Detail>(`/api/enrolment-requests/${id}`, staff) });
  const [action, setAction] = useState<'' | 'OFFER' | 'WAITLIST' | 'DECLINE' | 'WITHDRAW'>('');
  const [assessment, setAssessment] = useState('');
  const [note, setNote] = useState('');
  const [sms, setSms] = useState(true);
  const [docError, setDocError] = useState<unknown>(null);
  const done = () => { qc.invalidateQueries({ queryKey: ['enrolment-requests'] }); setAction(''); setNote(''); setAssessment(''); };
  const decide = useMutation({
    mutationFn: () => api<Detail>(`/api/enrolment-requests/${id}/decision`, { ...staff, method: 'POST',
      body: { action, note: note || null, sms, assessmentAt: action === 'OFFER' && assessment ? new Date(assessment).toISOString() : null } }),
    onSuccess: done,
  });
  const enrol = useMutation({ mutationFn: () => api<Detail>(`/api/enrolment-requests/${id}/enrol`, { ...staff, method: 'POST', body: {} }), onSuccess: done });
  const d = q.data;
  const field = (label: string, value?: string | null) => value ? (
    <Grid size={{ xs: 12, sm: 6 }}><Typography variant="caption" color="text.secondary">{label}</Typography><Typography>{value}</Typography></Grid>) : null;
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{d ? `${d.firstName} ${d.middleName ?? ''} ${d.surname}`.replace(/\s+/g, ' ') : 'Request'}</DialogTitle>
      <DialogContent>
        {q.isLoading && <Loading />}
        <ErrorAlert error={q.error} />
        {d && <>
          <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 2 }}>
            <Chip size="small" color={STATUS[d.status].colour} label={STATUS[d.status].label} />
            <Typography variant="body2" color="text.secondary" sx={{ fontFamily: 'monospace' }}>{d.referenceNo}</Typography>
            <Typography variant="body2" color="text.secondary">received {formatDateTime(d.createdAt)}</Typography>
          </Stack>
          <Typography variant="subtitle2" gutterBottom>The child</Typography>
          <Grid container spacing={1.5} sx={{ mb: 2 }}>
            {field('Class', `${d.className}${d.academicYear ? ` · ${d.academicYear}` : ''}`)}
            {field('Born', `${formatDate(d.dateOfBirth)} · ${d.sex === 'F' ? 'girl' : 'boy'}`)}
            {field('Previous school', [d.previousSchool, d.previousCentreNo, d.previousClass].filter(Boolean).join(' · '))}
            {field('Special needs or health', d.needs)}
          </Grid>
          <Typography variant="subtitle2" gutterBottom>The parent or guardian</Typography>
          <Grid container spacing={1.5} sx={{ mb: 2 }}>
            {field('Name', `${d.parentName} (${d.parentRelation})`)}
            {field('Phone', d.parentPhone)}
            {field('Email', d.parentEmail)}
            {field('Occupation', d.parentOccupation)}
            {field('Lives at', [d.street, d.ward, d.district, d.region].filter(Boolean).join(', '))}
            {field('Other contact', d.otherContactName || d.otherContactPhone ? `${d.otherContactName ?? ''} ${d.otherContactPhone ?? ''}`.trim() : null)}
            {field('Message', d.message)}
          </Grid>
          <Typography variant="subtitle2" gutterBottom>Documents</Typography>
          {d.documents.length === 0 ? <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>None sent: ask for them at the assessment or on reporting.</Typography> : (
            <Stack direction="row" spacing={1} sx={{ mb: 2, flexWrap: 'wrap' }}>
              {d.documents.map((doc) => (
                <Button key={doc.id} size="small" variant="outlined" onClick={() => { setDocError(null);
                  fetchPrivateFile(`/api/enrolment-requests/${id}/documents/${doc.id}`, 'staff').then((f) => window.open(f.url, '_blank')).catch(setDocError); }}>
                  {DOC_LABEL[doc.kind] ?? doc.kind}
                </Button>
              ))}
            </Stack>
          )}
          <ErrorAlert error={docError} />
          {(d.decidedByName || d.assessmentAt) && (
            <Alert severity={d.status === 'DECLINED' ? 'warning' : 'info'} sx={{ mb: 2 }}>
              {d.assessmentAt && <>Assessment: {formatDateTime(d.assessmentAt)}. </>}
              {d.decisionNote && <>{d.decisionNote}. </>}
              {d.decidedByName && <>By {d.decidedByName}, {formatDateTime(d.decidedAt)}.</>}
              {d.registrationNo && <> Pupil number <b>{d.registrationNo}</b>.</>}
            </Alert>
          )}
          {d.status !== 'ENROLLED' && (
            <Card variant="outlined"><CardContent>
              <Grid container spacing={1.5} alignItems="center">
                <Grid size={{ xs: 12, sm: 4 }}>
                  <TextField select fullWidth size="small" label="Decision" value={action} onChange={(e) => setAction(e.target.value as typeof action)}>
                    <MenuItem value="OFFER">Offer a place</MenuItem>
                    <MenuItem value="WAITLIST">Put on the waiting list</MenuItem>
                    <MenuItem value="DECLINE">No place</MenuItem>
                    <MenuItem value="WITHDRAW">Withdrawn by the parent</MenuItem>
                  </TextField>
                </Grid>
                {action === 'OFFER' && <Grid size={{ xs: 12, sm: 4 }}>
                  <TextField fullWidth size="small" type="datetime-local" label="Assessment (optional)" value={assessment} onChange={(e) => setAssessment(e.target.value)}
                    slotProps={{ inputLabel: { shrink: true } }} />
                </Grid>}
                <Grid size={{ xs: 12, sm: action === 'OFFER' ? 4 : 8 }}>
                  <TextField fullWidth size="small" label={action === 'DECLINE' ? 'Why (the parent reads it)' : 'Note to the parent (optional)'} value={note}
                    onChange={(e) => setNote(e.target.value)} slotProps={{ htmlInput: { maxLength: 300 } }} />
                </Grid>
                <Grid size={12}>
                  <FormControlLabel control={<Switch checked={sms} onChange={(e) => setSms(e.target.checked)} />} label="Tell the parent by SMS" />
                </Grid>
              </Grid>
              <ErrorAlert error={decide.error} />
            </CardContent></Card>
          )}
          <ErrorAlert error={enrol.error} />
        </>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {d?.status === 'OFFERED' && <Button color="success" variant="outlined" disabled={enrol.isPending} onClick={() => enrol.mutate()}>Enrol as a pupil</Button>}
        {d && d.status !== 'ENROLLED' && <Button variant="contained" disabled={!action || decide.isPending} onClick={() => decide.mutate()}>Save the decision</Button>}
      </DialogActions>
    </Dialog>
  );
}
