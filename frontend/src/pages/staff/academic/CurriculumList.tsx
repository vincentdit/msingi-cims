// Part of the AcademicPages pages (split from AcademicPages.tsx in b419, review R-10).
import AddIcon from '@mui/icons-material/Add';
import { ownDepartments } from '../../../components/departments';
import { Alert, Box, Button, Card, CardActionArea, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Switch, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography } from '@mui/material';
import { TableBody } from '../../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, formatDate } from '../../../api/client';
import { type CourseModule, type Curriculum, type CurriculumSummary, type Department, type Programme } from '../../../api/types';
import { ErrorAlert, Loading, humanise, statusColour } from '../../../components/common';
import { StaffLink } from '../../../components/StaffLink';
import NactvetCurriculumDialog from '../NactvetCurriculumDialog';
import { pcode } from '../../../components/programmeCodes';
import { PREPARERS, defaultYear, num, staff, useRoles, useYears } from './shared';

export function CurriculumList() {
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

export function ModuleCatalogue() {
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
