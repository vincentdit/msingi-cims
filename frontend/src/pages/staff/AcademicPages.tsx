import AddIcon from '@mui/icons-material/Add';
import { ownDepartments } from '../../components/departments';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import LockIcon from '@mui/icons-material/LockOutlined';
import EditIcon from '@mui/icons-material/EditOutlined';
import UploadIcon from '@mui/icons-material/UploadFile';
import DownloadIcon from '@mui/icons-material/Download';
import {
  Alert, Autocomplete, Box, Button, Card, CardActionArea, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle,
  Checkbox, Divider, FormControlLabel, IconButton, MenuItem, Stack, Switch, Tab, Table, TableCell, TableContainer, TableHead, TableRow,
  Tabs, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { api, download, formatDate, formatDateTime, formatTzs, uploadForm } from '../../api/client';
import {
  ALMANAC_AUDIENCES, CALENDAR_EVENT_KINDS, type AcademicCalendar, type AcademicYear, type CalendarEvent, type CourseModule, type Curriculum,
  type CurriculumModuleSlot, type CurriculumSummary, type Department, type ElectiveRule, type Intake, type Programme, type Semester,
} from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle, humanise, statusColour } from '../../components/common';
import { StaffLink } from '../../components/StaffLink';
import NactvetCurriculumDialog from './NactvetCurriculumDialog';
import { pcode } from '../../components/programmeCodes';
import { RemarkField } from '../../components/RemarkField';
import { CATEGORIES, CATEGORY_HELP, CATEGORY_LABEL, CATEGORY_ORDER, type ModuleCategory } from '../../components/moduleCategories';

const staff = { realm: 'staff' as const };

export const AUDIENCE_LABEL: Record<string, string> = { ALL: 'Everyone', STAFF: 'Staff only', STUDENTS: 'Students and staff' };
const AUDIENCE_HELP: Record<string, string> = {
  ALL: 'Also on the public site once the almanac is published',
  STAFF: 'Only staff see it',
  STUDENTS: 'On the student portal once published; not on the public site',
};
const CALENDAR_EDITORS = ['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC'];
const PREPARERS = ['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC', 'HEAD_OF_DEPARTMENT', 'PROGRAMME_COORDINATOR'];
const WINDOW_LABEL = { OPEN: 'Registration open', LATE: 'Late registration', NOT_OPEN: 'Not open yet', CLOSED: 'Registration closed' } as const;
const WINDOW_COLOUR = { OPEN: 'success', LATE: 'warning', NOT_OPEN: 'default', CLOSED: 'default' } as const;
const num = (n: number) => Number(n).toLocaleString('en-GB', { maximumFractionDigits: 1 });

function useRoles() {
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  return (allowed: string[]) => roles.some((r) => allowed.includes(r));
}

export function useYears() {
  return useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
}

export function useIntakes() {
  return useQuery({ queryKey: ['staff', 'intakes'], queryFn: () => api<Intake[]>('/api/academic/intakes', staff) });
}

/** The year to show first: the current one, otherwise the latest. */
function defaultYear(years?: AcademicYear[]) {
  if (!years?.length) return undefined;
  return (years.find((y) => y.current) ?? [...years].sort((a, b) => b.startDate.localeCompare(a.startDate))[0]).id;
}

// ============================================================ academic calendar (FR-ACA-04)

type SemesterForm = Omit<Semester, 'id' | 'academicYear' | 'window' | 'lateRegistrationCloses' | 'marksEntryOpens' | 'marksEntryCloses' | 'lateRegistrationFee'>
  & { id?: number; lateRegistrationCloses: string; marksEntryOpens: string; marksEntryCloses: string; lateRegistrationFee: string };
export type EventForm = { id?: number; academicYearId: number; semesterId: string; kind: string; title: string; startDate: string; endDate: string;
  audience: string; venue: string; responsible: string; description: string };

/** A new entry for a year: everyone sees it unless set otherwise. */
export const newEvent = (academicYearId: number, kind = 'TEACHING'): EventForm =>
  ({ academicYearId, semesterId: '', kind, title: '', startDate: '', endDate: '', audience: 'ALL', venue: '', responsible: '', description: '' });

export const eventForm = (e: CalendarEvent | (Omit<CalendarEvent, 'id' | 'academicYearId'> & { id: number; academicYearId: number })): EventForm => ({
  id: e.id, academicYearId: e.academicYearId, semesterId: e.semesterId ? String(e.semesterId) : '', kind: e.kind, title: e.title, startDate: e.startDate,
  endDate: e.endDate, audience: e.audience ?? 'ALL', venue: e.venue ?? '', responsible: e.responsible ?? '', description: e.description ?? '',
});

export function CalendarPage() {
  const qc = useQueryClient();
  const can = useRoles();
  const canEdit = can(CALENDAR_EDITORS);
  const years = useYears();
  const [yearId, setYearId] = useState<number>();
  const [importing, setImporting] = useState(false);
  useEffect(() => { if (!yearId) setYearId(defaultYear(years.data)); }, [years.data, yearId]);
  const cal = useQuery({
    queryKey: ['staff', 'calendar', yearId], enabled: !!yearId,
    queryFn: () => api<AcademicCalendar>(`/api/academic/calendar?academicYearId=${yearId}`, staff),
  });
  const [sem, setSem] = useState<SemesterForm | null>(null);
  const [ev, setEv] = useState<EventForm | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff', 'calendar'] });
  const del = useMutation({ mutationFn: (id: number) => api(`/api/academic/calendar-events/${id}`, { ...staff, method: 'DELETE' }), onSuccess: refresh });
  const year = years.data?.find((y) => y.id === yearId);
  const nextNo = (cal.data?.semesters.length ?? 0) + 1;
  const intakes = useIntakes();
  const setupNeeded = (years.data && !years.data.length) || years.data?.some((y) => y.current && !y.intakes?.length);
  const setup = (years.data && intakes.data) ? <YearsAndIntakes years={years.data} intakes={intakes.data} canEdit={canEdit} /> : null;

  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Academic calendar" subtitle="Semesters with their registration windows, and the key dates of the year."
        action={
          <TextField fullWidth={false} select size="small" label="Academic year" value={yearId ?? ''} onChange={(e) => setYearId(Number(e.target.value))} sx={{ minWidth: 180 }}>
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={y.id}>{y.code}{y.current ? ' (current)' : ''}</MenuItem>)}
          </TextField>
        } />
      <ErrorAlert error={years.error ?? intakes.error ?? cal.error ?? del.error} />
      {setupNeeded && <Box sx={{ mb: 3 }}>{setup}</Box>}
      {cal.isLoading && <Loading />}
      {cal.data && year && (
        <Stack spacing={3}>
          <Box>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
              <Typography variant="h6">Semesters</Typography>
              {canEdit && nextNo <= 3 && (
                <Button startIcon={<AddIcon />} onClick={() => setSem({
                  academicYearId: year.id, semesterNo: nextNo, name: `Semester ${nextNo}`, startDate: '', endDate: '',
                  registrationOpens: '', registrationCloses: '', lateRegistrationCloses: '', marksEntryOpens: '', marksEntryCloses: '',
                  lateRegistrationFee: '',
                })}>Add semester</Button>
              )}
            </Stack>
            {!cal.data.semesters.length && <Alert severity="info">No semesters for {year.code} yet. Students can register for a semester once it is set up here.</Alert>}
            <Grid container spacing={2}>
              {cal.data.semesters.map((s) => (
                <Grid key={s.id} size={{ xs: 12, md: 6 }}>
                  <Card sx={{ height: '100%' }}>
                    <CardContent>
                      <Stack direction="row" alignItems="center" spacing={1}>
                        <Typography variant="h6" sx={{ flexGrow: 1 }}>{s.name}</Typography>
                        <Chip size="small" color={WINDOW_COLOUR[s.window]} label={WINDOW_LABEL[s.window]} />
                        {canEdit && <Tooltip title="Edit"><IconButton size="small" onClick={() => setSem({ ...s, lateRegistrationCloses: s.lateRegistrationCloses ?? '', marksEntryOpens: s.marksEntryOpens ?? '', marksEntryCloses: s.marksEntryCloses ?? '',
                          lateRegistrationFee: s.lateRegistrationFee ? String(s.lateRegistrationFee) : '' })}><EditIcon fontSize="small" /></IconButton></Tooltip>}
                      </Stack>
                      <Typography color="text.secondary">{formatDate(s.startDate)} – {formatDate(s.endDate)}</Typography>
                      <Divider sx={{ my: 1.5 }} />
                      <Typography variant="body2"><strong>Registration:</strong> {formatDate(s.registrationOpens)} – {formatDate(s.registrationCloses)}</Typography>
                      <Typography variant="body2" color="text.secondary">
                        {s.lateRegistrationCloses ? `Late registration until ${formatDate(s.lateRegistrationCloses)}` : 'No late registration period'}
                        {s.lateRegistrationCloses && (s.lateRegistrationFee > 0 ? ` · late fee ${formatTzs(s.lateRegistrationFee)}` : ' · no late fee')}
                      </Typography>
                      <Typography variant="body2" sx={{ mt: 0.5 }}><strong>Examination marks:</strong>{' '}
                        {s.marksEntryOpens ? `${formatDate(s.marksEntryOpens)} – ${s.marksEntryCloses ? formatDate(s.marksEntryCloses) : 'open-ended'}` : 'not opened yet'}</Typography>
                    </CardContent>
                  </Card>
                </Grid>
              ))}
            </Grid>
          </Box>

          <Box>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
              <Typography variant="h6">Key dates</Typography>
              {canEdit && (
                <Stack direction="row" spacing={1}>
                  <Button startIcon={<UploadIcon />} onClick={() => setImporting(true)}>Import key dates</Button>
                  <Button startIcon={<AddIcon />} onClick={() => setEv(newEvent(year.id))}>Add date</Button>
                </Stack>
              )}
              {importing && <ImportKeyDatesDialog yearId={year.id} yearCode={year.code} startDate={year.startDate} endDate={year.endDate}
                onClose={() => { setImporting(false); qc.invalidateQueries({ queryKey: ['staff', 'calendar'] }); }} />}
            </Stack>
            <TableContainer component={Card}>
              <Table size="small">
                <TableHead><TableRow><TableCell>Dates</TableCell><TableCell>What</TableCell><TableCell>Kind</TableCell><TableCell>Semester</TableCell>{canEdit && <TableCell />}</TableRow></TableHead>
                <TableBody>
                  {cal.data.events.map((e) => (
                    <TableRow key={e.id} hover>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(e.startDate)}{e.endDate !== e.startDate && <> – {formatDate(e.endDate)}</>}</TableCell>
                      <TableCell>{e.title}</TableCell>
                      <TableCell><Chip size="small" variant="outlined" label={humanise(e.kind)} /></TableCell>
                      <TableCell>{e.semesterName ?? 'Whole year'}</TableCell>
                      {canEdit && (
                        <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                          <IconButton size="small" aria-label="Edit" onClick={() => setEv(eventForm(e))}><EditIcon fontSize="small" /></IconButton>
                          <IconButton size="small" aria-label="Delete" onClick={() => { if (window.confirm(`Delete "${e.title}"?`)) del.mutate(e.id); }}><DeleteIcon fontSize="small" /></IconButton>
                        </TableCell>
                      )}
                    </TableRow>
                  ))}
                  {!cal.data.events.length && <TableRow><TableCell colSpan={5}><Typography color="text.secondary" sx={{ py: 1 }}>No key dates yet: add teaching weeks, examinations, results and holidays.</Typography></TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          </Box>
        </Stack>
      )}
      {!setupNeeded && setup && <Box sx={{ mt: 4 }}>{setup}</Box>}
      {sem && year && <SemesterDialog form={sem} year={year} onClose={() => setSem(null)} onSaved={() => { setSem(null); refresh(); }} />}
      {ev && cal.data && <EventDialog form={ev} semesters={cal.data.semesters} onClose={() => setEv(null)} onSaved={() => { setEv(null); refresh(); }} />}
    </Container>
  );
}

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

