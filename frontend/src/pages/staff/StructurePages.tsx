import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/EditOutlined';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import {
  Alert, Box, Button, Card, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Switch, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import type { Campus, Department, NamedItem, Programme } from '../../api/types';
import { ErrorAlert, Loading } from '../../components/common';
import { useSession } from '../../auth/session';

const staff = { realm: 'staff' as const };

export const useCampuses = () => useQuery({ queryKey: ['staff', 'campuses'], queryFn: () => api<Campus[]>('/api/academic/campuses', staff) });
export const useFaculties = () => useQuery({ queryKey: ['staff', 'faculties'], queryFn: () => api<NamedItem[]>('/api/academic/faculties', staff) });
export const useCategories = () => useQuery({ queryKey: ['staff', 'student-categories'], queryFn: () => api<NamedItem[]>('/api/academic/student-categories', staff) });
export const useProgrammeCampuses = () => useQuery({ queryKey: ['staff', 'programme-campuses'], queryFn: () => api<Record<string, number[]>>('/api/academic/programme-campuses', staff) });

const CODE = /^[A-Z0-9_-]{2,20}$/;

/** Campuses of the institution (FR-ACA-01): one main campus; programmes are taught at one or more campuses. */
export function CampusesTab({ canEdit }: { canEdit: boolean }) {
  const qc = useQueryClient();
  const q = useCampuses();
  const empty = { id: 0, code: '', name: '', region: '', district: '', address: '', main: false, active: true };
  const [form, setForm] = useState<typeof empty | null>(null);
  const save = useMutation({
    mutationFn: (f: typeof empty) => api(f.id ? `/api/academic/campuses/${f.id}` : '/api/academic/campuses', { method: f.id ? 'PUT' : 'POST', ...staff,
      body: { code: f.code, name: f.name, region: f.region || null, district: f.district || null, address: f.address || null, main: f.main, active: f.active } }),
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', 'campuses'] }); },
  });
  if (q.isLoading) return <Loading />;
  return (
    <>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1.5 }}>
        <Typography variant="body2" color="text.secondary">A programme with no campus listed is taught at the main campus. Students are placed at their programme's campus at hand-over and move only by an approved transfer.</Typography>
        {canEdit && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setForm(empty)} sx={{ flexShrink: 0, ml: 2 }}>New campus</Button>}
      </Stack>
      <ErrorAlert error={q.error} />
      <Card><TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Campus</TableCell><TableCell>Location</TableCell><TableCell align="right">Programmes</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {q.data?.length === 0 && <TableRow><TableCell colSpan={5}><Typography color="text.secondary">No campuses listed: the institution has one site.</Typography></TableCell></TableRow>}
          {q.data?.map((c) => (
            <TableRow key={c.id} hover={canEdit} sx={{ cursor: canEdit ? 'pointer' : 'default' }}
              onClick={() => canEdit && setForm({ id: c.id, code: c.code, name: c.name, region: c.region ?? '', district: c.district ?? '', address: c.address ?? '', main: c.main, active: c.active })}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.code}</TableCell>
              <TableCell>{c.name}</TableCell>
              <TableCell>{[c.address, c.district, c.region].filter(Boolean).join(', ') || '—'}</TableCell>
              <TableCell align="right">{c.programmes}</TableCell>
              <TableCell align="right">
                <Stack direction="row" spacing={0.5} justifyContent="flex-end">
                  {c.main && <Chip size="small" color="primary" label="Main campus" />}
                  {!c.active && <Chip size="small" label="Inactive" />}
                </Stack>
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table></TableContainer></Card>
      <Dialog open={!!form} onClose={() => setForm(null)} fullWidth maxWidth="sm">
        <DialogTitle>{form?.id ? form.name : 'New campus'}</DialogTitle>
        {form && (
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              <Stack direction="row" spacing={2}>
                <TextField fullWidth={false} label="Code" required value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} sx={{ width: 160 }}
                  error={!!form.code && !CODE.test(form.code)} helperText="e.g. MAIN, ARUSHA" />
                <TextField label="Name" required fullWidth value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
              </Stack>
              <Stack direction="row" spacing={2}>
                <TextField label="Region" fullWidth value={form.region} onChange={(e) => setForm({ ...form, region: e.target.value })} />
                <TextField label="District" fullWidth value={form.district} onChange={(e) => setForm({ ...form, district: e.target.value })} />
              </Stack>
              <TextField label="Address" value={form.address} onChange={(e) => setForm({ ...form, address: e.target.value })} />
              <Stack direction="row" spacing={2}>
                <FormControlLabel control={<Switch checked={form.main} onChange={(e) => setForm({ ...form, main: e.target.checked })} />} label="Main campus" />
                <FormControlLabel control={<Switch checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />} label="Active" />
              </Stack>
              <ErrorAlert error={save.error} />
            </Stack>
          </DialogContent>
        )}
        <DialogActions><Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={!form || !CODE.test(form.code) || !form.name.trim() || save.isPending} onClick={() => form && save.mutate(form)}>Save</Button></DialogActions>
      </Dialog>
    </>
  );
}

