import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import {
  Alert, Autocomplete, Box, Button, Card, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, Stack,
  Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import EditIcon from '@mui/icons-material/Edit';
import ContentCopyIcon from '@mui/icons-material/ContentCopy';
import CloseIcon from '@mui/icons-material/Close';
import { api } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';

// b457: a school's subjects, class by class; saving a class's list approves it (term registration, marks and reports use it)
const staff = { realm: 'staff' as const };
interface Subject { moduleId?: number; code?: string; title: string }
interface ClassSubjects { classId: number; classCode: string; className: string; version?: number; savedBy?: string; subjects: Subject[] }
interface Overview { classes: ClassSubjects[]; catalogue: Subject[] }

const PRE_PRIMARY = ['Kusoma', 'Kuandika', 'Kuhesabu', 'Afya na Mazingira', 'Sanaa na Ubunifu', 'English'];
const PRIMARY = ['Kiswahili', 'English', 'Mathematics', 'Science and Technology', 'Social Studies', 'Civics and Moral Education',
  'Vocational Skills', 'Religion', 'Arts and Sports', 'French'];
const SECONDARY = ['Kiswahili', 'English Language', 'Basic Mathematics', 'Biology', 'Chemistry', 'Physics', 'Geography', 'History', 'Civics',
  'Literature in English', 'Commerce', 'Book-keeping', 'Computer Studies', 'Religion'];
const common = (code: string) => (code.startsWith('FORM') ? SECONDARY : code.startsWith('STD') ? PRIMARY : PRE_PRIMARY);

export default function SchoolSubjectsTab({ canEdit }: { canEdit: boolean }) {
  const q = useQuery({ queryKey: ['school', 'subjects'], queryFn: () => api<Overview>('/api/school/subjects', staff) });
  const [editing, setEditing] = useState<ClassSubjects | null>(null);
  const [copying, setCopying] = useState<ClassSubjects | null>(null);
  if (q.isLoading) return <Loading />;
  const classes = q.data?.classes ?? [];
  const missing = classes.filter((c) => !c.subjects.length).length;
  return (
    <Box>
      <ErrorAlert error={q.error} onRetry={() => q.refetch()} />
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Each class&apos;s subjects. Saving a list approves it: pupils are registered in their class&apos;s subjects each term, and marks and school
        reports go by subject. A changed list applies from the pupils&apos; next term registration.
      </Typography>
      {!classes.length && <Alert severity="info">Add the classes first, on the Classes tab.</Alert>}
      {missing > 0 && classes.length > 0 && <Alert severity="warning" sx={{ mb: 2 }}>{missing} of {classes.length} classes have no subjects yet.</Alert>}
      {classes.length > 0 && (
        <Card><Table size="small">
          <TableHead><TableRow><TableCell>Class</TableCell><TableCell>Subjects</TableCell><TableCell>Approved</TableCell>{canEdit && <TableCell />}</TableRow></TableHead>
          <TableBody>
            {classes.map((c) => (
              <TableRow key={c.classId} hover sx={{ verticalAlign: 'top' }}>
                <TableCell><Typography fontWeight={600}>{c.className}</Typography></TableCell>
                <TableCell>
                  {c.subjects.length ? <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                    {c.subjects.map((s) => <Chip key={s.moduleId} size="small" label={s.title} title={s.code} />)}
                  </Stack> : <Typography variant="body2" color="text.secondary">None yet</Typography>}
                </TableCell>
                <TableCell>{c.version ? <Typography variant="body2">Version {c.version}{c.savedBy ? `, ${c.savedBy}` : ''}</Typography> : '-'}</TableCell>
                {canEdit && <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                  <IconButton size="small" aria-label={`Subjects of ${c.className}`} onClick={() => setEditing(c)}><EditIcon fontSize="small" /></IconButton>
                  {c.subjects.length > 0 && <IconButton size="small" aria-label={`Copy the subjects of ${c.className}`} onClick={() => setCopying(c)}><ContentCopyIcon fontSize="small" /></IconButton>}
                </TableCell>}
              </TableRow>
            ))}
          </TableBody>
        </Table></Card>
      )}
      {editing && <SubjectsDialog cls={editing} catalogue={q.data?.catalogue ?? []} onClose={() => setEditing(null)} />}
      {copying && <CopyDialog from={copying} classes={classes} onClose={() => setCopying(null)} />}
    </Box>
  );
}

function SubjectsDialog({ cls, catalogue, onClose }: { cls: ClassSubjects; catalogue: Subject[]; onClose: () => void }) {
  const qc = useQueryClient();
  const [list, setList] = useState<Subject[]>(cls.subjects);
  const [text, setText] = useState('');
  const has = (t: string) => list.some((s) => s.title.toLowerCase() === t.trim().toLowerCase());
  const add = (t: string) => {
    const title = t.trim().replace(/\s+/g, ' ');
    if (title.length < 2 || has(title)) return;
    const known = catalogue.find((s) => s.title.toLowerCase() === title.toLowerCase());
    setList([...list, known ?? { title }]);
    setText('');
  };
  const save = useMutation({
    mutationFn: () => api<ClassSubjects>(`/api/school/subjects/${cls.classId}`, { ...staff, method: 'PUT', body: { subjects: list.map((s) => ({ code: s.code, title: s.title })) } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['school', 'subjects'] }); onClose(); },
  });
  const options = Array.from(new Set([...catalogue.map((s) => s.title), ...common(cls.classCode)])).filter((t) => !has(t));
  const suggested = common(cls.classCode).filter((t) => !has(t));
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Subjects of {cls.className}</DialogTitle>
      <DialogContent>
        <Stack spacing={1} sx={{ mb: 2, mt: 1 }}>
          {list.map((s, i) => (
            <Stack key={s.title} direction="row" alignItems="center" spacing={1}>
              <Typography sx={{ width: 24 }} color="text.secondary">{i + 1}</Typography>
              <Typography sx={{ flex: 1 }}>{s.title}</Typography>
              {s.code && <Typography variant="caption" color="text.secondary" sx={{ fontFamily: 'monospace' }}>{s.code}</Typography>}
              <IconButton size="small" aria-label={`Remove ${s.title}`} onClick={() => setList(list.filter((x) => x !== s))}><CloseIcon fontSize="small" /></IconButton>
            </Stack>
          ))}
          {!list.length && <Typography color="text.secondary">No subjects yet. Add them below, or take the usual ones.</Typography>}
        </Stack>
        <Stack direction="row" spacing={1}>
          <Autocomplete freeSolo fullWidth options={options} inputValue={text} onInputChange={(_, v) => setText(v)}
            onChange={(_, v) => typeof v === 'string' && add(v)}
            renderInput={(p) => <TextField {...p} size="small" label="Add a subject" placeholder="Type a subject's name"
              onKeyDown={(e) => { if (e.key === 'Enter' && text.trim()) { e.preventDefault(); add(text); } }} />} />
          <Button onClick={() => add(text)} disabled={text.trim().length < 2}>Add</Button>
        </Stack>
        {suggested.length > 0 && (
          <Box sx={{ mt: 2 }}>
            <Typography variant="caption" color="text.secondary">Usual subjects for this class (check against the current syllabus):</Typography>
            <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap" sx={{ mt: 0.5 }}>
              {suggested.map((t) => <Chip key={t} size="small" variant="outlined" label={`+ ${t}`} onClick={() => add(t)} />)}
            </Stack>
          </Box>
        )}
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!list.length || save.isPending} onClick={() => save.mutate()}>Save and approve</Button>
      </DialogActions>
    </Dialog>
  );
}

function CopyDialog({ from, classes, onClose }: { from: ClassSubjects; classes: ClassSubjects[]; onClose: () => void }) {
  const qc = useQueryClient();
  const [to, setTo] = useState<number[]>([]);
  const copy = useMutation({
    mutationFn: () => api(`/api/school/subjects/${from.classId}/copy`, { ...staff, method: 'POST', body: { toClassIds: to } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['school', 'subjects'] }); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Copy the subjects of {from.className}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>The ticked classes get the same {from.subjects.length} subjects, replacing their own.</Typography>
        {classes.filter((c) => c.classId !== from.classId).map((c) => (
          <FormControlLabel key={c.classId} sx={{ display: 'block' }} label={c.className}
            control={<Checkbox size="small" checked={to.includes(c.classId)} onChange={() => setTo((t) => (t.includes(c.classId) ? t.filter((x) => x !== c.classId) : [...t, c.classId]))} />} />
        ))}
        <ErrorAlert error={copy.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!to.length || copy.isPending} onClick={() => copy.mutate()}>Copy</Button>
      </DialogActions>
    </Dialog>
  );
}