/** NACTVET's two intakes, offered for a college's first year. */
const STANDARD_INTAKES = [
  { code: 'SEPTEMBER', name: 'September', startMonth: 9 },
  { code: 'MARCH', name: 'March', startMonth: 3 },
];

const pad2 = (n: number) => String(n).padStart(2, '0');
const codeValid = (code: string) => /^\d{4}\/\d{4}$/.test(code) && Number(code.slice(5)) === Number(code.slice(0, 4)) + 1;
/** The day a year after, less one: the end of a year that starts on {@code start}. */
function yearEnd(start: string) {
  const d = new Date(`${start}T00:00:00Z`);
  d.setUTCFullYear(d.getUTCFullYear() + 1);
  d.setUTCDate(d.getUTCDate() - 1);
  return d.toISOString().slice(0, 10);
}

type YearForm = { id?: number; code: string; startDate: string; endDate: string; current: boolean; intakes?: AcademicYear['intakes'] };
type IntakeForm = { id?: number; code: string; name: string; startMonth: number; active: boolean };
/** A line of the year dialog: an intake of the college's list, or a new one by name. */
type IntakeLine = { key: string; intakeId?: number; name: string; month: number; on: boolean; startDate: string; dateTouched: boolean };

/** The year after the latest one, or the one running now when there is none. */
function suggestYear(years: AcademicYear[]): YearForm {
  const latest = [...years].sort((a, b) => b.startDate.localeCompare(a.startDate))[0];
  const now = new Date();
  const first = latest ? Number(latest.code.slice(0, 4)) + 1 : (now.getMonth() >= 6 ? now.getFullYear() : now.getFullYear() - 1);
  return { code: `${first}/${first + 1}`, startDate: '', endDate: '', current: !years.length };
}

/**
 * When an intake starts in a year: as it did the year before, a year on; otherwise the first of its month, July to December in
 * the first calendar year of the code (September 2026 in 2026/2027) and January to June in the second (March 2027).
 */
function defaultStart(code: string, intakeId: number | undefined, month: number, years: AcademicYear[]) {
  const first = Number(code.slice(0, 4));
  const before = years.find((y) => y.code === `${first - 1}/${first}`)?.intakes?.find((i) => i.intakeId === intakeId);
  if (before) return `${Number(before.startDate.slice(0, 4)) + 1}${before.startDate.slice(4)}`;
  return `${month >= 7 ? first : first + 1}-${pad2(month)}-01`;
}

function intakeLines(form: YearForm, years: AcademicYear[], intakes: Intake[]): IntakeLine[] {
  const code = codeValid(form.code) ? form.code : '2026/2027';
  if (!intakes.length) {
    return STANDARD_INTAKES.map((x) => ({ key: x.code, name: x.name, month: x.startMonth, on: true,
      startDate: defaultStart(code, undefined, x.startMonth, years), dateTouched: false }));
  }
  return [...intakes].sort((a, b) => ((a.startMonth + 5) % 12) - ((b.startMonth + 5) % 12)).map((i) => {
    const linked = form.intakes?.find((x) => x.intakeId === i.id);
    const on = form.id ? !!linked || (!form.intakes?.length && i.active) : i.active;
    return { key: String(i.id), intakeId: i.id, name: i.name, month: i.startMonth, on,
      startDate: linked?.startDate ?? defaultStart(code, i.id, i.startMonth, years), dateTouched: !!linked };
  });
}

/**
 * The academic years that admission windows, fees, registration and reports are tied to, each set together with the intakes it
 * takes and the day each one starts.
 */
