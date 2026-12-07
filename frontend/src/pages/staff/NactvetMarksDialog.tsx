import CheckIcon from '@mui/icons-material/CheckCircle';
import { PercentBar } from '../../components/JobProgress';
import ErrorIcon from '@mui/icons-material/ErrorOutline';
import {
  Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table,
  TableCell, TableHead, TableRow, TextField, Tooltip, Typography, useMediaQuery, useTheme,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { pcode } from '../../components/programmeCodes';

const staff = { realm: 'staff' as const };
const BATCH = 20;

interface ProgrammeRow { id: number; code: string; name: string; nactvetProgrammeId?: string; students: number; fetched: number; applied: number }
interface Overview { semesterId: number; semester: string; academicYear: string; nactvetSemester?: string; programmes: ProgrammeRow[]; note?: string }
interface ModuleMarks {
  moduleCode: string; moduleName?: string; ca?: number; caItems: Record<string, number>; attendance?: number; caStatus?: string; se?: number; written?: number;
  practical?: number; seStatus?: string; appliedAt?: string;
}
interface StudentRow { studentId: number; registrationNo: string; nactvetRegNo?: string; name: string; yearOfStudy: number; level?: string; examNumber?: string; fetchedAt?: string; modules: ModuleMarks[] }
interface FetchOutcome { studentId: number; registrationNo: string; caModules: number; seModules: number; message?: string; failed: boolean }
interface ApplyResult { modules: number; students: number; marks: number; kept: number; seNotConfirmed: number; skipped: string[] }

const n = (v?: number) => (v == null ? '—' : Number(v).toLocaleString('en-GB', { maximumFractionDigits: 2 }));

/**
 * Students' CA components and SE results from NACTVET for a semester and programme, put into the mark sheets not yet submitted.
 * NACTVET is asked about {BATCH} students at a time so a large class shows progress and one slow answer does not stop the rest.
 */
export default function NactvetMarksDialog({ semesterId, onClose }: { semesterId: number; onClose: () => void }) {
  const qc = useQueryClient();
  const theme = useTheme();
  const phone = useMediaQuery(theme.breakpoints.down('sm'));
  const overview = useQuery({ queryKey: ['staff', 'nactvet-marks', semesterId], queryFn: () => api<Overview>(`/api/exams/nactvet-marks?semesterId=${semesterId}`, staff) });
  const [programmeId, setProgrammeId] = useState<number>();
  const [intake, setIntake] = useState('SEPT');
  const [replace, setReplace] = useState(false);
  const [progress, setProgress] = useState<{ done: number; of: number } | null>(null);
  const [outcomes, setOutcomes] = useState<Record<number, FetchOutcome>>({});
  const [error, setError] = useState<unknown>(null);
  const [applying, setApplying] = useState(false);
  const [applied, setApplied] = useState<ApplyResult | null>(null);

  const programmes = overview.data?.programmes ?? [];
  const pid = programmeId ?? programmes.find((p) => p.nactvetProgrammeId)?.id ?? programmes[0]?.id;
  const programme = programmes.find((p) => p.id === pid);
  const students = useQuery({
    queryKey: ['staff', 'nactvet-marks', semesterId, pid], enabled: !!pid,
    queryFn: () => api<StudentRow[]>(`/api/exams/nactvet-marks/students?semesterId=${semesterId}&programmeId=${pid}`, staff),
  });
  const busy = !!progress || applying;

  const ask = async () => {
    if (!students.data || !pid) return;
    setError(null);
    setApplied(null);
    setOutcomes({});
    const ids = students.data.map((s) => s.studentId);
    setProgress({ done: 0, of: ids.length });
    try {
      for (let i = 0; i < ids.length; i += BATCH) {
        const res = await api<FetchOutcome[]>('/api/exams/nactvet-marks/fetch', {
          ...staff, method: 'POST', body: { semesterId, programmeId: pid, intake, studentIds: ids.slice(i, i + BATCH) },
        });
        setOutcomes((o) => ({ ...o, ...Object.fromEntries(res.map((r) => [r.studentId, r])) }));
        setProgress({ done: Math.min(i + BATCH, ids.length), of: ids.length });
      }
    } catch (e) {
      setError(e);
    } finally {
      setProgress(null);
      students.refetch();
      overview.refetch();
    }
  };

  const apply = async () => {
    setError(null);
    setApplying(true);
    try {
      setApplied(await api<ApplyResult>('/api/exams/nactvet-marks/apply', { ...staff, method: 'POST', body: { semesterId, programmeId: pid, replace } }));
      students.refetch();
      overview.refetch();
      qc.invalidateQueries({ queryKey: ['staff', 'offerings'] });
      qc.invalidateQueries({ queryKey: ['staff', 'offering'] });
    } catch (e) {
      setError(e);
    } finally {
      setApplying(false);
    }
  };

  const fetched = (students.data ?? []).filter((s) => s.modules.length).length;
  return (
    <Dialog open onClose={busy ? undefined : onClose} fullWidth maxWidth="lg" fullScreen={phone}>
      <DialogTitle>Marks from NACTVET</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          CIMS asks NACTVET for each student's coursework (CA components) and semester examination (SE results), then puts them into the
          module mark sheets that have not been submitted. Examination marks are used only once NACTVET has confirmed them. Moderation and
          approval follow as usual.
        </Typography>
        {overview.isLoading && <Loading />}
        <ErrorAlert error={overview.error ?? students.error ?? error} />
        {overview.data?.note && <Alert severity="warning" sx={{ mb: 2 }}>{overview.data.note}</Alert>}
        {overview.data && !programmes.length && <Alert severity="info">No students of NTA programmes are registered for this semester.</Alert>}
        {overview.data && programmes.length > 0 && (
          <>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }}>
              <TextField select size="small" label="Programme" value={pid ?? ''} onChange={(e) => { setProgrammeId(Number(e.target.value)); setOutcomes({}); setApplied(null); }}
                sx={{ minWidth: 280 }} disabled={busy}>
                {programmes.map((p) => (
                  <MenuItem key={p.id} value={p.id}>{pcode(p.code)} · {p.students} student{p.students === 1 ? '' : 's'}{p.fetched ? ` · ${p.fetched} fetched` : ''}</MenuItem>
                ))}
              </TextField>
              <TextField fullWidth={false} select size="small" label="Intake" value={intake} onChange={(e) => setIntake(e.target.value)} sx={{ minWidth: 160 }} disabled={busy}>
                <MenuItem value="SEPT">September</MenuItem><MenuItem value="MARCH">March</MenuItem>
              </TextField>
              <Typography variant="body2" color="text.secondary" sx={{ alignSelf: 'center' }}>
                {overview.data.academicYear} · semester {overview.data.nactvetSemester ?? '—'}
              </Typography>
            </Stack>
            {programme && !programme.nactvetProgrammeId && (
              <Alert severity="warning" sx={{ mb: 2 }}>
                {programme.name} has no NACTVET programme ID. Give it under Academic → Curricula → Get from NACTVET.
              </Alert>
            )}
            {progress && (
              <Box sx={{ mb: 2 }}>
                <PercentBar percent={(progress.done * 100) / Math.max(1, progress.of)} title="Asking NACTVET" done={progress.done} total={progress.of} />
              </Box>
            )}
            {applied && (
              <Alert severity={applied.skipped.length || applied.kept ? 'warning' : 'success'} sx={{ mb: 2 }} onClose={() => setApplied(null)}>
                {applied.marks ? `Put ${applied.marks} mark${applied.marks === 1 ? '' : 's'} into ${applied.modules} mark sheet${applied.modules === 1 ? '' : 's'} for ${applied.students} student${applied.students === 1 ? '' : 's'}.`
                  : 'No marks changed.'}
                {applied.kept > 0 && <Box>{applied.kept} mark{applied.kept === 1 ? '' : 's'} already in CIMS kept: tick “Replace marks already entered” to use NACTVET's instead.</Box>}
                {applied.seNotConfirmed > 0 && <Box>{applied.seNotConfirmed} examination mark{applied.seNotConfirmed === 1 ? '' : 's'} not yet confirmed at NACTVET: left out.</Box>}
                {applied.skipped.length > 0 && <Box component="ul" sx={{ m: 0, pl: 2 }}>{applied.skipped.map((x) => <li key={x}>{x}</li>)}</Box>}
              </Alert>
            )}
            {students.isLoading && <Loading />}
            {students.data && (
              <Box sx={{ overflowX: 'auto' }}>
                <Table size="small" sx={{ minWidth: 760 }}>
                  <TableHead><TableRow>
                    <TableCell>Student</TableCell><TableCell>Level</TableCell><TableCell>Modules (CA · SE)</TableCell><TableCell>From NACTVET</TableCell>
                  </TableRow></TableHead>
                  <TableBody>
                    {students.data.map((s) => {
                      const o = outcomes[s.studentId];
                      return (
                        <TableRow key={s.studentId} sx={{ verticalAlign: 'top' }}>
                          <TableCell>
                            <Typography variant="body2" sx={{ fontWeight: 600, whiteSpace: 'nowrap' }}>{s.registrationNo}</Typography>
                            <Typography variant="caption" color="text.secondary" component="div">{s.name}</Typography>
                            <Typography variant="caption" color={s.nactvetRegNo ? 'text.secondary' : 'warning.main'} sx={{ fontFamily: 'monospace' }}>
                              {s.nactvetRegNo ? `NACTVET ${s.nactvetRegNo}` : 'No NACTVET number'}
                            </Typography>
                          </TableCell>
                          <TableCell sx={{ whiteSpace: 'nowrap' }}>{s.level ?? '—'} · year {s.yearOfStudy}</TableCell>
                          <TableCell>
                            <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                              {s.modules.map((m) => (
                                <Tooltip key={m.moduleCode} title={`${m.moduleName ?? m.moduleCode}. CA items: ${Object.entries(m.caItems).map(([k, v]) => `${k} ${n(v)}`).join(', ') || '—'}`
                                  + `${m.attendance != null ? `; attendance ${n(m.attendance)}%` : ''}${m.written != null ? `; written ${n(m.written)}%` : ''}`
                                  + `${m.practical != null ? `; practical ${n(m.practical)}%` : ''}${m.appliedAt ? `; put into the mark sheet ${formatDateTime(m.appliedAt)}` : ''}`}>
                                  <Chip size="small" variant={m.appliedAt ? 'filled' : 'outlined'}
                                    color={m.se != null && m.seStatus?.toUpperCase() !== 'CONFIRMED' ? 'warning' : 'default'}
                                    label={`${m.moduleCode}: ${n(m.ca)} · ${m.se != null ? n(m.se) : '—'}`} />
                                </Tooltip>
                              ))}
                              {!s.modules.length && <Typography variant="caption" color="text.secondary">Nothing fetched yet</Typography>}
                            </Stack>
                          </TableCell>
                          <TableCell sx={{ minWidth: 180 }}>
                            {o && !o.failed && !o.message && <Chip size="small" color="success" icon={<CheckIcon />} label={`${o.caModules} CA · ${o.seModules} SE`} />}
                            {o && (o.failed || o.message) && (
                              <Stack direction="row" spacing={0.5} alignItems="center">
                                {o.failed && <ErrorIcon color="error" fontSize="small" />}
                                <Typography variant="caption" color={o.failed ? 'error.main' : 'text.secondary'}>{o.message}</Typography>
                              </Stack>
                            )}
                            {!o && s.fetchedAt && <Typography variant="caption" color="text.secondary">{formatDateTime(s.fetchedAt)}</Typography>}
                            {s.examNumber && <Typography variant="caption" component="div" color="text.secondary">{s.examNumber}</Typography>}
                          </TableCell>
                        </TableRow>
                      );
                    })}
                    {!students.data.length && <TableRow><TableCell colSpan={4}><Typography color="text.secondary" sx={{ py: 1 }}>No students registered.</Typography></TableCell></TableRow>}
                  </TableBody>
                </Table>
              </Box>
            )}
          </>
        )}
      </DialogContent>
      <DialogActions sx={{ flexWrap: 'wrap', gap: 1 }}>
        <FormControlLabel sx={{ mr: 'auto', ml: 1 }} disabled={busy || !fetched}
          control={<Checkbox size="small" checked={replace} onChange={(e) => setReplace(e.target.checked)} />} label="Replace marks already entered" />
        <Button onClick={onClose} disabled={busy}>Close</Button>
        <Button variant="outlined" disabled={busy || !programme?.nactvetProgrammeId || !students.data?.length || !overview.data?.nactvetSemester} onClick={ask}>
          {progress ? 'Asking NACTVET…' : 'Ask NACTVET'}
        </Button>
        <Button variant="contained" disabled={busy || !fetched} onClick={apply}>{applying ? 'Putting marks in…' : 'Put into mark sheets'}</Button>
      </DialogActions>
    </Dialog>
  );
}
