import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import type { SchemeAlmanacEntry, AssessmentScheme, SchemeItem } from '../../api/types';
import { ErrorAlert, Loading } from '../../components/common';
import { almanacLabel, nextName, schemeProblems, weightOf } from './assessmentScheme';

const staff = { realm: 'staff' as const };
const COLLEGE = 'college';
const STARTER: SchemeItem[] = [
  { name: 'CAT 1', category: 'CA', weight: 10, maxScore: 30, passMark: 12 },
  { name: 'CAT 2', category: 'CA', weight: 10, maxScore: 30, passMark: 12 },
  { name: 'Assignment 1', category: 'CA', weight: 10, maxScore: 20, passMark: 8 },
  { name: 'Assignment 2', category: 'CA', weight: 10, maxScore: 20, passMark: 8 },
  { name: 'Semester examination', category: 'SE', weight: 60, maxScore: 100, passMark: 50 },
];

interface ApplyResult { checked: number; changed: number; changes: string[]; kept: string[] }

/**
 * b203: the Examinations Office's assessment scheme for a semester: the coursework items (CAT 1, CAT 2, Assignment 1, ...) and the
 * examination papers, each with a weight, what it is marked out of, a pass mark and the Almanac entry that opens its marks entry.
 */
export default function AssessmentSchemeDialog({ semesterId, semesterName, onClose }: { semesterId: number; semesterName?: string; onClose: () => void }) {
  const schemes = useQuery({ queryKey: ['staff', 'assessment-schemes', semesterId], queryFn: () => api<AssessmentScheme[]>(`/api/exams/semesters/${semesterId}/assessment-schemes`, staff) });
  const depts = useQuery({ queryKey: ['staff', 'departments'], queryFn: () => api<{ id: number; code: string; name: string; active: boolean }[]>('/api/academic/departments', staff) });
  const almanac = useQuery({ queryKey: ['staff', 'almanac-entries', semesterId], queryFn: () => api<SchemeAlmanacEntry[]>(`/api/exams/semesters/${semesterId}/almanac-entries`, staff) });
  const [dept, setDept] = useState<string>(COLLEGE);
  const [items, setItems] = useState<SchemeItem[] | null>(null);
  const [applied, setApplied] = useState<ApplyResult | null>(null);
  const current = schemes.data?.find((s) => (s.departmentId == null ? COLLEGE : String(s.departmentId)) === dept);

  useEffect(() => {
    if (schemes.data) setItems(current ? current.items.map((i) => ({ ...i })) : STARTER.map((i) => ({ ...i })));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [dept, schemes.data]);

  const body = () => ({
    departmentId: dept === COLLEGE ? null : Number(dept),
    items: (items ?? []).map((i) => ({
      name: i.name.trim(), category: i.category, weight: Number(i.weight), maxScore: Number(i.maxScore),
      passMark: i.passMark == null || String(i.passMark) === '' ? null : Number(i.passMark), calendarEventId: i.calendarEventId ?? null,
    })),
  });
  const save = useMutation({
    mutationFn: () => api<AssessmentScheme[]>(`/api/exams/semesters/${semesterId}/assessment-schemes`, { ...staff, method: 'PUT', body: body() }),
    onSuccess: (x) => schemes.refetch().then(() => x),
  });
  const remove = useMutation({
    mutationFn: () => api<AssessmentScheme[]>(`/api/exams/semesters/${semesterId}/assessment-schemes${dept === COLLEGE ? '' : `?departmentId=${dept}`}`, { ...staff, method: 'DELETE' }),
    onSuccess: () => schemes.refetch(),
  });
  const apply = useMutation({
    mutationFn: () => api<ApplyResult>(`/api/exams/semesters/${semesterId}/assessment-schemes/apply`, { ...staff, method: 'POST' }),
    onSuccess: setApplied,
  });

  const list = items ?? [];
  const problems = schemeProblems(list);
  const set = (i: number, patch: Partial<SchemeItem>) => setItems(list.map((c, j) => (j === i ? { ...c, ...patch } : c)));
  const add = (category: 'CA' | 'SE', stem: string) => {
    const at = category === 'CA' ? list.filter((x) => x.category === 'CA').length : list.length;
    const copy = [...list];
    copy.splice(at, 0, { name: nextName(list, stem), category, weight: 0, maxScore: category === 'CA' ? 30 : 100, passMark: null });
    setItems(copy);
  };
  const deptName = (id: number | null) => (id == null ? 'Whole college' : depts.data?.find((d) => d.id === id)?.name ?? 'Department');

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle>Assessment scheme{semesterName && ` · ${semesterName}`}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          The assessment items every module follows: coursework (CA) items such as CAT 1, CAT 2 and assignments, and the examination (SE) papers.
          The CA weights add up to the module's CA weight and the SE weights to its SE weight; together 100. Link each item to its Almanac entry
          and lecturers can enter its marks only while that entry is on. A department's own scheme comes before the whole college's.
        </Typography>
        {(schemes.isLoading || !items) && <Loading />}
        <ErrorAlert error={schemes.error ?? almanac.error} />
        {items && (
          <>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }} sx={{ mb: 2 }}>
              <TextField fullWidth={false} select size="small" label="Scheme for" value={dept} onChange={(e) => { setDept(e.target.value); save.reset(); remove.reset(); }} sx={{ minWidth: 260 }}>
                <MenuItem value={COLLEGE}>Whole college</MenuItem>
                {(depts.data ?? []).filter((d) => d.active).map((d) => <MenuItem key={d.id} value={String(d.id)}>{d.name}</MenuItem>)}
              </TextField>
              <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                {(schemes.data ?? []).map((s) => <Chip key={s.id} size="small" variant="outlined" color="success" label={`${deptName(s.departmentId)}: ${s.items.length} items`} />)}
                {!schemes.data?.length && <Chip size="small" variant="outlined" label="No scheme yet: modules use one Coursework item and the Semester examination" />}
              </Stack>
            </Stack>
            {!current && <Alert severity="info" sx={{ mb: 2 }}>No scheme for {dept === COLLEGE ? 'the whole college' : deptName(Number(dept))} yet. A suggested one is filled in; change it as you need.</Alert>}
            {current?.updatedByName && <Typography variant="caption" color="text.secondary" component="div" sx={{ mb: 1 }}>Last saved by {current.updatedByName}{current.updatedAt && `, ${formatDateTime(current.updatedAt)}`}</Typography>}

            {(['CA', 'SE'] as const).map((cat) => (
              <Box key={cat} sx={{ mb: 2 }}>
                <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
                  <Typography variant="subtitle2">{cat === 'CA' ? 'Coursework (CA)' : 'Examination (SE)'} · weight {weightOf(list, cat)}</Typography>
                  <Stack direction="row" spacing={0.5}>
                    {cat === 'CA'
                      ? <><Button size="small" startIcon={<AddIcon />} onClick={() => add('CA', 'CAT')}>CAT</Button><Button size="small" startIcon={<AddIcon />} onClick={() => add('CA', 'Assignment')}>Assignment</Button><Button size="small" startIcon={<AddIcon />} onClick={() => add('CA', 'Practical')}>Practical</Button></>
                      : <Button size="small" startIcon={<AddIcon />} onClick={() => add('SE', 'Paper')}>Paper</Button>}
                  </Stack>
                </Stack>
                <Stack spacing={1}>
                  {list.map((c, i) => c.category !== cat ? null : (
                    <Stack key={i} direction={{ xs: 'column', md: 'row' }} spacing={1} alignItems={{ md: 'center' }}>
                      <TextField size="small" label="Item" value={c.name} onChange={(e) => set(i, { name: e.target.value })} sx={{ flex: 2, minWidth: 150 }} />
                      <TextField fullWidth={false} size="small" type="number" label="Weight" value={c.weight} onChange={(e) => set(i, { weight: e.target.value as unknown as number })} sx={{ width: { md: 90 } }} />
                      <TextField fullWidth={false} size="small" type="number" label="Out of" value={c.maxScore} onChange={(e) => set(i, { maxScore: e.target.value as unknown as number })} sx={{ width: { md: 90 } }} />
                      <TextField fullWidth={false} size="small" type="number" label="Pass mark" value={c.passMark ?? ''} onChange={(e) => set(i, { passMark: e.target.value === '' ? null : e.target.value as unknown as number })}
                        slotProps={{ input: { endAdornment: c.passMark != null && String(c.passMark) !== '' && Number(c.maxScore) > 0
                          ? <Typography variant="caption" color="text.secondary" sx={{ whiteSpace: 'nowrap' }}>{Math.round(Number(c.passMark) / Number(c.maxScore) * 100)}%</Typography> : undefined } }}
                        sx={{ width: { md: 120 } }} />
                      <TextField fullWidth={false} select size="small" label="Marks entry (Almanac)" value={c.calendarEventId ?? ''} onChange={(e) => set(i, { calendarEventId: e.target.value === '' ? null : Number(e.target.value) })} sx={{ flex: 3, minWidth: 220 }}
                        slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
                        <MenuItem value=""><em>The semester's marks entry dates</em></MenuItem>
                        {(almanac.data ?? []).map((a) => <MenuItem key={a.id} value={a.id}>{almanacLabel(a)}</MenuItem>)}
                        {c.calendarEventId && !almanac.data?.some((a) => a.id === c.calendarEventId) && <MenuItem value={c.calendarEventId}>{c.calendarEventTitle ?? 'Almanac entry'}</MenuItem>}
                      </TextField>
                      <IconButton aria-label={`Remove ${c.name}`} onClick={() => setItems(list.filter((_, j) => j !== i))}><DeleteIcon /></IconButton>
                    </Stack>
                  ))}
                </Stack>
              </Box>
            ))}
            {almanac.data && !almanac.data.some((a) => a.kind === 'MARKS_ENTRY') && (
              <Alert severity="info" sx={{ mb: 1 }}>The Almanac has no Marks entry entries for this year yet. Add them in Academic calendar (kind Marks entry), e.g. "CAT 1 marks entry", then link them here.</Alert>
            )}
            <Alert severity={problems.length ? 'warning' : 'success'} sx={{ mb: 1 }}>
              CA {weightOf(list, 'CA')} + SE {weightOf(list, 'SE')} = {Math.round((weightOf(list, 'CA') + weightOf(list, 'SE')) * 100) / 100} of 100
              {problems.length > 0 && <Box component="ul" sx={{ m: 0, pl: 2 }}>{problems.map((p: string) => <li key={p}>{p}</li>)}</Box>}
            </Alert>
            <Typography variant="caption" color="text.secondary" component="div">
              A module takes the scheme only when its regulations have the same CA/SE split (e.g. CA 40 / SE 60). An item's pass mark flags students below it for the moderator;
              passing the module still follows the CA and SE pass marks of the regulations.
            </Typography>
            {save.isSuccess && <Alert severity="success" sx={{ mt: 1 }}>Saved. New modules take it at set-up; use "Apply to modules without marks" for modules already set up.</Alert>}
            {applied && (
              <Alert severity={applied.kept.length ? 'warning' : 'success'} sx={{ mt: 1 }} onClose={() => setApplied(null)}>
                {applied.changed} of {applied.checked} module{applied.checked === 1 ? '' : 's'} now follow the scheme.
                {applied.kept.length > 0 && <Box component="ul" sx={{ m: 0, pl: 2 }}>{applied.kept.map((x) => <li key={x}>{x}</li>)}</Box>}
              </Alert>
            )}
            <ErrorAlert error={save.error ?? remove.error ?? apply.error} />
          </>
        )}
      </DialogContent>
      <DialogActions>
        {current && <Button color="error" disabled={remove.isPending} onClick={() => { if (window.confirm(`Delete the scheme for ${deptName(current.departmentId)}? Modules already set up keep their plans.`)) remove.mutate(); }}>Delete scheme</Button>}
        <Box sx={{ flexGrow: 1 }} />
        <Button onClick={onClose}>Close</Button>
        <Button disabled={!schemes.data?.length || apply.isPending} onClick={() => apply.mutate()}>Apply to modules without marks</Button>
        <Button variant="contained" disabled={!items || problems.length > 0 || save.isPending} onClick={() => save.mutate()}>Save scheme</Button>
      </DialogActions>
    </Dialog>
  );
}