function YearsAndIntakes({ years, intakes, canEdit }: { years: AcademicYear[]; intakes: Intake[]; canEdit: boolean }) {
  const [year, setYear] = useState<YearForm | null>(null);
  const [intake, setIntake] = useState<IntakeForm | null>(null);
  const sorted = [...years].sort((a, b) => b.startDate.localeCompare(a.startDate));
  return (
    <Card variant="outlined">
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center">
          <Typography variant="h6">Academic years and intakes</Typography>
          {canEdit && <Button startIcon={<AddIcon />} onClick={() => setYear(suggestYear(years))}>Add year</Button>}
        </Stack>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Admission windows, fee structures, registration and reports belong to an academic year and an intake. Set each year with the intakes it takes and the day each one starts.
        </Typography>
        {!canEdit && !years.length && (
          <Alert severity="info" sx={{ mb: 2 }}>The institution administrator or the Deputy Principal (Academic) adds academic years and their intakes.</Alert>
        )}
        {!years.length ? <Alert severity="warning">No academic year yet. Add one, with its intakes, before creating an admission window.</Alert> : (
          <TableContainer>
            <Table size="small">
              <TableHead><TableRow><TableCell>Year</TableCell><TableCell>Intakes</TableCell><TableCell>From</TableCell><TableCell>To</TableCell><TableCell />{canEdit && <TableCell />}</TableRow></TableHead>
              <TableBody>
                {sorted.map((y) => (
                  <TableRow key={y.id}>
                    <TableCell sx={{ fontWeight: 600 }}>{y.code}</TableCell>
                    <TableCell>
                      {y.intakes?.length ? (
                        <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                          {y.intakes.map((i) => <Chip key={i.intakeId} size="small" variant="outlined" label={`${i.name} · ${formatDate(i.startDate)}`} />)}
                        </Stack>
                      ) : <Typography variant="body2" color="warning.main">No intake set</Typography>}
                    </TableCell>
                    <TableCell>{formatDate(y.startDate)}</TableCell>
                    <TableCell>{formatDate(y.endDate)}</TableCell>
                    <TableCell>{y.current && <Chip size="small" color="success" label="Current" />}</TableCell>
                    {canEdit && <TableCell align="right"><IconButton size="small" aria-label={`Edit ${y.code}`} onClick={() => setYear({ ...y })}><EditIcon fontSize="small" /></IconButton></TableCell>}
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        {canEdit && intakes.length > 0 && (
          <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap" sx={{ mt: 2 }}>
            <Typography variant="body2" color="text.secondary">Intake names:</Typography>
            {intakes.map((i) => (
              <Chip key={i.id} size="small" label={i.active ? i.name : `${i.name} (not in use)`} onClick={() => setIntake({ ...i })}
                onDelete={() => setIntake({ ...i })} deleteIcon={<EditIcon />} sx={{ opacity: i.active ? 1 : 0.6 }} />
            ))}
          </Stack>
        )}
      </CardContent>
      {year && <YearDialog key={year.id ?? year.code} form={year} years={years} intakes={intakes} onClose={() => setYear(null)}
        onEdit={(y) => setYear({ ...y })} />}
      {intake && <IntakeDialog form={intake} onClose={() => setIntake(null)} />}
    </Card>
  );
}

function YearDialog({ form, years, intakes, onClose, onEdit }: {
  form: YearForm; years: AcademicYear[]; intakes: Intake[]; onClose: () => void; onEdit: (y: AcademicYear) => void;
}) {
  const qc = useQueryClient();
  const [code, setCode] = useState(form.code);
  const [current, setCurrent] = useState(form.current);
  const [lines, setLines] = useState<IntakeLine[]>(() => intakeLines(form, years, intakes));
  const [dates, setDates] = useState(form.id ? { startDate: form.startDate, endDate: form.endDate } : null);
  const codeOk = codeValid(code);
  const existing = !form.id ? years.find((y) => y.code === code) : undefined;
  const chosen = lines.filter((l) => l.on);
  const firstStart = chosen.map((l) => l.startDate).filter(Boolean).sort()[0] ?? '';
  const startDate = dates?.startDate ?? firstStart;
  const endDate = dates?.endDate ?? (firstStart ? yearEnd(firstStart) : '');
  const outside = (l: IntakeLine) => !!l.startDate && !!startDate && !!endDate && (l.startDate < startDate || l.startDate > endDate);

  const changeCode = (v: string) => {
    setCode(v);
    if (codeValid(v)) {
      setLines((ls) => ls.map((l) => (l.dateTouched ? l : { ...l, startDate: defaultStart(v, l.intakeId, l.month, years) })));
    }
  };
  const line = (key: string, change: Partial<IntakeLine>) => setLines((ls) => ls.map((l) => (l.key === key ? { ...l, ...change } : l)));
  const addLine = () => setLines((ls) => [...ls, { key: `new-${ls.length}`, name: '', month: 1, on: true, startDate: '', dateTouched: true }]);

  const save = useMutation({
    mutationFn: () => api<AcademicYear>(form.id ? `/api/academic/years/${form.id}` : '/api/academic/years', { ...staff, method: form.id ? 'PUT' : 'POST', body: {
      code, startDate, endDate, current,
      intakes: chosen.map((l) => ({ intakeId: l.intakeId ?? null, name: l.name.trim(), startDate: l.startDate })),
    } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff', 'years'] }); qc.invalidateQueries({ queryKey: ['staff', 'intakes'] }); onClose(); },
  });
  const otherCurrent = years.find((y) => y.current && y.id !== form.id);
  const linesOk = chosen.length > 0 && chosen.every((l) => l.startDate && l.name.trim().length >= 2 && !outside(l));
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <form onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
        <DialogTitle>{form.id ? `Edit ${form.code}` : 'New academic year'}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <TextField required label="Academic year" value={code} onChange={(e) => changeCode(e.target.value.trim())} placeholder="2026/2027"
              error={!!code && !codeOk} helperText={code && !codeOk ? 'Two consecutive years, e.g. 2026/2027' : 'e.g. 2026/2027'} />
            {existing && (
              <Alert severity="info" action={<Button color="inherit" size="small" onClick={() => onEdit(existing)}>Edit {existing.code}</Button>}>
                {existing.code} already exists. Edit it to change its intakes or dates.
              </Alert>
            )}
            <Box>
              <Typography variant="subtitle2">Intakes in this year</Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>Tick the intakes the college takes in {codeOk ? code : 'the year'} and the day each one starts.</Typography>
              <Stack spacing={1}>
                {lines.map((l) => (
                  <Stack key={l.key} direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }}>
                    {l.intakeId || STANDARD_INTAKES.some((x) => x.code === l.key) ? (
                      <FormControlLabel sx={{ minWidth: 170, mr: 0 }} control={<Switch checked={l.on} onChange={(e) => line(l.key, { on: e.target.checked })} />} label={l.name} />
                    ) : (
                      <Stack direction="row" alignItems="center" sx={{ minWidth: 170 }}>
                        <Switch checked={l.on} onChange={(e) => line(l.key, { on: e.target.checked })} slotProps={{ input: { 'aria-label': 'Take this new intake' } }} />
                        <TextField fullWidth={false} size="small" label="New intake" value={l.name} placeholder="e.g. June" onChange={(e) => line(l.key, { name: e.target.value })} sx={{ width: 130 }} />
                      </Stack>
                    )}
                    <TextField size="small" type="date" label="Starts" value={l.startDate} disabled={!l.on} required={l.on}
                      onChange={(e) => line(l.key, { startDate: e.target.value, dateTouched: true, month: Number(e.target.value.slice(5, 7)) || l.month })}
                      error={l.on && outside(l)} helperText={l.on && outside(l) ? 'Outside the year' : undefined}
                      slotProps={{ inputLabel: { shrink: true } }} sx={{ flex: 1 }} />
                  </Stack>
                ))}
              </Stack>
              <Button size="small" startIcon={<AddIcon />} onClick={addLine} sx={{ mt: 1 }}>Another intake</Button>
            </Box>
            {dates ? (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                <DateField label="Year starts" value={dates.startDate} onChange={(v) => setDates({ ...dates, startDate: v })} />
                <DateField label="Year ends" value={dates.endDate} onChange={(v) => setDates({ ...dates, endDate: v })} />
              </Stack>
            ) : (
              <Alert severity="info" icon={false} action={<Button color="inherit" size="small" disabled={!firstStart} onClick={() => setDates({ startDate, endDate })}>Change</Button>}>
                {firstStart ? <>The year runs from <b>{formatDate(startDate)}</b> to <b>{formatDate(endDate)}</b>, twelve months from its first intake.</>
                  : 'Choose an intake and its start date.'}
              </Alert>
            )}
            <FormControlLabel control={<Switch checked={current} onChange={(e) => setCurrent(e.target.checked)} />}
              label={otherCurrent && current ? `Current year (instead of ${otherCurrent.code})` : 'Current year'} />
          </Stack>
          <ErrorAlert error={save.error} />
        </DialogContent>
        <DialogActions><Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={!codeOk || !!existing || !linesOk || !startDate || !endDate || endDate <= startDate || save.isPending}>Save</Button></DialogActions>
      </form>
    </Dialog>
  );
}

/** Renames an intake, or stops new windows choosing it. Intakes are added with a year. */
function IntakeDialog({ form, onClose }: { form: IntakeForm; onClose: () => void }) {
  const qc = useQueryClient();
  const [f, setF] = useState(form);
  const save = useMutation({
    mutationFn: () => api<Intake>(`/api/academic/intakes/${f.id}`, { ...staff, method: 'PUT', body: f }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff', 'intakes'] }); qc.invalidateQueries({ queryKey: ['staff', 'years'] }); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <form onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
        <DialogTitle>Edit {form.name} intake</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <TextField required label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
            <TextField select label="Usually starts in" value={f.startMonth} onChange={(e) => setF({ ...f, startMonth: Number(e.target.value) })}>
              {MONTHS.map((m, i) => <MenuItem key={m} value={i + 1}>{m}</MenuItem>)}
            </TextField>
            <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />}
              label={f.active ? 'In use' : 'Not in use (new windows cannot choose it)'} />
          </Stack>
          <ErrorAlert error={save.error} />
        </DialogContent>
        <DialogActions><Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={!f.name.trim() || save.isPending}>Save</Button></DialogActions>
      </form>
    </Dialog>
  );
}

function DateField({ label, value, onChange, required = true, helper }: { label: string; value: string; onChange: (v: string) => void; required?: boolean; helper?: string }) {
  return <TextField type="date" label={label} value={value} onChange={(e) => onChange(e.target.value)} required={required} fullWidth helperText={helper}
    slotProps={{ inputLabel: { shrink: true } }} />;
}

function SemesterDialog({ form: initial, year, onClose, onSaved }: { form: SemesterForm; year: AcademicYear; onClose: () => void; onSaved: () => void }) {
  const [f, setF] = useState(initial);
  const set = (k: keyof SemesterForm) => (v: string) => setF({ ...f, [k]: v });
  const save = useMutation({
    mutationFn: () => api<Semester>(f.id ? `/api/academic/semesters/${f.id}` : '/api/academic/semesters', {
      ...staff, method: f.id ? 'PUT' : 'POST', body: { ...f, lateRegistrationCloses: f.lateRegistrationCloses || null, marksEntryOpens: f.marksEntryOpens || null, marksEntryCloses: f.marksEntryCloses || null,
        lateRegistrationFee: f.lateRegistrationFee ? Number(f.lateRegistrationFee) : 0 },
    }),
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <form onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
        <DialogTitle>{f.id ? `Edit ${initial.name}` : 'New semester'} · {year.code}</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid size={4}><TextField select fullWidth label="Number" value={f.semesterNo} onChange={(e) => setF({ ...f, semesterNo: Number(e.target.value), name: `Semester ${e.target.value}` })}>
              {[1, 2, 3].map((n) => <MenuItem key={n} value={n}>{n}</MenuItem>)}</TextField></Grid>
            <Grid size={8}><TextField fullWidth required label="Name" value={f.name} onChange={(e) => set('name')(e.target.value)} /></Grid>
            <Grid size={6}><DateField label="Teaching starts" value={f.startDate} onChange={set('startDate')} /></Grid>
            <Grid size={6}><DateField label="Semester ends" value={f.endDate} onChange={set('endDate')} /></Grid>
            <Grid size={12}><Typography variant="subtitle2">Registration window</Typography></Grid>
            <Grid size={{ xs: 12, sm: 4 }}><DateField label="Opens" value={f.registrationOpens} onChange={set('registrationOpens')} /></Grid>
            <Grid size={{ xs: 12, sm: 4 }}><DateField label="Closes" value={f.registrationCloses} onChange={set('registrationCloses')} /></Grid>
            <Grid size={{ xs: 12, sm: 4 }}><DateField label="Late until" value={f.lateRegistrationCloses} onChange={set('lateRegistrationCloses')} required={false} helper="Optional" /></Grid>
            <Grid size={{ xs: 12, sm: 6 }}><TextField fullWidth type="number" label="Late registration fee (TZS)" value={f.lateRegistrationFee}
              onChange={(e) => set('lateRegistrationFee')(e.target.value)} disabled={!f.lateRegistrationCloses} slotProps={{ htmlInput: { min: 0, step: 1000 } }}
              helperText={f.lateRegistrationCloses ? 'Billed once to each student who registers in the late period; leave empty for none' : 'Set the late period first'} /></Grid>
            <Grid size={12}><Typography variant="subtitle2">Marks entry</Typography></Grid>
            <Grid size={{ xs: 12, sm: 6 }}><DateField label="Examination marks from" value={f.marksEntryOpens} onChange={set('marksEntryOpens')} required={false}
              helper="Coursework marks can be entered any time before marks close" /></Grid>
            <Grid size={{ xs: 12, sm: 6 }}><DateField label="All marks close" value={f.marksEntryCloses} onChange={set('marksEntryCloses')} required={false} helper="Optional" /></Grid>
          </Grid>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1.5 }}>
            Dates must fall within {year.code} ({formatDate(year.startDate)} – {formatDate(year.endDate)}). Students who register after the window closes are marked late.
          </Typography>
          <ErrorAlert error={save.error} />
        </DialogContent>
        <DialogActions><Button onClick={onClose}>Cancel</Button><Button type="submit" variant="contained" disabled={save.isPending}>Save</Button></DialogActions>
      </form>
    </Dialog>
  );
}

export function EventDialog({ form: initial, semesters, onClose, onSaved, onDeleted }: {
  form: EventForm; semesters: Semester[]; onClose: () => void; onSaved: () => void; onDeleted?: () => void;
}) {
  const [f, setF] = useState(initial);
  const save = useMutation({
    mutationFn: () => api<CalendarEvent>(f.id ? `/api/academic/calendar-events/${f.id}` : '/api/academic/calendar-events', {
      ...staff, method: f.id ? 'PUT' : 'POST', body: { ...f, semesterId: f.semesterId ? Number(f.semesterId) : null, endDate: f.endDate || f.startDate,
        venue: f.venue.trim() || null, responsible: f.responsible.trim() || null, description: f.description.trim() || null },
    }),
    onSuccess: onSaved,
  });
  const remove = useMutation({ mutationFn: () => api(`/api/academic/calendar-events/${f.id}`, { ...staff, method: 'DELETE' }), onSuccess: () => onDeleted?.() });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <form onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
        <DialogTitle>{f.id ? 'Edit entry' : 'New calendar entry'}</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid size={12}><TextField fullWidth required label="What" placeholder="e.g. Semester 1 examinations" value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} /></Grid>
            <Grid size={6}><TextField select fullWidth label="Kind" value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}>
              {CALENDAR_EVENT_KINDS.map((k) => <MenuItem key={k} value={k}>{humanise(k)}</MenuItem>)}</TextField></Grid>
            <Grid size={6}><TextField select fullWidth label="Semester" value={f.semesterId} onChange={(e) => setF({ ...f, semesterId: e.target.value })}>
              <MenuItem value="">Whole year</MenuItem>
              {semesters.map((s) => <MenuItem key={s.id} value={String(s.id)}>{s.name}</MenuItem>)}</TextField></Grid>
            <Grid size={6}><DateField label="From" value={f.startDate} onChange={(v) => setF({ ...f, startDate: v })} /></Grid>
            <Grid size={6}><DateField label="To" value={f.endDate} onChange={(v) => setF({ ...f, endDate: v })} required={false} helper="Leave empty for one day" /></Grid>
            <Grid size={{ xs: 12, sm: 6 }}><TextField select fullWidth label="For" value={f.audience} onChange={(e) => setF({ ...f, audience: e.target.value })}
              helperText={AUDIENCE_HELP[f.audience]}>
              {ALMANAC_AUDIENCES.map((a) => <MenuItem key={a} value={a}>{AUDIENCE_LABEL[a]}</MenuItem>)}</TextField></Grid>
            <Grid size={{ xs: 12, sm: 6 }}><TextField fullWidth label="Venue" value={f.venue} onChange={(e) => setF({ ...f, venue: e.target.value })} placeholder="e.g. Main hall" /></Grid>
            <Grid size={12}><TextField fullWidth label="Responsible office" value={f.responsible} onChange={(e) => setF({ ...f, responsible: e.target.value })}
              placeholder="e.g. Office of the Principal, Examinations Office" /></Grid>
            <Grid size={12}><RemarkField field="academic.notes" fullWidth multiline minRows={2} label="Notes (optional)" value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })}
              slotProps={{ htmlInput: { maxLength: 500 } }} /></Grid>
          </Grid>
          <ErrorAlert error={save.error ?? remove.error} />
        </DialogContent>
        <DialogActions>
          {f.id && onDeleted && <Button color="error" sx={{ mr: 'auto' }} disabled={remove.isPending} onClick={() => { if (window.confirm(`Delete "${f.title}"?`)) remove.mutate(); }}>Delete</Button>}
          <Button onClick={onClose}>Cancel</Button><Button type="submit" variant="contained" disabled={save.isPending}>Save</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}

