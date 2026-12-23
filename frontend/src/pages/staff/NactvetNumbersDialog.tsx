import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, LinearProgress, MenuItem, Stack, Table, TableCell, TableHead,
  TableRow, TextField, Typography, useMediaQuery, useTheme,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { PercentBar } from '../../components/JobProgress';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { LeftOutPanel, leftOutOf, type LeftOutReport } from '../../components/LeftOutPanel';
import type { AcademicYear } from '../../api/types';

const staff = { realm: 'staff' as const };

type Outcome = 'FILLED' | 'SUGGESTED' | 'DIFFERENT' | 'TAKEN' | 'NOT_IN_CIMS' | 'NEW_LEVEL' | 'EARLIER_LEVEL';
interface Scan {
  id: number; academicYear: string; intake: string; status: 'RUNNING' | 'DONE' | 'FAILED' | 'STOPPED'; institutionRef?: string; filteredByNactvet?: boolean;
  pageNumber: number; totalPages?: number; totalRecords?: number; read: number; ours: number; filled: number; same: number; message?: string;
  startedByName: string; startedAt: string; finishedAt?: string; importBatchId?: number; importStatus?: string; importErrorRows?: number;
}
interface Line {
  id: number; outcome: Outcome; nactvetRegNo: string; nactvetName: string; programme?: string; level?: string; studentId?: number; registrationNo?: string;
  name?: string; currentNactvetRegNo?: string; reason?: string; accepted: boolean;
}

const LABEL: Record<Outcome, { text: string; color: 'success' | 'info' | 'warning' | 'error' | 'default' }> = {
  FILLED: { text: 'Filled in', color: 'success' }, SUGGESTED: { text: 'Check and accept', color: 'info' },
  DIFFERENT: { text: 'Different number in CIMS', color: 'warning' }, TAKEN: { text: 'Number used by another student', color: 'error' },
  NOT_IN_CIMS: { text: 'Not found in CIMS', color: 'default' },
  // b289: a CIMS student NACTVET lists at a higher NTA level: brought in as a new record at that level, continuing the earlier one
  NEW_LEVEL: { text: 'Continuing at a new level', color: 'info' },
  // b464: NACTVET lists them this (earlier) year at the level before the one CIMS has: brought in as that completed level
  EARLIER_LEVEL: { text: 'Earlier level', color: 'info' },
};

/**
 * Students' NACTVET registration numbers from NACTVET's list of enrolled students. NACTVET's list covers the whole country, so CIMS
 * reads it on the server in the background, keeps this college's students only, and this dialog follows it.
 */
