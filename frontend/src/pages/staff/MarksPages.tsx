import { useInstitution } from '../../components/InstitutionContext';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DownloadIcon from '@mui/icons-material/Download';
import FlagIcon from '@mui/icons-material/FlagOutlined';
import GroupIcon from '@mui/icons-material/GroupOutlined';
import UploadIcon from '@mui/icons-material/Upload';
import {
  Alert, Autocomplete, Box, Button, Card, CardContent, Chip, Collapse, Container, Dialog, DialogActions, DialogContent, DialogTitle, IconButton,
  LinearProgress, MenuItem, Stack, Step, StepLabel, Stepper, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState } from 'react';
import { belowPass, TYPE_LABEL, withinOf } from './assessmentPlan';
import PlanDialog from './PlanDialog';
import { Link as RouterLink, useNavigate, useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime, upload } from '../../api/client';
import ApplyRegulationsButton from './ApplyRegulations';
import type { AssessmentComponent, Coursework, MarksRow, Offering, OfferingStatus, OfferingSummary, ResitMarks, Semester, StaffOption, UploadResult } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { ApprovalStagesDialog, ItemWindowDialog } from './ExamRouteDialogs';
import NactvetMarksDialog from './NactvetMarksDialog';
import { StaffLink } from '../../components/StaffLink';
import { pcode } from '../../components/programmeCodes';

const staff = { realm: 'staff' as const };
const ALLOCATORS = ['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER', 'HEAD_OF_DEPARTMENT', 'DEPUTY_PRINCIPAL_ACADEMIC'];
const WIDE = ['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER', 'HEAD_OF_DEPARTMENT', 'DEPUTY_PRINCIPAL_ACADEMIC', 'MANAGEMENT_VIEWER'];
export const OFFERING_STAGE: Record<OfferingStatus, string> = {
  DRAFT: 'With lecturer', SUBMITTED: 'With Head of Department', HOD_APPROVED: 'At an approval stage', BOARD_APPROVED: 'Department approved',
};
const STAGE_COLOUR = { DRAFT: 'default', SUBMITTED: 'info', HOD_APPROVED: 'warning', BOARD_APPROVED: 'success' } as const;
const REMARK_COLOUR = { PASS: 'success', FAIL: 'error', ABSENT: 'warning', INCOMPLETE: 'default' } as const;
const num = (n?: number | null) => (n == null ? '—' : Number(n).toLocaleString('en-GB', { maximumFractionDigits: 2 }));

export function useRoles() {
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  return (allowed: string[]) => roles.some((r) => allowed.includes(r));
}

/** The semester most likely wanted: one whose marks entry is open, otherwise the latest that has started. */
export function useSemesterChoice() {
  const semesters = useQuery({ queryKey: ['staff', 'semesters'], queryFn: () => api<Semester[]>('/api/academic/semesters', staff) });
  const [semesterId, setSemesterId] = useState<number>();
  useEffect(() => {
    if (semesterId || !semesters.data?.length) return;
    const today = new Date().toISOString().slice(0, 10);
    const open = semesters.data.find((s) => s.marksEntryOpens && s.marksEntryOpens <= today && (!s.marksEntryCloses || s.marksEntryCloses >= today));
    setSemesterId((open ?? semesters.data.find((s) => s.registrationOpens <= today) ?? semesters.data[0]).id);
  }, [semesters.data, semesterId]);
  // no picker until a semester exists: an empty list would open as a blank menu
  const picker = semesters.data?.length ? (
    <TextField fullWidth={false} select size="small" label="Semester" value={semesterId ?? ''} onChange={(e) => setSemesterId(Number(e.target.value))} sx={{ minWidth: 240 }}>
      {semesters.data.map((s) => <MenuItem key={s.id} value={s.id}>{s.name} · {s.academicYear}</MenuItem>)}
    </TextField>
  ) : null;
  // b451: with no semester yet, a page says where to add one instead of showing nothing
  const noSemester = semesters.isSuccess && !semesters.data.length ? (
    <Alert severity="info" action={<Button color="inherit" size="small" component={RouterLink} to="/staff/calendar">Academic calendar</Button>}>
      No semester is set up yet. Add the academic year and its semesters on the academic calendar.
    </Alert>
  ) : null;
  return { semesterId, semesters, picker, noSemester };
}

// ============================================================ list of module offerings