// ============================================================ curricula and the module catalogue (FR-ACA-02/03)

export function CurriculaPage() {
  const [tab, setTab] = useState<'curricula' | 'modules'>('curricula');
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Curricula" subtitle="Versioned curricula per programme: the modules of every semester, core or elective. Students follow the version in force when they joined." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab value="curricula" label="Curricula" />
        <Tab value="modules" label="Module catalogue" />
      </Tabs>
      {tab === 'curricula' ? <CurriculumList /> : <ModuleCatalogue />}
    </Container>
  );
}

function CurriculumList() {
  const navigate = useNavigate();
  const can = useRoles();
  const [programmeId, setProgrammeId] = useState('');
  const [creating, setCreating] = useState(false);
  const [fromNactvet, setFromNactvet] = useState(false);
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const list = useQuery({
    queryKey: ['staff', 'curricula', programmeId],
    queryFn: () => api<CurriculumSummary[]>(`/api/academic/curricula${programmeId ? `?programmeId=${programmeId}` : ''}`, staff),
  });
  const byProgramme = useMemo(() => {
    const m = new Map<number, CurriculumSummary[]>();
    (list.data ?? []).forEach((c) => m.set(c.programmeId, [...(m.get(c.programmeId) ?? []), c]));
    return m;
  }, [list.data]);
  const without = (programmes.data ?? []).filter((p) => !byProgramme.has(p.id) && (!programmeId || String(p.id) === programmeId));
  // b387: drafts not wanted (a revision started by mistake, a reading from NACTVET to start again) are discarded
  const qc = useQueryClient();
  const drafts = (list.data ?? []).filter((c) => c.status === 'DRAFT').length;
  const discardAll = useMutation({
    mutationFn: () => api<{ discarded: number }>(`/api/academic/curricula/discard-drafts${programmeId ? `?programmeId=${programmeId}` : ''}`, { ...staff, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['staff', 'curricula'] }),
  });
  return (
    <>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }} justifyContent="space-between">
        <TextField fullWidth={false} select size="small" label="Programme" value={programmeId} onChange={(e) => setProgrammeId(e.target.value)} sx={{ width: { xs: '100%', sm: 360 } }}
          slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
          <MenuItem value="">All programmes</MenuItem>
          {programmes.data?.map((p) => <MenuItem key={p.id} value={String(p.id)}>{pcode(p.code)}</MenuItem>)}
        </TextField>
        {can(PREPARERS) && (
          <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
            {drafts > 0 && (
              <Button color="error" disabled={discardAll.isPending} sx={{ whiteSpace: 'nowrap' }}
                onClick={() => { if (window.confirm(`Discard ${drafts === 1 ? 'the draft' : `all ${drafts} drafts`}${programmeId ? ' of this programme' : ''}? Approved versions stay as they are; students are not affected. This cannot be undone.`)) discardAll.mutate(); }}>
                Discard {drafts === 1 ? 'draft' : `${drafts} drafts`}</Button>
            )}
            <Button variant="outlined" onClick={() => setFromNactvet(true)} sx={{ whiteSpace: 'nowrap' }}>Get from NACTVET</Button>
            <Button variant="contained" startIcon={<AddIcon />} onClick={() => setCreating(true)} sx={{ whiteSpace: 'nowrap' }}>New curriculum</Button>
          </Stack>
        )}
      </Stack>
      <ErrorAlert error={list.error ?? programmes.error ?? discardAll.error} />
      {discardAll.data && <Alert severity="success" sx={{ mb: 2 }} onClose={() => discardAll.reset()}>
        {discardAll.data.discarded} draft{discardAll.data.discarded === 1 ? '' : 's'} discarded.</Alert>}
      {list.isLoading && <Loading />}
      <Stack spacing={2}>
        {[...byProgramme.entries()].map(([pid, versions]) => (
          <Card key={pid}>
            <CardContent sx={{ pb: 1 }}>
              <Typography variant="h6">{pcode(versions[0].programmeCode)}</Typography>
            </CardContent>
            {versions.map((c) => (
              <CardActionArea key={c.id} component={StaffLink} to={`/staff/curricula/${c.id}`} sx={{ px: 2, py: 1.25, borderTop: 1, borderColor: 'divider' }}>
                <Stack direction="row" spacing={2} alignItems="center">
                  <Typography sx={{ fontWeight: 600, minWidth: 40 }}>v{c.curriculumVersion}</Typography>
                  <Chip size="small" color={c.status === 'DRAFT' ? 'warning' : statusColour(c.status)} label={humanise(c.status)} />
                  <Typography variant="body2" sx={{ flexGrow: 1 }} color="text.secondary">
                    From {c.effectiveYear} intake · {c.modules} modules · {num(c.totalCredits)} credits
                  </Typography>
                  {c.flags?.length > 0 && (
                    <Tooltip title={<Box component="ul" sx={{ m: 0, pl: 2 }}>{c.flags.map((f) => <li key={f}>{f}</li>)}</Box>}>
                      <Chip size="small" color={c.status === 'DRAFT' ? 'error' : 'warning'} variant="outlined"
                        label={c.status === 'DRAFT' ? `${c.flags.length} to put right` : 'Against the standard'} />
                    </Tooltip>
                  )}
                  <Typography variant="body2" color="text.secondary" sx={{ display: { xs: 'none', sm: 'block' } }}>
                    {c.approvedAt ? `Approved ${formatDate(c.approvedAt)}` : 'Not approved'}
                  </Typography>
                </Stack>
              </CardActionArea>
            ))}
          </Card>
        ))}
        {!!without.length && list.data && <WithoutCurriculum programmes={without} canGet={can(PREPARERS)} onGet={() => setFromNactvet(true)} />}
      </Stack>
      {fromNactvet && <NactvetCurriculumDialog onClose={() => setFromNactvet(false)} />}
      {creating && <NewCurriculumDialog programmes={programmes.data ?? []} onClose={() => setCreating(false)} onCreated={(id) => navigate(`/staff/curricula/${id}`)} />}
    </>
  );
}

