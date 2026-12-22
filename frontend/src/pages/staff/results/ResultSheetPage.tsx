// Part of the ResultsPages pages (split from ResultsPages.tsx in b419, review R-10).
import { useInstitution } from '../../../components/InstitutionContext';
import { useJobAction } from '../../../components/JobProgress';
import { ExportLayoutsDialog } from '../ExportLayoutsDialog';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DownloadIcon from '@mui/icons-material/Download';
import EditIcon from '@mui/icons-material/EditOutlined';
import { Alert, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, Step, StepLabel, Stepper, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime } from '../../../api/client';
import { DECISIONS, type Decision, type ResultSheet, type SheetRow, type SheetSummary, type ResitSession, type NactvetResultSubmission } from '../../../api/types';
import { Clamp, ErrorAlert, Loading, PageTitle } from '../../../components/common';
import { useRoles, useSemesterChoice } from '../MarksPages';
import { StaffLink } from '../../../components/StaffLink';
import NactvetGpaDialog from '../NactvetGpaDialog';
import { pcode } from '../../../components/programmeCodes';
import { RemarkField } from '../../../components/RemarkField';
import { DECISION_COLOUR, DECISION_LABEL, staff } from './shared';

interface NactvetPreview {
  programmeId: string; level: string; semester: string; academicYear: number; intake: string; attendance: string; candidatesChecked: boolean;
  uploads: { kind: string; label: string; students: number; marks: number }[]; leftOut: { registrationNo: string; reason: string }[]; alreadySent: boolean;
}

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
  const { semesterId, semesters, picker, noSemester } = useSemesterChoice();
  const school = useInstitution().kind === 'SCHOOL';   // b451: a school's results go to no NACTVET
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
        action={<Stack direction="row" spacing={1} alignItems="center">{!school && can(['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER', 'REGISTRAR']) && <Button onClick={() => setGpaOpen(true)} sx={{ whiteSpace: 'nowrap' }}>Check GPAs with NACTVET</Button>}<Button component={StaffLink} to="/staff/results-trends" sx={{ whiteSpace: 'nowrap' }}>Across years</Button>{picker}</Stack>} />
      <NactvetGpaDialog open={gpaOpen} onClose={() => setGpaOpen(false)} />
      <ErrorAlert error={semesters.error ?? list.error ?? compute.error} />
      {noSemester}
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
  const [layouts, setLayouts] = useState(false);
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
  const check = useJobAction<unknown, number>((id) => `/api/exams/nactvet-submissions/${id}/refresh`, { onDone: () => refresh() });
  const [queries, setQueries] = useState<NactvetResultSubmission | null>(null);
  const label = (x: NactvetResultSubmission) => ({ SUBMITTED: 'Sent, awaiting NACTVET', ACCEPTED: 'Accepted by NACTVET', QUERIED: 'Queried by NACTVET' }[x.status]);
  return (
    <Card sx={{ mt: 2 }}>
      {layouts && <ExportLayoutsDialog initial="nactvet-results" onClose={() => setLayouts(false)} />}
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} alignItems={{ sm: 'center' }}>
          <Box>
            <Typography variant="h6">NACTVET results submission</Typography>
            <Typography variant="body2" color="text.secondary">Send the marks to NACTVET's examinations service, or download the file, upload it on the NACTVET portal and record the submission and NACTVET's response here.</Typography>
          </Box>
          {can && (
            <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
              <Button startIcon={<DownloadIcon />} onClick={() => download(`/api/exams/sheets/${sheet.id}/nactvet-file`, 'staff', `NACTVET results ${pcode(sheet.programmeCode)} Y${sheet.yearOfStudy}.xlsx`)}>Results file</Button>
              {/* b321: the file's columns, as NACTVET asks for them now */}
              <Button onClick={() => setLayouts(true)}>File columns</Button>
              <Button variant="outlined" onClick={() => setForm({ reference: '', note: '' })}>Record submission</Button>
              <Button variant="contained" onClick={() => { online.reset(); setSending('SEPT'); }}>Send to NACTVET</Button>
            </Stack>
          )}
        </Stack>
        <ErrorAlert error={submit.error ?? respond.error ?? (sending ? null : online.error) ?? check.error} />
        {check.bar}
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