/** The initials of a department's name, as a code to start from: Community Development → CD (b295). */
export function departmentCode(name: string) {
  const words = name.toUpperCase().replace(/[^A-Z0-9 ]/g, ' ').split(/\s+/).filter((w) => w && !['AND', 'OF', 'THE', 'FOR', 'IN'].includes(w));
  const code = words.length === 1 ? words[0].slice(0, 6) : words.map((w) => w[0]).join('');
  return code.slice(0, 20);
}

/**
 * Departments, each optionally under a faculty or school, with the programmes each runs (b295). The college creates its own
 * departments (Community Development, ICT, Agriculture ...); NACTVET's boards (SAT, BTP, HAS ...) are placeholders until their
 * programmes are moved, and switch off when empty.
 */
export function DepartmentsTab({ canEdit }: { canEdit: boolean }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'departments'], queryFn: () => api<Department[]>('/api/academic/departments', staff) });
  const progs = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const faculties = useFaculties();
  const empty = { id: 0, code: '', name: '', facultyId: '', active: true, programmeIds: [] as number[], codeTyped: false, board: '' };
  const [form, setForm] = useState<typeof empty | null>(null);
  const save = useMutation({
    mutationFn: (f: typeof empty) => api(f.id ? `/api/academic/departments/${f.id}` : '/api/academic/departments', { method: f.id ? 'PUT' : 'POST', ...staff,
      body: { code: f.code, name: f.name.trim(), active: f.active, facultyId: f.facultyId ? Number(f.facultyId) : null, programmeIds: f.programmeIds } }),
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', 'departments'] }); qc.invalidateQueries({ queryKey: ['staff', 'programmes'] }); },
  });
  // b305: a department nothing uses can be deleted; CIMS refuses, saying what uses it, when something still does
  // b307: one still holding programmes moves them (with their modules and staff) to another department first, in the same step
  // b308: guarded: only the Institution Administrator, only an inactive department, its code typed again and a reason (kept in the audit trail)
  const { user } = useSession();
  const isAdmin = (user('staff')?.roles ?? []).includes('INSTITUTION_ADMIN');
  const [removing, setRemoving] = useState<Department | null>(null);
  const [moveTo, setMoveTo] = useState('');
  const [confirmCode, setConfirmCode] = useState('');
  const [reason, setReason] = useState('');
  const remove = useMutation({
    mutationFn: (d: Department) => api(`/api/academic/departments/${d.id}/delete`, { method: 'POST', ...staff,
      body: { moveTo: moveTo ? Number(moveTo) : null, confirmCode: confirmCode.trim(), reason: reason.trim() } }),
    onSuccess: () => { setRemoving(null); qc.invalidateQueries({ queryKey: ['staff', 'departments'] }); qc.invalidateQueries({ queryKey: ['staff', 'programmes'] }); },
  });
  const askRemove = (d: Department) => { remove.reset(); setMoveTo(''); setConfirmCode(''); setReason(''); setRemoving(d); };
  const codeOk = !!removing && confirmCode.trim().toUpperCase() === removing.code.toUpperCase();
  const canDelete = !!removing && codeOk && reason.trim().length >= 10 && (!removing.programmes || !!moveTo) && !remove.isPending;
  const facultyName = (id?: number) => faculties.data?.find((f) => f.id === id)?.name;
  const deptName = (id: number) => q.data?.find((d) => d.id === id);
  const own = (q.data ?? []).filter((d) => !d.placeholder);
  const waiting = (q.data ?? []).filter((d) => d.placeholder && (d.programmes ?? 0) > 0);
  const unplaced = (progs.data ?? []).filter((p) => p.departmentPlaceholder).length;
  if (q.isLoading) return <Loading />;
  // b301: a NACTVET board (or "Not yet in a department") opens with its programmes ticked; saving it with the college's own name and code
  // makes it one of the college's departments
  const open = (d?: Department) => {
    const unassigned = d?.placeholder && d.code === 'UNASSIGNED';
    setForm(d
      ? { id: d.id, code: unassigned ? '' : d.code, name: unassigned ? '' : d.name, facultyId: d.facultyId ? String(d.facultyId) : '', active: true,
          codeTyped: !unassigned, board: d.placeholder ? (unassigned ? 'Not yet in a department' : `${d.name} (${d.code})`) : '',
          programmeIds: (progs.data ?? []).filter((p) => p.departmentId === d.id).map((p) => p.id) }
      : empty);
  };
  return (
    <>
      {!!unplaced && (
        <Alert severity="warning" sx={{ mb: 1.5 }}>
          {`${unplaced} programme(s) are not yet in one of the college's departments: they sit under NACTVET's boards (${waiting.map((d) => d.code).join(', ')}), which are not departments. `
            + 'Either rename a board as one of the college\'s departments (it keeps its programmes), or create the college\'s departments (for example Community Development, ICT, '
            + 'Agriculture) and tick the programmes each one runs. A board with no programme left is switched off.'}
        </Alert>
      )}
      <Dialog open={!!removing} onClose={() => setRemoving(null)} fullWidth maxWidth="sm">
        <DialogTitle>{`Delete ${removing?.name ?? ''}`}</DialogTitle>
        {removing && (
          <DialogContent>
            <Alert severity="error" sx={{ mb: 2 }}>
              {`Deleting ${removing.name} (${removing.code}) cannot be undone. CIMS checks first that nothing else uses it.`}
            </Alert>
            <Stack spacing={2}>
              {!!removing.programmes && (
                <>
                  <Typography variant="body2">
                    {`It still runs ${removing.programmes} programme(s). They move to the department you choose, with their modules and the staff records of ${removing.name}.`}
                  </Typography>
                  <TextField select label="Move its programmes to" value={moveTo} onChange={(e) => setMoveTo(e.target.value)}>
                    {own.filter((x) => x.id !== removing.id && x.active).map((x) => <MenuItem key={x.id} value={String(x.id)}>{`${x.name} (${x.code})`}</MenuItem>)}
                  </TextField>
                </>
              )}
              <TextField label="Why is it deleted?" required value={reason} onChange={(e) => setReason(e.target.value)} multiline minRows={2}
                helperText="At least 10 characters; kept in the audit trail" />
              <TextField label={`Type the code ${removing.code} to confirm`} required value={confirmCode} autoComplete="off"
                onChange={(e) => setConfirmCode(e.target.value)} error={!!confirmCode && !codeOk}
                helperText={confirmCode && !codeOk ? 'Does not match the code' : ' '} slotProps={{ htmlInput: { style: { fontFamily: 'monospace', textTransform: 'uppercase' } } }} />
            </Stack>
            <ErrorAlert error={remove.error} />
          </DialogContent>
        )}
        <DialogActions>
          <Button onClick={() => setRemoving(null)}>Cancel</Button>
          <Button variant="contained" color="error" disabled={!canDelete}
            onClick={() => removing && remove.mutate(removing)}>{removing?.programmes ? 'Move programmes and delete' : 'Delete permanently'}</Button>
        </DialogActions>
      </Dialog>
      <Stack direction="row" justifyContent="flex-end" sx={{ mb: 1.5 }}>
        {canEdit && <Button variant="contained" startIcon={<AddIcon />} onClick={() => open()}>New department</Button>}
      </Stack>
      <Card><TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Department</TableCell><TableCell>Faculty / school</TableCell><TableCell align="right">Programmes</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {own.map((d) => (
            <TableRow key={d.id} hover={canEdit} sx={{ cursor: canEdit ? 'pointer' : 'default' }} onClick={() => canEdit && open(d)}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{d.code}</TableCell><TableCell>{d.name}</TableCell>
              <TableCell>{facultyName(d.facultyId) ?? '—'}</TableCell>
              <TableCell align="right">{d.programmes ?? 0}</TableCell>
              <TableCell align="right">
                {!d.active && <Chip size="small" label="Inactive" sx={{ mr: 1 }} />}
                {canEdit && <Button size="small" startIcon={<EditIcon />} onClick={(e) => { e.stopPropagation(); open(d); }}>Edit</Button>}
                {isAdmin && !d.active && (
                  <Tooltip title="Delete this inactive department (its code and a reason are asked for)">
                    <Button size="small" color="error" startIcon={<DeleteIcon />} disabled={remove.isPending}
                      onClick={(e) => { e.stopPropagation(); askRemove(d); }}>Delete</Button>
                  </Tooltip>
                )}
              </TableCell>
            </TableRow>
          ))}
          {!own.length && <TableRow><TableCell colSpan={5}><Typography variant="body2" color="text.secondary">No departments of the college yet: click New department.</Typography></TableCell></TableRow>}
          {waiting.map((d) => (
            <TableRow key={d.id} hover={canEdit} sx={{ bgcolor: 'action.hover', cursor: canEdit ? 'pointer' : 'default' }} onClick={() => canEdit && open(d)}>
              <TableCell sx={{ fontFamily: 'monospace', color: 'text.secondary' }}>{d.code}</TableCell>
              <TableCell sx={{ color: 'text.secondary' }}>{d.code === 'UNASSIGNED' ? 'Not yet in a department' : `${d.name} (NACTVET board)`}</TableCell>
              <TableCell>—</TableCell>
              <TableCell align="right">{d.programmes ?? 0}</TableCell>
              <TableCell align="right">
                {canEdit
                  ? <Button size="small" color="warning" variant="outlined" startIcon={<EditIcon />} onClick={(e) => { e.stopPropagation(); open(d); }}>
                      Rename as a department
                    </Button>
                  : <Chip size="small" color="warning" variant="outlined" label="Move these programmes" />}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table></TableContainer></Card>
      {isAdmin && <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1 }}>
        To delete a department, first make it inactive (Edit, switch Active off, Save); Delete then appears on its row.
      </Typography>}
      <Dialog open={!!form} onClose={() => setForm(null)} fullWidth maxWidth="md">
        <DialogTitle>{form?.board ? 'Make it one of the college\'s departments' : form?.id ? form.name : 'New department'}</DialogTitle>
        {form && (
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              {form.board && <Alert severity="info">
                {`${form.board} is not a department of the college. Give it the college's own name and code (for example Business Studies, BS): it becomes `
                  + `one of the college's departments and keeps its ${form.programmeIds.length} programme(s). You can also tick more programmes to move here. `
                  + 'Programmes you want elsewhere are moved by ticking them in their own department.'}
              </Alert>}
              <Stack direction="row" spacing={2}>
                <TextField label="Name" required fullWidth value={form.name} placeholder="e.g. Community Development"
                  onChange={(e) => setForm({ ...form, name: e.target.value, code: form.codeTyped ? form.code : departmentCode(e.target.value) })} />
                <TextField fullWidth={false} label="Code" required value={form.code} helperText="Short, e.g. CD, ICT, AGRIC"
                  onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase().replace(/[^A-Z0-9_]/g, ''), codeTyped: true })} sx={{ width: 180 }} />
              </Stack>
              <TextField select label="Faculty or school (optional)" value={form.facultyId} onChange={(e) => setForm({ ...form, facultyId: e.target.value })}
                slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                <MenuItem value="">None</MenuItem>
                {faculties.data?.filter((f) => f.active).map((f) => <MenuItem key={f.id} value={String(f.id)}>{f.name}</MenuItem>)}
              </TextField>
              <Box>
                <Typography variant="subtitle2">Programmes this department runs</Typography>
                <Typography variant="caption" color="text.secondary" component="p" sx={{ mb: 1 }}>
                  Tick each programme. A programme ticked here moves from where it is now, with the modules only its curricula use. To move a programme
                  away, tick it in its new department.
                </Typography>
                <Box sx={{ maxHeight: 320, overflowY: 'auto', border: 1, borderColor: 'divider', borderRadius: 1, px: 1 }}>
                  {(progs.data ?? []).map((p) => {
                    const here = form.programmeIds.includes(p.id);
                    const was = form.id && p.departmentId === form.id;
                    const from = deptName(p.departmentId);
                    return (
                      <FormControlLabel key={p.id} sx={{ display: 'flex', my: 0.25 }}
                        control={<Checkbox size="small" checked={here} disabled={!!was}
                          onChange={(e) => setForm({ ...form, programmeIds: e.target.checked ? [...form.programmeIds, p.id] : form.programmeIds.filter((x) => x !== p.id) })} />}
                        label={<Box>
                          <Typography variant="body2">{`${p.name} (${p.awardFamily} ${p.awardLevel})`}</Typography>
                          <Typography variant="caption" color={p.departmentPlaceholder ? 'warning.main' : 'text.secondary'}>
                            {was ? 'In this department' : p.departmentPlaceholder ? `Not yet in a department${from && from.code !== 'UNASSIGNED' ? ` (NACTVET board ${from.code})` : ''}`
                              : `Now in ${from?.name ?? '—'}`}
                          </Typography>
                        </Box>} />
                    );
                  })}
                  {!progs.data?.length && <Typography variant="body2" color="text.secondary" sx={{ py: 1 }}>No programmes yet.</Typography>}
                </Box>
              </Box>
              <FormControlLabel control={<Switch checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />} label="Active" />
              <ErrorAlert error={save.error} />
            </Stack>
          </DialogContent>
        )}
        <DialogActions><Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={!form?.code || !form?.name.trim() || save.isPending} onClick={() => form && save.mutate(form)}>Save</Button></DialogActions>
      </Dialog>
    </>
  );
}

