import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, LinearProgress, MenuItem, Stack, Table, TableBody, TableCell, TableHead,
  TableRow, TextField, Typography, useMediaQuery, useTheme,
} from '@mui/material';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import type { AcademicYear } from '../../api/types';

const staff = { realm: 'staff' as const };

type Outcome = 'FILLED' | 'SAME' | 'SUGGESTED' | 'DIFFERENT' | 'TAKEN' | 'NOT_IN_CIMS';
interface Line {
  outcome: Outcome; nactvetRegNo: string; nactvetName: string; programme?: string; level?: string; studentId?: number; registrationNo?: string; name?: string;
  currentNactvetRegNo?: string; reason?: string;
}
interface PageResult {
  academicYear: string; intake: string; pageNumber: number; totalPages: number; totalRecords: number; read: number; ours: number; filled: number; same: number;
  lines: Line[]; message?: string;
}

const LABEL: Record<Outcome, { text: string; color: 'success' | 'info' | 'warning' | 'error' | 'default' }> = {
  FILLED: { text: 'Filled in', color: 'success' }, SAME: { text: 'Already in CIMS', color: 'default' }, SUGGESTED: { text: 'Check and accept', color: 'info' },
  DIFFERENT: { text: 'Different number in CIMS', color: 'warning' }, TAKEN: { text: 'Number used by another student', color: 'error' },
  NOT_IN_CIMS: { text: 'Not found in CIMS', color: 'default' },
};

/**
 * Students' NACTVET registration numbers from NACTVET's list of enrolled students (as NOAS reads it), page by page for an academic
 * year and intake. Matches by Form Four index number are filled in; matches by name only wait for the Registrar.
 */
export default function NactvetNumbersDialog({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const theme = useTheme();
  const phone = useMediaQuery(theme.breakpoints.down('sm'));
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const [yearId, setYearId] = useState('');
  const [intake, setIntake] = useState('SEPT');
  const [progress, setProgress] = useState<{ page: number; of: number } | null>(null);
  const [lines, setLines] = useState<Line[]>([]);
  const [totals, setTotals] = useState<{ read: number; ours: number; filled: number; same: number; records: number } | null>(null);
  const [message, setMessage] = useState<string>();
  const [error, setError] = useState<unknown>(null);
  const [accepted, setAccepted] = useState<Record<string, 'saving' | 'done' | string>>({});
  const year = yearId || (years.data?.find((y) => (y as { current?: boolean }).current)?.id ?? years.data?.[0]?.id ?? '').toString();

  const run = async () => {
    setError(null); setLines([]); setTotals(null); setMessage(undefined); setAccepted({});
    let page = 1, of = 1;
    const sum = { read: 0, ours: 0, filled: 0, same: 0, records: 0 };
    try {
      do {
        setProgress({ page, of });
        const r = await api<PageResult>('/api/registry/nactvet-numbers/pull', { ...staff, method: 'POST', body: { academicYearId: Number(year), intake, page } });
        of = r.totalPages;
        sum.read += r.read; sum.ours += r.ours; sum.filled += r.filled; sum.same += r.same; sum.records = r.totalRecords;
        setTotals({ ...sum });
        setLines((l) => [...l, ...r.lines]);
        if (r.message && !r.read) setMessage(r.message);
        if (!r.read) break;
        page++;
      } while (page <= of);
    } catch (e) {
      setError(e);
    } finally {
      setProgress(null);
      qc.invalidateQueries({ queryKey: ['staff', 'students'] });
    }
  };

  const accept = async (l: Line) => {
    setAccepted((a) => ({ ...a, [l.nactvetRegNo]: 'saving' }));
    try {
      await api(`/api/registry/students/${l.studentId}/nactvet-number`, { ...staff, method: 'PUT', body: { nactvetRegNo: l.nactvetRegNo } });
      setAccepted((a) => ({ ...a, [l.nactvetRegNo]: 'done' }));
    } catch (e) {
      setAccepted((a) => ({ ...a, [l.nactvetRegNo]: e instanceof Error ? e.message : String(e) }));
    }
  };

  const busy = !!progress;
  return (
    <Dialog open onClose={busy ? undefined : onClose} fullWidth maxWidth="lg" fullScreen={phone}>
      <DialogTitle>NACTVET registration numbers</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          CIMS reads NACTVET's list of students enrolled in an academic year and intake and finds this college's students in it. A student
          found by Form Four index number gets their NACTVET number when they have none. A student found only by name is shown for you to
          check and accept. Numbers already in CIMS are never changed here.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }}>
          <TextField select size="small" label="Academic year" value={year} onChange={(e) => setYearId(e.target.value)} sx={{ minWidth: 200 }} disabled={busy}>
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}</MenuItem>)}
          </TextField>
          <TextField select size="small" label="Intake" value={intake} onChange={(e) => setIntake(e.target.value)} sx={{ minWidth: 160 }} disabled={busy}>
            <MenuItem value="SEPT">September</MenuItem><MenuItem value="MARCH">March</MenuItem>
          </TextField>
        </Stack>
        <ErrorAlert error={years.error ?? error} />
        {progress && (
          <Box sx={{ mb: 2 }}>
            <Typography variant="caption">Reading NACTVET's list… page {progress.page} of {progress.of}</Typography>
            <LinearProgress variant={progress.of > 1 ? 'determinate' : 'indeterminate'} value={(progress.page * 100) / Math.max(1, progress.of)} />
          </Box>
        )}
        {message && <Alert severity="info" sx={{ mb: 2 }}>NACTVET: {message}</Alert>}
        {totals && (
          <Alert severity={lines.some((l) => l.outcome === 'DIFFERENT' || l.outcome === 'TAKEN') ? 'warning' : 'success'} sx={{ mb: 2 }}>
            Read {totals.read} of {totals.records} students enrolled at NACTVET; {totals.ours} belong to this college. {totals.filled} number{totals.filled === 1 ? '' : 's'} filled
            in, {totals.same} already in CIMS{lines.filter((l) => l.outcome === 'SUGGESTED').length ? `, ${lines.filter((l) => l.outcome === 'SUGGESTED').length} to check` : ''}.
          </Alert>
        )}
        {lines.length > 0 && (
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small" sx={{ minWidth: 820 }}>
              <TableHead><TableRow>
                <TableCell>At NACTVET</TableCell><TableCell>In CIMS</TableCell><TableCell>Result</TableCell><TableCell />
              </TableRow></TableHead>
              <TableBody>
                {lines.map((l) => {
                  const a = accepted[l.nactvetRegNo];
                  return (
                    <TableRow key={`${l.nactvetRegNo}-${l.studentId ?? ''}`} sx={{ verticalAlign: 'top' }}>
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
                        <Chip size="small" color={a === 'done' ? 'success' : LABEL[l.outcome].color} label={a === 'done' ? 'Accepted' : LABEL[l.outcome].text} />
                        <Typography variant="caption" component="div" color="text.secondary">{l.reason}</Typography>
                        {a && a !== 'done' && a !== 'saving' && <Typography variant="caption" color="error.main">{a}</Typography>}
                      </TableCell>
                      <TableCell>
                        {l.outcome === 'SUGGESTED' && a !== 'done' && (
                          <Button size="small" disabled={a === 'saving'} onClick={() => accept(l)}>Accept</Button>
                        )}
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
        <Button onClick={onClose} disabled={busy}>Close</Button>
        <Button variant="contained" disabled={busy || !year} onClick={run}>{busy ? 'Reading NACTVET…' : 'Get numbers from NACTVET'}</Button>
      </DialogActions>
    </Dialog>
  );
}
