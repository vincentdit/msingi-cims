import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import {
  Alert, Box, Button, Checkbox, Collapse, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table, TableBody,
  TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { api } from '../../api/client';
import type { AcademicYear } from '../../api/types';
import { ErrorAlert, Loading } from '../../components/common';

// b452: a school's year-end promotion: each class moves up, the pupils held back repeat, a top class leaves the school
const staff = { realm: 'staff' as const };
interface Pupil { id: number; registrationNo: string; name: string }
interface ClassMove { classId: number; code: string; name: string; nextClassId?: number; nextName?: string; pupils: Pupil[] }
interface Preview { fromYearId: number; fromYear: string; toYearId?: number; toYear?: string; classes: ClassMove[]; alreadyDone: number }
interface Applied { promoted: number; repeated: number; left: number; skipped: number; billed: number }

export default function SchoolPromotionDialog({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const [fromYearId, setFromYearId] = useState<number | ''>('');
  const preview = useQuery({ queryKey: ['school', 'promotion', fromYearId], retry: false,
    queryFn: () => api<Preview>(`/api/school/promotion${fromYearId ? `?fromYearId=${fromYearId}` : ''}`, staff) });
  const p = preview.data;
  const [toYearId, setToYearId] = useState<number | ''>('');
  const [next, setNext] = useState<Record<number, string>>({});
  const [hold, setHold] = useState<number[]>([]);
  const [open, setOpen] = useState<number | null>(null);
  useEffect(() => {
    if (!p) return;
    setToYearId(p.toYearId ?? '');
    setNext(Object.fromEntries(p.classes.map((c) => [c.classId, c.nextClassId ? String(c.nextClassId) : ''])));
    setHold([]);
  }, [p]);
  const apply = useMutation({
    mutationFn: () => api<Applied>('/api/school/promotion', { ...staff, method: 'POST', body: {
      fromYearId: p!.fromYearId, toYearId: toYearId || null, holdBack: hold,
      moves: p!.classes.filter((c) => c.pupils.length).map((c) => ({ classId: c.classId, nextClassId: next[c.classId] ? Number(next[c.classId]) : null })),
    } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['school', 'promotion'] }); qc.invalidateQueries({ queryKey: ['staff'] }); },
  });
  const pupils = p?.classes.reduce((n, c) => n + c.pupils.length, 0) ?? 0;
  const later = (years.data ?? []).filter((y) => p && y.code > p.fromYear);
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>Year-end promotion</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Every pupil moves up to the next class, except those you hold back, who repeat their class. The pupils of the top class (Standard VII,
          Form IV, Form VI) leave the school, finished. Pupils who stay are billed the new year&apos;s fees of their class. Each pupil is promoted once a year.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
          <TextField select size="small" label="From the school year" value={fromYearId || p?.fromYearId || ''} onChange={(e) => setFromYearId(Number(e.target.value))} sx={{ minWidth: 200 }}>
            {(years.data ?? []).map((y) => <MenuItem key={y.id} value={y.id}>{y.code}{y.current ? ' (current)' : ''}</MenuItem>)}
          </TextField>
          <TextField select size="small" label="Into the school year" value={toYearId} onChange={(e) => setToYearId(e.target.value === '' ? '' : Number(e.target.value))}
            sx={{ minWidth: 200 }} helperText={later.length ? undefined : 'Add the next school year on the school calendar to bill its fees'}>
            <MenuItem value="">Not set up yet (no fees billed)</MenuItem>
            {later.map((y) => <MenuItem key={y.id} value={y.id}>{y.code}</MenuItem>)}
          </TextField>
        </Stack>
        <ErrorAlert error={preview.error ?? years.error} />
        {preview.isLoading && <Loading />}
        {apply.data ? (
          <Alert severity="success">
            {apply.data.promoted} promoted, {apply.data.repeated} repeating, {apply.data.left} left the school
            {apply.data.billed ? `; ${apply.data.billed} billed the new year's fees` : ''}{apply.data.skipped ? `; ${apply.data.skipped} already promoted earlier` : ''}.
          </Alert>
        ) : p && (
          <>
            {p.alreadyDone > 0 && <Alert severity="info" sx={{ mb: 2 }}>{p.alreadyDone} pupils were already promoted from {p.fromYear}; they are not listed again.</Alert>}
            {!pupils ? <Alert severity="info">No pupils to promote from {p.fromYear}.</Alert> : (
              <Table size="small">
                <TableHead><TableRow><TableCell>Class</TableCell><TableCell align="right">Pupils</TableCell><TableCell>Goes to</TableCell><TableCell>Held back</TableCell></TableRow></TableHead>
                <TableBody>
                  {p.classes.filter((c) => c.pupils.length).map((c) => {
                    const held = c.pupils.filter((x) => hold.includes(x.id)).length;
                    return (
                      <TableRow key={c.classId} sx={{ verticalAlign: 'top' }}>
                        <TableCell><Typography fontWeight={600}>{c.name}</Typography></TableCell>
                        <TableCell align="right">{c.pupils.length}</TableCell>
                        <TableCell>
                          <TextField select size="small" value={next[c.classId] ?? ''} onChange={(e) => setNext({ ...next, [c.classId]: e.target.value })} sx={{ minWidth: 200 }}>
                            <MenuItem value="">Leave the school (finished)</MenuItem>
                            {p.classes.filter((x) => x.classId !== c.classId).map((x) => <MenuItem key={x.classId} value={String(x.classId)}>{x.name}</MenuItem>)}
                          </TextField>
                        </TableCell>
                        <TableCell>
                          <Button size="small" onClick={() => setOpen(open === c.classId ? null : c.classId)}>{held ? `${held} repeating` : 'Choose pupils'}</Button>
                          <Collapse in={open === c.classId}>
                            <Box sx={{ maxHeight: 220, overflowY: 'auto' }}>
                              {c.pupils.map((x) => (
                                <FormControlLabel key={x.id} sx={{ display: 'block' }} label={`${x.name} · ${x.registrationNo}`}
                                  control={<Checkbox size="small" checked={hold.includes(x.id)}
                                    onChange={() => setHold((h) => (h.includes(x.id) ? h.filter((i) => i !== x.id) : [...h, x.id]))} />} />
                              ))}
                            </Box>
                          </Collapse>
                        </TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            )}
          </>
        )}
        <ErrorAlert error={apply.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {!apply.data && <Button variant="contained" disabled={!pupils || apply.isPending} onClick={() => apply.mutate()}>Promote {pupils || ''} pupils</Button>}
      </DialogActions>
    </Dialog>
  );
}