export function MarksPage() {
  const school = useInstitution().kind === 'SCHOOL';   // b460: a school takes no marks from NACTVET
  const qc = useQueryClient();
  const navigate = useNavigate();
  const can = useRoles();
  const wide = can(WIDE);
  const { semesterId, semesters, picker, noSemester } = useSemesterChoice();
  const [mine, setMine] = useState(!wide);
  const [assigning, setAssigning] = useState<OfferingSummary | null>(null);
  const [setupResult, setSetupResult] = useState<{ created: number; skipped: string[] } | null>(null);
  const [windowOpen, setWindowOpen] = useState(false);
  const [itemWindow, setItemWindow] = useState(false);
  const [stagesOpen, setStagesOpen] = useState(false);
  const [fromNactvet, setFromNactvet] = useState(false);
  const list = useQuery({
    queryKey: ['staff', 'offerings', semesterId, mine], enabled: !!semesterId,
    queryFn: () => api<OfferingSummary[]>(`/api/exams/offerings?semesterId=${semesterId}${mine ? '&mine=true' : ''}`, staff),
  });
  const setup = useMutation({
    mutationFn: () => api<{ created: number; skipped: string[] }>('/api/exams/offerings/setup', { ...staff, method: 'POST', body: { semesterId } }),
    onSuccess: (r) => { setSetupResult(r); qc.invalidateQueries({ queryKey: ['staff', 'offerings'] }); },
  });
  const counts = useMemo(() => {
    const m: Record<string, number> = {};
    (list.data ?? []).forEach((o) => { m[o.status] = (m[o.status] ?? 0) + 1; });
    return m;
  }, [list.data]);

  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Marks" subtitle="Assessment plans, marks entry and moderation for each module taught in the semester." action={picker} />
      <ErrorAlert error={semesters.error ?? list.error ?? setup.error} />
      {noSemester}
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} justifyContent="space-between" sx={{ mb: 2 }}>
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
          {wide && (
            <>
              <Chip clickable label="All modules" color={!mine ? 'primary' : 'default'} variant={!mine ? 'filled' : 'outlined'} onClick={() => setMine(false)} />
              <Chip clickable label="My modules" color={mine ? 'primary' : 'default'} variant={mine ? 'filled' : 'outlined'} onClick={() => setMine(true)} />
            </>
          )}
          {(Object.keys(OFFERING_STAGE) as OfferingStatus[]).filter((s) => counts[s]).map((s) => (
            <Chip key={s} size="small" variant="outlined" color={STAGE_COLOUR[s]} label={`${OFFERING_STAGE[s]}: ${counts[s]}`} sx={{ alignSelf: 'center' }} />
          ))}
        </Stack>
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
        {can(['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER']) && semesterId && (
          <>
            {!school && <Tooltip title="Coursework and examination marks NACTVET holds, put into the mark sheets not yet submitted">
              <Button onClick={() => setFromNactvet(true)} sx={{ whiteSpace: 'nowrap' }}>Marks from NACTVET</Button>
            </Tooltip>}
            <Button onClick={() => setWindowOpen(true)} sx={{ whiteSpace: 'nowrap' }}>Marks entry dates</Button>
            <Button onClick={() => setItemWindow(true)} sx={{ whiteSpace: 'nowrap' }}>Dates per item</Button>
            <Button onClick={() => setStagesOpen(true)} sx={{ whiteSpace: 'nowrap' }}>Approval stages</Button>
          </>
        )}
        {can(ALLOCATORS) && semesterId && <ApplyRegulationsButton semesterId={semesterId} semesterName={semesters.data?.find((x) => x.id === semesterId)?.name} />}
        {can(ALLOCATORS) && semesterId && (
          <Tooltip title="Creates a module offering, with the default CA/SE plan, for every module students are registered for">
            <span><Button variant="outlined" onClick={() => setup.mutate()} disabled={setup.isPending} sx={{ whiteSpace: 'nowrap' }}>Set up modules from registrations</Button></span>
          </Tooltip>
        )}
        </Stack>
      </Stack>
      {setupResult && (
        <Alert severity={setupResult.skipped.length ? 'warning' : 'success'} sx={{ mb: 2 }} onClose={() => setSetupResult(null)}>
          {setupResult.created ? `Set up ${setupResult.created} module${setupResult.created === 1 ? '' : 's'}.` : 'Every registered module is already set up.'}
          {setupResult.skipped.length > 0 && <Box component="ul" sx={{ m: 0, pl: 2 }}>{setupResult.skipped.map((x) => <li key={x}>{x}</li>)}</Box>}
        </Alert>
      )}
      {list.isLoading && <Loading />}
      {list.data && (
        <TableContainer component={Card}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Module</TableCell><TableCell>Lecturers</TableCell><TableCell align="right">Students</TableCell>
              <TableCell align="right">Marks complete</TableCell><TableCell>Stage</TableCell>{can(ALLOCATORS) && <TableCell />}
            </TableRow></TableHead>
            <TableBody>
              {list.data.map((o) => (
                <TableRow key={o.id} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/staff/marks/${o.id}`)}>
                  <TableCell>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{o.code}</Typography>
                    <Typography variant="body2" color="text.secondary">{o.title}</Typography>
                    <Typography variant="caption" color="text.secondary">{o.regulation}</Typography>
                  </TableCell>
                  <TableCell>{o.lecturers.length ? o.lecturers.map((l) => l.fullName).join(', ') : <Typography variant="body2" color="warning.main">Not allocated</Typography>}</TableCell>
                  <TableCell align="right">{o.students}</TableCell>
                  <TableCell align="right">{o.complete} / {o.students}</TableCell>
                  <TableCell>
                    <Chip size="small" color={STAGE_COLOUR[o.status]} label={OFFERING_STAGE[o.status]} />
                    {o.returnedNote && o.status === 'DRAFT' && <Chip size="small" color="warning" variant="outlined" label="Returned" sx={{ ml: 0.5 }} />}
                    {o.status === 'DRAFT' && o.planStatus && o.planStatus !== 'APPROVED' && (
                      <Chip size="small" variant="outlined" color={o.planStatus === 'SUBMITTED' ? 'info' : o.planStatus === 'RETURNED' ? 'warning' : 'default'}
                        label={{ DRAFT: 'Plan: draft', SUBMITTED: 'Plan: for approval', RETURNED: 'Plan: returned', APPROVED: '' }[o.planStatus]} sx={{ ml: 0.5 }} />
                    )}
                  </TableCell>
                  {can(ALLOCATORS) && (
                    <TableCell align="right" onClick={(e) => e.stopPropagation()}>
                      <Tooltip title="Allocate lecturers"><IconButton size="small" onClick={() => setAssigning(o)}><GroupIcon fontSize="small" /></IconButton></Tooltip>
                    </TableCell>
                  )}
                </TableRow>
              ))}
              {!list.data.length && (
                <TableRow><TableCell colSpan={6}>
                  <Typography color="text.secondary" sx={{ py: 1 }}>
                    {mine ? 'No modules are allocated to you this semester.' : 'No modules set up yet. Once Registry approves semester registrations, set them up from registrations.'}
                  </Typography>
                </TableCell></TableRow>
              )}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {windowOpen && semesters.data && semesterId && (
        <MarksWindowDialog semester={semesters.data.find((x) => x.id === semesterId)!} onClose={() => setWindowOpen(false)}
          onDone={() => { setWindowOpen(false); semesters.refetch(); }} />
      )}
      {itemWindow && semesterId && <ItemWindowDialog semesterId={semesterId} onClose={() => { setItemWindow(false); qc.invalidateQueries({ queryKey: ['staff', 'offering'] }); }} />}
      {stagesOpen && <ApprovalStagesDialog onClose={() => setStagesOpen(false)} />}
      {fromNactvet && semesterId && <NactvetMarksDialog semesterId={semesterId} onClose={() => setFromNactvet(false)} />}
      {assigning && <AssignDialog offering={assigning} onClose={() => setAssigning(null)}
        onDone={() => { setAssigning(null); qc.invalidateQueries({ queryKey: ['staff', 'offerings'] }); }} />}
    </Container>
  );
}

function MarksWindowDialog({ semester, onClose, onDone }: { semester: Semester; onClose: () => void; onDone: () => void }) {
  const [opens, setOpens] = useState(semester.marksEntryOpens ?? '');
  const [closes, setCloses] = useState(semester.marksEntryCloses ?? '');
  const m = useMutation({
    mutationFn: () => api(`/api/exams/semesters/${semester.id}/marks-window`, { ...staff, method: 'PUT', body: { marksEntryOpens: opens || null, marksEntryCloses: closes || null } }),
    onSuccess: onDone,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Marks entry · {semester.name} {semester.academicYear}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField type="date" label="Examination marks from" value={opens} onChange={(e) => setOpens(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
            helperText="Open it once the examination eligibility lists are settled" />
          <TextField type="date" label="All marks close" value={closes} onChange={(e) => setCloses(e.target.value)} slotProps={{ inputLabel: { shrink: true } }}
            helperText="Coursework marks can be entered until then" />
          <ErrorAlert error={m.error} />
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={() => m.mutate()} disabled={m.isPending}>Save</Button></DialogActions>
    </Dialog>
  );
}

function AssignDialog({ offering, onClose, onDone }: { offering: { id: number; code: string; lecturers: { id: number; fullName: string }[] }; onClose: () => void; onDone: () => void }) {
  const people = useQuery({ queryKey: ['staff', 'exam-staff'], queryFn: () => api<StaffOption[]>('/api/exams/staff', staff) });
  const [chosen, setChosen] = useState<number[]>(offering.lecturers.map((l) => l.id));
  const save = useMutation({ mutationFn: () => api(`/api/exams/offerings/${offering.id}/staff`, { ...staff, method: 'PUT', body: { userIds: chosen } }), onSuccess: onDone });
  const options = people.data ?? [];
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Lecturers for {offering.code}</DialogTitle>
      <DialogContent>
        <Autocomplete multiple sx={{ mt: 1 }} options={options} value={options.filter((o) => chosen.includes(o.id))}
          getOptionLabel={(o) => o.fullName} onChange={(_, v) => setChosen(v.map((x) => x.id))}
          renderOption={(p, o) => <li {...p} key={o.id}><Box><Typography>{o.fullName}</Typography>
            <Typography variant="caption" color="text.secondary">{o.roles.map((r) => r.replace(/_/g, ' ').toLowerCase()).join(', ')}</Typography></Box></li>}
          renderInput={(p) => <TextField {...p} label="Lecturers and assessors" helperText="They enter the module's marks and submit them." />} />
        <ErrorAlert error={people.error ?? save.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button variant="contained" onClick={() => save.mutate()} disabled={save.isPending}>Save</Button></DialogActions>
    </Dialog>
  );
}

// ============================================================ one module: plan, marks, moderation


function cellText(row: MarksRow, compId: number) {
  const c = row.scores[String(compId)];
  if (!c) return '';
  return c.absent ? 'ABS' : c.score == null ? '' : String(Number(c.score));
}

function parseCell(v: string, max: number): { ok: boolean; score?: number | null; absent?: boolean } {
  const t = v.trim().toUpperCase();
  if (t === '') return { ok: true, score: null, absent: false };
  if (t === 'ABS' || t === 'AB') return { ok: true, score: null, absent: true };
  const n = Number(t.replace(',', '.'));
  if (Number.isNaN(n) || n < 0 || n > max) return { ok: false };
  return { ok: true, score: n, absent: false };
}

export function OfferingPage() {
  const school = useInstitution().kind === 'SCHOOL';   // b460: no NACTVET CA file, Form 2 or credits at a school
  const { id } = useParams();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'offering', id], queryFn: () => api<Offering>(`/api/exams/offerings/${id}`, staff) });
  const o = q.data;
  const [entering, setEntering] = useState<AssessmentComponent | null>(null);
  const [planOpen, setPlanOpen] = useState(false);
  const [assigning, setAssigning] = useState(false);
  const [returning, setReturning] = useState(false);
  const [uploadResult, setUploadResult] = useState<UploadResult | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);
  const put = (x: Offering) => { qc.setQueryData(['staff', 'offering', id], x); qc.invalidateQueries({ queryKey: ['staff', 'offerings'] }); };
  const act = useMutation({
    mutationFn: (what: 'submit' | 'hod-approve' | 'approve-stage') => api<Offering>(`/api/exams/offerings/${id}/${what}`, { ...staff, method: 'POST' }),
    onSuccess: put,
  });
  const send = useMutation({
    mutationFn: (file: File) => upload<UploadResult>(`/api/exams/offerings/${id}/marks-upload`, 'staff', file),
    onSuccess: (r) => { setUploadResult(r); if (r.updated) q.refetch(); },
  });
  if (q.isLoading) return <Loading />;
  if (!o) return <ErrorAlert error={q.error} onRetry={() => q.refetch()} />;
  const ownWindow = (c: AssessmentComponent) => !!(c.entryOpens || c.entryCloses);
  /** b215: CA stays open until the coursework is closed; SE opens after it. */
  const stageNote = (c: AssessmentComponent) => (!o.coursework || !o.components.some((x) => x.category === 'CA') ? null
    : c.category === 'CA' && o.coursework.closed ? 'Coursework closed' : c.category === 'SE' && !o.coursework.closed ? 'Opens when the coursework is closed' : null);
  const isOpen = (c: AssessmentComponent) => c.open ?? (ownWindow(c) ? (c.entryNote ?? '').startsWith('Open') : c.category === 'CA' ? o.can.enterCa : o.can.enterSe);
  const editable = (c: AssessmentComponent) => (stageNote(c) ? false : ownWindow(c) ? o.can.submit && isOpen(c) : c.category === 'CA' ? o.can.enterCa : o.can.enterSe);
  const anyEditable = o.components.some((c) => editable(c));
  const entered = (c: AssessmentComponent) => o.rows.filter((r) => { const x = r.scores[String(c.id)]; return x && (x.absent || x.score != null); }).length;
  const below = (c: AssessmentComponent) => o.rows.filter((r) => belowPass(r.scores[String(c.id)]?.score, c.passMark)).length;
  const stageNames = (o.stages ?? []).map((x) => x.name);
  const steps = ['Marks entry', 'Head of Department', ...stageNames, 'Department approved'];
  const passed = o.stageApprovals ?? [];
  const active = { DRAFT: 0, SUBMITTED: 1, HOD_APPROVED: 2 + passed.length, BOARD_APPROVED: steps.length }[o.status];
  const missing = o.rows.filter((r) => r.remark === 'INCOMPLETE').length;
  const hasCa = o.components.some((c) => c.category === 'CA');
  const caComps = o.components.filter((c) => c.category === 'CA');
  const seComps = o.components.filter((c) => c.category === 'SE');
  const cols = (n: number) => ({ xs: '1fr', sm: 'repeat(2, 1fr)', md: 'repeat(3, 1fr)', lg: `repeat(${Math.min(Math.max(n, 3), 5)}, 1fr)` });
  const card = (c: AssessmentComponent) => {
          const open = isOpen(c);
          const n = entered(c);
          const low = below(c);
          return (
            <Card key={c.id} variant="outlined" sx={{ borderTop: 3, borderTopColor: c.category === 'CA' ? 'primary.main' : 'secondary.main' }}>
              <CardContent sx={{ pb: 1, '&:last-child': { pb: 1.5 } }}>
                <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
                  <Box>
                    <Typography sx={{ fontWeight: 700 }}>{c.code ?? c.name}</Typography>
                    <Typography variant="caption" color="text.secondary">{c.code ? c.name : ''}{c.kind && <>{c.code ? ' · ' : ''}{TYPE_LABEL[c.category][c.kind]}</>}{c.plannedWeek ? ` · week ${c.plannedWeek}` : ''}</Typography>
                  </Box>
                  <Chip size="small" label={c.category} color={c.category === 'CA' ? 'primary' : 'secondary'} variant="outlined" />
                </Stack>
                <Typography variant="body2" color="text.secondary">
                  {num(withinOf(Number(c.weight), Number(c.category === 'CA' ? o.caWeight : o.seWeight)))}% of {c.category} ({num(c.weight)}% of total) · out of {num(c.maxScore)}{c.passMark != null && <> · pass {num(c.passMark)}</>}
                </Typography>
                <Typography variant="caption" component="div" color={open ? 'success.main' : 'warning.main'} sx={{ mt: 0.5 }}>
                  {o.plan?.status !== 'APPROVED' ? 'Waiting for the plan\'s approval' : stageNote(c) ?? (ownWindow(c) ? c.entryNote : open ? 'Open (semester dates)' : 'Closed (semester dates)')}
                </Typography>
                <Typography variant="caption" component="div" color="text.secondary">
                  {n} of {o.rows.length} entered{low > 0 && <Box component="span" sx={{ color: 'error.main' }}> · {low} below pass</Box>}
                </Typography>
                {o.status === 'DRAFT' && (o.can.editPlan || o.can.submit || o.can.enterCa || o.can.enterSe) && (
                  <Button size="small" variant={editable(c) ? 'contained' : 'outlined'} disabled={!editable(c) || !o.rows.length} onClick={() => setEntering(c)} sx={{ mt: 1 }} fullWidth>
                    {editable(c) ? (n ? 'Enter / correct marks' : 'Enter marks') : o.plan?.status !== 'APPROVED' ? 'Plan not yet approved' : stageNote(c) ?? 'Marks entry closed'}
                  </Button>
                )}
              </CardContent>
            </Card>
          );
  };
  return (
    <Container maxWidth="xl" disableGutters>
      <Button component={StaffLink} to="/staff/marks" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Marks</Button>
      <PageTitle title={`${o.code} · ${o.title}`}
        subtitle={<>{o.semesterName} {o.academicYear}{!school && <> · {num(o.credits)} credits</>}{o.departmentName && <> · {o.departmentName}</>} · {o.lecturers.map((l) => l.fullName).join(', ') || 'No lecturer allocated'}</>}
        action={<Stack direction="row" spacing={1}>
          <Button component={StaffLink} to={`/staff/teaching/${o.id}`}>Attendance</Button>
          {o.can.assign && <Button startIcon={<GroupIcon />} onClick={() => setAssigning(true)}>Lecturers</Button>}
        </Stack>} />
      <Card sx={{ mb: 2 }}>
        <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
          <Stepper activeStep={active} alternativeLabel>
            {steps.map((s, i) => (
              <Step key={s}><StepLabel optional={
                <Typography variant="caption" color="text.secondary">
                  {i === 0 && o.submittedAt ? `${o.submittedByName}, ${formatDate(o.submittedAt)}` : i === 1 && o.hodAt ? `${o.hodByName}, ${formatDate(o.hodAt)}`
                    : i >= 2 && passed[i - 2] ? `${passed[i - 2].byName}, ${formatDate(passed[i - 2].at)}` : ''}
                </Typography>}>{s}</StepLabel></Step>
            ))}
          </Stepper>
        </CardContent>
      </Card>
      {o.status === 'DRAFT' && o.returnedNote && (
        <Alert severity="warning" sx={{ mb: 2 }}><strong>Returned by {o.returnedByName}{o.returnedAt && `, ${formatDateTime(o.returnedAt)}`}:</strong> {o.returnedNote}</Alert>
      )}
      {o.status === 'DRAFT' && <Alert severity={anyEditable ? 'info' : 'warning'} sx={{ mb: 2 }}>{o.marksWindowNote}</Alert>}
      <ErrorAlert error={act.error ?? send.error} />
      <PlanBar o={o} onEdit={() => setPlanOpen(true)} onChanged={put} />
      {hasCa ? (
        <>
          <CourseworkStage o={o} onChanged={put} />
          <Box sx={{ display: 'grid', gap: 1.5, gridTemplateColumns: cols(caComps.length), mb: 2.5 }}>{caComps.map(card)}</Box>
          <ExamStage o={o} />
          <Box sx={{ display: 'grid', gap: 1.5, gridTemplateColumns: cols(seComps.length), mb: 2 }}>{seComps.map(card)}</Box>
        </>
      ) : (
        <Box sx={{ display: 'grid', gap: 1.5, gridTemplateColumns: cols(o.components.length), mb: 2 }}>{o.components.map(card)}</Box>
      )}

      <Grid container spacing={2}>
        <Grid size={{ xs: 12, xl: 9 }}>
          <Card>
            <CardContent sx={{ pb: 1 }}>
              <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} justifyContent="space-between" alignItems={{ md: 'center' }}>
                <Box>
                  <Typography variant="h6">Assessment plan</Typography>
                  <Typography variant="body2" color="text.secondary">
                    CA {num(o.components.filter((c) => c.category === 'CA').reduce((t, c) => t + Number(c.weight), 0))} · SE {num(o.components.filter((c) => c.category === 'SE').reduce((t, c) => t + Number(c.weight), 0))} · {o.components.length} items
                  </Typography>
                  <Typography variant="caption" color="text.secondary">
                    {o.regulation}: pass marks CA {num(o.caPassMark)} of {num(o.caWeight)}, SE {num(o.sePassMark)} of {num(o.seWeight)}; pass grade {o.gradeBands.filter((b) => b.passing).map((b) => b.grade).slice(-1)[0]} or better
                  </Typography>
                </Box>
                <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
                  <Button size="small" startIcon={<DownloadIcon />} onClick={() => download(`/api/exams/offerings/${o.id}/marks-template`, 'staff', `${o.code} ${o.semesterName} marks.xlsx`)}>Excel</Button>
                  {!school && <Tooltip title="CA in NACTVET's upload template: groups with their weights, items by NACTVET code (contributions), CWA">
                    <Button size="small" startIcon={<DownloadIcon />} onClick={() => download(`/api/exams/offerings/${o.id}/nactvet-ca`, 'staff', `${o.code} ${o.semesterName} CA for NACTVET.xls`)}>NACTVET CA</Button>
                  </Tooltip>}
                  {!school && <Tooltip title="Form 2: Summary of Results for the Module (PDF)">
                    <Button size="small" startIcon={<DownloadIcon />} onClick={() => download(`/api/exams/offerings/${o.id}/form2`, 'staff', `${o.code} ${o.semesterName} Form 2.pdf`)}>Form 2</Button>
                  </Tooltip>}
                  {anyEditable && (
                    <>
                      <Button size="small" startIcon={<UploadIcon />} onClick={() => fileRef.current?.click()} disabled={send.isPending}>Upload</Button>
                      <input ref={fileRef} type="file" hidden accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        onChange={(e) => { const f = e.target.files?.[0]; if (f) send.mutate(f); e.target.value = ''; }} />
                    </>
                  )}
                </Stack>
              </Stack>
            </CardContent>
            <TableContainer sx={{ maxHeight: '62vh' }}>
              <Table size="small" stickyHeader>
                <TableHead><TableRow>
                  <TableCell>Student</TableCell>
                  {o.components.map((c) => <TableCell key={c.id} align="center" sx={{ minWidth: 92 }}><Tooltip title={c.name}><span>{c.code ?? c.name}</span></Tooltip><br /><Typography variant="caption" color="text.secondary">{c.category} · /{num(c.maxScore)}{c.passMark != null && ` · pass ${num(c.passMark)}`}</Typography></TableCell>)}
                  <TableCell align="right">CA /{num(o.caWeight)}</TableCell><TableCell align="right">SE /{num(o.seWeight)}</TableCell>
                  <TableCell align="right">Total</TableCell><TableCell>Grade</TableCell><TableCell>Result</TableCell>
                </TableRow></TableHead>
                <TableBody>
                  {o.rows.map((r) => (
                    <TableRow key={r.moduleRegistrationId} hover>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>
                        <Typography variant="body2" sx={{ fontWeight: 600 }}>{r.registrationNo}</Typography>
                        <Typography variant="caption" color="text.secondary">{r.name} · {pcode(r.programmeCode)}</Typography>
                        {r.caCleared === false && o.coursework?.closed && (
                          <Tooltip title={(r.caReasons ?? []).join('; ')}><Chip size="small" color="error" variant="outlined" label="Not cleared for SE" sx={{ ml: 0.5, height: 18, fontSize: 11 }} /></Tooltip>
                        )}
                        {r.examEligible === false && r.caCleared !== false && <Chip size="small" color="error" variant="outlined" label="Not eligible for exam" sx={{ ml: 0.5, height: 18, fontSize: 11 }} />}
                      </TableCell>
                      {o.components.map((c) => {
                        const v = cellText(r, c.id!);
                        const low = belowPass(r.scores[String(c.id)]?.score, c.passMark);
                        return (
                          <TableCell key={c.id} align="center" sx={{ py: 0.5, color: low ? 'error.main' : undefined, fontWeight: low ? 700 : undefined, bgcolor: low ? 'rgba(211,47,47,0.06)' : undefined }}>
                            <Tooltip title={low ? `Below the pass mark of ${num(c.passMark)}` : ''}><span>{v || '—'}</span></Tooltip>
                          </TableCell>
                        );
                      })}
                      <TableCell align="right">{num(r.caTotal)}</TableCell>
                      <TableCell align="right">{num(r.seTotal)}</TableCell>
                      <TableCell align="right" sx={{ fontWeight: 700 }}>{num(r.total)}</TableCell>
                      <TableCell sx={{ fontWeight: 700 }}>{r.grade ?? '—'}</TableCell>
                      <TableCell>
                        <Tooltip title={r.failReason ?? ''}>
                          <Chip size="small" color={REMARK_COLOUR[r.remark]} label={r.remark === 'INCOMPLETE' ? 'Incomplete' : r.remark.charAt(0) + r.remark.slice(1).toLowerCase()} />
                        </Tooltip>
                      </TableCell>
                    </TableRow>
                  ))}
                  {!o.rows.length && <TableRow><TableCell colSpan={o.components.length + 6}><Typography color="text.secondary" sx={{ py: 1 }}>No students registered for this module.</Typography></TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
            {(anyEditable || o.can.submit) && (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} justifyContent="space-between" alignItems={{ sm: 'center' }} sx={{ p: 2, borderTop: 1, borderColor: 'divider' }}>
                <Typography variant="body2" color="text.secondary">
                  Marks go in one item at a time: use Enter marks on the item while its marks entry is open. Marks below a component's minimum pass show in red: the student fails the module.
                </Typography>
                <Stack direction="row" spacing={1}>
                  {o.can.submit && (
                    <Tooltip title={missing ? `${missing} student${missing === 1 ? ' has' : 's have'} missing marks` : ''}>
                      <span><Button variant="outlined" color="success" disabled={!!missing || act.isPending}
                        onClick={() => { if (window.confirm('Submit these results to the Head of Department? You cannot change them unless they are returned to you.')) act.mutate('submit'); }}>
                        Submit to Head of Department</Button></span>
                    </Tooltip>
                  )}
                </Stack>
              </Stack>
            )}
          </Card>
        </Grid>
        <Grid size={{ xs: 12, xl: 3 }}>
          <Stack spacing={2} direction={{ xs: 'column', md: 'row', xl: 'column' }} sx={{ '& > *': { flex: 1 } }}>
            <Card>
              <CardContent>
                <Typography variant="h6" sx={{ mb: 1 }}>Results so far</Typography>
                <Stack direction="row" spacing={2} sx={{ mb: 1.5 }}>
                  <Box><Typography variant="caption" color="text.secondary">Average</Typography><Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 22 }}>{num(o.stats.mean)}</Typography></Box>
                  <Box><Typography variant="caption" color="text.secondary">Pass rate</Typography><Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 22 }}>{o.stats.passRate == null ? '—' : `${num(o.stats.passRate)}%`}</Typography></Box>
                  <Box><Typography variant="caption" color="text.secondary">Graded</Typography><Typography sx={{ fontFamily: 'Sora', fontWeight: 700, fontSize: 22 }}>{o.stats.graded}/{o.stats.students}</Typography></Box>
                </Stack>
                <GradeBars distribution={o.stats.distribution} passing={o.gradeBands.filter((b) => b.passing).map((b) => b.grade)} />
              </CardContent>
            </Card>
            {o.stats.flags.length > 0 && (
              <Card>
                <CardContent>
                  <Typography variant="h6" sx={{ mb: 1 }}>For the moderator</Typography>
                  <Stack spacing={1}>
                    {o.stats.flags.map((f) => <Stack key={f} direction="row" spacing={1}><FlagIcon fontSize="small" color="warning" /><Typography variant="body2">{f}</Typography></Stack>)}
                  </Stack>
                </CardContent>
              </Card>
            )}
            {(o.can.hodApprove || o.can.boardApprove || o.can.returnToLecturer) && (
              <Card>
                <CardContent>
                  <Typography variant="h6" sx={{ mb: 1 }}>{o.can.boardApprove ? o.waitingAtStage ?? 'Approval' : 'Moderation'}</Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
                    {o.can.hodApprove ? 'Check the marks and the flags, then approve or return them to the lecturer with a comment.'
                      : o.can.boardApprove ? `Record the approval at this stage (${o.waitingAtStage}), or return the results to the lecturer with a comment.` : 'Return the results to the lecturer for correction.'}
                  </Typography>
                  <Stack spacing={1}>
                    {o.can.hodApprove && <Button variant="contained" color="success" onClick={() => act.mutate('hod-approve')} disabled={act.isPending}>Approve results</Button>}
                    {o.can.boardApprove && <Button variant="contained" color="success" onClick={() => act.mutate('approve-stage')} disabled={act.isPending}>Approve: {o.waitingAtStage}</Button>}
                    {o.can.returnToLecturer && <Button color="warning" onClick={() => setReturning(true)}>Return to lecturer</Button>}
                  </Stack>
                </CardContent>
              </Card>
            )}
          </Stack>
        </Grid>
      </Grid>
      <ResitMarksCard offeringId={o.id} />
      {entering && <ItemMarksDialog o={o} c={entering} onClose={() => setEntering(null)} onSaved={(x) => { put(x); setEntering(null); }} />}
      {planOpen && <PlanDialog o={o} onClose={() => setPlanOpen(false)} onSaved={(x) => { put(x); setPlanOpen(false); }} />}
      {assigning && <AssignDialog offering={o} onClose={() => setAssigning(false)} onDone={() => { setAssigning(false); q.refetch(); }} />}
      {returning && <ReturnDialog id={o.id} onClose={() => setReturning(false)} onDone={(x) => { put(x); setReturning(false); }} />}
      {uploadResult && (
        <Dialog open onClose={() => setUploadResult(null)} fullWidth maxWidth="sm">
          <DialogTitle>{uploadResult.errors.length ? 'The file was not applied' : 'Marks uploaded'}</DialogTitle>
          <DialogContent>
            {uploadResult.errors.length ? (
              <>
                <Typography sx={{ mb: 1 }}>Nothing was saved. Correct these rows and upload the file again:</Typography>
                <Box component="ul" sx={{ m: 0, pl: 2 }}>{uploadResult.errors.map((e, i) => <li key={i}>Row {e.row}: {e.message}</li>)}</Box>
              </>
            ) : <Typography>{uploadResult.updated} mark{uploadResult.updated === 1 ? '' : 's'} saved and graded.</Typography>}
          </DialogContent>
          <DialogActions><Button onClick={() => setUploadResult(null)}>OK</Button></DialogActions>
        </Dialog>
      )}
    </Container>
  );
}

export function GradeBars({ distribution, passing }: { distribution: Record<string, number>; passing: string[] }) {
  const max = Math.max(1, ...Object.values(distribution));
  return (
    <Stack spacing={0.75}>
      {Object.entries(distribution).map(([g, n]) => (
        <Stack key={g} direction="row" spacing={1} alignItems="center">
          <Typography variant="body2" sx={{ width: 26, fontWeight: 700 }}>{g}</Typography>
          <Box sx={{ flexGrow: 1, height: 14, bgcolor: 'action.hover', borderRadius: 1, overflow: 'hidden' }}>
            <Box sx={{ width: `${(n / max) * 100}%`, height: '100%', bgcolor: passing.includes(g) ? 'primary.main' : 'error.light' }} />
          </Box>
          <Typography variant="body2" sx={{ width: 20, textAlign: 'right' }}>{n}</Typography>
        </Stack>
      ))}
    </Stack>
  );
}

/** b213: where the module's assessment plan stands, and what the lecturer or the Head of Department can do with it. */
function PlanBar({ o, onEdit, onChanged }: { o: Offering; onEdit: () => void; onChanged: (x: Offering) => void }) {
  const [returning, setReturning] = useState(false);
  const [note, setNote] = useState('');
  const act = useMutation({
    mutationFn: (what: 'submit' | 'approve' | 'return') => api<Offering>(`/api/exams/offerings/${o.id}/plan/${what}`, {
      ...staff, method: 'POST', body: what === 'submit' ? undefined : { note: what === 'return' ? note : null } }),
    onSuccess: (x) => { setReturning(false); setNote(''); onChanged(x); },
  });
  const p = o.plan;
  const status = p?.status ?? 'DRAFT';
  const colour = { DRAFT: 'default', SUBMITTED: 'info', APPROVED: 'success', RETURNED: 'warning' } as const;
  const label = { DRAFT: 'Draft', SUBMITTED: 'With the Head of Department', APPROVED: 'Approved', RETURNED: 'Returned' } as const;
  const text = status === 'APPROVED' ? `Approved by ${p?.decidedByName ?? 'the Head of Department'}${p?.decidedAt ? `, ${formatDate(p.decidedAt)}` : ''}. Marks can be entered.`
    : status === 'SUBMITTED' ? `Submitted by ${p?.submittedByName}${p?.submittedAt ? `, ${formatDate(p.submittedAt)}` : ''}: waiting for the Head of Department's approval.`
      : status === 'RETURNED' ? `Returned by ${p?.decidedByName}: ${p?.note ?? ''}`
        : 'Define the components as the curriculum sets them and submit the plan to the Head of Department. Marks are entered once it is approved.';
  return (
    <Card variant="outlined" sx={{ mb: 1.5 }}>
      <CardContent sx={{ py: 1.25, '&:last-child': { pb: 1.25 } }}>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} alignItems={{ md: 'center' }} justifyContent="space-between">
          <Stack direction="row" spacing={1.5} alignItems="center">
            <Typography variant="subtitle2" sx={{ whiteSpace: 'nowrap' }}>Assessment plan</Typography>
            <Chip size="small" color={colour[status]} label={label[status]} />
            <Typography variant="body2" color={status === 'RETURNED' ? 'warning.main' : 'text.secondary'}>{text}</Typography>
          </Stack>
          <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
            {o.can.editPlan && <Button size="small" variant={status === 'APPROVED' ? 'outlined' : 'contained'} onClick={onEdit}>{status === 'APPROVED' ? 'Change plan' : status === 'SUBMITTED' ? 'Open plan' : 'Define components'}</Button>}
            {p?.canSubmit && <Button size="small" variant="outlined" disabled={act.isPending} onClick={() => act.mutate('submit')}>Submit to HoD</Button>}
            {p?.canDecide && <Button size="small" variant="contained" color="success" disabled={act.isPending} onClick={() => act.mutate('approve')}>Approve plan</Button>}
            {p?.canDecide && <Button size="small" color="warning" onClick={() => setReturning(true)}>Return</Button>}
          </Stack>
        </Stack>
        {status === 'APPROVED' && o.can.editPlan && <Typography variant="caption" color="text.secondary">Changing an approved plan sends it back to the Head of Department for approval.</Typography>}
        <ErrorAlert error={act.error} />
      </CardContent>
      {returning && (
        <Dialog open onClose={() => setReturning(false)} fullWidth maxWidth="sm">
          <DialogTitle>Return the assessment plan · {o.code}</DialogTitle>
          <DialogContent><TextField autoFocus fullWidth multiline minRows={3} sx={{ mt: 1 }} label="What should change?" value={note} onChange={(e) => setNote(e.target.value)} /></DialogContent>
          <DialogActions><Button onClick={() => setReturning(false)}>Cancel</Button>
            <Button variant="contained" color="warning" disabled={!note.trim() || act.isPending} onClick={() => act.mutate('return')}>Return to lecturer</Button></DialogActions>
        </Dialog>
      )}
    </Card>
  );
}

/** Marks for one assessment component, one student per line; only the changed lines are sent. */
/** b215: one stage of marks entry, as a numbered band above its items. */
function StageBand({ n, title, chip, chipColour, children, actions }: {
  n: number; title: string; chip: string; chipColour: 'success' | 'default' | 'info'; children?: React.ReactNode; actions?: React.ReactNode;
}) {
  return (
    <Card variant="outlined" sx={{ mb: 1.5, borderLeft: 4, borderLeftColor: n === 1 ? 'primary.main' : 'secondary.main' }}>
      <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} alignItems={{ md: 'center' }}>
          <Box sx={{ width: 32, height: 32, borderRadius: '50%', flexShrink: 0, display: 'grid', placeItems: 'center', fontWeight: 700, color: 'common.white',
            bgcolor: n === 1 ? 'primary.main' : 'secondary.main' }}>{n}</Box>
          <Box sx={{ flex: 1, minWidth: 0 }}>
            <Stack direction="row" spacing={1} alignItems="center">
              <Typography sx={{ fontWeight: 700 }}>{title}</Typography>
              <Chip size="small" label={chip} color={chipColour} variant={chipColour === 'default' ? 'outlined' : 'filled'} sx={{ fontWeight: 600 }} />
            </Stack>
            {children}
          </Box>
          {actions && <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>{actions}</Stack>}
        </Stack>
      </CardContent>
    </Card>
  );
}

function CourseworkStage({ o, onChanged }: { o: Offering; onChanged: (x: Offering) => void }) {
  const cw: Coursework = o.coursework ?? { closed: false, students: o.rows.length, complete: 0, cleared: 0, canClose: false, canReopen: false, rules: [] };
  const [reopening, setReopening] = useState(false);
  const [note, setNote] = useState('');
  const close = useMutation({
    mutationFn: () => api<Offering>(`/api/exams/offerings/${o.id}/coursework/close`, { ...staff, method: 'POST' }),
    onSuccess: onChanged,
  });
  const reopen = useMutation({
    mutationFn: () => api<Offering>(`/api/exams/offerings/${o.id}/coursework/reopen`, { ...staff, method: 'POST', body: { note: note.trim() || null } }),
    onSuccess: (x) => { setReopening(false); setNote(''); onChanged(x); },
  });
  const pct = cw.students ? Math.round((cw.complete / cw.students) * 100) : 0;
  return (
    <>
      <StageBand n={1} title="Coursework (CA)" chip={cw.closed ? 'Closed' : 'Open'} chipColour={cw.closed ? 'success' : 'info'}
        actions={cw.closed ? (cw.canReopen && <Button size="small" onClick={() => setReopening(true)}>Reopen coursework</Button>) : o.status === 'DRAFT' && (
          <Tooltip title={cw.canClose ? '' : 'Every student needs every coursework mark (ABS for one they missed) before the coursework is closed'}>
            <span><Button size="small" variant="contained" disabled={!cw.canClose || close.isPending}
              onClick={() => { if (window.confirm('Close the coursework? Coursework marks can then no longer change, and semester examination marks open for the students it clears.')) close.mutate(); }}>
              Close coursework</Button></span>
          </Tooltip>
        )}>
        {cw.closed ? (
          <Typography variant="body2" color="text.secondary">
            Closed by {cw.closedByName}{cw.closedAt && `, ${formatDateTime(cw.closedAt)}`}. <strong>{cw.cleared} of {cw.students}</strong> students cleared for the semester examination.
          </Typography>
        ) : (
          <>
            <Typography variant="body2" color="text.secondary">
              Enter every coursework mark first: {cw.complete} of {cw.students} students have them all. Then close the coursework to open the semester examination.
            </Typography>
            <LinearProgress variant="determinate" value={pct} sx={{ mt: 0.75, height: 6, borderRadius: 3, maxWidth: 420 }} color={pct === 100 ? 'success' : 'primary'} />
          </>
        )}
        {cw.rules.length > 0 && (
          <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 0.5 }}>Cleared for the examination: {cw.rules.join(' · ')}</Typography>
        )}
        <ErrorAlert error={close.error ?? reopen.error} />
      </StageBand>
      {reopening && (
        <Dialog open onClose={() => setReopening(false)} fullWidth maxWidth="sm">
          <DialogTitle>Reopen the coursework of {o.code}</DialogTitle>
          <DialogContent>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              The lecturer can then correct coursework marks and close it again. This is possible only while no semester examination mark has been entered.
            </Typography>
            <TextField label="Why (optional)" value={note} onChange={(e) => setNote(e.target.value)} fullWidth multiline minRows={2} slotProps={{ htmlInput: { maxLength: 500 } }} />
          </DialogContent>
          <DialogActions>
            <Button onClick={() => setReopening(false)}>Cancel</Button>
            <Button variant="contained" disabled={reopen.isPending} onClick={() => reopen.mutate()}>Reopen</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  );
}

function ExamStage({ o }: { o: Offering }) {
  const cw = o.coursework;
  const [show, setShow] = useState(false);
  const closed = !!cw?.closed;
  const notCleared = o.rows.filter((r) => r.caCleared === false);
  return (
    <StageBand n={2} title="Semester examination (SE)" chip={closed ? 'Open' : 'Waiting for coursework'} chipColour={closed ? 'success' : 'default'}
      actions={closed && notCleared.length > 0 && <Button size="small" onClick={() => setShow(!show)}>{show ? 'Hide' : 'Show'} not cleared ({notCleared.length})</Button>}>
      <Typography variant="body2" color="text.secondary">
        {closed
          ? <>Examination marks go in for the <strong>{cw?.cleared} cleared</strong> students.{notCleared.length > 0 && <> {notCleared.length} not cleared sit no examination and fail the module on coursework.</>}</>
          : 'Opens when the coursework is closed, for the students whose coursework meets the minimum.'}
      </Typography>
      <Collapse in={show}>
        <Table size="small" sx={{ mt: 1 }}>
          <TableBody>
            {notCleared.map((r) => (
              <TableRow key={r.moduleRegistrationId}>
                <TableCell sx={{ pl: 0, whiteSpace: 'nowrap' }}><Typography variant="body2" sx={{ fontWeight: 600 }}>{r.registrationNo}</Typography><Typography variant="caption" color="text.secondary">{r.name}</Typography></TableCell>
                <TableCell><Typography variant="body2" color="error.main">{(r.caReasons ?? []).join('; ')}</Typography></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Collapse>
    </StageBand>
  );
}

function ItemMarksDialog({ o, c, onClose, onSaved }: { o: Offering; c: AssessmentComponent; onClose: () => void; onSaved: (x: Offering) => void }) {
  const [edits, setEdits] = useState<Record<number, string>>({});
  const eligible = (r: MarksRow) => c.category === 'CA' || (r.examEligible !== false && r.caCleared !== false);
  const save = useMutation({
    mutationFn: () => api<Offering>(`/api/exams/offerings/${o.id}/scores`, {
      ...staff, method: 'PUT', body: {
        entries: Object.entries(edits).map(([reg, v]) => {
          const p = parseCell(v, c.maxScore);
          return { moduleRegistrationId: Number(reg), componentId: c.id, score: p.score ?? null, absent: !!p.absent };
        }),
      },
    }),
    onSuccess: onSaved,
  });
  const dirty = Object.keys(edits).length;
  const invalid = Object.values(edits).some((v) => !parseCell(v, c.maxScore).ok);
  const rows = o.rows;
  const value = (r: MarksRow) => edits[r.moduleRegistrationId] ?? cellText(r, c.id!);
  const low = rows.filter((r) => { const p = parseCell(value(r), c.maxScore); return p.ok && belowPass(p.score, c.passMark); }).length;
  const close = () => { if (!dirty || window.confirm('Close without saving the marks you typed?')) onClose(); };
  const next = (i: number) => {
    const el = document.querySelector<HTMLInputElement>(`input[data-item-row="${i + 1}"]`);
    el?.focus();
    el?.select();
  };
  return (
    <Dialog open onClose={close} fullWidth maxWidth="sm">
      <DialogTitle>{c.code ? `${c.code} · ${c.name}` : c.name} · {o.code}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
          {c.category === 'CA' ? 'Coursework' : 'Examination'}, {num(withinOf(Number(c.weight), Number(c.category === 'CA' ? o.caWeight : o.seWeight)))}% of {c.category} ({num(c.weight)}% of the total mark). Type each mark out of {num(c.maxScore)}, or ABS for absent; Enter moves down; the system weights it.
          {c.passMark != null && <> Pass mark {num(c.passMark)}: a mark below it shows in red and fails the module.</>}
        </Typography>
        {c.entryNote && <Alert severity="info" sx={{ mb: 1, py: 0 }}>{c.entryNote}</Alert>}
        <Table size="small">
          <TableHead><TableRow><TableCell>Student</TableCell><TableCell align="center" sx={{ width: 120 }}>Mark /{num(c.maxScore)}</TableCell></TableRow></TableHead>
          <TableBody paged={false}>
            {rows.map((r, i) => {
              const v = value(r);
              const p = parseCell(v, c.maxScore);
              const below = p.ok && belowPass(p.score, c.passMark);
              return (
                <TableRow key={r.moduleRegistrationId}>
                  <TableCell sx={{ py: 0.5 }}>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{r.registrationNo}</Typography>
                    <Typography variant="caption" color="text.secondary">{r.name}</Typography>
                  </TableCell>
                  <TableCell align="center" sx={{ py: 0.5 }}>
                    {eligible(r) ? (
                      <TextField fullWidth={false} size="small" value={v} error={!p.ok}
                        sx={{ width: 90, '& input': { textAlign: 'center', py: 0.75, color: below ? 'error.main' : undefined, fontWeight: below ? 700 : undefined },
                          '& .MuiOutlinedInput-root': { bgcolor: edits[r.moduleRegistrationId] != null ? 'action.hover' : undefined } }}
                        slotProps={{ htmlInput: { 'data-item-row': i, 'aria-label': `${r.registrationNo} ${c.name}`, inputMode: 'decimal' } }}
                        autoFocus={i === 0}
                        onChange={(e) => {
                          const t = e.target.value;
                          setEdits((x) => { const n = { ...x }; if (t === cellText(r, c.id!)) delete n[r.moduleRegistrationId]; else n[r.moduleRegistrationId] = t; return n; });
                        }}
                        onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); next(i); } }} />
                    ) : r.caCleared === false
                      ? <Tooltip title={(r.caReasons ?? []).join('; ')}><Chip size="small" color="error" variant="outlined" label="Not cleared for SE" /></Tooltip>
                      : <Chip size="small" color="error" variant="outlined" label="Not eligible for exam" />}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions>
        <Typography variant="body2" color={invalid ? 'error' : 'text.secondary'} sx={{ flexGrow: 1, pl: 2 }}>
          {invalid ? `Marks must be 0–${num(c.maxScore)} or ABS` : `${dirty} change${dirty === 1 ? '' : 's'}${c.passMark != null ? ` · ${low} below pass` : ''}`}
        </Typography>
        <Button onClick={close}>Cancel</Button>
        <Button variant="contained" disabled={!dirty || invalid || save.isPending} onClick={() => save.mutate()}>Save marks</Button>
      </DialogActions>
    </Dialog>
  );
}

function ReturnDialog({ id, onClose, onDone }: { id: number; onClose: () => void; onDone: (x: Offering) => void }) {
  const [note, setNote] = useState('');
  const m = useMutation({ mutationFn: () => api<Offering>(`/api/exams/offerings/${id}/return`, { ...staff, method: 'POST', body: { note } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Return to the lecturer</DialogTitle>
      <DialogContent>
        <TextField autoFocus fullWidth multiline minRows={3} sx={{ mt: 1 }} label="What should be checked or corrected?" value={note} onChange={(e) => setNote(e.target.value)} />
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button><Button color="warning" variant="contained" disabled={!note.trim() || m.isPending} onClick={() => m.mutate()}>Return</Button></DialogActions>
    </Dialog>
  );
}

// ============================================================ supplementary and special examination marks (FR-EXM-08)

function ResitMarksCard({ offeringId }: { offeringId: number }) {
  const qc = useQueryClient();
  const key = ['staff', 'resit-marks', offeringId];
  const q = useQuery({ queryKey: key, queryFn: () => api<ResitMarks>(`/api/exams/offerings/${offeringId}/resits`, staff) });
  const [edits, setEdits] = useState<Record<number, string>>({});
  const [returning, setReturning] = useState(false);
  const [note, setNote] = useState('');
  const put = (x: ResitMarks) => { qc.setQueryData(key, x); setEdits({}); };
  const save = useMutation({
    mutationFn: () => api<ResitMarks>(`/api/exams/offerings/${offeringId}/resits`, { ...staff, method: 'PUT', body: {
      entries: Object.entries(edits).map(([id, v]) => {
        const abs = v.trim().toUpperCase() === 'ABS';
        return { resitId: Number(id), score: abs || v.trim() === '' ? null : Number(v), absent: abs };
      }) } }),
    onSuccess: put,
  });
  const act = useMutation({
    mutationFn: (what: 'submit' | 'approve' | 'return') => api<ResitMarks>(`/api/exams/offerings/${offeringId}/resits/${what}`, { ...staff, method: 'POST',
      body: what === 'return' ? { note } : undefined }),
    onSuccess: (x) => { put(x); setReturning(false); qc.invalidateQueries({ queryKey: ['staff', 'resit-session'] }); },
  });
  const r = q.data;
  if (!r || !r.rows.length) return null;
  const bad = Object.values(edits).some((v) => { const t = v.trim().toUpperCase(); if (t === 'ABS' || t === '') return false; const n = Number(t); return Number.isNaN(n) || n < 0 || n > 100; });
  const dirty = Object.keys(edits).length > 0;
  const missing = r.rows.filter((x) => x.paid && (!x.remark || x.remark === 'INCOMPLETE')).length;
  return (
    <Card sx={{ mt: 2, borderTop: 3, borderColor: 'warning.main' }}>
      <CardContent sx={{ pb: 1 }}>
        <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={1}>
          <Box>
            <Typography variant="h6">Supplementary and special examinations</Typography>
            <Typography variant="body2" color="text.secondary">
              Coursework is carried from the first attempt; the resit (out of 100) replaces the examination at {num(r.seWeight)}%.
              {r.suppMaxGrade && ` A supplementary grade is capped at ${r.suppMaxGrade}.`} Marks can be entered once the student has paid.
            </Typography>
          </Box>
          <Chip sx={{ alignSelf: { md: 'flex-start' } }} color={r.status === 'APPROVED' ? 'success' : r.status === 'SUBMITTED' ? 'info' : 'default'}
            label={{ DRAFT: 'With lecturer', SUBMITTED: 'With Head of Department', APPROVED: `Approved${r.approvedByName ? ` by ${r.approvedByName}` : ''}` }[r.status]} />
        </Stack>
        {r.returnedNote && r.status === 'DRAFT' && <Alert severity="warning" sx={{ mt: 1 }}><strong>Returned:</strong> {r.returnedNote}</Alert>}
      </CardContent>
      <TableContainer>
        <Table size="small">
          <TableHead><TableRow>
            <TableCell>Student</TableCell><TableCell>Resit</TableCell><TableCell>First attempt</TableCell><TableCell align="right">CA</TableCell>
            <TableCell align="center">Resit exam /100</TableCell><TableCell align="right">SE</TableCell><TableCell align="right">Total</TableCell><TableCell>Grade</TableCell><TableCell>Result</TableCell>
          </TableRow></TableHead>
          <TableBody paged={false}>
            {r.rows.map((x) => {
              const value = edits[x.resitId] ?? (x.absent ? 'ABS' : x.score == null ? '' : String(Number(x.score)));
              return (
                <TableRow key={x.resitId}>
                  <TableCell><Typography variant="body2" sx={{ fontWeight: 600 }}>{x.registrationNo}</Typography><Typography variant="caption" color="text.secondary">{x.name}</Typography></TableCell>
                  <TableCell>{x.kind === 'SPECIAL' ? 'Special' : 'Supplementary'}</TableCell>
                  <TableCell>{x.firstGrade ?? '—'}</TableCell>
                  <TableCell align="right">{num(x.caTotal)}</TableCell>
                  <TableCell align="center">
                    {!x.paid ? <Chip size="small" variant="outlined" color="warning" label="Not paid" />
                      : r.canEnter ? <TextField fullWidth={false} size="small" value={value} sx={{ width: 76, '& input': { textAlign: 'center', py: 0.75 } }}
                        slotProps={{ htmlInput: { 'aria-label': `${x.registrationNo} resit` } }}
                        onChange={(e) => setEdits({ ...edits, [x.resitId]: e.target.value })} />
                      : (value || '—')}
                  </TableCell>
                  <TableCell align="right">{num(x.seTotal)}</TableCell>
                  <TableCell align="right" sx={{ fontWeight: 700 }}>{num(x.total)}</TableCell>
                  <TableCell sx={{ fontWeight: 700 }}>{x.grade ?? '—'}{x.capped && <Tooltip title="Capped: a supplementary grade cannot be higher"><Chip size="small" label="capped" sx={{ ml: 0.5, height: 18 }} /></Tooltip>}</TableCell>
                  <TableCell>{x.remark && <Tooltip title={x.failReason ?? ''}><Chip size="small" color={REMARK_COLOUR[x.remark as keyof typeof REMARK_COLOUR] ?? 'default'}
                    label={x.remark.charAt(0) + x.remark.slice(1).toLowerCase()} /></Tooltip>}</TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      </TableContainer>
      <ErrorAlert error={save.error ?? act.error} />
      {(r.canEnter || r.canApprove || r.canReturn) && (
        <Stack direction="row" spacing={1} justifyContent="flex-end" sx={{ p: 2, borderTop: 1, borderColor: 'divider' }}>
          {r.canEnter && <Button variant="contained" disabled={!dirty || bad || save.isPending} onClick={() => save.mutate()}>Save resit marks</Button>}
          {r.canSubmit && <Button variant="outlined" color="success" disabled={dirty || missing > 0 || act.isPending} onClick={() => act.mutate('submit')}>Submit to Head of Department</Button>}
          {r.canReturn && <Button color="warning" onClick={() => setReturning(true)}>Return to lecturer</Button>}
          {r.canApprove && <Button variant="contained" color="success" disabled={act.isPending} onClick={() => act.mutate('approve')}>Approve resit marks</Button>}
        </Stack>
      )}
      {returning && (
        <Dialog open onClose={() => setReturning(false)} fullWidth maxWidth="sm">
          <DialogTitle>Return the resit marks</DialogTitle>
          <DialogContent><TextField autoFocus fullWidth multiline minRows={2} sx={{ mt: 1 }} label="What should be corrected?" value={note} onChange={(e) => setNote(e.target.value)} /></DialogContent>
          <DialogActions><Button onClick={() => setReturning(false)}>Cancel</Button><Button color="warning" variant="contained" disabled={!note.trim()} onClick={() => act.mutate('return')}>Return</Button></DialogActions>
        </Dialog>
      )}
    </Card>
  );
}
