import AddIcon from '@mui/icons-material/Add';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import DownloadIcon from '@mui/icons-material/Download';
import EditIcon from '@mui/icons-material/EditOutlined';
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel,
  IconButton, MenuItem, Stack, Step, StepLabel, Stepper, Switch, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField,
  Tooltip, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime } from '../../api/client';
import {
  DECISIONS, type AcademicYear, type ClassificationBand, type Decision, type GradeBand, type Regulation, type ResultSheet, type SheetRow,
  type SheetSummary, type ResitSession, type NactvetResultSubmission, type ExamSettings,
} from '../../api/types';
import { Clamp, ErrorAlert, Loading, PageTitle } from '../../components/common';
import { useRoles, useSemesterChoice } from './MarksPages';
import { StaffLink } from '../../components/StaffLink';
import NactvetGpaDialog from './NactvetGpaDialog';
import { pcode } from '../../components/programmeCodes';
import { RemarkField } from '../../components/RemarkField';
import { regulationName, suggestLevels } from './regulationSuggest';
import type { Programme } from '../../api/types';

interface NactvetPreview {
  programmeId: string; level: string; semester: string; academicYear: number; intake: string; attendance: string; candidatesChecked: boolean;
  uploads: { kind: string; label: string; students: number; marks: number }[]; leftOut: { registrationNo: string; reason: string }[]; alreadySent: boolean;
}

const staff = { realm: 'staff' as const };
export const DECISION_LABEL: Record<Decision, string> = {
  PASS: 'Pass', SUPPLEMENTARY: 'Supplementary', SPECIAL_EXAM: 'Special exam', INCOMPLETE: 'Incomplete', REPEAT: 'Repeat', DISCONTINUE: 'Discontinue',
  CARRY_OVER: 'Carry over',
};
export const DECISION_COLOUR = { PASS: 'success', SUPPLEMENTARY: 'warning', SPECIAL_EXAM: 'info', INCOMPLETE: 'default', REPEAT: 'error', DISCONTINUE: 'error', CARRY_OVER: 'warning' } as const;
const SHEET_STAGE = {
  NOT_COMPUTED: 'Not computed', COMPUTED: 'With Academic Committee', RECOMMENDED: 'With Governing Board', CONFIRMED: 'Confirmed: ready to publish', PUBLISHED: 'Published',
} as const;
const SHEET_COLOUR = { NOT_COMPUTED: 'default', COMPUTED: 'info', RECOMMENDED: 'warning', CONFIRMED: 'primary', PUBLISHED: 'success' } as const;
const num = (n?: number | null, d = 1) => (n == null ? '—' : Number(n).toFixed(d));

// ============================================================ class result sheets

export function ResultSheetsPage() {
  const navigate = useNavigate();
  const qc = useQueryClient();
  const can = useRoles();
  const { semesterId, semesters, picker } = useSemesterChoice();
  const list = useQuery({
    queryKey: ['staff', 'sheets', semesterId], enabled: !!semesterId,
    queryFn: () => api<SheetSummary[]>(`/api/exams/sheets?semesterId=${semesterId}`, staff),
  });
  const compute = useMutation({
    mutationFn: (x: SheetSummary) => api<ResultSheet>('/api/exams/sheets/compute', { ...staff, method: 'POST', body: { semesterId, programmeId: x.programmeId, yearOfStudy: x.yearOfStudy, round: x.round } }),
    onSuccess: (s) => { qc.invalidateQueries({ queryKey: ['staff', 'sheets'] }); navigate(`/staff/results/${s.id}`); },
  });
  const officer = can(['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER']);
  const [gpaOpen, setGpaOpen] = useState(false);
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Results" subtitle="Class result sheets: computed by the Examinations Officer, reviewed by the Academic Committee, confirmed by the Governing Board, then published."
        action={<Stack direction="row" spacing={1} alignItems="center">{can(['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER', 'REGISTRAR']) && <Button onClick={() => setGpaOpen(true)} sx={{ whiteSpace: 'nowrap' }}>Check GPAs with NACTVET</Button>}<Button component={StaffLink} to="/staff/results-trends" sx={{ whiteSpace: 'nowrap' }}>Across years</Button>{picker}</Stack>} />
      <NactvetGpaDialog open={gpaOpen} onClose={() => setGpaOpen(false)} />
      <ErrorAlert error={semesters.error ?? list.error ?? compute.error} />
      {semesterId && <ResitSessionCard semesterId={semesterId} canEdit={officer} />}
      {list.isLoading && <Loading />}
      <Stack spacing={1.5}>
        {list.data?.map((x) => (
          <Card key={`${x.programmeId}-${x.yearOfStudy}-${x.round}`} sx={{ ml: x.round === 'RESIT' ? { md: 4 } : 0 }}>
            <CardContent>
              <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }}>
                <Box sx={{ flexGrow: 1, minWidth: 0 }}>
                  <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
                    <Typography variant="h6" sx={{ fontSize: 17 }}>{pcode(x.programmeCode)} · Year {x.yearOfStudy}{x.round === 'RESIT' && ' · after resits'}</Typography>
                    <Chip size="small" color={SHEET_COLOUR[x.status]} label={SHEET_STAGE[x.status]} />
                  </Stack>
                  <Typography variant="body2" color="text.secondary">{x.programmeName} · {x.students} student{x.students === 1 ? '' : 's'}
                    {x.publishedAt && <> · published {formatDate(x.publishedAt)}</>}</Typography>
                  {x.modulesPending.length > 0 && (
                    <Typography variant="body2" color="warning.main" sx={{ mt: 0.5 }}>
                      {x.round === 'RESIT' ? 'Waiting for approval of resit marks: ' : 'Waiting for department approval: '}{x.modulesPending.join(', ')}</Typography>
                  )}
                  {Object.keys(x.decisions).length > 0 && (
                    <Stack direction="row" spacing={0.5} sx={{ mt: 1 }} useFlexGap flexWrap="wrap">
                      {Object.entries(x.decisions).map(([d, n]) => <Chip key={d} size="small" variant="outlined" color={DECISION_COLOUR[d as Decision]} label={`${DECISION_LABEL[d as Decision]} ${n}`} />)}
                    </Stack>
                  )}
                </Box>
                <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
                  {officer && (x.status === 'NOT_COMPUTED' || x.status === 'COMPUTED') && (
                    <Tooltip title={x.modulesPending.length ? 'Every module must be approved by its department first' : ''}>
                      <span><Button variant={x.status === 'NOT_COMPUTED' ? 'contained' : 'outlined'} disabled={x.modulesPending.length > 0 || compute.isPending}
                        onClick={() => compute.mutate(x)}>{x.status === 'NOT_COMPUTED' ? 'Compute results' : 'Recompute'}</Button></span>
                    </Tooltip>
                  )}
                  {x.id && <Button component={StaffLink} to={`/staff/results/${x.id}`}>Open</Button>}
                </Stack>
              </Stack>
            </CardContent>
          </Card>
        ))}
        {list.data && !list.data.length && <Alert severity="info">No classes with approved semester registrations in this semester.</Alert>}
      </Stack>
    </Container>
  );
}

