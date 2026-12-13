import {
  Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableBody, TableCell, TableContainer, TableHead,
  TableRow, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import type { AcademicYear, Programme } from '../../api/types';
import { ErrorAlert, Loading } from '../../components/common';
import { pcode } from '../../components/programmeCodes';

const staff = { realm: 'staff' as const };

interface Carried { moduleId: number; code: string; category: string; credits: number }
interface Outcome { kind: 'MOVES' | 'REPEATS' | 'COMPLETED' | 'HELD' | 'NONE'; fromYear: number; toYear: number; academicYear?: string; reason: string; carried: Carried[] }
interface Line { studentId: number; registrationNo: string; name: string; outcome: Outcome; done?: string }
interface Preview { academicYearId: number; academicYear: string; lines: Line[]; counts: Record<string, number> }
interface Applied { moved: number; repeats: number; completed: number; held: number; alreadyDone: number }

const KIND: Record<string, { label: string; color: 'success' | 'info' | 'warning' | 'primary' | 'default' }> = {
  MOVES: { label: 'Moves up', color: 'success' }, REPEATS: { label: 'Repeats the year', color: 'warning' }, COMPLETED: { label: 'Finished', color: 'primary' },
  HELD: { label: 'Held', color: 'warning' }, DONE: { label: 'Done', color: 'default' },
};

/**
 * b322: year-end progression. From each student's confirmed results of the year: passed or carrying modules over moves up (the modules
 * still failed are registered again in the same semester of the next year), REPEAT stays, the final year finishes, and pending
 * examinations or missing results hold. Students it was not run for are moved when they register for the new year's semester.
 */
export function ProgressionDialog({ onClose, canApply }: { onClose: () => void; canApply: boolean }) {
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const [yearId, setYearId] = useState<number | ''>('');
  const [programmeId, setProgrammeId] = useState<number | ''>('');
  const [applied, setApplied] = useState<Applied | null>(null);
  const year = yearId || years.data?.find((y) => !y.current)?.id || years.data?.[0]?.id || '';
  const preview = useQuery({
    queryKey: ['staff', 'progression', year, programmeId], enabled: !!year,
    queryFn: () => api<Preview>(`/api/registry/progression?academicYearId=${year}${programmeId ? `&programmeId=${programmeId}` : ''}`, staff),
  });
  const apply = useMutation({
    mutationFn: () => api<Applied>('/api/registry/progression/apply', { ...staff, method: 'POST', body: { academicYearId: year, programmeId: programmeId || null } }),
    onSuccess: (a) => { setApplied(a); preview.refetch(); },
  });
  const p = preview.data;
  const ready = (p?.counts.MOVES ?? 0) + (p?.counts.REPEATS ?? 0) + (p?.counts.COMPLETED ?? 0);
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Year-end progression</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          From each student's confirmed results of the year (after supplementary and special examinations): passed or carrying modules over moves to the
          next year, with the modules still failed registered again in the same semester; repeat stays; the final year finishes. Students held have
          examinations to sit or results not yet confirmed. Students not moved here are moved when they register for the new year.
        </Typography>
        <Stack direction="row" spacing={1.5} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
          <TextField fullWidth={false} select size="small" label="Results of the academic year" value={year} onChange={(e) => { setYearId(Number(e.target.value)); setApplied(null); }} sx={{ minWidth: 220 }}>
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={y.id}>{y.code}{y.current ? ' (current)' : ''}</MenuItem>)}
          </TextField>
          <TextField fullWidth={false} select size="small" label="Programme" value={programmeId} onChange={(e) => { setProgrammeId(e.target.value === '' ? '' : Number(e.target.value)); setApplied(null); }}
            sx={{ minWidth: 260, flex: '1 1 260px' }} slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
            <MenuItem value="">Every programme</MenuItem>
            {(programmes.data ?? []).map((x) => <MenuItem key={x.id} value={x.id}>{pcode(x.code)} · {x.name}</MenuItem>)}
          </TextField>
        </Stack>
        <ErrorAlert error={years.error ?? preview.error ?? apply.error} />
        {preview.isLoading && <Loading />}
        {applied && (
          <Alert severity="success" sx={{ mb: 2 }}>
            {`Done: ${applied.moved} moved up, ${applied.repeats} repeat the year, ${applied.completed} finished`}
            {applied.held > 0 ? `; ${applied.held} held` : ''}{applied.alreadyDone > 0 ? `; ${applied.alreadyDone} done before` : ''}.
          </Alert>
        )}
        {p && (
          <>
            <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 1 }}>
              {Object.entries(p.counts).map(([k, n]) => <Chip key={k} size="small" color={KIND[k]?.color ?? 'default'} label={`${KIND[k]?.label ?? k}: ${n}`} />)}
            </Stack>
            {p.lines.length === 0 ? <Alert severity="info">No active student has confirmed results in {p.academicYear}{programmeId ? ' for this programme' : ''}.</Alert> : (
              <TableContainer sx={{ maxHeight: 420 }}>
                <Table size="small" stickyHeader>
                  <TableHead>
                    <TableRow><TableCell>Student</TableCell><TableCell>Year</TableCell><TableCell>Outcome</TableCell><TableCell>Why</TableCell><TableCell>Carried over</TableCell></TableRow>
                  </TableHead>
                  <TableBody>
                    {p.lines.map((l) => {
                      const k = l.done ? 'DONE' : l.outcome.kind;
                      return (
                        <TableRow key={l.studentId}>
                          <TableCell><Typography variant="body2" sx={{ fontWeight: 600 }}>{l.registrationNo}</Typography><Typography variant="caption" color="text.secondary">{l.name}</Typography></TableCell>
                          <TableCell>{l.outcome.kind === 'MOVES' ? `${l.outcome.fromYear} → ${l.outcome.toYear}` : l.outcome.fromYear}</TableCell>
                          <TableCell><Chip size="small" color={KIND[k]?.color ?? 'default'} label={KIND[k]?.label ?? k} /></TableCell>
                          <TableCell>{l.done ? l.done.replace('MOVED', 'Moved').replace('REPEATS', 'Repeats').replace('COMPLETED', 'Finished') : l.outcome.reason}</TableCell>
                          <TableCell>{l.outcome.carried.map((c) => c.code).join(', ')}</TableCell>
                        </TableRow>
                      );
                    })}
                  </TableBody>
                </Table>
              </TableContainer>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {canApply && <Button variant="contained" disabled={!ready || apply.isPending} onClick={() => apply.mutate()}>
          {ready ? `Apply to ${ready} student(s)` : 'Nothing to apply'}
        </Button>}
      </DialogActions>
    </Dialog>
  );
}
