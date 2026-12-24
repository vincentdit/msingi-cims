import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import {
  Alert, Box, Button, Card, Chip, Container, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField,
  ToggleButton, ToggleButtonGroup, Typography,
} from '@mui/material';
import { api } from '../../api/client';
import { useSession } from '../../auth/session';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';

// b477: a school's morning register, taken by the class teacher; parents of absent pupils hear by SMS
const staff = { realm: 'staff' as const };
interface ClassRow { classId: number; className: string; pupils: number; teacherId?: number; teacher?: string; mine: boolean; takenToday: boolean }
interface Pupil { studentId: number; registrationNo: string; name: string; status: string; note?: string; parentTold: boolean; hasPhone: boolean }
interface Register { classId: number; className: string; day: string; taken: boolean; takenBy?: string; takenAt?: string; pupils: Pupil[];
  present: number; absent: number; late: number; excused: number }
interface StaffOption { userId: number; name: string }
interface Teachers { classes: ClassRow[]; staff: StaffOption[] }
const HEADS = ['INSTITUTION_ADMIN', 'PRINCIPAL', 'DEPUTY_PRINCIPAL_ACADEMIC'];
const STATUS: [string, string][] = [['PRESENT', 'Present'], ['ABSENT', 'Absent'], ['LATE', 'Late'], ['EXCUSED', 'Excused']];
const todayTz = () => new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Dar_es_Salaam' }).format(new Date());

export default function ClassRegisterPage() {
  const { user } = useSession();
  const isHead = (user('staff')?.roles ?? []).some((r) => HEADS.includes(r));
  const [tab, setTab] = useState(0);
  return (
    <Container maxWidth="lg" disableGutters>
      <PageTitle title="Class register" subtitle="The morning register for each class, taken by its class teacher. When a pupil is marked absent today, the parent gets an SMS once. The term report's attendance comes from this register." />
      {isHead && <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }}><Tab label="Register" /><Tab label="Class teachers" /></Tabs>}
      {tab === 0 ? <RegisterTab isHead={isHead} /> : <TeachersTab />}
    </Container>
  );
}

