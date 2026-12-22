import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import {
  Box, Button, Card, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, Stack, Switch, Table,
  Tab, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/Edit';
import PlaylistAddIcon from '@mui/icons-material/PlaylistAdd';
import { api } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { useSession } from '../../auth/session';
import { CampusesTab } from './StructurePages';
import SchoolSubjectsTab from './SchoolSubjectsTab';

// b450: a school's classes: a name, a short code and the number of places; no department, NACTVET award, level or semesters
const staff = { realm: 'staff' as const };
interface SchoolClass { id: number; code: string; name: string; capacity?: number; active: boolean; pupils: number }
interface Standard { code: string; name: string; level: 'PRE_PRIMARY' | 'PRIMARY' | 'SECONDARY' | 'ADVANCED' }
const LEVELS: [Standard['level'], string][] = [['PRE_PRIMARY', 'Pre-primary'], ['PRIMARY', 'Primary'], ['SECONDARY', 'O-level'], ['ADVANCED', 'A-level']];
const WRITERS = ['INSTITUTION_ADMIN', 'REGISTRAR', 'DEPUTY_PRINCIPAL_ACADEMIC', 'PRINCIPAL'];

export default function SchoolClassesPage() {
  const { user } = useSession();
  const canEdit = (user('staff')?.roles ?? []).some((r) => WRITERS.includes(r));
  const q = useQuery({ queryKey: ['school', 'classes'], queryFn: () => api<SchoolClass[]>('/api/school/classes', staff) });
  const [editing, setEditing] = useState<SchoolClass | 'new' | null>(null);
  const [usual, setUsual] = useState(false);
  // b456: a school's campuses (branches) are kept here, as a college keeps them beside its programmes
  const [tab, setTab] = useState<'classes' | 'subjects' | 'campuses'>('classes');
  const campusEdit = (user('staff')?.roles ?? []).some((r) => r === 'INSTITUTION_ADMIN' || r === 'DEPUTY_PRINCIPAL_ACADEMIC');
  return (
    <Box>
      <PageTitle title="Classes" subtitle="The classes the school teaches, in their order. Pupils, fees, the timetable, marks and school reports all go by class."
        action={canEdit && tab === 'classes' && <Stack direction="row" spacing={1}>
          <Button startIcon={<PlaylistAddIcon />} onClick={() => setUsual(true)}>Add the usual classes</Button>
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add a class</Button>
        </Stack>} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}>
        <Tab value="classes" label="Classes" />
        <Tab value="subjects" label="Subjects" />
        <Tab value="campuses" label="Campuses" />
      </Tabs>
      {tab === 'campuses' && <CampusesTab canEdit={campusEdit} />}
      {tab === 'subjects' && <SchoolSubjectsTab canEdit={canEdit} />}
      {tab === 'classes' && <ErrorAlert error={q.error} onRetry={() => q.refetch()} />}
      {tab !== 'classes' ? null : q.isLoading ? <Loading /> : (
        <Card><Table size="small">
          <TableHead><TableRow>
            <TableCell>S/N</TableCell><TableCell>Code</TableCell><TableCell>Class</TableCell><TableCell align="right">Places</TableCell>
            <TableCell align="right">Pupils</TableCell><TableCell>Status</TableCell>{canEdit && <TableCell />}
          </TableRow></TableHead>
          <TableBody>
            {(q.data ?? []).length === 0 && (
              <TableRow><TableCell colSpan={7} sx={{ py: 3, color: 'text.secondary' }}>
                No classes yet. Add the usual classes (Baby class to Standard VII, or Form I to VI) in one go, or one by one.
              </TableCell></TableRow>
            )}
            {(q.data ?? []).map((c, i) => (
              <TableRow key={c.id} hover>
                <TableCell>{i + 1}</TableCell>
                <TableCell sx={{ fontFamily: 'monospace' }}>{c.code}</TableCell>
                <TableCell><Typography fontWeight={600}>{c.name}</Typography></TableCell>
                <TableCell align="right">{c.capacity ?? '-'}</TableCell>
                <TableCell align="right">{c.pupils}</TableCell>
                <TableCell>{c.active ? <Chip size="small" color="success" label="Taught" /> : <Chip size="small" label="Not taught now" />}</TableCell>
                {canEdit && <TableCell align="right"><IconButton size="small" aria-label={`Edit ${c.name}`} onClick={() => setEditing(c)}><EditIcon fontSize="small" /></IconButton></TableCell>}
              </TableRow>
            ))}
          </TableBody>
        </Table></Card>
      )}
      {editing && <ClassDialog cls={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {usual && <UsualDialog have={(q.data ?? []).map((c) => c.code)} onClose={() => setUsual(false)} />}
    </Box>
  );
}

function ClassDialog({ cls, onClose }: { cls: SchoolClass | null; onClose: () => void }) {
  const qc = useQueryClient();
  const [f, setF] = useState({ code: cls?.code ?? '', name: cls?.name ?? '', capacity: cls?.capacity ? String(cls.capacity) : '', active: cls?.active ?? true });
  const m = useMutation({
    mutationFn: () => api<SchoolClass>(cls ? `/api/school/classes/${cls.id}` : '/api/school/classes', { ...staff, method: cls ? 'PUT' : 'POST',
      body: { code: f.code, name: f.name, capacity: f.capacity ? Number(f.capacity) : null, active: f.active } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['school', 'classes'] }); qc.invalidateQueries({ queryKey: ['staff'] }); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{cls ? cls.name : 'Add a class'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField label="Name" required value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} placeholder="Standard I" />
          <TextField label="Code" required={!cls} disabled={!!cls} value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })}
            placeholder="STD1" helperText={cls ? 'A class keeps its code' : 'Short, letters and digits; used in pupils\' numbers and reports'} />
          <TextField label="Places (optional)" type="number" value={f.capacity} onChange={(e) => setF({ ...f, capacity: e.target.value })}
            helperText="How many pupils the class takes" />
          <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Taught now (offered to parents)" />
        </Stack>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.name.trim() || (!cls && !f.code.trim()) || m.isPending} onClick={() => m.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function UsualDialog({ have, onClose }: { have: string[]; onClose: () => void }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['school', 'standards'], queryFn: () => api<Standard[]>('/api/school/classes/standards', staff) });
  const [picked, setPicked] = useState<string[]>([]);
  const [capacity, setCapacity] = useState('');
  const m = useMutation({
    mutationFn: () => api<SchoolClass[]>('/api/school/classes/standards', { ...staff, method: 'POST', body: { codes: picked, capacity: capacity ? Number(capacity) : null } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['school', 'classes'] }); qc.invalidateQueries({ queryKey: ['staff'] }); onClose(); },
  });
  const toggle = (code: string) => setPicked((p) => (p.includes(code) ? p.filter((c) => c !== code) : [...p, code]));
  const tickLevel = (level: Standard['level']) => {
    const codes = (q.data ?? []).filter((s) => s.level === level && !have.includes(s.code)).map((s) => s.code);
    setPicked((p) => (codes.every((c) => p.includes(c)) ? p.filter((c) => !codes.includes(c)) : [...new Set([...p, ...codes])]));
  };
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Add the usual classes</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Tick the classes the school runs. Classes it already has stay as they are.</Typography>
        {q.isLoading && <Loading />}
        {LEVELS.map(([level, label]) => {
          const list = (q.data ?? []).filter((s) => s.level === level);
          if (!list.length) return null;
          return (
            <Box key={level} sx={{ mb: 1.5 }}>
              <Button size="small" onClick={() => tickLevel(level)}>{label}: tick all</Button>
              <Stack direction="row" useFlexGap flexWrap="wrap">
                {list.map((s) => (
                  <FormControlLabel key={s.code} sx={{ minWidth: 170 }} label={have.includes(s.code) ? `${s.name} (added)` : s.name}
                    control={<Checkbox disabled={have.includes(s.code)} checked={have.includes(s.code) || picked.includes(s.code)} onChange={() => toggle(s.code)} />} />
                ))}
              </Stack>
            </Box>
          );
        })}
        <TextField size="small" type="number" label="Places in each (optional)" value={capacity} onChange={(e) => setCapacity(e.target.value)} sx={{ mt: 1 }} />
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!picked.length || m.isPending} onClick={() => m.mutate()}>Add {picked.length || ''} classes</Button>
      </DialogActions>
    </Dialog>
  );
}