/** Programmes with no curriculum, by name (b116): the first few, the rest on request, and the way to get them from NACTVET. */
function WithoutCurriculum({ programmes, canGet, onGet }: { programmes: Programme[]; canGet: boolean; onGet: () => void }) {
  const [all, setAll] = useState(false);
  const FEW = 5;
  const shown = all ? programmes : programmes.slice(0, FEW);
  const label = (p: Programme) => pcode(p.code);
  return (
    <Alert severity="warning" action={canGet ? <Button color="inherit" size="small" onClick={onGet} sx={{ whiteSpace: 'nowrap' }}>Get from NACTVET</Button> : undefined}>
      <Typography variant="body2" sx={{ fontWeight: 600 }}>
        {programmes.length === 1 ? '1 programme has no curriculum yet: its students cannot register for a semester.'
          : `${programmes.length} programmes have no curriculum yet: their students cannot register for a semester.`}
      </Typography>
      <Box component="ul" sx={{ m: 0, mt: 0.5, pl: 2.5 }}>
        {shown.map((p) => <li key={p.id}><Typography variant="body2">{label(p)}</Typography></li>)}
      </Box>
      {programmes.length > FEW && (
        <Button size="small" color="inherit" sx={{ mt: 0.5, px: 0 }} onClick={() => setAll(!all)}>
          {all ? 'Show fewer' : `Show all ${programmes.length}`}
        </Button>
      )}
      {canGet && (
        <Typography variant="caption" component="div" sx={{ mt: 0.5 }}>
          Get from NACTVET reads each programme's modules from NACTVET into a draft; the Deputy Principal (Academic) then approves it.
          Programmes NACTVET does not list need a new curriculum made by hand.
        </Typography>
      )}
    </Alert>
  );
}

function NewCurriculumDialog({ programmes, onClose, onCreated }: { programmes: Programme[]; onClose: () => void; onCreated: (id: number) => void }) {
  const years = useYears();
  const [programmeId, setProgrammeId] = useState('');
  const [yearId, setYearId] = useState('');
  useEffect(() => { if (!yearId && years.data) setYearId(String(defaultYear(years.data) ?? '')); }, [years.data, yearId]);
  const create = useMutation({
    mutationFn: () => api<Curriculum>('/api/academic/curricula', {
      ...staff, method: 'POST', body: { programmeId: Number(programmeId), effectiveYearId: Number(yearId), modules: [], electiveRules: [] },
    }),
    onSuccess: (c) => onCreated(c.id),
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <form onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
        <DialogTitle>New curriculum</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <TextField select required label="Programme" value={programmeId} onChange={(e) => setProgrammeId(e.target.value)}>
              {programmes.map((p) => <MenuItem key={p.id} value={String(p.id)}>{pcode(p.code)}</MenuItem>)}
            </TextField>
            <TextField select required label="Applies to students who join in" value={yearId} onChange={(e) => setYearId(e.target.value)}
              helperText="Students who joined earlier stay on the version they started with.">
              {(years.data ?? []).map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}</MenuItem>)}
            </TextField>
            <Typography variant="body2" color="text.secondary">
              This starts an empty draft. To change an approved curriculum, open it and choose “Start a new version” instead: its modules are copied.
            </Typography>
            <ErrorAlert error={create.error} />
          </Stack>
        </DialogContent>
        <DialogActions><Button onClick={onClose}>Cancel</Button><Button type="submit" variant="contained" disabled={create.isPending || !programmeId}>Create draft</Button></DialogActions>
      </form>
    </Dialog>
  );
}

type ModuleForm = {
  id?: number; code: string; title: string; credits: string; ntaLevel: string; assessmentType: 'GRADED' | 'COMPETENCE'; departmentId: string; description: string; active: boolean;
  theoryHours: string; practicalHours: string; softSkills: boolean;
};