export function ResultSheetPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'sheet', id], queryFn: () => api<ResultSheet>(`/api/exams/sheets/${id}`, staff) });
  const s = q.data;
  const [deciding, setDeciding] = useState<SheetRow | null>(null);
  const [noteFor, setNoteFor] = useState<'recommend' | 'return' | 'approve-stage' | null>(null);
  const done = (x: ResultSheet) => { qc.setQueryData(['staff', 'sheet', id], x); qc.invalidateQueries({ queryKey: ['staff', 'sheets'] }); };
  const act = useMutation({
    mutationFn: (what: 'confirm' | 'publish') => api<ResultSheet>(`/api/exams/sheets/${id}/${what}`, { ...staff, method: 'POST' }),
    onSuccess: done,
  });
  const recompute = useMutation({
    mutationFn: () => api<ResultSheet>('/api/exams/sheets/compute', { ...staff, method: 'POST', body: { semesterId: s!.semesterId, programmeId: s!.programmeId, yearOfStudy: s!.yearOfStudy } }),
    onSuccess: done,
  });
  if (q.isLoading) return <Loading />;
  if (!s) return <ErrorAlert error={q.error} onRetry={() => q.refetch()} />;
  const extra = (s.stages ?? []).map((x) => x.name);
  const passedStages = s.stageApprovals ?? [];
  const steps = ['Computed', ...extra, 'Academic Committee', 'Governing Board', 'Published'];
  const active = { COMPUTED: 1 + (s.status === 'COMPUTED' ? passedStages.length : extra.length), RECOMMENDED: 2 + extra.length, CONFIRMED: 3 + extra.length, PUBLISHED: 4 + extra.length }[s.status];
  const stamp = (i: number) => {
    if (i === 0) return s.computedAt ? `${s.computedByName}, ${formatDate(s.computedAt)}` : '';
    if (i <= extra.length) { const a = passedStages[i - 1]; return a ? `${a.byName}, ${formatDate(a.at)}` : ''; }
    const j = i - extra.length;
    return [null, s.recommendedAt && `${s.recommendedByName}, ${formatDate(s.recommendedAt)}`, s.confirmedAt && `${s.confirmedByName}, ${formatDate(s.confirmedAt)}`,
      s.publishedAt && `${s.publishedByName}, ${formatDate(s.publishedAt)}`][j] || '';
  };
  const exportUrl = `/api/reports/EXM-02/export?format=xlsx&semesterId=${s.semesterId}&programmeId=${s.programmeId}&yearOfStudy=${s.yearOfStudy}`;
  return (
    <Container maxWidth="xl" disableGutters>
      <Button component={StaffLink} to="/staff/results" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Results</Button>
      <PageTitle title={`${pcode(s.programmeCode)} year ${s.yearOfStudy} · ${s.semesterName} ${s.academicYear}${s.round === 'RESIT' ? ' · after resits' : ''}`}
        subtitle={<>{s.programmeName} · {s.rows.length} student{s.rows.length === 1 ? '' : 's'} · {s.regulation}</>}
        action={s.round === 'MAIN' &&
          <Stack direction="row" spacing={1}>
            <Button startIcon={<DownloadIcon />} onClick={() => download(exportUrl, 'staff', `${pcode(s.programmeCode)} Y${s.yearOfStudy} ${s.semesterName} results.xlsx`)}>Excel</Button>
            <Button startIcon={<DownloadIcon />} onClick={() => download(exportUrl.replace('format=xlsx', 'format=pdf'), 'staff', `${pcode(s.programmeCode)} Y${s.yearOfStudy} ${s.semesterName} results.pdf`)}>PDF</Button>
          </Stack>
        } />
      <Card sx={{ mb: 2 }}>
        <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
          <Stepper activeStep={active} alternativeLabel>
            {steps.map((x, i) => (
              <Step key={x}><StepLabel optional={<Typography variant="caption" color="text.secondary">
                {stamp(i)}
              </Typography>}>{x}</StepLabel></Step>
            ))}
          </Stepper>
        </CardContent>
      </Card>
      {s.status === 'COMPUTED' && s.returnedNote && <Alert severity="warning" sx={{ mb: 2 }}><strong>Returned by {s.returnedByName}{s.returnedAt && `, ${formatDateTime(s.returnedAt)}`}:</strong> {s.returnedNote}</Alert>}
      {s.status === 'COMPUTED' && s.waitingAtStage && <Alert severity="info" sx={{ mb: 2 }}>Waiting for: <strong>{s.waitingAtStage}</strong>, then the Academic Committee.</Alert>}
      {passedStages.filter((a) => a.note).map((a) => <Alert key={a.order} severity="info" sx={{ mb: 1 }}><strong>{a.name}:</strong> {a.note}</Alert>)}
      {s.committeeNote && <Alert severity="info" sx={{ mb: 2 }}><strong>Academic Committee:</strong> {s.committeeNote}</Alert>}
      {(s.status === 'CONFIRMED' || s.status === 'PUBLISHED') && <Alert severity="success" sx={{ mb: 2 }}>Confirmed by the Governing Board: these results are locked.</Alert>}
      <ErrorAlert error={act.error ?? recompute.error} />

      <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} justifyContent="space-between" alignItems={{ md: 'center' }} sx={{ mb: 1.5 }}>
        <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
          {Object.entries(s.decisions).map(([d, n]) => <Chip key={d} color={DECISION_COLOUR[d as Decision]} label={`${DECISION_LABEL[d as Decision]}: ${n}`} />)}
        </Stack>
        <Stack direction="row" spacing={1}>
          {s.can.compute && <Button onClick={() => recompute.mutate()} disabled={recompute.isPending}>Recompute</Button>}
          {s.can.returnSheet && <Button color="warning" onClick={() => setNoteFor('return')}>Return</Button>}
          {s.can.approveStage && <Button variant="contained" color="success" onClick={() => setNoteFor('approve-stage')}>Approve: {s.waitingAtStage}</Button>}
          {s.can.recommend && <Button variant="contained" onClick={() => setNoteFor('recommend')}>Recommend to the Board</Button>}
          {s.can.confirm && <Button variant="contained" color="success" disabled={act.isPending}
            onClick={() => { if (window.confirm('Confirm these results for the Governing Board? They will be locked.')) act.mutate('confirm'); }}>Confirm for the Board</Button>}
          {s.can.publish && <Button variant="contained" color="success" disabled={act.isPending}
            onClick={() => { if (window.confirm(`Publish to ${s.rows.length} students? They get an SMS and see their results in the portal.`)) act.mutate('publish'); }}>Publish to students</Button>}
        </Stack>
      </Stack>

      <TableContainer component={Card} sx={{ maxHeight: '64vh' }}>
        <Table size="small" stickyHeader>
          <TableHead><TableRow>
            <TableCell>Student</TableCell>
            {s.modules.map((m) => <TableCell key={m.code} align="center"><Tooltip title={`${m.title} (${m.credits} credits)`}><span>{m.code}</span></Tooltip></TableCell>)}
            <TableCell align="right">Credits</TableCell><TableCell align="right">GPA</TableCell><TableCell align="right">CGPA</TableCell>
            <TableCell>Decision</TableCell><TableCell>Classification</TableCell>
          </TableRow></TableHead>
          <TableBody>
            {s.rows.map((r) => (
              <TableRow key={r.studentId} hover>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>
                  <Typography variant="body2" sx={{ fontWeight: 600 }}>{r.registrationNo}</Typography>
                  <Typography variant="caption" color="text.secondary">{r.name}</Typography>
                </TableCell>
                {s.modules.map((m) => {
                  const c = r.cells[m.code];
                  const colour = !c ? 'text.disabled' : c.remark === 'FAIL' ? 'error.main' : c.remark === 'ABSENT' || c.remark === 'INCOMPLETE' ? 'warning.main' : 'text.primary';
                  return (
                    <TableCell key={m.code} align="center" sx={{ color: colour, fontWeight: 600 }}>
                      <Tooltip title={c ? `${c.total ?? '—'} · ${c.remark.toLowerCase()}` : 'Not registered'}>
                        <span>{!c ? '' : c.grade ?? (c.remark === 'ABSENT' ? 'ABS' : 'I')}{c?.attempt && <sup style={{ fontSize: 9, marginLeft: 1 }}>{c.attempt === 'SPECIAL' ? 'sp' : 's'}</sup>}</span>
                      </Tooltip>
                    </TableCell>
                  );
                })}
                <TableCell align="right">{r.creditsPassed}/{r.creditsRegistered}</TableCell>
                <TableCell align="right" sx={{ fontWeight: 700 }}>{num(r.gpa)}</TableCell>
                <TableCell align="right">{num(r.cgpa)}</TableCell>
                <TableCell>
                  <Stack direction="row" spacing={0.5} alignItems="center">
                    <Tooltip title={r.decisionReason ? `Committee: ${r.decisionReason} (proposed: ${DECISION_LABEL[r.proposedDecision]})` : ''}>
                      <Chip size="small" color={DECISION_COLOUR[r.decision]} variant={r.decision !== r.proposedDecision ? 'outlined' : 'filled'}
                        label={DECISION_LABEL[r.decision] + (r.decision !== r.proposedDecision ? ' *' : '')} />
                    </Tooltip>
                    {s.can.decide && <IconButton size="small" aria-label={`Change decision for ${r.registrationNo}`} onClick={() => setDeciding(r)}><EditIcon fontSize="small" /></IconButton>}
                  </Stack>
                </TableCell>
                <TableCell>{r.classification ?? '—'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
      <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
        Red: failed · ABS: absent from the examination · I: incomplete · * changed by the Academic Committee{s.round === 'RESIT' && ' · s: supplementary (capped) · sp: special examination'}. Classification is provisional, on the CGPA so far.
      </Typography>
      {(s.status === 'CONFIRMED' || s.status === 'PUBLISHED') && <NactvetCard sheet={s} onChange={done} />}
      {deciding && <DecisionDialog sheetId={s.id} row={deciding} onClose={() => setDeciding(null)} onDone={(x) => { done(x); setDeciding(null); }} />}
      {noteFor && <NoteDialog sheetId={s.id} what={noteFor} onClose={() => setNoteFor(null)} onDone={(x) => { done(x); setNoteFor(null); }} />}
    </Container>
  );
}

// ============================================================ supplementary and special examinations (FR-EXM-08, BP-10)

function ResitSessionCard({ semesterId, canEdit }: { semesterId: number; canEdit: boolean }) {
  const navigate = useNavigate();
  const q = useQuery({ queryKey: ['staff', 'resit-session', semesterId], queryFn: async () => (await api<ResitSession | undefined>(`/api/exams/resit-sessions?semesterId=${semesterId}`, staff)) ?? null });
  const [open, setOpen] = useState(false);
  const s = q.data;
  if (q.isLoading || (!s && !canEdit)) return null;
  return (
    <Card sx={{ mb: 2, borderLeft: 4, borderColor: s ? 'warning.main' : 'divider' }}>
      <CardContent>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} justifyContent="space-between" alignItems={{ md: 'center' }}>
          <Box>
            <Typography variant="h6" sx={{ fontSize: 17 }}>Supplementary and special examinations</Typography>
            {s ? (
              <Typography variant="body2" color="text.secondary">
                {s.eligibleStudents} student{s.eligibleStudents === 1 ? '' : 's'} eligible for {s.eligibleModules} module{s.eligibleModules === 1 ? '' : 's'} · {s.registered} registered ·
                fee {Number(s.supplementaryFee).toLocaleString()} (supplementary) / {Number(s.specialFee).toLocaleString()} (special) per module ·
                registration {s.registrationOpen ? `open until ${formatDate(s.registrationCloses)}` : `closed ${formatDate(s.registrationCloses)}`}
                {s.examPeriod && ` · ${s.examPeriod}`}
              </Typography>
            ) : <Typography variant="body2" color="text.secondary">Once a class's results are published, open registration for students with a supplementary or special-examination decision.</Typography>}
          </Box>
          {canEdit && <Button variant={s ? 'outlined' : 'contained'} onClick={() => setOpen(true)} sx={{ flexShrink: 0 }}>{s ? 'Edit' : 'Open resits'}</Button>}
        </Stack>
        {s && s.modules.length > 0 && (
          <Table size="small" sx={{ mt: 1.5 }}>
            <TableHead><TableRow><TableCell>Module</TableCell><TableCell align="right">Supplementary</TableCell><TableCell align="right">Special</TableCell>
              <TableCell align="right">Awaiting payment</TableCell><TableCell>Resit marks</TableCell></TableRow></TableHead>
            <TableBody>
              {s.modules.map((m) => (
                <TableRow key={m.offeringId} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/staff/marks/${m.offeringId}`)}>
                  <TableCell><strong>{m.code}</strong> {m.title}</TableCell><TableCell align="right">{m.supplementary}</TableCell>
                  <TableCell align="right">{m.special}</TableCell><TableCell align="right">{m.awaitingPayment}</TableCell>
                  <TableCell><Chip size="small" color={m.resitStatus === 'APPROVED' ? 'success' : m.resitStatus === 'SUBMITTED' ? 'info' : 'default'}
                    label={{ DRAFT: 'With lecturer', SUBMITTED: 'With Head of Department', APPROVED: 'Approved' }[m.resitStatus] ?? m.resitStatus} /></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
      {open && <ResitSessionDialog semesterId={semesterId} session={s} onClose={() => setOpen(false)} onDone={() => { setOpen(false); q.refetch(); }} />}
    </Card>
  );
}

function ResitSessionDialog({ semesterId, session, onClose, onDone }: { semesterId: number; session?: ResitSession | null; onClose: () => void; onDone: () => void }) {
  const [f, setF] = useState({ supplementaryFee: String(session?.supplementaryFee ?? 0), specialFee: String(session?.specialFee ?? 0),
    registrationCloses: session?.registrationCloses ?? '', examPeriod: session?.examPeriod ?? '' });
  const m = useMutation({
    mutationFn: () => api(`/api/exams/semesters/${semesterId}/resit-session`, { ...staff, method: 'PUT',
      body: { ...f, supplementaryFee: Number(f.supplementaryFee), specialFee: Number(f.specialFee), examPeriod: f.examPeriod || null } }),
    onSuccess: onDone,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{session ? 'Resit session' : 'Open supplementary and special examinations'}</DialogTitle>
      <DialogContent>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          <Grid size={6}><TextField fullWidth type="number" label="Fee per supplementary (TZS)" value={f.supplementaryFee} onChange={(e) => setF({ ...f, supplementaryFee: e.target.value })} /></Grid>
          <Grid size={6}><TextField fullWidth type="number" label="Fee per special exam (TZS)" value={f.specialFee} onChange={(e) => setF({ ...f, specialFee: e.target.value })} helperText="Often free" /></Grid>
          <Grid size={6}><TextField fullWidth type="date" label="Students register by" value={f.registrationCloses} onChange={(e) => setF({ ...f, registrationCloses: e.target.value })}
            slotProps={{ inputLabel: { shrink: true } }} /></Grid>
          <Grid size={6}><TextField fullWidth label="Examination period" placeholder="e.g. 10–14 July 2028" value={f.examPeriod} onChange={(e) => setF({ ...f, examPeriod: e.target.value })} /></Grid>
        </Grid>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>
          Students with a published Supplementary decision can register for their failed modules; with Special exam, for the modules they missed. An invoice is raised for any fee,
          and lecturers enter marks only for students who have paid. Supplementary grades are capped by the examination regulations.
        </Typography>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={!f.registrationCloses || m.isPending} onClick={() => m.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}

// ============================================================ NACTVET results submission (FR-EXM-11)

function NactvetCard({ sheet, onChange }: { sheet: ResultSheet; onChange: (s: ResultSheet) => void }) {
  const can = useRoles()(['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER']);
  const qc = useQueryClient();
  const [form, setForm] = useState<{ reference: string; note: string } | null>(null);
  const refresh = () => api<ResultSheet>(`/api/exams/sheets/${sheet.id}`, staff).then((x) => { onChange(x); qc.invalidateQueries({ queryKey: ['staff', 'sheets'] }); });
  const submit = useMutation({ mutationFn: () => api(`/api/exams/sheets/${sheet.id}/nactvet-submissions`, { ...staff, method: 'POST', body: form }), onSuccess: () => { setForm(null); refresh(); } });
  const respond = useMutation({
    mutationFn: (x: { id: number; status: 'ACCEPTED' | 'QUERIED'; note?: string }) => api(`/api/exams/nactvet-submissions/${x.id}`, { ...staff, method: 'PUT', body: { status: x.status, note: x.note } }),
    onSuccess: refresh,
  });
  const [sending, setSending] = useState<string | null>(null);
  // b131: what Send would do, before sending
  const preview = useQuery({
    queryKey: ['exams', 'nactvet-preview', sheet.id, sending], enabled: !!sending,
    queryFn: () => api<NactvetPreview>(`/api/exams/sheets/${sheet.id}/nactvet-api/preview?intake=${sending}`, staff),
  });
  const pv = preview.data;
  const nothing = !!pv && pv.uploads.every((u) => u.students === 0);
  const online = useMutation({
    mutationFn: (intake: string) => api(`/api/exams/sheets/${sheet.id}/nactvet-api?intake=${intake}`, { ...staff, method: 'POST' }),
    onSuccess: () => { setSending(null); refresh(); },
  });
  const check = useMutation({ mutationFn: (id: number) => api(`/api/exams/nactvet-submissions/${id}/refresh`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const [queries, setQueries] = useState<NactvetResultSubmission | null>(null);
  const label = (x: NactvetResultSubmission) => ({ SUBMITTED: 'Sent, awaiting NACTVET', ACCEPTED: 'Accepted by NACTVET', QUERIED: 'Queried by NACTVET' }[x.status]);
  return (
    <Card sx={{ mt: 2 }}>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} alignItems={{ sm: 'center' }}>
          <Box>
            <Typography variant="h6">NACTVET results submission</Typography>
            <Typography variant="body2" color="text.secondary">Send the marks to NACTVET's examinations service, or download the file, upload it on the NACTVET portal and record the submission and NACTVET's response here.</Typography>
          </Box>
          {can && (
            <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
              <Button startIcon={<DownloadIcon />} onClick={() => download(`/api/exams/sheets/${sheet.id}/nactvet-file`, 'staff', `NACTVET results ${pcode(sheet.programmeCode)} Y${sheet.yearOfStudy}.xlsx`)}>Results file</Button>
              <Button variant="outlined" onClick={() => setForm({ reference: '', note: '' })}>Record submission</Button>
              <Button variant="contained" onClick={() => { online.reset(); setSending('SEPT'); }}>Send to NACTVET</Button>
            </Stack>
          )}
        </Stack>
        <ErrorAlert error={submit.error ?? respond.error ?? (sending ? null : online.error) ?? check.error} />
        {sheet.nactvetSubmissions.length > 0 && (
          <Table size="small" sx={{ mt: 1.5 }}>
            <TableHead><TableRow><TableCell>Sent</TableCell><TableCell>Reference</TableCell><TableCell>Status</TableCell><TableCell>Note</TableCell>{can && <TableCell />}</TableRow></TableHead>
            <TableBody>
              {sheet.nactvetSubmissions.map((x) => (
                <TableRow key={x.id}>
                  <TableCell>{formatDateTime(x.submittedAt)}<br /><Typography variant="caption" color="text.secondary">{x.submittedByName} · {x.students} student{x.students === 1 ? '' : 's'}</Typography></TableCell>
                  <TableCell>{x.reference ?? '—'}<br /><Typography variant="caption" color="text.secondary">{x.channel === 'API' ? 'NACTVET results service' : 'File on the NACTVET portal'}</Typography></TableCell>
                  <TableCell><Chip size="small" color={x.status === 'ACCEPTED' ? 'success' : x.status === 'QUERIED' ? 'warning' : 'info'} label={label(x)} /></TableCell>
                  <TableCell>{x.note ?? ''}{x.queries.length > 0 && <Button size="small" onClick={() => setQueries(x)}>Show</Button>}</TableCell>
                  {can && <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{x.status === 'SUBMITTED' && x.channel === 'API' && (
                    <Button size="small" onClick={() => check.mutate(x.id)}>Check NACTVET's answer</Button>
                  )}{x.status === 'SUBMITTED' && x.channel !== 'API' && (
                    <>
                      <Button size="small" color="success" onClick={() => respond.mutate({ id: x.id, status: 'ACCEPTED' })}>Accepted</Button>
                      <Button size="small" color="warning" onClick={() => { const n = window.prompt("NACTVET's query"); if (n) respond.mutate({ id: x.id, status: 'QUERIED', note: n }); }}>Queried</Button>
                    </>
                  )}</TableCell>}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
      {form && (
        <Dialog open onClose={() => setForm(null)} fullWidth maxWidth="sm">
          <DialogTitle>Record the submission to NACTVET</DialogTitle>
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              <TextField label="NACTVET reference (if given)" value={form.reference} onChange={(e) => setForm({ ...form, reference: e.target.value })} />
              <RemarkField field="results.upload" label="Note" multiline minRows={2} value={form.note} onChange={(e) => setForm({ ...form, note: e.target.value })} placeholder="e.g. Uploaded on the NACTVET results portal" />
            </Stack>
          </DialogContent>
          <DialogActions><Button onClick={() => setForm(null)}>Cancel</Button><Button variant="contained" onClick={() => submit.mutate()} disabled={submit.isPending}>Save</Button></DialogActions>
        </Dialog>
      )}
      <Dialog open={!!sending} onClose={() => !online.isPending && setSending(null)} fullWidth maxWidth="sm">
        <DialogTitle>Send to NACTVET</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>
            {sheet.round === 'RESIT'
              ? 'Supplementary examinations go as supplementary (examination mark), special examinations as absent (coursework and examination) or incomplete (examination mark).'
              : 'Each student\'s coursework (CA) and examination (SE) mark per module goes as the semester results; repeated or carried-over modules as repeats. Students absent from a module wait for the special examination.'}
            {' '}Students NACTVET does not list as candidates of the class are not sent. NACTVET answers at once.
          </Typography>
          <TextField select fullWidth label="Intake" value={sending ?? 'SEPT'} onChange={(e) => setSending(e.target.value)}>
            <MenuItem value="SEPT">September</MenuItem>
            <MenuItem value="MARCH">March</MenuItem>
          </TextField>
          {preview.isLoading && <Typography variant="body2" color="text.secondary" sx={{ mt: 2 }}>Preparing what would be sent…</Typography>}
          {pv && (
            <Box sx={{ mt: 2 }}>
              <Typography variant="body2" color="text.secondary">
                {`NTA Level ${pv.level} · semester ${pv.semester} · ${pv.academicYear} · ${pv.intake === 'MARCH' ? 'March' : 'September'} intake · attendance ${pv.attendance}`}
              </Typography>
              <Table size="small" sx={{ mt: 1 }}>
                <TableHead><TableRow><TableCell>Upload</TableCell><TableCell align="right">Students</TableCell><TableCell align="right">Module marks</TableCell></TableRow></TableHead>
                <TableBody>
                  {pv.uploads.map((u) => (
                    <TableRow key={u.kind}><TableCell>{u.label}</TableCell><TableCell align="right">{u.students}</TableCell><TableCell align="right">{u.marks}</TableCell></TableRow>
                  ))}
                  {!pv.uploads.length && <TableRow><TableCell colSpan={3}>No marks on this sheet to send.</TableCell></TableRow>}
                </TableBody>
              </Table>
              {!pv.candidatesChecked && <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>NACTVET&apos;s list of candidates could not be read: it is checked again when sending.</Typography>}
              {pv.leftOut.length > 0 && (
                <Alert severity="warning" sx={{ mt: 1.5 }}>
                  <Typography variant="body2" fontWeight={600}>{`${pv.leftOut.length} would not be sent: correct them first, or send and correct later.`}</Typography>
                  <Box component="ul" sx={{ m: 0, pl: 2, maxHeight: 180, overflow: 'auto' }}>
                    {pv.leftOut.map((x, i) => <li key={i}><Typography variant="body2">{x.registrationNo}: {x.reason}</Typography></li>)}
                  </Box>
                </Alert>
              )}
              {pv.alreadySent && <Alert severity="info" sx={{ mt: 1.5 }}>These results are already with NACTVET.</Alert>}
            </Box>
          )}
          <Box sx={{ mt: 1.5 }}><ErrorAlert error={preview.error ?? online.error} /></Box>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setSending(null)} disabled={online.isPending}>Cancel</Button>
          <Button variant="contained" disabled={online.isPending || !pv || nothing || pv.alreadySent} onClick={() => sending && online.mutate(sending)}>{online.isPending ? 'Sending…' : 'Send'}</Button>
        </DialogActions>
      </Dialog>
      <Dialog open={!!queries} onClose={() => setQueries(null)} fullWidth maxWidth="sm">
        <DialogTitle>Not sent or refused</DialogTitle>
        <DialogContent><Table size="small"><TableBody>{queries?.queries.map((q) => (
          <TableRow key={`${q.registrationNo}-${q.reason}`}><TableCell>{q.registrationNo}</TableCell><TableCell><Clamp text={q.reason} /></TableCell></TableRow>
        ))}</TableBody></Table>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Correct these students (their NACTVET registration number, or the missing marks) and send the results again. Absent students go with the special examinations, on the resit sheet.</Typography>
        </DialogContent>
        <DialogActions><Button onClick={() => setQueries(null)}>Close</Button></DialogActions>
      </Dialog>
    </Card>
  );
}

function DecisionDialog({ sheetId, row, onClose, onDone }: { sheetId: number; row: SheetRow; onClose: () => void; onDone: (x: ResultSheet) => void }) {
  const [decision, setDecision] = useState<Decision>(row.decision);
  const [reason, setReason] = useState(row.decisionReason ?? '');
  const m = useMutation({
    mutationFn: () => api<ResultSheet>(`/api/exams/sheets/${sheetId}/students/${row.studentId}/decision`, { ...staff, method: 'PUT', body: { decision, reason } }),
    onSuccess: onDone,
  });
  const differs = decision !== row.proposedDecision;
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{row.name}<Typography variant="body2" color="text.secondary">{row.registrationNo} · GPA {num(row.gpa)} · {row.modulesFailed} failed</Typography></DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>Proposed by the regulations: <strong>{DECISION_LABEL[row.proposedDecision]}</strong></Typography>
        <TextField select fullWidth label="Committee decision" value={decision} onChange={(e) => setDecision(e.target.value as Decision)}>
          {DECISIONS.map((d) => <MenuItem key={d} value={d}>{DECISION_LABEL[d]}</MenuItem>)}
        </TextField>
        {differs && <RemarkField field="results.change" fullWidth multiline minRows={2} sx={{ mt: 2 }} label="Reason (recorded in the audit log)" value={reason} onChange={(e) => setReason(e.target.value)} />}
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={(differs && !reason.trim()) || m.isPending} onClick={() => m.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}

function NoteDialog({ sheetId, what, onClose, onDone }: { sheetId: number; what: 'recommend' | 'return' | 'approve-stage'; onClose: () => void; onDone: (x: ResultSheet) => void }) {
  const [note, setNote] = useState('');
  const m = useMutation({ mutationFn: () => api<ResultSheet>(`/api/exams/sheets/${sheetId}/${what}`, { ...staff, method: 'POST', body: { note } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{what === 'recommend' ? 'Recommend to the Governing Board' : what === 'approve-stage' ? 'Approve at this stage' : 'Return to the Examinations Officer'}</DialogTitle>
      <DialogContent>
        <TextField autoFocus fullWidth multiline minRows={2} sx={{ mt: 1 }} value={note} onChange={(e) => setNote(e.target.value)}
          label={what === 'recommend' ? 'Academic Committee minute or note (optional)' : what === 'approve-stage' ? 'Meeting or note (optional)' : 'What needs to change?'} />
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color={what === 'return' ? 'warning' : 'primary'} disabled={(what === 'return' && !note.trim()) || m.isPending} onClick={() => m.mutate()}>
          {what === 'recommend' ? 'Recommend' : what === 'approve-stage' ? 'Approve' : 'Return'}</Button></DialogActions>
    </Dialog>
  );
}

// ============================================================ examination regulations (FR-ACA-05)

type RegForm = Omit<Regulation, 'id' | 'effectiveYear' | 'caPassMark' | 'sePassMark' | 'createdByName' | 'inUse' | 'departmentName' | 'offeringsUsing'> & { id?: number };

export function RegulationsPage() {
  const qc = useQueryClient();
  const can = useRoles();
  const editor = can(['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC', 'EXAMINATIONS_OFFICER']);
  const list = useQuery({ queryKey: ['staff', 'regulations'], queryFn: () => api<Regulation[]>('/api/exams/regulations', staff) });
  const settings = useQuery({ queryKey: ['staff', 'exam-settings'], queryFn: () => api<ExamSettings>('/api/exams/settings', staff) });
  const saveSettings = useMutation({
    mutationFn: (v: Partial<ExamSettings>) => api('/api/exams/settings', { ...staff, method: 'PUT', body: v }),
    onSuccess: () => settings.refetch(),
  });
  const [form, setForm] = useState<RegForm | null>(null);
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], enabled: editor, queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const fromSet = (r: Regulation, asNew: boolean): RegForm => ({
    ...(asNew ? {} : { id: r.id }), name: r.name, awardFamily: r.awardFamily, levelFrom: r.levelFrom, levelTo: r.levelTo, effectiveYearId: r.effectiveYearId,
    caWeight: r.caWeight, seWeight: r.seWeight, caPassPercent: r.caPassPercent, sePassPercent: r.sePassPercent, gpaDecimals: r.gpaDecimals,
    gpaRounding: r.gpaRounding, suppMaxFailedPercent: r.suppMaxFailedPercent, suppMaxGrade: r.suppMaxGrade, discontinueGpaBelow: r.discontinueGpaBelow,
    notes: r.notes, gradeBands: r.gradeBands.map((b) => ({ ...b })), classifications: r.classifications.map((c) => ({ ...c })),
    departmentId: r.departmentId ?? null,
  });
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Examination regulations" subtitle="Grading scales, CA/SE weights and pass marks, GPA, classification and progression rules per award level, by the academic year they apply from."
        action={editor && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setForm({
          name: '', departmentId: null, ...suggestLevels(programmes.data ?? [], (list.data ?? []).filter((x) => !x.departmentId)), effectiveYearId: 0, caWeight: 40, seWeight: 60, caPassPercent: 50, sePassPercent: 50,
          gpaDecimals: 1, gpaRounding: 'ROUND', suppMaxFailedPercent: 50, suppMaxGrade: 'C', discontinueGpaBelow: 2, notes: '',
          gradeBands: [{ grade: 'A', minMark: 80, maxMark: 100, points: 4, remark: 'Excellent', passing: true }, { grade: 'B', minMark: 65, maxMark: 79, points: 3, remark: 'Good', passing: true },
            { grade: 'C', minMark: 50, maxMark: 64, points: 2, remark: 'Average', passing: true }, { grade: 'D', minMark: 40, maxMark: 49, points: 1, remark: 'Poor', passing: false },
            { grade: 'F', minMark: 0, maxMark: 39, points: 0, remark: 'Failure', passing: false }],
          classifications: [{ name: 'First Class', minGpa: 3.5, maxGpa: 4 }, { name: 'Second Class', minGpa: 3, maxGpa: 3.4 }, { name: 'Pass', minGpa: 2, maxGpa: 2.9 }],
        })} sx={{ whiteSpace: 'nowrap' }}>New regulations</Button>} />
      <ErrorAlert error={list.error ?? saveSettings.error} />
      {settings.data && (
        <Card sx={{ mb: 2 }}>
          <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
            <FormControlLabel disabled={!can(['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC'])}
              control={<Switch checked={settings.data.useDepartmentBoard} onChange={(e) => saveSettings.mutate({ useDepartmentBoard: e.target.checked })} />}
              label="Module results go to a Department Board after the Head of Department" />
          </CardContent>
        </Card>
      )}
      {settings.data && <EligibilitySettingsCard settings={settings.data} editable={can(['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC'])}
        saving={saveSettings.isPending} onSave={(v) => saveSettings.mutate(v)} />}
      {settings.data && <AppealSettingsCard settings={settings.data} editable={can(['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC'])}
        saving={saveSettings.isPending} onSave={(v) => saveSettings.mutate(v)} />}
      {settings.data && <NvaSettingsCard settings={settings.data} editable={can(['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC'])}
        saving={saveSettings.isPending} onSave={(v) => saveSettings.mutate(v)} />}
      {list.isLoading && <Loading />}
      <Grid container spacing={2}>
        {list.data?.map((r) => (
          <Grid key={r.id} size={{ xs: 12, md: 6 }}>
            <Card sx={{ height: '100%' }}>
              <CardContent>
                <Stack direction="row" spacing={1} alignItems="flex-start">
                  <Box sx={{ flexGrow: 1 }}>
                    <Typography variant="h6">{r.name}</Typography>
                    <Typography variant="body2" color="text.secondary">{r.awardFamily} level{r.levelFrom === r.levelTo ? ` ${r.levelFrom}` : `s ${r.levelFrom}–${r.levelTo}`} · from {r.effectiveYear}
                      {' · '}{r.departmentName ? <strong>{r.departmentName}</strong> : 'whole college'}</Typography>
                  </Box>
                  {r.inUse ? <Tooltip title="Marks or results have been recorded under these regulations"><Chip size="small" label="Marked: locked" /></Tooltip>
                    : r.offeringsUsing ? <Tooltip title="Modules follow these regulations but no marks are entered yet: they can still change, and the modules' assessment plans follow">
                      <Chip size="small" color="info" variant="outlined" label={`${r.offeringsUsing} module${r.offeringsUsing === 1 ? '' : 's'}, no marks yet`} /></Tooltip>
                      : <Chip size="small" color="warning" variant="outlined" label="Not used yet" />}
                </Stack>
                <Table size="small" sx={{ my: 1.5 }}>
                  <TableHead><TableRow><TableCell>Marks</TableCell><TableCell>Grade</TableCell><TableCell align="right">Points</TableCell><TableCell>Remark</TableCell></TableRow></TableHead>
                  <TableBody>
                    {r.gradeBands.map((b) => (
                      <TableRow key={b.grade}>
                        <TableCell>{b.minMark}–{b.maxMark}</TableCell><TableCell sx={{ fontWeight: 700 }}>{b.grade}</TableCell>
                        <TableCell align="right">{b.points}</TableCell><TableCell>{b.remark}{!b.passing && <Typography component="span" color="error.main" variant="body2"> · fail</Typography>}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
                <Typography variant="body2">CA {r.caWeight} / SE {r.seWeight}; pass marks CA {r.caPassMark}, SE {r.sePassMark}</Typography>
                <Typography variant="body2">GPA to {r.gpaDecimals} decimal{r.gpaDecimals === 1 ? '' : 's'} ({r.gpaRounding === 'ROUND' ? 'rounded' : 'truncated'})</Typography>
                <Typography variant="body2">Supplementary when fewer than {r.suppMaxFailedPercent}% of modules are failed{r.suppMaxGrade && `, capped at ${r.suppMaxGrade}`}; otherwise
                  {r.discontinueGpaBelow != null ? ` discontinue below GPA ${r.discontinueGpaBelow}, else repeat` : ' repeat'}</Typography>
                <Typography variant="body2" sx={{ mt: 0.5 }}>{r.classifications.map((c) => `${c.name} ${c.minGpa}–${c.maxGpa}`).join(' · ')}</Typography>
                {r.notes && <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>{r.notes}</Typography>}
                {editor && (
                  <Stack direction="row" spacing={1} sx={{ mt: 1.5 }}>
                    {!r.inUse && <Button size="small" startIcon={<EditIcon />} onClick={() => setForm(fromSet(r, false))}>Edit</Button>}
                    <Button size="small" onClick={() => setForm({ ...fromSet(r, true), name: `${r.name} (new version)`, effectiveYearId: 0 })}>New version from this</Button>
                  </Stack>
                )}
              </CardContent>
            </Card>
          </Grid>
        ))}
        {list.data && !list.data.length && <Grid size={12}><Alert severity="warning">No regulations yet: results cannot be computed until they are set up.</Alert></Grid>}
      </Grid>
      {form && <RegulationDialog form={form} onClose={() => setForm(null)} onSaved={() => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', 'regulations'] }); }} />}
    </Container>
  );
}

function RegulationDialog({ form: initial, onClose, onSaved }: { form: RegForm; onClose: () => void; onSaved: () => void }) {
  const [f, setF] = useState<RegForm>(initial);
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  // b198: a new set starts in the current academic year; its name follows the award, levels and year until someone types their own
  const [ownName, setOwnName] = useState(!!initial.name.trim());
  const yearCode = years.data?.find((y) => y.id === f.effectiveYearId)?.code;
  const departments = useQuery({ queryKey: ['staff', 'departments'], queryFn: () => api<{ id: number; code: string; name: string; active: boolean }[]>('/api/academic/departments', staff) });
  const dept = departments.data?.find((d) => d.id === f.departmentId);
  const suggested = regulationName(f.awardFamily, f.levelFrom, f.levelTo, yearCode, dept?.code || dept?.name);
  useEffect(() => {
    if (!f.id && !f.effectiveYearId && years.data?.length) {
      const y = years.data.find((x) => x.current) ?? years.data[0];
      setF((v) => ({ ...v, effectiveYearId: y.id }));
    }
  }, [years.data, f.id, f.effectiveYearId]);
  useEffect(() => { if (!ownName) setF((v) => (v.name === suggested ? v : { ...v, name: suggested })); }, [ownName, suggested]);
  const bandsOk = (() => {
    const seen = new Array(101).fill(0);
    f.gradeBands.forEach((b) => { for (let m = Math.max(0, b.minMark); m <= Math.min(100, b.maxMark); m++) seen[m]++; });
    return seen.every((n) => n === 1);
  })();
  const save = useMutation({
    mutationFn: () => api(f.id ? `/api/exams/regulations/${f.id}` : '/api/exams/regulations', {
      ...staff, method: f.id ? 'PUT' : 'POST', body: { ...f, suppMaxGrade: f.suppMaxGrade || null, discontinueGpaBelow: f.discontinueGpaBelow === ('' as unknown) ? null : f.discontinueGpaBelow },
    }),
    onSuccess: onSaved,
  });
  const n = (k: keyof RegForm, label: string, width = 140, helper?: string) => (
    <TextField size="small" type="number" label={label} value={(f[k] as number | undefined) ?? ''} sx={{ width }} helperText={helper}
      onChange={(e) => setF({ ...f, [k]: e.target.value === '' ? '' : Number(e.target.value) })} />
  );
  const band = (i: number, patch: Partial<GradeBand>) => setF({ ...f, gradeBands: f.gradeBands.map((b, j) => (j === i ? { ...b, ...patch } : b)) });
  const cls = (i: number, patch: Partial<ClassificationBand>) => setF({ ...f, classifications: f.classifications.map((c, j) => (j === i ? { ...c, ...patch } : c)) });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>{f.id ? 'Edit regulations' : 'New regulations'}</DialogTitle>
      <DialogContent dividers>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, sm: 6 }}><TextField fullWidth size="small" label="Name" value={f.name}
            onChange={(e) => { setOwnName(!!e.target.value.trim()); setF({ ...f, name: e.target.value }); }}
            helperText={ownName ? (f.name !== suggested ? <>Suggested: {suggested} · <Box component="span" sx={{ cursor: 'pointer', color: 'primary.main' }} onClick={() => setOwnName(false)}>use it</Box></> : undefined)
              : 'Filled in from the award, levels and year; type to change it'} /></Grid>
          <Grid size={{ xs: 4, sm: 2 }}><TextField select fullWidth size="small" label="Award" value={f.awardFamily} onChange={(e) => setF({ ...f, awardFamily: e.target.value as 'NTA' | 'NVA' })}>
            <MenuItem value="NTA">NTA</MenuItem><MenuItem value="NVA">NVA</MenuItem></TextField></Grid>
          <Grid size={{ xs: 4, sm: 2 }}><TextField fullWidth size="small" type="number" label="From level" value={f.levelFrom} onChange={(e) => setF({ ...f, levelFrom: Number(e.target.value) })} /></Grid>
          <Grid size={{ xs: 4, sm: 2 }}><TextField fullWidth size="small" type="number" label="To level" value={f.levelTo} onChange={(e) => setF({ ...f, levelTo: Number(e.target.value) })} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField select fullWidth size="small" label="Department" value={f.departmentId ?? ''}
            onChange={(e) => setF({ ...f, departmentId: e.target.value === '' ? null : Number(e.target.value) })}
            slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
            helperText="A department's own regulations apply to its programmes; the others follow the whole college's">
            <MenuItem value="">Whole college</MenuItem>
            {(departments.data ?? []).filter((d) => d.active || d.id === f.departmentId).map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}
          </TextField></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField select fullWidth size="small" label="Applies from" value={f.effectiveYearId || ''} onChange={(e) => setF({ ...f, effectiveYearId: Number(e.target.value) })}
            helperText="Results of this year and later use these rules, until a newer version applies">
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}</TextField></Grid>
          <Grid size={12}><Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
            {n('caWeight', 'CA weight', 110)}{n('seWeight', 'SE weight', 110)}{n('caPassPercent', 'CA pass % of weight', 160)}{n('sePassPercent', 'SE pass % of weight', 160)}
            {n('gpaDecimals', 'GPA decimals', 120)}
            <TextField fullWidth={false} select size="small" label="GPA" value={f.gpaRounding} sx={{ width: 130 }} onChange={(e) => setF({ ...f, gpaRounding: e.target.value as 'ROUND' | 'TRUNCATE' })}>
              <MenuItem value="ROUND">Rounded</MenuItem><MenuItem value="TRUNCATE">Truncated</MenuItem></TextField>
          </Stack></Grid>
          <Grid size={12}><Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
            {n('suppMaxFailedPercent', 'Supp. if failed % below', 180)}
            <TextField fullWidth={false} size="small" label="Supp. grade cap" value={f.suppMaxGrade ?? ''} sx={{ width: 140 }} onChange={(e) => setF({ ...f, suppMaxGrade: e.target.value.toUpperCase() })} />
            {n('discontinueGpaBelow', 'Discontinue below GPA', 180, 'Else repeat')}
          </Stack></Grid>
        </Grid>
        <Typography variant="subtitle2" sx={{ mt: 2.5 }}>Grading scale</Typography>
        <Typography variant="caption" color={bandsOk ? 'text.secondary' : 'error.main'} sx={{ display: 'block', mb: 1 }}>
          {bandsOk ? 'Whole marks 0 to 100, each in exactly one grade.' : 'Every whole mark from 0 to 100 must be in exactly one grade: check the From and To marks.'}
        </Typography>
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small" sx={{ minWidth: 640, '& td': { borderBottom: 0, px: 0.5, py: 0.5 }, '& th': { px: 0.5, py: 0.5, fontWeight: 600, color: 'text.secondary' } }}>
            <TableHead><TableRow>
              <TableCell sx={{ width: 90 }}>Grade</TableCell><TableCell sx={{ width: 110 }}>From mark</TableCell><TableCell sx={{ width: 110 }}>To mark</TableCell>
              <TableCell sx={{ width: 100 }}>Points</TableCell><TableCell>Remark</TableCell><TableCell sx={{ width: 90 }}>Pass</TableCell><TableCell sx={{ width: 48 }} />
            </TableRow></TableHead>
            <TableBody>
              {f.gradeBands.map((b, i) => (
                <TableRow key={i}>
                  <TableCell><TextField size="small" fullWidth value={b.grade} onChange={(e) => band(i, { grade: e.target.value.toUpperCase() })}
                    slotProps={{ htmlInput: { 'aria-label': `Grade ${i + 1}`, maxLength: 3, style: { fontWeight: 700 } } }} /></TableCell>
                  <TableCell><TextField size="small" fullWidth type="number" value={b.minMark} onChange={(e) => band(i, { minMark: Number(e.target.value) })}
                    slotProps={{ htmlInput: { 'aria-label': `From mark of ${b.grade || 'grade'}`, min: 0, max: 100 } }} /></TableCell>
                  <TableCell><TextField size="small" fullWidth type="number" value={b.maxMark} onChange={(e) => band(i, { maxMark: Number(e.target.value) })}
                    slotProps={{ htmlInput: { 'aria-label': `To mark of ${b.grade || 'grade'}`, min: 0, max: 100 } }} /></TableCell>
                  <TableCell><TextField size="small" fullWidth type="number" value={b.points} onChange={(e) => band(i, { points: Number(e.target.value) })}
                    slotProps={{ htmlInput: { 'aria-label': `Points of ${b.grade || 'grade'}`, min: 0, step: 0.5 } }} /></TableCell>
                  <TableCell><TextField size="small" fullWidth value={b.remark ?? ''} onChange={(e) => band(i, { remark: e.target.value })}
                    slotProps={{ htmlInput: { 'aria-label': `Remark of ${b.grade || 'grade'}` } }} /></TableCell>
                  <TableCell><Checkbox checked={b.passing} onChange={(e) => band(i, { passing: e.target.checked })} slotProps={{ input: { 'aria-label': `${b.grade || 'grade'} is a pass` } }} /></TableCell>
                  <TableCell><IconButton aria-label={`Remove grade ${b.grade}`} onClick={() => setF({ ...f, gradeBands: f.gradeBands.filter((_, j) => j !== i) })}><DeleteIcon /></IconButton></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Box>
        <Button startIcon={<AddIcon />} size="small" onClick={() => setF({ ...f, gradeBands: [...f.gradeBands, { grade: '', minMark: 0, maxMark: 0, points: 0, remark: '', passing: false }] })}>Add grade</Button>
        <Typography variant="subtitle2" sx={{ mt: 2.5, mb: 1 }}>Award classification (by GPA)</Typography>
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small" sx={{ minWidth: 480, '& td': { borderBottom: 0, px: 0.5, py: 0.5 }, '& th': { px: 0.5, py: 0.5, fontWeight: 600, color: 'text.secondary' } }}>
            <TableHead><TableRow><TableCell>Class</TableCell><TableCell sx={{ width: 120 }}>From GPA</TableCell><TableCell sx={{ width: 120 }}>To GPA</TableCell><TableCell sx={{ width: 48 }} /></TableRow></TableHead>
            <TableBody>
              {f.classifications.map((c, i) => (
                <TableRow key={i}>
                  <TableCell><TextField size="small" fullWidth value={c.name} onChange={(e) => cls(i, { name: e.target.value })} slotProps={{ htmlInput: { 'aria-label': `Class ${i + 1}` } }} /></TableCell>
                  <TableCell><TextField size="small" fullWidth type="number" value={c.minGpa} onChange={(e) => cls(i, { minGpa: Number(e.target.value) })}
                    slotProps={{ htmlInput: { 'aria-label': `From GPA of ${c.name || 'class'}`, step: 0.1, min: 0 } }} /></TableCell>
                  <TableCell><TextField size="small" fullWidth type="number" value={c.maxGpa} onChange={(e) => cls(i, { maxGpa: Number(e.target.value) })}
                    slotProps={{ htmlInput: { 'aria-label': `To GPA of ${c.name || 'class'}`, step: 0.1, min: 0 } }} /></TableCell>
                  <TableCell><IconButton aria-label={`Remove ${c.name}`} onClick={() => setF({ ...f, classifications: f.classifications.filter((_, j) => j !== i) })}><DeleteIcon /></IconButton></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Box>
        <Button startIcon={<AddIcon />} size="small" onClick={() => setF({ ...f, classifications: [...f.classifications, { name: '', minGpa: 0, maxGpa: 0 }] })}>Add class</Button>
        <RemarkField field="results.notes" fullWidth multiline minRows={2} size="small" sx={{ mt: 2 }} label="Notes (e.g. approval reference)" value={f.notes ?? ''} onChange={(e) => setF({ ...f, notes: e.target.value })} />
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" disabled={save.isPending || !f.name.trim() || !f.effectiveYearId || !bandsOk} onClick={() => save.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}

/** The examination eligibility rules (BRU-08) and when students are warned about low attendance. */
/** The appeal period and fee for remarks and appeals of published results (BP-11). */
function AppealSettingsCard({ settings, editable, saving, onSave }: {
  settings: ExamSettings; editable: boolean; saving: boolean; onSave: (v: Partial<ExamSettings>) => void;
}) {
  const [days, setDays] = useState(String(settings.appealWindowDays));
  const [fee, setFee] = useState(String(settings.appealFee));
  const d = Number(days), f = Number(fee);
  const valid = days !== '' && Number.isInteger(d) && d >= 0 && d <= 120 && fee !== '' && f >= 0;
  const changed = d !== settings.appealWindowDays || f !== Number(settings.appealFee);
  return (
    <Card sx={{ mb: 2 }}>
      <CardContent>
        <Typography variant="subtitle1" sx={{ fontWeight: 600 }}>Remarks and appeals</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>How long after results are published students may ask for a remark or appeal, and the fee per module (0 for none, 0 days to stop accepting).</Typography>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }}>
          <TextField size="small" type="number" label="Appeal period (days)" value={days} onChange={(e) => setDays(e.target.value)} disabled={!editable}
            sx={{ width: { md: 190 } }} slotProps={{ htmlInput: { min: 0, max: 120 } }} />
          <TextField size="small" type="number" label="Fee per module (TZS)" value={fee} onChange={(e) => setFee(e.target.value)} disabled={!editable}
            sx={{ width: { md: 210 } }} slotProps={{ htmlInput: { min: 0, step: 1000 } }} />
          {editable && <Button variant="outlined" disabled={!valid || !changed || saving} onClick={() => onSave({ appealWindowDays: d, appealFee: f })}>Save</Button>}
        </Stack>
      </CardContent>
    </Card>
  );
}

function NvaSettingsCard({ settings, editable, saving, onSave }: {
  settings: ExamSettings; editable: boolean; saving: boolean; onSave: (v: Partial<ExamSettings>) => void;
}) {
  const [n, setN] = useState(String(settings.nvaMaxAttempts ?? 3));
  const v = Number(n);
  const valid = Number.isInteger(v) && v >= 1 && v <= 6;
  return (
    <Card sx={{ mb: 2 }}>
      <CardContent>
        <Typography variant="subtitle1" sx={{ fontWeight: 600 }}>NVA competence assessment</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>How many times a trainee may be assessed on a task: the first attempt and the re-assessments of tasks not yet competent.</Typography>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }}>
          <TextField size="small" type="number" label="Attempts per task" value={n} onChange={(e) => setN(e.target.value)} disabled={!editable}
            sx={{ width: { md: 190 } }} slotProps={{ htmlInput: { min: 1, max: 6 } }} />
          {editable && <Button variant="outlined" disabled={!valid || v === settings.nvaMaxAttempts || saving} onClick={() => onSave({ nvaMaxAttempts: v })}>Save</Button>}
        </Stack>
      </CardContent>
    </Card>
  );
}

function EligibilitySettingsCard({ settings, editable, saving, onSave }: {
  settings: ExamSettings; editable: boolean; saving: boolean; onSave: (v: Partial<ExamSettings>) => void;
}) {
  const [threshold, setThreshold] = useState(String(settings.minAttendancePercent));
  const [after, setAfter] = useState(String(settings.attendanceAlertAfterSessions));
  const [ca, setCa] = useState(settings.eligibilityRequiresCa);
  const [fees, setFees] = useState(settings.eligibilityRequiresClearance);
  const [avgOn, setAvgOn] = useState(settings.caMinPercent != null);
  const [avg, setAvg] = useState(String(settings.caMinPercent != null ? Number(settings.caMinPercent) : 50));
  const t = Number(threshold);
  const a = Number(after);
  const v = Number(avg);
  const vOk = !avgOn || (avg.trim() !== '' && v > 0 && v <= 100);
  const valid = threshold !== '' && t >= 0 && t <= 100 && Number.isInteger(a) && a >= 1 && a <= 50 && vOk;
  const caMin = avgOn ? v : null;
  const changed = t !== Number(settings.minAttendancePercent) || a !== settings.attendanceAlertAfterSessions || ca !== settings.eligibilityRequiresCa
    || fees !== settings.eligibilityRequiresClearance || caMin !== (settings.caMinPercent == null ? null : Number(settings.caMinPercent));
  return (
    <Card sx={{ mb: 2 }}>
      <CardContent>
        <Typography variant="subtitle1" sx={{ fontWeight: 600 }}>Examination eligibility</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>What a student needs to sit a semester examination. Applies to the next list generated.</Typography>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }}>
          <TextField size="small" type="number" label="Minimum attendance %" value={threshold} onChange={(e) => setThreshold(e.target.value)} disabled={!editable}
            sx={{ width: { md: 190 } }} slotProps={{ htmlInput: { min: 0, max: 100, step: 1 } }} />
          <TextField size="small" type="number" label="Warn students after (sessions)" value={after} onChange={(e) => setAfter(e.target.value)} disabled={!editable}
            sx={{ width: { md: 230 } }} slotProps={{ htmlInput: { min: 1, max: 50 } }} />
          <FormControlLabel disabled={!editable} control={<Switch checked={ca} onChange={(e) => setCa(e.target.checked)} />} label="Every coursework item marked" />
          <FormControlLabel disabled={!editable} control={<Switch checked={fees} onChange={(e) => setFees(e.target.checked)} />} label="Examination fees clearance" />
          {editable && (
            <Button variant="outlined" disabled={!valid || !changed || saving}
              onClick={() => onSave({ minAttendancePercent: t, attendanceAlertAfterSessions: a, eligibilityRequiresCa: ca, eligibilityRequiresClearance: fees, caMinPercent: caMin ?? 0 })}>
              Save
            </Button>
          )}
        </Stack>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }} sx={{ mt: 1.5 }}>
          <FormControlLabel disabled={!editable} control={<Switch checked={avgOn} onChange={(e) => setAvgOn(e.target.checked)} />}
            label="Coursework average in the theory component, and in the practical component where the module has one" />
          {avgOn && (
            <TextField size="small" type="number" label="At least %" value={avg} onChange={(e) => setAvg(e.target.value)} disabled={!editable} error={!vOk}
              sx={{ width: { md: 130 } }} slotProps={{ htmlInput: { min: 1, max: 100, step: 1 } }} />
          )}
        </Stack>
        <Typography variant="caption" color="text.secondary" component="div">
          Every programme, as the HTI Examination Guidelines (4.3.2) ask: 50% unless changed. Theory tests, assignments and projects make up the theory component;
          oral, practical, clinical and field work the practical component (the types are set in each module's assessment plan).
        </Typography>
        <DepartmentEligibility editable={editable} />
      </CardContent>
    </Card>
  );
}

interface DepartmentRule {
  departmentId: number; departmentName: string; departmentCode?: string; own: boolean; minAttendancePercent: number; attendanceAlertAfterSessions: number;
  requiresCa: boolean; requiresClearance: boolean; updatedByName?: string; updatedAt?: string;
  /** b207: the least coursework average in the theory component, and the practical one where there is one (what applies). */
  caMinPercent?: number | null;
  /** b208: the department follows the college's coursework average. */
  caMinFromCollege?: boolean;
}

/** b199: departments whose students need something different (e.g. Health and Allied Sciences asking for more attendance). */
function DepartmentEligibility({ editable }: { editable: boolean }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'eligibility-departments'], queryFn: () => api<DepartmentRule[]>('/api/exams/settings/eligibility-departments', staff) });
  const [editing, setEditing] = useState<DepartmentRule | null>(null);
  const clear = useMutation({
    mutationFn: (id: number) => api<DepartmentRule[]>(`/api/exams/settings/eligibility-departments/${id}`, { ...staff, method: 'DELETE' }),
    onSuccess: (v) => qc.setQueryData(['staff', 'eligibility-departments'], v),
  });
  const rows = q.data ?? [];
  if (!rows.length) return null;
  const yes = (b: boolean) => (b ? 'Yes' : 'No');
  return (
    <Box sx={{ mt: 2.5 }}>
      <Typography variant="subtitle2">By department</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        A student follows the rules of their programme's department. Departments without their own rules follow the college's rules above.
      </Typography>
      <ErrorAlert error={q.error ?? clear.error} />
      <TableContainer>
        <Table size="small">
          <TableHead><TableRow>
            <TableCell>Department</TableCell><TableCell align="right">Minimum attendance</TableCell><TableCell align="right">Warn after</TableCell>
            <TableCell>Coursework marked</TableCell><TableCell>Coursework average</TableCell><TableCell>Fees clearance</TableCell><TableCell>Rules</TableCell><TableCell />
          </TableRow></TableHead>
          <TableBody>
            {rows.map((r) => (
              <TableRow key={r.departmentId} sx={{ '& td': { color: r.own ? undefined : 'text.secondary' } }}>
                <TableCell>{r.departmentName}</TableCell>
                <TableCell align="right">{Number(r.minAttendancePercent)}%</TableCell>
                <TableCell align="right">{r.attendanceAlertAfterSessions} sessions</TableCell>
                <TableCell>{yes(r.requiresCa)}</TableCell><TableCell>{r.caMinPercent != null ? `${Number(r.caMinPercent)}% theory and practical` : 'Not required'}{r.own && r.caMinFromCollege ? " (college's)" : ''}</TableCell><TableCell>{yes(r.requiresClearance)}</TableCell>
                <TableCell>{r.own
                  ? <Tooltip title={r.updatedByName ? `Set by ${r.updatedByName}${r.updatedAt ? `, ${formatDateTime(r.updatedAt)}` : ''}` : ''}><Chip size="small" color="primary" label="Its own" /></Tooltip>
                  : <Chip size="small" variant="outlined" label="College's" />}</TableCell>
                <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  {editable && <Button size="small" onClick={() => setEditing(r)}>{r.own ? 'Change' : 'Set its own'}</Button>}
                  {editable && r.own && <Button size="small" color="inherit" disabled={clear.isPending} onClick={() => clear.mutate(r.departmentId)}>Use the college's</Button>}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
      {editing && <DepartmentRuleDialog rule={editing} onClose={() => setEditing(null)}
        onSaved={(v) => { qc.setQueryData(['staff', 'eligibility-departments'], v); qc.invalidateQueries({ queryKey: ['staff', 'eligibility'] }); setEditing(null); }} />}
    </Box>
  );
}

function DepartmentRuleDialog({ rule, onClose, onSaved }: { rule: DepartmentRule; onClose: () => void; onSaved: (v: DepartmentRule[]) => void }) {
  const [threshold, setThreshold] = useState(String(Number(rule.minAttendancePercent)));
  const [after, setAfter] = useState(String(rule.attendanceAlertAfterSessions));
  const [ca, setCa] = useState(rule.requiresCa);
  const [fees, setFees] = useState(rule.requiresClearance);
  // b208: follow the college's coursework average, set the department's own, or not require it
  const [avgMode, setAvgMode] = useState<'college' | 'own' | 'off'>(!rule.own || rule.caMinFromCollege ? 'college' : rule.caMinPercent == null ? 'off' : 'own');
  const [avg, setAvg] = useState(String(rule.caMinPercent != null ? Number(rule.caMinPercent) : 50));
  const v = Number(avg);
  const vOk = avgMode !== 'own' || (avg.trim() !== '' && v > 0 && v <= 100);
  const t = Number(threshold), a = Number(after);
  const tOk = threshold.trim() !== '' && t >= 0 && t <= 100;
  const aOk = Number.isInteger(a) && a >= 1 && a <= 50;
  const save = useMutation({
    mutationFn: () => api<DepartmentRule[]>(`/api/exams/settings/eligibility-departments/${rule.departmentId}`, { ...staff, method: 'PUT',
      body: { minAttendancePercent: t, attendanceAlertAfterSessions: a, requiresCa: ca, requiresClearance: fees, caMinPercent: avgMode === 'own' ? v : avgMode === 'off' ? 0 : null } }),
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Examination eligibility: {rule.departmentName}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>What students of this department's programmes need to sit a semester examination. Applies to the next list generated.</Typography>
        <ErrorAlert error={save.error} />
        <Stack spacing={2}>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField size="small" type="number" label="Minimum attendance %" value={threshold} onChange={(e) => setThreshold(e.target.value)} fullWidth
              error={!tOk} helperText={tOk ? undefined : '0 to 100'} slotProps={{ htmlInput: { min: 0, max: 100, step: 1 } }} />
            <TextField size="small" type="number" label="Warn students after (sessions)" value={after} onChange={(e) => setAfter(e.target.value)} fullWidth
              error={!aOk} helperText={aOk ? undefined : '1 to 50'} slotProps={{ htmlInput: { min: 1, max: 50 } }} />
          </Stack>
          <FormControlLabel control={<Switch checked={ca} onChange={(e) => setCa(e.target.checked)} />} label="Every coursework item marked" />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField select size="small" label="Coursework average (theory and practical)" value={avgMode} onChange={(e) => setAvgMode(e.target.value as 'college' | 'own' | 'off')} fullWidth>
              <MenuItem value="college">The college's</MenuItem>
              <MenuItem value="own">Its own</MenuItem>
              <MenuItem value="off">Not required</MenuItem>
            </TextField>
            {avgMode === 'own' && (
              <TextField size="small" type="number" label="At least %" value={avg} onChange={(e) => setAvg(e.target.value)} error={!vOk} sx={{ width: 160 }}
                slotProps={{ htmlInput: { min: 1, max: 100, step: 1 } }} />
            )}
          </Stack>
          <FormControlLabel control={<Switch checked={fees} onChange={(e) => setFees(e.target.checked)} />} label="Examination fees clearance" />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!tOk || !aOk || !vOk || save.isPending} onClick={() => save.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}