function RegisterTab({ isHead }: { isHead: boolean }) {
  const qc = useQueryClient();
  const classes = useQuery({ queryKey: ['school', 'register-classes'], queryFn: () => api<ClassRow[]>('/api/school/register/classes', staff) });
  const shown = useMemo(() => (classes.data ?? []).filter((c) => isHead || c.mine), [classes.data, isHead]);
  const [classId, setClassId] = useState(0);
  const [day, setDay] = useState(todayTz());
  useEffect(() => { if (!classId && shown.length) setClassId((shown.find((c) => c.mine) ?? shown[0]).classId); }, [shown, classId]);
  const key = ['school', 'register', classId, day];
  const reg = useQuery({ queryKey: key, enabled: !!classId && !!day,
    queryFn: () => api<Register>(`/api/school/register?classId=${classId}&day=${day}`, staff) });
  const [marks, setMarks] = useState<Record<number, { status: string; note: string }>>({});
  useEffect(() => {
    if (reg.data) setMarks(Object.fromEntries(reg.data.pupils.map((p) => [p.studentId, { status: p.status, note: p.note ?? '' }])));
  }, [reg.data]);
  const save = useMutation({
    mutationFn: () => api<Register>(`/api/school/register?classId=${classId}&day=${day}`, { ...staff, method: 'PUT',
      body: Object.entries(marks).map(([id, m]) => ({ studentId: Number(id), status: m.status, note: m.note || undefined })) }),
    onSuccess: (d) => { qc.setQueryData(key, d); qc.invalidateQueries({ queryKey: ['school', 'register-classes'] }); },
  });
  const r = reg.data;
  const count = (s: string) => Object.values(marks).filter((m) => m.status === s).length;
  if (classes.isLoading) return <Loading />;
  return (
    <>
      <ErrorAlert error={classes.error ?? reg.error ?? save.error} />
      {!shown.length && <Alert severity="info">{isHead ? 'There are no classes in the current school year yet.' : 'You are not the class teacher of any class this year. The Head Teacher assigns class teachers.'}</Alert>}
      {!!shown.length && (
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
          <TextField select size="small" label="Class" value={classId || ''} onChange={(e) => setClassId(Number(e.target.value))} sx={{ minWidth: 220 }}>
            {shown.map((c) => <MenuItem key={c.classId} value={c.classId}>{c.className}{c.takenToday ? ' ✓' : ''}</MenuItem>)}
          </TextField>
          <TextField type="date" size="small" label="Day" value={day} onChange={(e) => setDay(e.target.value)} slotProps={{ inputLabel: { shrink: true }, htmlInput: { max: todayTz() } }} />
        </Stack>
      )}
      {reg.isLoading && !!classId && <Loading />}
      {r && (
        <Card variant="outlined">
          <Box sx={{ p: 2, display: 'flex', flexWrap: 'wrap', gap: 1, alignItems: 'center' }}>
            <Typography variant="subtitle1" sx={{ mr: 1 }}>{r.className} · {r.day}</Typography>
            {r.taken ? <Chip size="small" color="success" label={`Taken by ${r.takenBy ?? '—'}`} /> : <Chip size="small" label="Not taken yet" />}
            <Box sx={{ flex: 1 }} />
            <Chip size="small" label={`Present ${count('PRESENT')}`} />
            <Chip size="small" color="error" variant="outlined" label={`Absent ${count('ABSENT')}`} />
            <Chip size="small" variant="outlined" label={`Late ${count('LATE')}`} />
            <Chip size="small" variant="outlined" label={`Excused ${count('EXCUSED')}`} />
          </Box>
          {!r.pupils.length ? <Alert severity="info" sx={{ m: 2 }}>No pupils are registered in this class.</Alert> : (
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Pupil</TableCell><TableCell>Mark</TableCell><TableCell>Note</TableCell><TableCell>Parent</TableCell></TableRow></TableHead>
                <TableBody>
                  {r.pupils.map((p) => {
                    const m = marks[p.studentId] ?? { status: 'PRESENT', note: '' };
                    return (
                      <TableRow key={p.studentId}>
                        <TableCell><Typography variant="body2">{p.name}</Typography><Typography variant="caption" color="text.secondary">{p.registrationNo}</Typography></TableCell>
                        <TableCell>
                          <ToggleButtonGroup size="small" exclusive value={m.status} onChange={(_, v) => v && setMarks({ ...marks, [p.studentId]: { ...m, status: v } })}>
                            {STATUS.map(([k, l]) => <ToggleButton key={k} value={k} color={k === 'ABSENT' ? 'error' : 'primary'}>{l}</ToggleButton>)}
                          </ToggleButtonGroup>
                        </TableCell>
                        <TableCell><TextField size="small" value={m.note} onChange={(e) => setMarks({ ...marks, [p.studentId]: { ...m, note: e.target.value } })} slotProps={{ htmlInput: { maxLength: 200 } }} /></TableCell>
                        <TableCell>{p.parentTold ? <Chip size="small" label="SMS sent" /> : !p.hasPhone ? <Typography variant="caption" color="text.secondary">No phone</Typography> : null}</TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            </TableContainer>
          )}
          <Box sx={{ p: 2, display: 'flex', gap: 2, alignItems: 'center' }}>
            <Button variant="contained" disabled={!r.pupils.length || save.isPending} onClick={() => save.mutate()}>{r.taken ? 'Save changes' : 'Save register'}</Button>
            {save.isSuccess && <Typography variant="body2" color="success.main">Register saved.</Typography>}
            {day === todayTz() && <Typography variant="caption" color="text.secondary">Parents of pupils marked absent get an SMS when you save.</Typography>}
          </Box>
        </Card>
      )}
    </>
  );
}

function TeachersTab() {
  const qc = useQueryClient();
  const t = useQuery({ queryKey: ['school', 'class-teachers'], queryFn: () => api<Teachers>('/api/school/class-teachers', staff) });
  const set = useMutation({
    mutationFn: ({ classId, userId }: { classId: number; userId: number | null }) =>
      api<Teachers>(`/api/school/class-teachers/${classId}`, { ...staff, method: 'PUT', body: { userId } }),
    onSuccess: (d) => { qc.setQueryData(['school', 'class-teachers'], d); qc.invalidateQueries({ queryKey: ['school', 'register-classes'] }); },
  });
  if (t.isLoading) return <Loading />;
  return (
    <>
      <ErrorAlert error={t.error ?? set.error} />
      <Card variant="outlined">
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow><TableCell>Class</TableCell><TableCell>Pupils</TableCell><TableCell>Class teacher</TableCell></TableRow></TableHead>
            <TableBody>
              {(t.data?.classes ?? []).map((c) => (
                <TableRow key={c.classId}>
                  <TableCell>{c.className}</TableCell>
                  <TableCell>{c.pupils}</TableCell>
                  <TableCell>
                    <TextField select size="small" value={c.teacherId ?? ''} sx={{ minWidth: 240 }} disabled={set.isPending}
                      onChange={(e) => set.mutate({ classId: c.classId, userId: e.target.value === '' ? null : Number(e.target.value) })}>
                      <MenuItem value="">— None —</MenuItem>
                      {(t.data?.staff ?? []).map((s) => <MenuItem key={s.userId} value={s.userId}>{s.name}</MenuItem>)}
                    </TextField>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      </Card>
    </>
  );
}