function ModuleCatalogue() {
  const qc = useQueryClient();
  const can = useRoles();
  const [q, setQ] = useState('');
  const [form, setForm] = useState<ModuleForm | null>(null);
  const list = useQuery({ queryKey: ['staff', 'modules'], queryFn: () => api<CourseModule[]>('/api/academic/modules', staff) });
  const shown = (list.data ?? []).filter((m) => !q || `${m.code} ${m.title}`.toLowerCase().includes(q.toLowerCase()));
  return (
    <>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }} justifyContent="space-between">
        <TextField fullWidth={false} size="small" label="Search code or title" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 280 }} />
        {can(PREPARERS) && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setForm({
          code: '', title: '', credits: '10', ntaLevel: '4', assessmentType: 'GRADED', departmentId: '', description: '', active: true,
          theoryHours: '', practicalHours: '', softSkills: false,
        })}>New module</Button>}
      </Stack>
      <ErrorAlert error={list.error} />
      {list.isLoading && <Loading />}
      {list.data && (
        <TableContainer component={Card}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Code</TableCell><TableCell>Title</TableCell><TableCell align="right">Credits</TableCell><TableCell>NTA level</TableCell>
              <TableCell>Assessment</TableCell><TableCell>Department</TableCell><TableCell>Used in</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {shown.map((m) => (
                <TableRow key={m.id} hover sx={{ cursor: can(PREPARERS) ? 'pointer' : undefined, opacity: m.active ? 1 : 0.55 }}
                  onClick={() => can(PREPARERS) && setForm({ ...m, credits: String(m.credits), ntaLevel: m.ntaLevel ? String(m.ntaLevel) : '',
                    departmentId: m.departmentId ? String(m.departmentId) : '', description: m.description ?? '',
                    theoryHours: m.theoryHours == null ? '' : String(m.theoryHours), practicalHours: m.practicalHours == null ? '' : String(m.practicalHours),
                    softSkills: !!m.softSkills })}>
                  <TableCell sx={{ fontWeight: 600, whiteSpace: 'nowrap' }}>{m.code}</TableCell>
                  <TableCell>{m.title}{!m.active && <Chip size="small" label="Inactive" sx={{ ml: 1 }} />}</TableCell>
                  <TableCell align="right">{num(m.credits)}</TableCell>
                  <TableCell>{m.ntaLevel ?? '—'}</TableCell>
                  <TableCell>
                    {m.assessmentType === 'GRADED' ? 'Graded' : 'Competent / not yet'}
                    {m.assessment && (
                      <Tooltip title={`From NACTVET's curriculum. To pass: CA ${num(m.assessment.caPassMark ?? 0)}, SE ${num(m.assessment.sePassMark ?? 0)}`}>
                        <Typography variant="caption" component="div" color="text.secondary" sx={{ whiteSpace: 'nowrap' }}>
                          CA {num(m.assessment.caWeight)} · SE {num(m.assessment.seWeight)}
                          {m.assessment.writtenWeight && m.assessment.practicalWeight ? ` (${num(m.assessment.writtenWeight)} + ${num(m.assessment.practicalWeight)})` : ''}
                        </Typography>
                      </Tooltip>
                    )}
                  </TableCell>
                  <TableCell>{m.departmentName ?? '—'}</TableCell>
                  <TableCell>{m.usedInCurricula ? `${m.usedInCurricula} curricul${m.usedInCurricula === 1 ? 'um' : 'a'}` : '—'}</TableCell>
                </TableRow>
              ))}
              {!shown.length && <TableRow><TableCell colSpan={7}><Typography color="text.secondary" sx={{ py: 1 }}>No modules{q ? ' match' : ' yet'}.</Typography></TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {form && <ModuleDialog form={form} onClose={() => setForm(null)} onSaved={() => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', 'modules'] }); }} />}
    </>
  );
}

function ModuleDialog({ form: initial, onClose, onSaved }: { form: ModuleForm; onClose: () => void; onSaved: () => void }) {
  const [f, setF] = useState(initial);
  const departments = useQuery({ queryKey: ['staff', 'departments'], queryFn: () => api<Department[]>('/api/academic/departments', staff) });
  const save = useMutation({
    mutationFn: () => api<CourseModule>(f.id ? `/api/academic/modules/${f.id}` : '/api/academic/modules', {
      ...staff, method: f.id ? 'PUT' : 'POST',
      body: { ...f, credits: Number(f.credits), ntaLevel: f.ntaLevel ? Number(f.ntaLevel) : null, departmentId: f.departmentId ? Number(f.departmentId) : null,
        description: f.description || null, theoryHours: f.theoryHours === '' ? null : Number(f.theoryHours),
        practicalHours: f.practicalHours === '' ? null : Number(f.practicalHours) },
    }),
    onSuccess: onSaved,
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <form onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
        <DialogTitle>{f.id ? `Edit ${initial.code}` : 'New module'}</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth required label="Code" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} placeholder="ITU 04101" /></Grid>
            <Grid size={{ xs: 12, sm: 8 }}><TextField fullWidth required label="Title" value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} /></Grid>
            <Grid size={4}><TextField fullWidth required type="number" label="Credits" value={f.credits} onChange={(e) => setF({ ...f, credits: e.target.value })} slotProps={{ htmlInput: { min: 0.5, step: 0.5 } }} /></Grid>
            <Grid size={4}><TextField select fullWidth label="NTA level" value={f.ntaLevel} onChange={(e) => setF({ ...f, ntaLevel: e.target.value })}>
              <MenuItem value="">—</MenuItem>{[4, 5, 6, 7, 8].map((l) => <MenuItem key={l} value={String(l)}>{l}</MenuItem>)}</TextField></Grid>
            <Grid size={4}><TextField select fullWidth label="Assessment" value={f.assessmentType} onChange={(e) => setF({ ...f, assessmentType: e.target.value as ModuleForm['assessmentType'] })}>
              <MenuItem value="GRADED">Graded</MenuItem><MenuItem value="COMPETENCE">Competence-based</MenuItem></TextField></Grid>
            <Grid size={12}><TextField select fullWidth label="Department" value={f.departmentId} onChange={(e) => setF({ ...f, departmentId: e.target.value })}>
              <MenuItem value="">—</MenuItem>{ownDepartments(departments.data, f.departmentId).map((d) => <MenuItem key={d.id} value={String(d.id)}>{d.name}</MenuItem>)}</TextField></Grid>
            <Grid size={12}><TextField fullWidth multiline minRows={2} label="Description" value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></Grid>
            <Grid size={4}><TextField fullWidth type="number" label="Theory hours" value={f.theoryHours} onChange={(e) => setF({ ...f, theoryHours: e.target.value })} slotProps={{ htmlInput: { min: 0 } }} /></Grid>
            <Grid size={4}><TextField fullWidth type="number" label="Practical hours" value={f.practicalHours} onChange={(e) => setF({ ...f, practicalHours: e.target.value })} slotProps={{ htmlInput: { min: 0 } }} /></Grid>
            <Grid size={4}><FormControlLabel control={<Switch checked={f.softSkills} onChange={(e) => setF({ ...f, softSkills: e.target.checked })} />} label="Soft skills" /></Grid>
            <Grid size={12}><Typography variant="caption" color="text.secondary">NACTVET's standards ask for at least 75% practical training and 20% soft skills (communication, critical thinking, entrepreneurship); NACTVET standards › Employers and curricula shows each programme's shares.</Typography></Grid>
            {f.id && <Grid size={12}><FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Active (can be added to curricula)" /></Grid>}
          </Grid>
          {!!initial.id && <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>Code, credits and assessment cannot change once the module is in an approved curriculum: create a new module instead.</Typography>}
          <ErrorAlert error={save.error} />
        </DialogContent>
        <DialogActions><Button onClick={onClose}>Cancel</Button><Button type="submit" variant="contained" disabled={save.isPending}>Save</Button></DialogActions>
      </form>
    </Dialog>
  );
}

// ============================================================ curriculum editor

type Draft = { modules: CurriculumModuleSlot[]; electiveRules: ElectiveRule[]; notes: string; effectiveYearId: number };

export function CurriculumEditorPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const qc = useQueryClient();
  const can = useRoles();
  const q = useQuery({ queryKey: ['staff', 'curriculum', id], queryFn: () => api<Curriculum>(`/api/academic/curricula/${id}`, staff) });
  const modules = useQuery({ queryKey: ['staff', 'modules'], queryFn: () => api<CourseModule[]>('/api/academic/modules', staff) });
  const years = useYears();
  const c = q.data;
  const [draft, setDraft] = useState<Draft | null>(null);
  const [dirty, setDirty] = useState(false);
  useEffect(() => {
    if (c) { setDraft({ modules: c.modules, electiveRules: c.electiveRules, notes: c.notes ?? '', effectiveYearId: c.effectiveYearId }); setDirty(false); }
  }, [c]);
  const done = (x: Curriculum) => { qc.setQueryData(['staff', 'curriculum', String(x.id)], x); qc.invalidateQueries({ queryKey: ['staff', 'curricula'] }); qc.invalidateQueries({ queryKey: ['staff', 'modules'] }); };
  const save = useMutation({
    mutationFn: () => api<Curriculum>(`/api/academic/curricula/${id}`, {
      ...staff, method: 'PUT', body: {
        programmeId: c!.programmeId, effectiveYearId: draft!.effectiveYearId, notes: draft!.notes || null,
        modules: draft!.modules.map((m) => ({ moduleId: m.moduleId, yearOfStudy: m.yearOfStudy, semesterNo: m.semesterNo, category: m.category,
          credits: Number(m.credits) > 0 ? Number(m.credits) : null })),
        electiveRules: draft!.electiveRules.filter((r) => draft!.modules.some((m) => m.category === 'ELECTIVE' && m.yearOfStudy === r.yearOfStudy && m.semesterNo === r.semesterNo)),
      },
    }),
    onSuccess: done,
  });
  const act = useMutation({
    mutationFn: (what: 'approve' | 'revise' | 'retire') => api<Curriculum>(`/api/academic/curricula/${id}/${what}`, { ...staff, method: 'POST',
      ...(what === 'approve' ? { body: { creditsVerified: verified } } : {}) }),
    onSuccess: (x) => { setVerifying(false); done(x); if (String(x.id) !== id) navigate(`/staff/curricula/${x.id}`); },
  });
  const discard = useMutation({
    mutationFn: () => api(`/api/academic/curricula/${id}`, { ...staff, method: 'DELETE' }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['staff', 'curricula'] }); qc.removeQueries({ queryKey: ['staff', 'curriculum', id] }); navigate('/staff/curricula'); },
  });
  // b306: more credits than the standard may be approved once the approver confirms they were checked against the approved document
  const [verifying, setVerifying] = useState(false);
  const [verified, setVerified] = useState(false);

  if (q.isLoading || !draft) return q.error ? <ErrorAlert error={q.error} /> : <Loading />;
  if (!c) return null;
  const editable = c.status === 'DRAFT' && can(PREPARERS);
  const slots: { year: number; sem: number }[] = [];
  for (let k = 1; k <= Math.max(1, c.programmeSemesters); k++) slots.push({ year: Math.ceil(k / 2), sem: ((k - 1) % 2) + 1 });
  const change = (d: Partial<Draft>) => { setDraft({ ...draft, ...d }); setDirty(true); };
  const used = new Set(draft.modules.map((m) => m.moduleId));
  // b234: the curriculum's total credits as it stands on screen (core, plus the fewest and the most electives the rules allow)
  const slotCredits = (year: number, sem: number) => {
    const here = draft.modules.filter((m) => m.yearOfStudy === year && m.semesterNo === sem);
    const core = here.filter((m) => m.category !== 'ELECTIVE').reduce((t, m) => t + Number(m.credits), 0);
    const el = here.filter((m) => m.category === 'ELECTIVE').map((m) => Number(m.credits)).sort((a, b) => a - b);
    const rule = draft.electiveRules.find((r) => r.yearOfStudy === year && r.semesterNo === sem);
    return [core + el.slice(0, rule?.minElectives ?? 0).reduce((t, x) => t + x, 0),
      core + el.slice(Math.max(0, el.length - (rule?.maxElectives ?? 0))).reduce((t, x) => t + x, 0)];
  };
  const totals = slots.map(({ year, sem }) => slotCredits(year, sem)).reduce((t, [a, b]) => [t[0] + a, t[1] + b], [0, 0]);
  const lockOf = (year: number, sem: number) => c.lockedSlots?.find((l) => l.yearOfStudy === year && l.semesterNo === sem);

  return (
    <Container maxWidth="lg" disableGutters>
      <Button component={StaffLink} to="/staff/curricula" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Curricula</Button>
      <PageTitle title={`${pcode(c.programmeCode)} curriculum v${c.curriculumVersion}`}
        subtitle={<>{c.programmeName} · from the {c.effectiveYear} intake · {c.programmeSemesters} semesters
          {c.studentsOnIt > 0 && <> · {c.studentsOnIt} student{c.studentsOnIt === 1 ? '' : 's'} on this version</>}</>}
        action={
          <Stack direction="row" spacing={1} alignItems="center">
            <Chip color={c.status === 'DRAFT' ? 'warning' : statusColour(c.status)} label={humanise(c.status)} />
            {editable && <Button color="error" disabled={discard.isPending} sx={{ whiteSpace: 'nowrap', flexShrink: 0 }}
              onClick={() => { if (window.confirm(`Discard the draft ${pcode(c.programmeCode)} v${c.curriculumVersion}? Approved versions stay as they are. This cannot be undone.`)) discard.mutate(); }}>Discard draft</Button>}
            {editable && <Button variant="contained" disabled={!dirty || save.isPending} onClick={() => save.mutate()}>Save draft</Button>}
            {c.status === 'DRAFT' && can(CALENDAR_EDITORS) && (
              <Tooltip title={!c.canApprove ? 'You prepared this draft: someone else must approve it' : dirty ? 'Save your changes first' : c.problems.length ? 'Fix the problems listed first' : ''}>
                <span><Button variant="outlined" color="success" disabled={!c.canApprove || dirty || c.problems.length > 0 || act.isPending}
                  onClick={() => {
                    if (c.creditsToVerify?.length) { setVerified(false); setVerifying(true); return; }
                    if (window.confirm(`Approve ${pcode(c.programmeCode)} v${c.curriculumVersion}? Students joining from ${c.effectiveYear} will follow it.`)) act.mutate('approve');
                  }}>Approve</Button></span>
              </Tooltip>
            )}
            {c.status === 'APPROVED' && can(PREPARERS) && <Button variant="outlined" onClick={() => act.mutate('revise')} disabled={act.isPending} sx={{ whiteSpace: 'nowrap', flexShrink: 0 }}>Start a new version</Button>}
            {c.status === 'APPROVED' && can(CALENDAR_EDITORS) && (
              <Button color="inherit" onClick={() => { if (window.confirm('Retire this curriculum? Students already on it keep it; new students will not get it.')) act.mutate('retire'); }}>Retire</Button>
            )}
          </Stack>
        } />
      <ErrorAlert error={save.error ?? act.error ?? discard.error ?? modules.error} />
      {c.status === 'DRAFT' && (c.problems.length > 0 ? (
        <Alert severity="warning" sx={{ mb: 2 }}>
          <strong>Before it can be approved{dirty ? ' (as last saved)' : ''}:</strong>
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.problems.map((p) => <li key={p}>{p}</li>)}</Box>
        </Alert>
      ) : <Alert severity="success" sx={{ mb: 2 }}>Complete{dirty ? ' as last saved' : ''}: ready for approval by the Deputy Principal (Academic){c.createdByName ? `, not ${c.createdByName}` : ''}.</Alert>)}
      {!!c.creditsToVerify?.length && (
        <Alert severity={c.status === 'DRAFT' ? 'warning' : 'info'} sx={{ mb: 2 }}>
          <strong>{c.status === 'DRAFT' ? 'More credits than NACTVET\'s standard: allowed, once checked.' : 'Approved with more credits than NACTVET\'s standard (checked at approval):'}</strong>
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.creditsToVerify.map((p) => <li key={p}>{p}</li>)}</Box>
          {c.status === 'DRAFT' && 'Whoever approves confirms that the credits match the NACTVET-approved curriculum document. Fewer credits than the standard cannot be approved.'}
        </Alert>
      )}
      <Dialog open={verifying} onClose={() => setVerifying(false)} fullWidth maxWidth="sm">
        <DialogTitle>{`Approve ${pcode(c.programmeCode)} v${c.curriculumVersion}`}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 1 }}>This curriculum has more credits than NACTVET's standard:</Typography>
          <Box component="ul" sx={{ mt: 0, pl: 2.5 }}>{c.creditsToVerify?.map((p) => <li key={p}><Typography variant="body2">{p}</Typography></li>)}</Box>
          <FormControlLabel sx={{ alignItems: 'flex-start', mt: 1 }} control={<Checkbox checked={verified} onChange={(e) => setVerified(e.target.checked)} sx={{ pt: 0.25 }} />}
            label={<Typography variant="body2">I have checked these credits against the NACTVET-approved curriculum document and they are correct.</Typography>} />
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1.5 }}>{`Students joining from ${c.effectiveYear} will follow this curriculum. Your confirmation is recorded with the approval.`}</Typography>
          <ErrorAlert error={act.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setVerifying(false)}>Cancel</Button>
          <Button variant="contained" color="success" disabled={!verified || act.isPending} onClick={() => act.mutate('approve')}>Approve</Button>
        </DialogActions>
      </Dialog>
      {(
        <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap sx={{ mb: 2 }}>
          <Chip color="primary" label={`Total: ${totals[0] === totals[1] ? num(totals[0]) : `${num(totals[0])}–${num(totals[1])}`} credits`} sx={{ fontWeight: 700 }} />
          {(c.years ?? []).filter((y) => y.required != null).map((y) => (
            <Chip key={y.yearOfStudy} color={y.meetsStandard ? 'success' : y.least > y.required! ? 'warning' : 'error'} variant={y.meetsStandard ? 'outlined' : 'filled'}
              label={`Year ${y.yearOfStudy}: ${y.least === y.most ? num(y.least) : `${num(y.least)}–${num(y.most)}`} of ${num(y.required!)} credits`} />
          ))}
        </Stack>
      )}
      {c.status !== 'DRAFT' && c.problems.length > 0 && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          <strong>Against NACTVET's standard (approved before the check):</strong> put it right in a new version.
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.problems.map((p) => <li key={p}>{p}</li>)}</Box>
        </Alert>
      )}
      {c.warnings?.length > 0 && (
        <Alert severity="info" sx={{ mb: 2 }}>
          <strong>Worth checking against the curriculum document:</strong>
          <Box component="ul" sx={{ m: 0, pl: 2 }}>{c.warnings.map((p) => <li key={p}>{p}</li>)}</Box>
        </Alert>
      )}
      {c.status !== 'DRAFT' && c.approvedAt && (
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Prepared by {c.createdByName ?? '—'} · approved by {c.approvedByName} on {formatDateTime(c.approvedAt)}{c.retiredAt && ` · retired ${formatDate(c.retiredAt)}`}
        </Typography>
      )}

      {editable && (
        <Grid container spacing={2} sx={{ mb: 2 }}>
          <Grid size={{ xs: 12, sm: 4 }}>
            <TextField select fullWidth size="small" label="Applies from the intake of" value={draft.effectiveYearId} onChange={(e) => change({ effectiveYearId: Number(e.target.value) })}>
              {(years.data ?? []).map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, sm: 8 }}><RemarkField field="academic.approval" fullWidth size="small" label="Notes (e.g. NACTVET approval reference)" value={draft.notes} onChange={(e) => change({ notes: e.target.value })} /></Grid>
        </Grid>
      )}
      {!editable && c.notes && <Typography variant="body2" sx={{ mb: 2 }}><strong>Notes:</strong> {c.notes}</Typography>}

      <Grid container spacing={2}>
        {slots.map(({ year, sem }) => {
          const inSlot = draft.modules.filter((m) => m.yearOfStudy === year && m.semesterNo === sem)
            .sort((a, b) => CATEGORY_ORDER[a.category] - CATEGORY_ORDER[b.category] || a.code.localeCompare(b.code));
          const electives = inSlot.filter((m) => m.category === 'ELECTIVE');
          const rule = draft.electiveRules.find((r) => r.yearOfStudy === year && r.semesterNo === sem);
          const core = inSlot.filter((m) => m.category !== 'ELECTIVE').reduce((s, m) => s + Number(m.credits), 0);
          const elCredits = electives.map((m) => Number(m.credits)).sort((a, b) => a - b);
          const minTotal = core + elCredits.slice(0, rule?.minElectives ?? 0).reduce((s, x) => s + x, 0);
          const maxTotal = core + elCredits.slice(Math.max(0, elCredits.length - (rule?.maxElectives ?? 0))).reduce((s, x) => s + x, 0);
          const setRule = (k: 'minElectives' | 'maxElectives', v: number) => {
            const base = rule ?? { yearOfStudy: year, semesterNo: sem, minElectives: 1, maxElectives: 1 };
            change({ electiveRules: [...draft.electiveRules.filter((r) => r !== rule), { ...base, [k]: v }] });
          };
          const slotProblems = c.slots.find((s) => s.yearOfStudy === year && s.semesterNo === sem)?.problems ?? [];
          const lock = lockOf(year, sem);
          const canChange = editable && !lock;
          return (
            <Grid key={`${year}-${sem}`} size={{ xs: 12, lg: 6 }}>
              <Card sx={{ height: '100%', borderColor: !dirty && slotProblems.length && c.status === 'DRAFT' ? 'warning.main' : undefined }}>
                <CardContent>
                  <Stack direction="row" justifyContent="space-between" alignItems="baseline" useFlexGap flexWrap="wrap" columnGap={1}>
                    <Typography variant="h6">Year {year} · Semester {sem}{lock && <LockIcon fontSize="small" color="action" sx={{ ml: 0.75, verticalAlign: 'text-bottom' }} />}</Typography>
                    <Typography variant="body2" color="text.secondary">
                      {electives.length && rule ? (minTotal === maxTotal ? `${num(minTotal)} credits` : `${num(minTotal)}–${num(maxTotal)} credits`) : `${num(core)} credits`}
                    </Typography>
                  </Stack>
                  {lock && <Alert severity="info" icon={<LockIcon fontSize="small" />} sx={{ mt: 1 }}>{lock.reason}.</Alert>}
                  <Stack divider={<Divider flexItem />} sx={{ my: 1 }}>
                    {inSlot.map((m) => (
                      // b304: on a narrow card the module's name takes the whole line and its credits and category go under it, so nothing is cut
                      <Stack key={m.moduleId} direction="row" alignItems="center" useFlexGap flexWrap="wrap" columnGap={1} rowGap={0.5} sx={{ py: 0.75 }}>
                        <Box sx={{ flex: '1 1 200px', minWidth: 0 }}>
                          <Typography variant="body2" sx={{ fontWeight: 600 }}>{m.code}</Typography>
                          <Typography variant="body2" color="text.secondary" title={m.title}
                            sx={{ display: '-webkit-box', WebkitLineClamp: 2, WebkitBoxOrient: 'vertical', overflow: 'hidden', lineHeight: 1.35 }}>{m.title}</Typography>
                          {/* b320: the curriculum carries its own credits for a module the catalogue keeps at others */}
                          {m.catalogueCredits != null && Number(m.catalogueCredits) !== Number(m.credits) && (
                            <Typography variant="caption" color="info.main">{`${m.credits} credits in this programme (the module catalogue has ${m.catalogueCredits})`}</Typography>
                          )}
                        </Box>
                        {canChange ? (
                          <Stack direction="row" spacing={1} alignItems="center" sx={{ flexShrink: 0, ml: 'auto' }}>
                            <TextField fullWidth={false} size="small" type="number" value={m.credits} aria-label={`${m.code} credits`} sx={{ width: 96, flexShrink: 0,
                              '& input': { textAlign: 'right', MozAppearance: 'textfield' },
                              '& input::-webkit-outer-spin-button, & input::-webkit-inner-spin-button': { WebkitAppearance: 'none', m: 0 } }}
                              title="Credits of the module in this curriculum, as NACTVET gives them for this programme: saved with the draft"
                              slotProps={{ htmlInput: { min: 0.5, max: 60, step: 0.5, inputMode: 'decimal' },
                                input: { endAdornment: <Typography variant="caption" color="text.secondary" sx={{ ml: 0.5 }}>cr</Typography> } }}
                              onChange={(e) => change({ modules: draft.modules.map((x) => x === m ? { ...x, credits: e.target.value as unknown as number } : x) })} />
                            <TextField fullWidth={false} select size="small" value={m.category} sx={{ width: 142, flexShrink: 0 }} aria-label={`${m.code} category`}
                              onChange={(e) => change({ modules: draft.modules.map((x) => x === m ? { ...x, category: e.target.value as ModuleCategory } : x) })}>
                              {CATEGORIES.map((k) => <MenuItem key={k} value={k} title={CATEGORY_HELP[k]}>{CATEGORY_LABEL[k]}</MenuItem>)}
                            </TextField>
                            <IconButton size="small" aria-label={`Remove ${m.code}`} onClick={() => change({ modules: draft.modules.filter((x) => x !== m) })}><DeleteIcon fontSize="small" /></IconButton>
                          </Stack>
                        ) : <Stack direction="row" spacing={1} alignItems="center" sx={{ flexShrink: 0, ml: 'auto' }}>
                          <Typography variant="body2" sx={{ whiteSpace: 'nowrap' }}>{num(m.credits)} cr</Typography>
                          <Chip size="small" variant="outlined" label={CATEGORY_LABEL[m.category]} /></Stack>}
                      </Stack>
                    ))}
                    {!inSlot.length && <Typography variant="body2" color="text.secondary" sx={{ py: 1 }}>No modules yet.</Typography>}
                  </Stack>
                  {electives.length > 0 && (
                    canChange ? (
                      <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap" sx={{ mb: 1.5 }}>
                        <Typography variant="body2">Students choose</Typography>
                        <TextField fullWidth={false} size="small" type="number" label="at least" value={rule?.minElectives ?? ''} sx={{ width: 90 }}
                          onChange={(e) => setRule('minElectives', Number(e.target.value))} slotProps={{ htmlInput: { min: 0, max: electives.length } }} />
                        <TextField fullWidth={false} size="small" type="number" label="at most" value={rule?.maxElectives ?? ''} sx={{ width: 90 }}
                          onChange={(e) => setRule('maxElectives', Number(e.target.value))} slotProps={{ htmlInput: { min: 0, max: electives.length } }} />
                        <Typography variant="body2">of {electives.length}</Typography>
                      </Stack>
                    ) : rule && <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                      Students choose {rule.minElectives === rule.maxElectives ? rule.minElectives : `${rule.minElectives}–${rule.maxElectives}`} of {electives.length} electives.
                    </Typography>
                  )}
                  {canChange && (
                    <Autocomplete size="small" options={(modules.data ?? []).filter((m) => m.active && !used.has(m.id))}
                      getOptionLabel={(m) => `${m.code} · ${m.title} (${num(m.credits)} cr)`} value={null} blurOnSelect
                      onChange={(_, m) => m && change({ modules: [...draft.modules, {
                        moduleId: m.id, code: m.code, title: m.title, credits: m.credits, ntaLevel: m.ntaLevel, assessmentType: m.assessmentType,
                        yearOfStudy: year, semesterNo: sem, category: 'CORE',
                      }] })}
                      renderInput={(p) => <TextField {...p} placeholder="Add a module from the catalogue" />} />
                  )}
                </CardContent>
              </Card>
            </Grid>
          );
        })}
      </Grid>
    </Container>
  );
}

