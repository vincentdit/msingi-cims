import {
  Alert, Box, Button, Card, CardContent, Chip, Checkbox, FormControlLabel, Stack, Tab, Table, TableCell, TableContainer, TableHead, TableRow,
  Tabs, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { useRoles } from './MarksPages';

/** b136: staff attendance from the biometric devices: the day's register, a period's summary, and the working day. */
const staff = { realm: 'staff' as const };
const WRITE = ['INSTITUTION_ADMIN', 'HR_OFFICER'];

interface DayLine { staffId: number; staffNo?: string; name: string; department?: string; state: string; firstIn?: string; lastOut?: string; hours?: number; late: boolean }
interface Day { date: string; workDay: boolean; staff: number; present: number; late: number; onLeave: number; absent: number; lines: DayLine[] }
interface SummaryLine {
  staffId: number; staffNo?: string; name: string; department?: string; workDays: number; present: number; late: number; onLeave: number; absent: number;
  averageHours?: number; timetabledHoursAWeek?: number;
}
interface Summary { from: string; to: string; workDays: number; lines: SummaryLine[] }
interface Settings { dayStarts: string; dayEnds: string; lateAfterMinutes: number; workDays: string; updatedByName?: string }

const STATE: Record<string, [string, 'success' | 'warning' | 'error' | 'info' | 'default']> = {
  PRESENT: ['Present', 'success'], LATE: ['Late', 'warning'], ON_LEAVE: ['On leave', 'info'], ABSENT: ['Absent', 'error'], OFF: ['Not a working day', 'default'],
  NOT_YET: ['Not in yet', 'default'],
};
const DAYS = [['1', 'Mon'], ['2', 'Tue'], ['3', 'Wed'], ['4', 'Thu'], ['5', 'Fri'], ['6', 'Sat'], ['7', 'Sun']];
const time = (s?: string) => (s ? new Date(s).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' }) : '—');
const today = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Africa/Dar_es_Salaam' });

export default function StaffAttendancePage() {
  const [tab, setTab] = useState(0);
  return (
    <Box>
      <PageTitle title="Staff attendance" subtitle="From the fingerprint and face devices (Teaching › Biometric attendance): the first punch of the day is the arrival, the last the departure." />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }} variant="scrollable">
        <Tab label="Today and other days" /><Tab label="A period" /><Tab label="Working day" />
      </Tabs>
      {tab === 0 && <DayTab />}
      {tab === 1 && <PeriodTab />}
      {tab === 2 && <SettingsTab />}
    </Box>
  );
}