/** A simple code-and-name list: faculties, or student categories priced separately in fee structures. */
export function NamedListTab({ kind, canEdit }: { kind: 'faculties' | 'student-categories'; canEdit: boolean }) {
  const qc = useQueryClient();
  const fq = useFaculties();
  const cq = useCategories();
  const q = kind === 'faculties' ? fq : cq;
  const noun = kind === 'faculties' ? 'faculty or school' : 'student category';
  const empty = { id: 0, code: '', name: '', active: true };
  const [form, setForm] = useState<typeof empty | null>(null);
  const save = useMutation({
    mutationFn: (f: typeof empty) => api(f.id ? `/api/academic/${kind}/${f.id}` : `/api/academic/${kind}`, { method: f.id ? 'PUT' : 'POST', ...staff,
      body: { code: f.code, name: f.name, active: f.active } }),
    onSuccess: () => { setForm(null); qc.invalidateQueries({ queryKey: ['staff', kind] }); },
  });
  if (q.isLoading) return <Loading />;
  return (
    <>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1.5 }}>
        <Typography variant="body2" color="text.secondary">
          {kind === 'faculties' ? 'Optional: group departments into faculties or schools.'
            : 'Optional: categories priced differently, such as regular, evening, weekend or distance. A fee structure can be made for one category; students are billed under theirs, else the general structure.'}
        </Typography>
        {canEdit && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setForm(empty)} sx={{ flexShrink: 0, ml: 2 }}>New {noun.split(' ')[0] === 'faculty' ? 'faculty' : 'category'}</Button>}
      </Stack>
      <Card><TableContainer><Table size="small">
        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Name</TableCell><TableCell /></TableRow></TableHead>
        <TableBody>
          {q.data?.length === 0 && <TableRow><TableCell colSpan={3}><Typography color="text.secondary">None yet.</Typography></TableCell></TableRow>}
          {q.data?.map((c) => (
            <TableRow key={c.id} hover={canEdit} sx={{ cursor: canEdit ? 'pointer' : 'default' }} onClick={() => canEdit && setForm({ ...c })}>
              <TableCell sx={{ fontFamily: 'monospace' }}>{c.code}</TableCell><TableCell>{c.name}</TableCell>
              <TableCell align="right">{!c.active && <Chip size="small" label="Inactive" />}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table></TableContainer></Card>
      <Dialog open={!!form} onClose={() => setForm(null)} fullWidth maxWidth="xs">
        <DialogTitle>{form?.id ? form.name : `New ${noun}`}</DialogTitle>
        {form && (
          <DialogContent>
            <Stack spacing={2} sx={{ mt: 1 }}>
              <TextField label="Code" required value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} />
              <TextField label="Name" required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
              <FormControlLabel control={<Switch checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />} label="Active" />
              <ErrorAlert error={save.error} />
            </Stack>
          </DialogContent>
        )}
        <DialogActions><Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={!form || !CODE.test(form.code) || !form.name.trim() || save.isPending} onClick={() => form && save.mutate(form)}>Save</Button></DialogActions>
      </Dialog>
    </>
  );
}

/** Campus choice for a programme: checkboxes as chips. */
export function CampusPicker({ value, onChange }: { value: number[]; onChange: (v: number[]) => void }) {
  const campuses = useCampuses();
  const active = campuses.data?.filter((c) => c.active) ?? [];
  if (active.length < 2) return null;
  return (
    <Box>
      <Typography variant="caption" color="text.secondary">Taught at (none chosen = the main campus)</Typography>
      <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap sx={{ mt: 0.5 }}>
        {active.map((c) => {
          const on = value.includes(c.id);
          return <Chip key={c.id} label={c.name} color={on ? 'primary' : 'default'} variant={on ? 'filled' : 'outlined'}
            onClick={() => onChange(on ? value.filter((x) => x !== c.id) : [...value, c.id])} />;
        })}
      </Stack>
    </Box>
  );
}