/** b297: a year's key dates from a file (an almanac put in the template): rows with a problem are listed and left out. */
function ImportKeyDatesDialog({ yearId, yearCode, startDate, endDate, onClose }: {
  yearId: number; yearCode: string; startDate: string; endDate: string; onClose: () => void;
}) {
  const [file, setFile] = useState<File | null>(null);
  const go = useMutation({
    mutationFn: () => { const f = new FormData(); f.append('file', file!);
      return uploadForm<{ added: number; skipped: number; alreadyThere: number; problems: string[] }>(`/api/academic/calendar-events/import?academicYearId=${yearId}`, 'staff', f, 'POST'); },
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{`Import key dates for ${yearCode}`}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 1 }}>
          Put the year's almanac in the template, one key date per row: start date, end date (empty for one day), what happens, the kind (registration, teaching,
          examinations, results, holiday, meeting ...), who is responsible and who it is for. Dates as yyyy-mm-dd.
        </Typography>
        <Alert severity="info" sx={{ mb: 2 }}>
          {`Every date must fall within ${yearCode} (${formatDate(startDate)} to ${formatDate(endDate)}). If the almanac runs longer, change the year's dates first. A row already in the calendar is not added twice.`}
        </Alert>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
          <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/academic/calendar-events/template.xlsx?academicYearId=${yearId}`, 'staff', 'key-dates-template.xlsx')}>Template (Excel)</Button>
          <Button component="label" variant="outlined" startIcon={<UploadIcon />}>{file ? file.name : 'Choose the file'}
            <input hidden type="file" accept=".csv,.xlsx" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Button>
        </Stack>
        <ErrorAlert error={go.error} />
        {go.data && (
          <Alert severity={go.data.problems.length ? 'warning' : 'success'} sx={{ mt: 2 }}>
            {`${go.data.added} added, ${go.data.skipped} left out${go.data.alreadyThere ? `, ${go.data.alreadyThere} already in the calendar` : ''}.`}
            <Box sx={{ maxHeight: 240, overflowY: 'auto' }}>{go.data.problems.map((p) => <div key={p}>{p}</div>)}</Box>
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