function DayTab() {
  const [date, setDate] = useState(today());
  const q = useQuery({ queryKey: ['hr', 'attendance', 'day', date], queryFn: () => api<Day>(`/api/hr/attendance/day?date=${date}`, staff) });
  const d = q.data;
  return (
    <Box>
      <TextField type="date" size="small" label="Day" value={date} onChange={(e) => setDate(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ mb: 2 }} />
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {d && (
        <>
          {!d.workDay && <Alert severity="info" sx={{ mb: 2 }}>Not a working day (a weekend or public holiday).</Alert>}
          <Grid container spacing={2} sx={{ mb: 2 }}>
            {[['Staff', d.staff], ['In', d.present], ['Late', d.late], ['On leave', d.onLeave], ['Absent', d.absent]].map(([l, v]) => (
              <Grid key={l as string} size={{ xs: 6, sm: 4, md: 2.4 }}>
                <Card><CardContent>
                  <Typography variant="body2" color="text.secondary">{l}</Typography>
                  <Typography variant="h5" fontWeight={700}>{v}</Typography>
                </CardContent></Card>
              </Grid>
            ))}
          </Grid>
          <Card>
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Member of staff</TableCell><TableCell>Department</TableCell><TableCell>In</TableCell><TableCell>Out</TableCell><TableCell align="right">Hours</TableCell><TableCell>State</TableCell></TableRow></TableHead>
                <TableBody>
                  {d.lines.map((l) => (
                    <TableRow key={l.staffId}>
                      <TableCell><Typography variant="body2" fontWeight={600}>{l.name}</Typography><Typography variant="caption" color="text.secondary">{l.staffNo}</Typography></TableCell>
                      <TableCell>{l.department ?? '—'}</TableCell>
                      <TableCell>{time(l.firstIn)}</TableCell>
                      <TableCell>{time(l.lastOut)}</TableCell>
                      <TableCell align="right">{l.hours ?? '—'}</TableCell>
                      <TableCell><Chip size="small" color={STATE[l.state]?.[1] ?? 'default'} label={STATE[l.state]?.[0] ?? l.state} /></TableCell>
                    </TableRow>
                  ))}
                  {!d.lines.length && <TableRow><TableCell colSpan={6}>No active staff.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          </Card>
        </>
      )}
    </Box>
  );
}

function PeriodTab() {
  const first = today().slice(0, 8) + '01';
  const [from, setFrom] = useState(first);
  const [to, setTo] = useState(today());
  const q = useQuery({ queryKey: ['hr', 'attendance', 'period', from, to], queryFn: () => api<Summary>(`/api/hr/attendance?from=${from}&to=${to}`, staff) });
  return (
    <Box>
      <Stack direction="row" spacing={1.5} sx={{ mb: 2, flexWrap: 'wrap' }} useFlexGap>
        <TextField type="date" size="small" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <TextField type="date" size="small" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      </Stack>
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {q.data && (
        <Card>
          <CardContent sx={{ pb: 0 }}>
            <Typography variant="body2" color="text.secondary">{`${q.data.workDays} working day(s) in the period. Timetabled hours: this semester's lectures a week, for lecturers.`}</Typography>
          </CardContent>
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Member of staff</TableCell><TableCell align="right">Present</TableCell><TableCell align="right">Late</TableCell><TableCell align="right">On leave</TableCell>
                  <TableCell align="right">Absent</TableCell><TableCell align="right">Hours a day</TableCell><TableCell align="right">Timetabled hours a week</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {q.data.lines.map((l) => (
                  <TableRow key={l.staffId}>
                    <TableCell><Typography variant="body2" fontWeight={600}>{l.name}</Typography><Typography variant="caption" color="text.secondary">{[l.staffNo, l.department].filter(Boolean).join(' · ')}</Typography></TableCell>
                    <TableCell align="right">{`${l.present} of ${l.workDays}`}</TableCell>
                    <TableCell align="right" sx={{ color: l.late ? 'warning.main' : undefined }}>{l.late}</TableCell>
                    <TableCell align="right">{l.onLeave}</TableCell>
                    <TableCell align="right" sx={{ color: l.absent ? 'error.main' : undefined, fontWeight: l.absent ? 700 : undefined }}>{l.absent}</TableCell>
                    <TableCell align="right">{l.averageHours ?? '—'}</TableCell>
                    <TableCell align="right">{l.timetabledHoursAWeek ?? '—'}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        </Card>
      )}
    </Box>
  );
}

function SettingsTab() {
  const allowed = useRoles();
  const edit = allowed(WRITE);
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['hr', 'attendance', 'settings'], queryFn: () => api<Settings>('/api/hr/attendance/settings', staff) });
  const [f, setF] = useState<Settings | null>(null);
  useEffect(() => { if (q.data) setF(q.data); }, [q.data]);
  const save = useMutation({
    mutationFn: () => api<Settings>('/api/hr/attendance/settings', { ...staff, method: 'PUT', body: f }),
    onSuccess: (x) => { qc.setQueryData(['hr', 'attendance', 'settings'], x); qc.invalidateQueries({ queryKey: ['hr', 'attendance'] }); },
  });
  if (!f) return <ErrorAlert error={q.error} />;
  const toggle = (d: string) => setF({ ...f, workDays: f.workDays.includes(d) ? f.workDays.replace(d, '') : [...f.workDays, d].sort().join('') });
  return (
    <Card sx={{ maxWidth: 640 }}>
      <CardContent>
        <Grid container spacing={2}>
          <Grid size={{ xs: 6, sm: 4 }}><TextField fullWidth size="small" type="time" label="Day starts" disabled={!edit} value={f.dayStarts?.slice(0, 5)} onChange={(e) => setF({ ...f, dayStarts: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} /></Grid>
          <Grid size={{ xs: 6, sm: 4 }}><TextField fullWidth size="small" type="time" label="Day ends" disabled={!edit} value={f.dayEnds?.slice(0, 5)} onChange={(e) => setF({ ...f, dayEnds: e.target.value })} slotProps={{ inputLabel: { shrink: true } }} /></Grid>
          <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" type="number" label="Late after (minutes)" disabled={!edit} value={f.lateAfterMinutes} onChange={(e) => setF({ ...f, lateAfterMinutes: Number(e.target.value) })} /></Grid>
          <Grid size={12}>
            <Typography variant="body2" color="text.secondary">Working days</Typography>
            {DAYS.map(([d, l]) => <FormControlLabel key={d} control={<Checkbox size="small" disabled={!edit} checked={f.workDays.includes(d)} onChange={() => toggle(d)} />} label={l} />)}
          </Grid>
        </Grid>
        {edit && <Box sx={{ mt: 2, textAlign: 'right' }}><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button></Box>}
        <ErrorAlert error={save.error} />
      </CardContent>
    </Card>
  );
}