export default function NactvetNumbersDialog({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const theme = useTheme();
  const phone = useMediaQuery(theme.breakpoints.down('sm'));
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const [yearId, setYearId] = useState('');
  const [intake, setIntake] = useState('SEPT');
  const [error, setError] = useState<unknown>(null);
  const [accepting, setAccepting] = useState<Record<number, string>>({});
  const [brought, setBrought] = useState<{ batchNo: string; rows: number; errorRows: number; left: string[]; leftOut?: LeftOutReport; completed?: number } | null>(null);
  const [bringing, setBringing] = useState(false);
  const navigate = useNavigate();
  const scan = useQuery({
    queryKey: ['staff', 'nactvet-number-scan'],
    queryFn: async () => (await api<Scan | undefined>('/api/registry/nactvet-numbers/scans/latest', staff)) ?? null,
    refetchInterval: (q) => (q.state.data?.status === 'RUNNING' ? 3000 : false),
  });
  const s = scan.data ?? undefined;
  const running = s?.status === 'RUNNING';
  const lines = useQuery({
    queryKey: ['staff', 'nactvet-number-lines', s?.id, s?.status, s?.ours],
    queryFn: () => api<Line[]>(`/api/registry/nactvet-numbers/scans/${s!.id}/lines`, staff), enabled: !!s,
  });
  const year = yearId || (years.data?.find((y) => (y as { current?: boolean }).current)?.id ?? years.data?.[0]?.id ?? '').toString();

  const start = async () => {
    setError(null);
    try {
      await api<Scan>('/api/registry/nactvet-numbers/scans', { ...staff, method: 'POST', body: { academicYearId: Number(year), intake } });
      await scan.refetch();
    } catch (e) { setError(e); }
  };
  const stop = async () => {
    if (!s) return;
    try { await api(`/api/registry/nactvet-numbers/scans/${s.id}/stop`, { ...staff, method: 'POST' }); await scan.refetch(); } catch (e) { setError(e); }
  };
  const bringIn = async () => {
    if (!s) return;
    setError(null); setBringing(true);
    try {
      setBrought(await api<{ batchNo: string; rows: number; errorRows: number; left: string[]; leftOut?: LeftOutReport; completed?: number }>(`/api/registry/nactvet-numbers/scans/${s.id}/bring-in`, { ...staff, method: 'POST' }));
      await scan.refetch();
    } catch (e) { setError(e); } finally { setBringing(false); }
  };
  const acceptAll = async () => {
    for (const l of (lines.data ?? []).filter((x) => x.outcome === 'SUGGESTED' && !x.accepted)) await accept(l);
  };
  const accept = async (l: Line) => {
    setAccepting((a) => ({ ...a, [l.id]: 'saving' }));
    try {
      await api(`/api/registry/students/${l.studentId}/nactvet-number`, { ...staff, method: 'PUT', body: { nactvetRegNo: l.nactvetRegNo } });
      setAccepting((a) => ({ ...a, [l.id]: '' }));
      await lines.refetch();
      qc.invalidateQueries({ queryKey: ['staff', 'students'] });
    } catch (e) {
      setAccepting((a) => ({ ...a, [l.id]: e instanceof Error ? e.message : String(e) }));
    }
  };

  const pct = s?.totalPages ? Math.min(100, (s.pageNumber * 100) / s.totalPages) : 0;
  const toCheck = (lines.data ?? []).filter((l) => l.outcome === 'SUGGESTED' && !l.accepted).length;
  const notInCims = (lines.data ?? []).filter((l) => (l.outcome === 'NOT_IN_CIMS' && !l.studentId)
    || (l.outcome === 'NEW_LEVEL' && (l.currentNactvetRegNo ?? '').toUpperCase() === l.nactvetRegNo.toUpperCase())
    || l.outcome === 'EARLIER_LEVEL').length;
  const waiting = s?.importBatchId && s.importStatus === 'VALIDATED' && !s.importErrorRows;
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg" fullScreen={phone}>
      <DialogTitle>NACTVET registration numbers</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          CIMS asks NACTVET for this college's students enrolled in an academic year and intake. A student whose first name, surname and
          date of birth are the same in CIMS gets their NACTVET number when they have none; a weaker match (no date of birth, or different
          middle names) is shown for you to check and accept. Numbers already in CIMS are never changed here. The reading runs on the
          server: you can close this window and come back.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }}>
          <TextField fullWidth={false} select size="small" label="Academic year" value={year} onChange={(e) => setYearId(e.target.value)} sx={{ minWidth: 200 }} disabled={running}>
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}</MenuItem>)}
          </TextField>
          <TextField fullWidth={false} select size="small" label="Intake" value={intake} onChange={(e) => setIntake(e.target.value)} sx={{ minWidth: 160 }} disabled={running}>
            <MenuItem value="SEPT">September</MenuItem><MenuItem value="MARCH">March</MenuItem>
          </TextField>
        </Stack>
        {leftOutOf(error) ? <LeftOutPanel {...leftOutOf(error)!} severity="error" /> : <ErrorAlert error={years.error ?? scan.error ?? lines.error ?? error} />}
        {s && !s.institutionRef && (
          <Alert severity="warning" sx={{ mb: 2 }}>
            This college is not linked to its NACTVET institution record, so only students with a Form Four index number in CIMS can be found.
            Msingi links it in the console: Institutions › this college › Programmes from NACTVET.
          </Alert>
        )}
        {s && (
          <Box sx={{ mb: 2 }}>
            <Typography variant="body2" sx={{ mb: 0.5 }}>
              {s.academicYear} {s.intake === 'SEPT' ? 'September' : 'March'} · started by {s.startedByName} {formatDateTime(s.startedAt)}
              {running ? ` · page ${s.pageNumber} of ${s.totalPages ?? '…'}` : ''}
            </Typography>
            {running && (s.totalPages ? <PercentBar percent={pct} title="Reading NACTVET's list of students" detail={`Page ${s.pageNumber} of ${s.totalPages}`} />
              : <LinearProgress />)}
            {s.status === 'DONE' && s.read === 0 ? (
              // b463: NACTVET has nobody for this year and intake: say so plainly, not as a count of noughts
              <Alert sx={{ mt: 1 }} severity="info">
                <strong>{`No students found at NACTVET for ${s.academicYear}, ${s.intake === 'SEPT' ? 'September' : 'March'} intake.`}</strong>
                <Box component="span" sx={{ display: 'block' }}>
                  NACTVET has no students of this college enrolled in that academic year and intake, so nothing was changed in CIMS. Choose another
                  academic year or intake and click Get numbers from NACTVET again.
                </Box>
              </Alert>
            ) : (
            <Alert sx={{ mt: 1 }} severity={s.status === 'FAILED' ? 'error' : running ? 'info' : s.status === 'STOPPED' ? 'warning' : 'success'}>
              {running ? 'Reading NACTVET… ' : s.status === 'DONE' ? 'Finished. ' : s.status === 'STOPPED' ? 'Stopped. ' : 'Did not finish. '}
              Read {s.read.toLocaleString()} of {(s.totalRecords ?? 0).toLocaleString()} students on NACTVET's list; {s.ours} are this college's.
              {' '}{s.filled} number{s.filled === 1 ? '' : 's'} filled in, {s.same} already in CIMS{toCheck ? `, ${toCheck} to check` : ''}.
              {s.filteredByNactvet === true && ' NACTVET sent this college\'s students only.'}
              {s.message && <Box component="span" sx={{ display: 'block' }}>{s.message}</Box>}
            </Alert>
            )}
          </Box>
        )}
        {brought && (
          <Alert severity={brought.errorRows ? 'warning' : 'success'} sx={{ mb: 2 }}
            action={<Button color="inherit" size="small" onClick={() => navigate('/staff/imports')}>Open Data import</Button>}>
            {brought.rows} student{brought.rows === 1 ? '' : 's'} put in Data import file {brought.batchNo}
            {brought.errorRows ? `; ${brought.errorRows} with problems to correct` : ''}. Someone other than you checks and signs it off there.
            {brought.completed ? <Box component="span" sx={{ display: 'block' }}>{`${brought.completed} of them have finished their programme and come in as completed, not as current students.`}</Box> : null}
          </Alert>
        )}
        {brought?.leftOut && (
          <LeftOutPanel summary={`${brought.left.length} left out of the file`} report={brought.leftOut} />
        )}
        {!brought && waiting && (
          <Alert severity="info" sx={{ mb: 2 }} action={<Button color="inherit" size="small" onClick={() => navigate('/staff/imports')}>Open Data import</Button>}>
            The students not in CIMS are in a Data import file waiting to be signed off.
          </Alert>
        )}
        {!!lines.data?.length && (
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" sx={{ minWidth: 820 }}>
              <TableHead><TableRow><TableCell>At NACTVET</TableCell><TableCell>In CIMS</TableCell><TableCell>Result</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>
                {lines.data.map((l) => {
                  const a = accepting[l.id];
                  return (
                    <TableRow key={l.id} sx={{ verticalAlign: 'top' }}>
                      <TableCell>
                        <Typography variant="body2" sx={{ fontFamily: 'monospace', fontWeight: 600 }}>{l.nactvetRegNo}</Typography>
                        <Typography variant="caption" color="text.secondary" component="div">{l.nactvetName}</Typography>
                        <Typography variant="caption" color="text.secondary">{[l.programme, l.level].filter(Boolean).join(' · ')}</Typography>
                      </TableCell>
                      <TableCell>
                        {l.registrationNo ? (
                          <>
                            <Typography variant="body2" sx={{ fontWeight: 600 }}>{l.registrationNo}</Typography>
                            <Typography variant="caption" color="text.secondary" component="div">{l.name}</Typography>
                            {l.currentNactvetRegNo && <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>NACTVET {l.currentNactvetRegNo}</Typography>}
                          </>
                        ) : <Typography variant="caption" color="text.secondary">—</Typography>}
                      </TableCell>
                      <TableCell sx={{ maxWidth: 320 }}>
                        <Chip size="small" color={l.accepted ? 'success' : LABEL[l.outcome].color} label={l.accepted ? 'Accepted' : LABEL[l.outcome].text} />
                        <Typography variant="caption" component="div" color="text.secondary">{l.reason}</Typography>
                        {a && a !== 'saving' && <Typography variant="caption" color="error.main">{a}</Typography>}
                      </TableCell>
                      <TableCell>
                        {l.outcome === 'SUGGESTED' && !l.accepted && <Button size="small" disabled={a === 'saving'} onClick={() => accept(l)}>Accept</Button>}
                      </TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          </Box>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {!running && s?.status === 'DONE' && notInCims > 0 && !waiting && (
          <Button variant="outlined" disabled={bringing} onClick={bringIn}>{bringing ? 'Preparing…' : `Bring ${notInCims} student${notInCims === 1 ? '' : 's'} into CIMS`}</Button>
        )}
        {!running && toCheck > 0 && <Button onClick={acceptAll} disabled={Object.values(accepting).includes('saving')}>Accept all {toCheck} suggestions</Button>}
        {running
          ? <Button color="warning" onClick={stop}>Stop</Button>
          : <Button variant="contained" disabled={!year || scan.isLoading} onClick={start}>Get numbers from NACTVET</Button>}
      </DialogActions>
    </Dialog>
  );
}
