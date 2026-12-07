import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableCell,
  TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { PercentBar } from '../../components/JobProgress';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import type { AcademicYear } from '../../api/types';

const staff = { realm: 'staff' as const };

interface Check {
  id: number; academicYear: string; status: 'RUNNING' | 'DONE' | 'FAILED' | 'STOPPED'; students: number; checked: number; same: number; different: number;
  missing: number; message?: string; startedByName: string; startedAt: string; finishedAt?: string;
}
interface Line {
  id: number; studentId: number; registrationNo: string; nactvetRegNo: string; name: string; outcome: 'DIFFERENT' | 'MISSING' | 'FAILED';
  cimsSem1?: number; cimsSem2?: number; nactvetSem1?: string; nactvetSem2?: string; nactvetOverall?: string; nactvetClass?: string; nactvetStatus?: string;
  level?: string; reason?: string;
}
const OUTCOME = { DIFFERENT: ['GPA differs', 'error'], MISSING: ['Not at NACTVET', 'warning'], FAILED: ['Not checked', 'default'] } as const;
const ORDER = { DIFFERENT: 0, MISSING: 1, FAILED: 2 } as const;
const gpa = (n?: number | string | null) => (n == null || n === '' ? '—' : Number.isNaN(Number(n)) ? String(n) : Number(n).toFixed(1));

/** Compares each student's semester GPAs in CIMS with what NACTVET holds (resultdetails), in the background; lists only the students that differ. */
export default function NactvetGpaDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const qc = useQueryClient();
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff), enabled: open });
  const [yearId, setYearId] = useState('');
  const latest = useQuery({
    queryKey: ['nactvet-gpa', 'latest'], enabled: open,
    queryFn: () => api<Check | null>('/api/nactvet-students/gpa-checks/latest', staff).then((c) => c ?? null),
    refetchInterval: (q) => (q.state.data?.status === 'RUNNING' ? 2000 : false),
  });
  const c = latest.data ?? null;
  const lines = useQuery({
    queryKey: ['nactvet-gpa', 'lines', c?.id, c?.status, c?.checked], enabled: open && !!c,
    queryFn: () => api<Line[]>(`/api/nactvet-students/gpa-checks/${c!.id}/lines`, staff),
  });
  const done = () => qc.invalidateQueries({ queryKey: ['nactvet-gpa'] });
  const start = useMutation({ mutationFn: () => api<Check>('/api/nactvet-students/gpa-checks', { ...staff, method: 'POST', body: { academicYearId: Number(year) } }), onSuccess: done });
  const stop = useMutation({ mutationFn: () => api<Check>(`/api/nactvet-students/gpa-checks/${c!.id}/stop`, { ...staff, method: 'POST' }), onSuccess: done });
  const year = yearId || String(years.data?.find((y) => (y as { current?: boolean }).current)?.id ?? years.data?.[0]?.id ?? '');
  const running = c?.status === 'RUNNING';
  const sorted = [...(lines.data ?? [])].sort((a, b) => ORDER[a.outcome] - ORDER[b.outcome]);
  return (
    <Dialog open={open} onClose={onClose} maxWidth="lg" fullWidth>
      <DialogTitle>Check GPAs with NACTVET</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          CIMS asks NACTVET for each student's GPAs in the year (students with a NACTVET registration number and computed results) and lists
          those whose GPA differs by more than 0.05, or whom NACTVET does not have. It runs in the background: you can close this and come back.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }} sx={{ mb: 2 }}>
          <TextField fullWidth={false} select size="small" label="Academic year" value={year} onChange={(e) => setYearId(e.target.value)} sx={{ minWidth: 160 }} disabled={running}>
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}</MenuItem>)}
          </TextField>
          {running
            ? <Button color="warning" disabled={stop.isPending} onClick={() => stop.mutate()}>Stop</Button>
            : <Button variant="contained" disabled={!year || start.isPending} onClick={() => start.mutate()}>Check now</Button>}
        </Stack>
        <ErrorAlert error={years.error ?? latest.error ?? start.error ?? stop.error ?? lines.error} />
        {c && (
          <Box sx={{ mb: 2 }}>
            <Typography variant="body2">
              {c.academicYear}: {c.checked} of {c.students} checked · <b>{c.same}</b> the same · <b>{c.different}</b> different · <b>{c.missing}</b> not at NACTVET
            </Typography>
            <Typography variant="caption" color="text.secondary">
              Started by {c.startedByName}, {formatDateTime(c.startedAt)}{c.finishedAt ? ` · finished ${formatDateTime(c.finishedAt)}` : ''}
            </Typography>
            {running && <PercentBar percent={c.students ? (100 * c.checked) / c.students : 0} title="Checking GPAs with NACTVET" done={c.checked} total={c.students} />}
            {c.status === 'FAILED' && <Alert severity="error" sx={{ mt: 1 }}>{c.message ?? 'The check stopped.'}</Alert>}
            {c.status === 'STOPPED' && <Alert severity="info" sx={{ mt: 1 }}>{c.message ?? 'Stopped.'}</Alert>}
            {c.status === 'DONE' && sorted.length === 0 && <Alert severity="success" sx={{ mt: 1 }}>Every student's GPA matches NACTVET's.</Alert>}
          </Box>
        )}
        {sorted.length > 0 && (
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" sx={{ minWidth: 820 }}>
              <TableHead><TableRow>
                <TableCell>Student</TableCell><TableCell>Found</TableCell><TableCell align="right">CIMS sem 1</TableCell><TableCell align="right">NACTVET sem 1</TableCell>
                <TableCell align="right">CIMS sem 2</TableCell><TableCell align="right">NACTVET sem 2</TableCell><TableCell>NACTVET overall</TableCell>
              </TableRow></TableHead>
              <TableBody>
                {sorted.map((l) => (
                  <TableRow key={l.id} sx={{ verticalAlign: 'top' }}>
                    <TableCell>
                      <Typography variant="body2" sx={{ fontWeight: 600 }}>{l.registrationNo}</Typography>
                      <Typography variant="caption" color="text.secondary" component="div">{l.name}</Typography>
                      <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>{l.nactvetRegNo}</Typography>
                    </TableCell>
                    <TableCell><Chip size="small" color={OUTCOME[l.outcome][1]} label={OUTCOME[l.outcome][0]} />
                      {l.reason && <Typography variant="caption" color="text.secondary" component="div" sx={{ maxWidth: 220 }}>{l.reason}</Typography>}</TableCell>
                    <TableCell align="right">{gpa(l.cimsSem1)}</TableCell><TableCell align="right">{gpa(l.nactvetSem1)}</TableCell>
                    <TableCell align="right">{gpa(l.cimsSem2)}</TableCell><TableCell align="right">{gpa(l.nactvetSem2)}</TableCell>
                    <TableCell>{gpa(l.nactvetOverall)}{l.nactvetClass ? ` (${l.nactvetClass})` : ''}
                      {(l.level || l.nactvetStatus) && <Typography variant="caption" color="text.secondary" component="div">{[l.level, l.nactvetStatus].filter(Boolean).join(' · ')}</Typography>}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>
    </Dialog>
  );
}
