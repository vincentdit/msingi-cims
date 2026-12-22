// Part of the AcademicPages pages (split from AcademicPages.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/EditOutlined';
import UploadIcon from '@mui/icons-material/UploadFile';
import { schoolMode } from '../../../locale/schoolText';
import { Alert, Box, Button, Card, CardContent, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, Divider, FormControlLabel, IconButton, MenuItem, Stack, Switch, Tab, Table, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDate, formatTzs } from '../../../api/client';
import { ALMANAC_AUDIENCES, CALENDAR_EVENT_KINDS, type AcademicCalendar, type AcademicYear, type CalendarEvent, type Intake, type Semester } from '../../../api/types';
import { ErrorAlert, Loading, PageTitle, humanise } from '../../../components/common';
import { RemarkField } from '../../../components/RemarkField';
import { AUDIENCE_LABEL, CALENDAR_EDITORS, EventForm, defaultYear, eventForm, newEvent, staff, useIntakes, useRoles, useYears } from './shared';
import { ImportKeyDatesDialog } from './CurriculumEditorPage';
import { CurriculumList, ModuleCatalogue } from './CurriculumList';

const AUDIENCE_HELP: Record<string, string> = {
  ALL: 'Also on the public site once the almanac is published',
  STAFF: 'Only staff see it',
  STUDENTS: 'On the student portal once published; not on the public site',
};

const WINDOW_LABEL = { OPEN: 'Registration open', LATE: 'Late registration', NOT_OPEN: 'Not open yet', CLOSED: 'Registration closed' } as const;

const WINDOW_COLOUR = { OPEN: 'success', LATE: 'warning', NOT_OPEN: 'default', CLOSED: 'default' } as const;

// ============================================================ academic calendar (FR-ACA-04)

type SemesterForm = Omit<Semester, 'id' | 'academicYear' | 'window' | 'lateRegistrationCloses' | 'marksEntryOpens' | 'marksEntryCloses' | 'lateRegistrationFee'>
  & { id?: number; lateRegistrationCloses: string; marksEntryOpens: string; marksEntryCloses: string; lateRegistrationFee: string };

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

/** NACTVET's two intakes, offered for a college's first year; a school's one, January (b450). */
const COLLEGE_INTAKES = [
  { code: 'SEPTEMBER', name: 'September', startMonth: 9 },
  { code: 'MARCH', name: 'March', startMonth: 3 },
];
const SCHOOL_INTAKES = [{ code: 'JANUARY', name: 'January', startMonth: 1 }];
const standardIntakes = () => (schoolMode() ? SCHOOL_INTAKES : COLLEGE_INTAKES);

const pad2 = (n: number) => String(n).padStart(2, '0');

/** b450: a school's year is the calendar year (2027); a college's runs over two (2026/2027). */
const codeValid = (code: string) => (schoolMode() ? /^\d{4}$/.test(code)
  : /^\d{4}\/\d{4}$/.test(code) && Number(code.slice(5)) === Number(code.slice(0, 4)) + 1);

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
  if (schoolMode()) {   // the coming school year: next year from September on
    const y = latest ? Number(latest.code.slice(0, 4)) + 1 : (now.getMonth() >= 8 ? now.getFullYear() + 1 : now.getFullYear());
    return { code: String(y), startDate: '', endDate: '', current: !years.length };
  }
  const first = latest ? Number(latest.code.slice(0, 4)) + 1 : (now.getMonth() >= 6 ? now.getFullYear() : now.getFullYear() - 1);
  return { code: `${first}/${first + 1}`, startDate: '', endDate: '', current: !years.length };
}

/**
 * When an intake starts in a year: as it did the year before, a year on; otherwise the first of its month, July to December in
 * the first calendar year of the code (September 2026 in 2026/2027) and January to June in the second (March 2027).
 */
function defaultStart(code: string, intakeId: number | undefined, month: number, years: AcademicYear[]) {
  const first = Number(code.slice(0, 4));
  const school = schoolMode();
  const before = years.find((y) => y.code === (school ? String(first - 1) : `${first - 1}/${first}`))?.intakes?.find((i) => i.intakeId === intakeId);
  if (before) return `${Number(before.startDate.slice(0, 4)) + 1}${before.startDate.slice(4)}`;
  return `${school || month >= 7 ? first : first + 1}-${pad2(month)}-01`;
}

function intakeLines(form: YearForm, years: AcademicYear[], intakes: Intake[]): IntakeLine[] {
  const code = codeValid(form.code) ? form.code : schoolMode() ? String(new Date().getFullYear() + 1) : '2026/2027';
  if (!intakes.length) {
    return standardIntakes().map((x) => ({ key: x.code, name: x.name, month: x.startMonth, on: true,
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
  const school = schoolMode();
  // a school year runs from 1 January to 31 December; a college's twelve months from its first intake
  const startDate = dates?.startDate ?? (school && codeOk ? `${code}-01-01` : firstStart);
  const endDate = dates?.endDate ?? (school && codeOk ? `${code}-12-31` : firstStart ? yearEnd(firstStart) : '');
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
            {school
              ? <TextField required label="Academic year" value={code} onChange={(e) => changeCode(e.target.value.trim())} placeholder="2027"
                error={!!code && !codeOk} helperText={code && !codeOk ? 'The calendar year, e.g. 2027' : 'The calendar year, January to December, e.g. 2027'} />
              : <TextField required label="Academic year" value={code} onChange={(e) => changeCode(e.target.value.trim())} placeholder="2026/2027"
                error={!!code && !codeOk} helperText={code && !codeOk ? 'Two consecutive years, e.g. 2026/2027' : 'e.g. 2026/2027'} />}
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
                    {l.intakeId || standardIntakes().some((x) => x.code === l.key) ? (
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
              <Alert severity="info" icon={false} action={<Button color="inherit" size="small" disabled={!startDate} onClick={() => setDates({ startDate, endDate })}>Change</Button>}>
                {school && codeOk ? <>The year runs from <b>{formatDate(startDate)}</b> to <b>{formatDate(endDate)}</b>.</>
                  : firstStart ? <>The year runs from <b>{formatDate(startDate)}</b> to <b>{formatDate(endDate)}</b>, twelve months from its first intake.</>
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
