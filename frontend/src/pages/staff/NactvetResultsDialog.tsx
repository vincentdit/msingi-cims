import CloudDownloadIcon from '@mui/icons-material/CloudDownload';
import {
  Alert, Box, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, LinearProgress, MenuItem, Stack, Table, TableCell, TableHead,
  TableRow, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import type { Programme } from '../../api/types';
import { ErrorAlert } from '../../components/common';
import { pcode } from '../../components/programmeCodes';
import { StaffLink } from '../../components/StaffLink';
import { IntakeSelect, YearSelect } from '../../components/YearIntakeFilter';

const staff = { realm: 'staff' as const };
const BASE = '/api/registry/nactvet-results';

interface Cohort { students: number; withNumber: number; withResultsInCims: number; notAsked: string[]; withResultsFromNactvet: number }
interface Pull {
  id: number; entryYear: string; intake: string; programme?: string; status: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'STOPPED'; students: number;
  asked: number; found: number; failed: number; semesters: number; message?: string; requestedBy: string; requestedAt: string; gaps: number;
  onlyMissing: boolean; skipped: number;
}
interface Kept { studentId: number; registrationNo: string; name: string; nactvetRegNo?: string; programme: string; semesters: string }
interface Gap { studentId: number; registrationNo: string; name: string; nactvetRegNo?: string; programme: string; missing: string }
const cohortKey = (p: Pull) => `${p.entryYear}|${p.intake}|${p.programme ?? ''}`;
const STATUS: Record<Pull['status'], string> = { QUEUED: 'Waiting to start', RUNNING: 'Reading from NACTVET', DONE: 'Finished', FAILED: 'Stopped by a problem', STOPPED: 'Stopped' };

/**
 * Results of students CIMS has no results for (brought in from NACTVET or an older system), read from NACTVET year by year since they
 * joined, in the background (b112). They show as earlier results on each student's record and in the student's portal.
 */
export default function NactvetResultsDialog({ onClose, programmes, yearId: y0, intakeId: i0, programmeId: p0 }: {
  onClose: () => void; programmes: Programme[]; yearId?: string; intakeId?: string; programmeId?: string;
}) {
  const qc = useQueryClient();
  const [yearId, setYearId] = useState(y0 ?? '');
  const [intakeId, setIntakeId] = useState(i0 ?? '');
  const [programmeId, setProgrammeId] = useState(p0 ?? '');
  const [onlyMissing, setOnlyMissing] = useState(true);
  const ready = !!yearId;
  const cohort = useQuery({
    queryKey: ['staff', 'nactvet-results', 'cohort', yearId, intakeId, programmeId], enabled: ready,
    queryFn: () => api<Cohort>(`${BASE}/cohort?entryYearId=${yearId}${intakeId ? `&intakeId=${intakeId}` : ''}${programmeId ? `&programmeId=${programmeId}` : ''}`, staff),
  });
  const pulls = useQuery({
    queryKey: ['staff', 'nactvet-results', 'pulls'], queryFn: () => api<Pull[]>(`${BASE}/pulls`, staff),
    refetchInterval: (q) => (q.state.data?.some((p) => p.status === 'QUEUED' || p.status === 'RUNNING') ? 2000 : false),
  });
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff', 'nactvet-results'] });
  const start = useMutation({
    mutationFn: () => api<Pull>(`${BASE}/pulls`, { ...staff, method: 'POST', body: { entryYearId: Number(yearId), intakeId: intakeId ? Number(intakeId) : null, programmeId: programmeId ? Number(programmeId) : null, onlyMissing } }),
    onSuccess: refresh,
  });
  const stop = useMutation({ mutationFn: (id: number) => api<Pull>(`${BASE}/pulls/${id}/stop`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const resume = useMutation({ mutationFn: (id: number) => api<Pull>(`${BASE}/pulls/${id}/resume`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const going = pulls.data?.find((p) => p.status === 'QUEUED' || p.status === 'RUNNING');
  // b124: a reading read again later is history: no Carry on for it
  const latest = new Map<string, number>();
  for (const p of pulls.data ?? []) if ((latest.get(cohortKey(p)) ?? 0) < p.id) latest.set(cohortKey(p), p.id);
  const [open, setOpen] = useState<number | null>(null);
  const [keptOpen, setKeptOpen] = useState<number | null>(null);
  const c = cohort.data;

  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>Results from NACTVET</DialogTitle>
      <DialogContent>
        <Typography variant="body2" sx={{ mb: 2 }}>
          For students CIMS has no results for (brought in from NACTVET or an older system): CIMS asks NACTVET, year by year since they joined,
          for each semester's coursework and examination marks and the GPA. They show as earlier results on the student's record and in the
          student's portal. A semester CIMS has its own results for, or results from a Data import, is left as it is.
          Each student is asked about from the year CIMS has them joining in (their Joined in year), year by year as far as they have gone.
          To see what was read, open a student (Registry › Students), under <strong>Earlier results</strong>, or click <strong>Kept</strong> on a reading below.
        </Typography>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, sm: 4 }}><YearSelect value={yearId} onChange={setYearId} label="Joined in" required /></Grid>
          <Grid size={{ xs: 12, sm: 4 }}><IntakeSelect yearId={yearId} value={intakeId} onChange={setIntakeId} /></Grid>
          <Grid size={{ xs: 12, sm: 4 }}>
            <TextField select fullWidth size="small" label="Programme" value={programmeId} onChange={(e) => setProgrammeId(e.target.value)}
              slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
              <MenuItem value="">All programmes</MenuItem>
              {programmes.map((p) => <MenuItem key={p.id} value={String(p.id)}>{pcode(p.code)}</MenuItem>)}
            </TextField>
          </Grid>
        </Grid>
        {!ready && <Alert severity="info" sx={{ mt: 2 }}>Choose the year the students joined (Joined in). Intake and programme are optional: leave them on all.</Alert>}
        <ErrorAlert error={cohort.error ?? start.error ?? stop.error ?? resume.error} />
        {c && (
          <Stack spacing={1} sx={{ mt: 2 }}>
            <Alert severity={c.withNumber ? 'info' : 'warning'}>
              {c.students} student(s) joined then; NACTVET can be asked about {c.withNumber}.{c.withNumber ? ' Click Read results from NACTVET.' : ''}
              {c.withResultsInCims ? ` ${c.withResultsInCims} have results in CIMS: those semesters are left as they are.` : ''}
              {c.withResultsFromNactvet ? ` ${c.withResultsFromNactvet} already have results read from NACTVET.` : ''}
            </Alert>
            <FormControlLabel control={<Checkbox checked={onlyMissing} onChange={(e) => setOnlyMissing(e.target.checked)} />}
              label={onlyMissing ? 'Only the semesters not yet in CIMS (NACTVET is not asked again for those already read)' : 'Every semester again (what came from NACTVET before is replaced)'} />
            {c.notAsked.map((n) => <Alert key={n} severity="warning">{n}</Alert>)}
          </Stack>
        )}
        {going && (
          <Stack spacing={1} sx={{ mt: 2 }}>
            <Typography variant="body2">
              {STATUS[going.status]}: {going.entryYear} · {going.intake}{going.programme ? ` · ${going.programme}` : ''} — {going.asked} of {going.students} students,
              results of {going.found} ({going.semesters} semesters) kept
            </Typography>
            <LinearProgress variant={going.students ? 'determinate' : 'indeterminate'} value={going.students ? (100 * going.asked) / going.students : 0} />
          </Stack>
        )}
        {!!pulls.data?.length && (
          <Stack spacing={0.5} sx={{ mt: 2 }}>
            <Typography variant="subtitle2">Recent readings</Typography>
            {pulls.data.map((p) => (
              <Stack key={p.id} direction="row" spacing={1} alignItems="center" justifyContent="space-between">
                <Typography variant="body2" color="text.secondary" sx={{ opacity: latest.get(cohortKey(p)) === p.id ? 1 : 0.6 }}>
                  {p.entryYear} · {p.intake}{p.programme ? ` · ${p.programme}` : ''} · {STATUS[p.status]} · {p.message ?? `${p.asked} of ${p.students}`} · {p.requestedBy}, {formatDateTime(p.requestedAt)}
                  {latest.get(cohortKey(p)) !== p.id && (p.status === 'FAILED' || p.status === 'STOPPED') ? ' · read again since' : ''}
                </Typography>
                <Stack direction="row" spacing={0.5} sx={{ flexShrink: 0 }}>
                  {p.found > 0 && (
                    <Button size="small" onClick={() => setKeptOpen(keptOpen === p.id ? null : p.id)}>{keptOpen === p.id ? 'Hide kept' : `Kept (${p.found})`}</Button>
                  )}
                  {p.gaps > 0 && p.status !== 'RUNNING' && p.status !== 'QUEUED' && (
                    <Button size="small" onClick={() => setOpen(open === p.id ? null : p.id)}>{open === p.id ? 'Hide gaps' : `Gaps (${p.gaps})`}</Button>
                  )}
                  {(p.status === 'QUEUED' || p.status === 'RUNNING') && <Button size="small" color="warning" onClick={() => stop.mutate(p.id)}>Stop</Button>}
                  {(p.status === 'FAILED' || p.status === 'STOPPED') && p.asked < p.students && !going && latest.get(cohortKey(p)) === p.id
                    && <Button size="small" onClick={() => resume.mutate(p.id)}>Carry on</Button>}
                </Stack>
              </Stack>
            )).flatMap((row, i) => {
              const p = pulls.data![i];
              const out = [row];
              if (keptOpen === p.id) out.push(<KeptList key={`k${p.id}`} pullId={p.id} onOpen={onClose} />);
              if (open === p.id) out.push(<Gaps key={`g${p.id}`} pullId={p.id} />);
              return out;
            })}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" startIcon={<CloudDownloadIcon />} disabled={!ready || !c?.withNumber || !!going || start.isPending} onClick={() => start.mutate()}>
          Read results from NACTVET{c?.withNumber ? ` (${c.withNumber})` : ''}
        </Button>
      </DialogActions>
    </Dialog>
  );
}

/** b175: the students a reading kept results for, each opening the student's record (Earlier results). */
function KeptList({ pullId, onOpen }: { pullId: number; onOpen: () => void }) {
  const q = useQuery({ queryKey: ['staff', 'nactvet-results', 'kept', pullId], queryFn: () => api<Kept[]>(`${BASE}/pulls/${pullId}/kept`, staff) });
  return (
    <Box sx={{ pl: 2, py: 1, borderLeft: 3, borderColor: 'success.light' }}>
      <ErrorAlert error={q.error} />
      {q.isLoading && <LinearProgress />}
      {q.data && (
        <>
          <Typography variant="caption" color="text.secondary" component="div" sx={{ mb: 0.5 }}>
            Click a name to open the student: the results are under Earlier results, and in the student's portal under Results.
          </Typography>
          <Table size="small">
            <TableHead><TableRow><TableCell>Student</TableCell><TableCell>NACTVET number</TableCell><TableCell>Semesters read</TableCell></TableRow></TableHead>
            <TableBody>
              {q.data.map((k) => (
                <TableRow key={k.studentId}>
                  <TableCell><StaffLink to={`/staff/students/${k.studentId}`} onClick={onOpen}>{k.name}</StaffLink>
                    <Typography variant="caption" color="text.secondary" component="div">{k.registrationNo} · {k.programme}</Typography></TableCell>
                  <TableCell>{k.nactvetRegNo ?? '—'}</TableCell>
                  <TableCell>{k.semesters}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </Box>
  );
}

/** The students a reading left gaps for (b124): the years or semesters NACTVET had nothing for, or why they could not be asked. */
function Gaps({ pullId }: { pullId: number }) {
  const q = useQuery({ queryKey: ['staff', 'nactvet-results', 'gaps', pullId], queryFn: () => api<Gap[]>(`${BASE}/pulls/${pullId}/gaps`, staff) });
  return (
    <Box sx={{ pl: 2, py: 1, borderLeft: 3, borderColor: 'warning.light' }}>
      <ErrorAlert error={q.error} />
      {q.isLoading && <LinearProgress />}
      {q.data && (
        <>
          <Typography variant="caption" color="text.secondary" component="div" sx={{ mb: 0.5 }}>
            NACTVET had nothing for these. Check the student's NACTVET number, programme and the year they joined; years still going on are not counted.
          </Typography>
          <Table size="small">
            <TableHead><TableRow><TableCell>Student</TableCell><TableCell>NACTVET number</TableCell><TableCell>Missing</TableCell></TableRow></TableHead>
            <TableBody>
              {q.data.map((g) => (
                <TableRow key={g.studentId}>
                  <TableCell>{g.name}<Typography variant="caption" color="text.secondary" component="div">{g.registrationNo} · {g.programme}</Typography></TableCell>
                  <TableCell>{g.nactvetRegNo ?? '—'}</TableCell>
                  <TableCell>{g.missing}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </>
      )}
    </Box>
  );
}
