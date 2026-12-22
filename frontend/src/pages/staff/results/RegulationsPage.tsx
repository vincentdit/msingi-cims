// Part of the ResultsPages pages (split from ResultsPages.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import { ownDepartments } from '../../../components/departments';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/EditOutlined';
import { Alert, Box, Button, Card, CardContent, Checkbox, Chip, Container, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, MenuItem, Stack, Switch, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../../api/client';
import { type AcademicYear, type ClassificationBand, type GradeBand, type Regulation, type ExamSettings } from '../../../api/types';
import { ErrorAlert, Loading, PageTitle } from '../../../components/common';
import { useRoles } from '../MarksPages';
import { RemarkField } from '../../../components/RemarkField';
import { regulationName, suggestLevels } from '../regulationSuggest';
import type { Programme } from '../../../api/types';
import { staff } from './shared';
import { schoolMode } from '../../../locale/schoolText';

/**
 * b450: a Tanzanian school's grading, as NECTA grades its examinations: PSLE (primary) and CSEE (secondary). A school's regulations
 * have no award, levels, GPA, supplementaries or classification: one set covers all its classes (NVA level 1 underneath).
 */
const SCHOOL_SCALES: Record<'PRIMARY' | 'SECONDARY', { label: string; bands: GradeBand[] }> = {
  PRIMARY: { label: 'Primary (as NECTA grades PSLE)', bands: [
    { grade: 'A', minMark: 81, maxMark: 100, points: 5, remark: 'Excellent', passing: true },
    { grade: 'B', minMark: 61, maxMark: 80, points: 4, remark: 'Very good', passing: true },
    { grade: 'C', minMark: 41, maxMark: 60, points: 3, remark: 'Good', passing: true },
    { grade: 'D', minMark: 21, maxMark: 40, points: 2, remark: 'Satisfactory', passing: false },
    { grade: 'E', minMark: 0, maxMark: 20, points: 1, remark: 'Fail', passing: false }] },
  SECONDARY: { label: 'Secondary (as NECTA grades CSEE)', bands: [
    { grade: 'A', minMark: 75, maxMark: 100, points: 1, remark: 'Excellent', passing: true },
    { grade: 'B', minMark: 65, maxMark: 74, points: 2, remark: 'Very good', passing: true },
    { grade: 'C', minMark: 45, maxMark: 64, points: 3, remark: 'Good', passing: true },
    { grade: 'D', minMark: 30, maxMark: 44, points: 4, remark: 'Satisfactory', passing: true },
    { grade: 'F', minMark: 0, maxMark: 29, points: 5, remark: 'Fail', passing: false }] },
};
const schoolForm = (scale: 'PRIMARY' | 'SECONDARY' = 'PRIMARY') => ({
  name: 'School examination regulations', departmentId: null, awardFamily: 'NVA' as const, levelFrom: 1, levelTo: 1, effectiveYearId: 0,
  caWeight: 40, seWeight: 60, caPassPercent: 0, sePassPercent: 0, gpaDecimals: 1, gpaRounding: 'ROUND' as const, suppMaxFailedPercent: 0,
  suppMaxGrade: '', discontinueGpaBelow: null as unknown as number, notes: '', gradeBands: SCHOOL_SCALES[scale].bands.map((b) => ({ ...b })), classifications: [],
});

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
        action={editor && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setForm(schoolMode() ? schoolForm() : {
          name: '', departmentId: null, ...suggestLevels(programmes.data ?? [], (list.data ?? []).filter((x) => !x.departmentId)), effectiveYearId: 0, caWeight: 40, seWeight: 60, caPassPercent: 50, sePassPercent: 50,
          gpaDecimals: 1, gpaRounding: 'ROUND', suppMaxFailedPercent: 50, suppMaxGrade: 'C', discontinueGpaBelow: 2, notes: '',
          gradeBands: [{ grade: 'A', minMark: 80, maxMark: 100, points: 4, remark: 'Excellent', passing: true }, { grade: 'B', minMark: 65, maxMark: 79, points: 3, remark: 'Good', passing: true },
            { grade: 'C', minMark: 50, maxMark: 64, points: 2, remark: 'Average', passing: true }, { grade: 'D', minMark: 40, maxMark: 49, points: 1, remark: 'Poor', passing: false },
            { grade: 'F', minMark: 0, maxMark: 39, points: 0, remark: 'Failure', passing: false }],
          classifications: [{ name: 'First Class', minGpa: 3.5, maxGpa: 4 }, { name: 'Second Class', minGpa: 3, maxGpa: 3.4 }, { name: 'Pass', minGpa: 2, maxGpa: 2.9 }],
        } as RegForm)} sx={{ whiteSpace: 'nowrap' }}>New regulations</Button>} />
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
                    <Typography variant="body2" color="text.secondary">{schoolMode() ? 'All classes' : `${r.awardFamily} level${r.levelFrom === r.levelTo ? ` ${r.levelFrom}` : `s ${r.levelFrom}–${r.levelTo}`}`} · from {r.effectiveYear}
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
                {schoolMode() ? <Typography variant="body2">Tests and class work {r.caWeight}% / end-of-term examination {r.seWeight}%</Typography> : <>
                <Typography variant="body2">CA {r.caWeight} / SE {r.seWeight}; pass marks CA {r.caPassMark}, SE {r.sePassMark}</Typography>
                <Typography variant="body2">GPA to {r.gpaDecimals} decimal{r.gpaDecimals === 1 ? '' : 's'} ({r.gpaRounding === 'ROUND' ? 'rounded' : 'truncated'})</Typography>
                <Typography variant="body2">Supplementary when fewer than {r.suppMaxFailedPercent}% of modules are failed{r.suppMaxGrade && `, capped at ${r.suppMaxGrade}`}; otherwise
                  {r.discontinueGpaBelow != null ? ` discontinue below GPA ${r.discontinueGpaBelow}, else repeat` : ' repeat'}</Typography>
                <Typography variant="body2" sx={{ mt: 0.5 }}>{r.classifications.map((c) => `${c.name} ${c.minGpa}–${c.maxGpa}`).join(' · ')}</Typography></>}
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
  const school = schoolMode();
  if (school) return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>{f.id ? 'Edit regulations' : 'New regulations'}</DialogTitle>
      <DialogContent dividers>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, sm: 6 }}><TextField fullWidth size="small" label="Name" value={f.name} onChange={(e) => { setOwnName(true); setF({ ...f, name: e.target.value }); }} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField select fullWidth size="small" label="Applies from" value={f.effectiveYearId || ''} onChange={(e) => setF({ ...f, effectiveYearId: Number(e.target.value) })}
            helperText="Results of this year and later use these rules, until a newer version applies">
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}</TextField></Grid>
          <Grid size={12}><Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" alignItems="flex-start">
            {n('caWeight', 'Tests and class work %', 190)}{n('seWeight', 'End-of-term examination %', 210, 'The two add up to 100')}
          </Stack></Grid>
        </Grid>
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 2.5 }}>
          <Typography variant="subtitle2" sx={{ flexGrow: 1 }}>Grading scale</Typography>
          {(Object.keys(SCHOOL_SCALES) as ('PRIMARY' | 'SECONDARY')[]).map((k) => (
            <Button key={k} size="small" variant="outlined" onClick={() => setF({ ...f, gradeBands: SCHOOL_SCALES[k].bands.map((b) => ({ ...b })) })}>{SCHOOL_SCALES[k].label}</Button>
          ))}
        </Stack>
        <Typography variant="caption" color={bandsOk ? 'text.secondary' : 'error.main'} sx={{ display: 'block', mb: 1 }}>
          {bandsOk ? 'Whole marks 0 to 100, each in exactly one grade. Change any grade to the school\'s own.' : 'Every whole mark from 0 to 100 must be in exactly one grade: check the From and To marks.'}
        </Typography>
        <Table size="small" sx={{ '& td': { borderBottom: 0, px: 0.5, py: 0.5 }, '& th': { px: 0.5, py: 0.5, fontWeight: 600, color: 'text.secondary' } }}>
          <TableHead><TableRow>
            <TableCell sx={{ width: 90 }}>Grade</TableCell><TableCell sx={{ width: 110 }}>From mark</TableCell><TableCell sx={{ width: 110 }}>To mark</TableCell>
            <TableCell>Remark</TableCell><TableCell sx={{ width: 90 }}>Pass</TableCell><TableCell sx={{ width: 48 }} />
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
                <TableCell><TextField size="small" fullWidth value={b.remark ?? ''} onChange={(e) => band(i, { remark: e.target.value })}
                  slotProps={{ htmlInput: { 'aria-label': `Remark of ${b.grade || 'grade'}` } }} /></TableCell>
                <TableCell><Checkbox checked={b.passing} onChange={(e) => band(i, { passing: e.target.checked })} slotProps={{ input: { 'aria-label': `${b.grade || 'grade'} is a pass` } }} /></TableCell>
                <TableCell><IconButton aria-label={`Remove grade ${b.grade}`} onClick={() => setF({ ...f, gradeBands: f.gradeBands.filter((_, j) => j !== i) })}><DeleteIcon /></IconButton></TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
        <Button startIcon={<AddIcon />} size="small" onClick={() => setF({ ...f, gradeBands: [...f.gradeBands, { grade: '', minMark: 0, maxMark: 0, points: 0, remark: '', passing: false }] })}>Add grade</Button>
        <RemarkField field="results.notes" fullWidth multiline minRows={2} size="small" sx={{ mt: 2 }} label="Notes (optional)" value={f.notes ?? ''} onChange={(e) => setF({ ...f, notes: e.target.value })} />
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!bandsOk || !f.name.trim() || !f.effectiveYearId || Number(f.caWeight) + Number(f.seWeight) !== 100 || save.isPending}
          onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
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
            {ownDepartments(departments.data, f.departmentId).map((d) => <MenuItem key={d.id} value={d.id}>{d.name}</MenuItem>)}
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
  const [avgOn, setAvgOn] = useState(settings.caMinPercent != null);
  const [avg, setAvg] = useState(String(settings.caMinPercent != null ? Number(settings.caMinPercent) : 50));
  const t = Number(threshold);
  const a = Number(after);
  const v = Number(avg);
  const vOk = !avgOn || (avg.trim() !== '' && v > 0 && v <= 100);
  const valid = threshold !== '' && t >= 0 && t <= 100 && Number.isInteger(a) && a >= 1 && a <= 50 && vOk;
  const caMin = avgOn ? v : null;
  const changed = t !== Number(settings.minAttendancePercent) || a !== settings.attendanceAlertAfterSessions || caMin !== (settings.caMinPercent == null ? null : Number(settings.caMinPercent));
  return (
    <Card sx={{ mb: 2 }}>
      <CardContent>
        <Typography variant="subtitle1" sx={{ fontWeight: 600 }}>Examination eligibility</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>What a student needs to sit a semester examination. Applies to the next list generated.
          Always required: every coursework item marked and passed (none missed, the coursework total at least the pass mark, every item at least its minimum),
          and the examination fees paid (Fee setup › Clearance rules › Examination; without that rule, the year's fees in full).</Typography>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }}>
          <TextField size="small" type="number" label="Minimum attendance %" value={threshold} onChange={(e) => setThreshold(e.target.value)} disabled={!editable}
            sx={{ width: { md: 190 } }} slotProps={{ htmlInput: { min: 0, max: 100, step: 1 } }} />
          <TextField size="small" type="number" label="Warn students after (sessions)" value={after} onChange={(e) => setAfter(e.target.value)} disabled={!editable}
            sx={{ width: { md: 230 } }} slotProps={{ htmlInput: { min: 1, max: 50 } }} />
          {editable && (
            <Button variant="outlined" disabled={!valid || !changed || saving}
              onClick={() => onSave({ minAttendancePercent: t, attendanceAlertAfterSessions: a, eligibilityRequiresCa: true, eligibilityRequiresClearance: true, caMinPercent: caMin ?? 0 })}>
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
            <TableCell>Coursework passed</TableCell><TableCell>Coursework average</TableCell><TableCell>Fees paid</TableCell><TableCell>Rules</TableCell><TableCell />
          </TableRow></TableHead>
          <TableBody>
            {rows.map((r) => (
              <TableRow key={r.departmentId} sx={{ '& td': { color: r.own ? undefined : 'text.secondary' } }}>
                <TableCell>{r.departmentName}</TableCell>
                <TableCell align="right">{Number(r.minAttendancePercent)}%</TableCell>
                <TableCell align="right">{r.attendanceAlertAfterSessions} sessions</TableCell>
                <TableCell>Always</TableCell><TableCell>{r.caMinPercent != null ? `${Number(r.caMinPercent)}% theory and practical` : 'Not required'}{r.own && r.caMinFromCollege ? " (college's)" : ''}</TableCell><TableCell>Always</TableCell>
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
      body: { minAttendancePercent: t, attendanceAlertAfterSessions: a, requiresCa: true, requiresClearance: true, caMinPercent: avgMode === 'own' ? v : avgMode === 'off' ? 0 : null } }),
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
        </Stack>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!tOk || !aOk || !vOk || save.isPending} onClick={() => save.mutate()}>Save</Button></DialogActions>
    </Dialog>
  );
}
