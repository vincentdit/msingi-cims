import DownloadIcon from '@mui/icons-material/Download';
import PlayIcon from '@mui/icons-material/PlayArrow';
import StopIcon from '@mui/icons-material/Stop';
import {
  Alert, Box, Button, Card, CardContent, Chip, Container, LinearProgress, MenuItem, Stack, Table, TableCell, TableContainer, TableHead,
  TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { pcode } from '../../components/programmeCodes';
import { useSemesterChoice } from './MarksPages';

const staff = { realm: 'staff' as const };
const BASE = '/api/exams/nactvet-marks';

type Outcome = 'SAME' | 'DIFFERENT' | 'NOT_AT_NACTVET' | 'NOT_IN_CIMS' | 'NOT_CHECKED';
interface ProgrammeRow { id: number; code: string; name: string; nactvetProgrammeId?: string; students: number }
interface Overview { programmes: ProgrammeRow[]; note?: string; nactvetSemester?: string; academicYear: string }
interface Check {
  id: number; status: 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'STOPPED'; intake: string; students: number; asked: number; failed: number; message?: string;
  requestedBy: string; requestedAt: string; finishedAt?: string;
}
interface ModuleSummary { moduleCode: string; moduleName?: string; students: number; same: number; different: number; notAtNactvet: number; notInCims: number; notChecked: number }
interface Line {
  studentId: number; registrationNo: string; nactvetRegNo?: string; name: string; level?: string; moduleCode: string; moduleName?: string;
  cimsCa?: number; nactvetCa?: number; cimsSe?: number; nactvetSe?: number; nactvetSeStatus?: string; outcome: Outcome; note?: string;
}
interface Comparison {
  programme: string; nactvetProgrammeId?: string; academicYear: string; nactvetSemester?: string; students: number; studentsAsked: number; studentsFailed: number;
  totals: Record<Outcome, number>; modules: ModuleSummary[]; lines: Line[]; latest?: Check;
}

const OUTCOME: Record<Outcome, { label: string; color: 'success' | 'error' | 'warning' | 'info' | 'default' }> = {
  SAME: { label: 'Same at NACTVET', color: 'success' },
  DIFFERENT: { label: 'Different at NACTVET', color: 'error' },
  NOT_AT_NACTVET: { label: 'Not at NACTVET', color: 'warning' },
  NOT_IN_CIMS: { label: 'At NACTVET, not in CIMS', color: 'info' },
  NOT_CHECKED: { label: 'Not checked', color: 'default' },
};
const STATUS: Record<Check['status'], string> = { QUEUED: 'Waiting to start', RUNNING: 'Asking NACTVET', DONE: 'Finished', FAILED: 'Stopped by a problem', STOPPED: 'Stopped' };
const n = (v?: number) => (v == null ? '—' : Number(v).toLocaleString('en-GB', { maximumFractionDigits: 2 }));

/**
 * Module marks at NACTVET checked against CIMS's for a whole class (b108): NACTVET is asked in the background about every student of the
 * programme registered for the semester; the page shows, module by module, which marks NACTVET has the same, differently or not at all,
 * and gives the workbook to upload to NACTVET (the whole class, or only the rows to fix).
 */
export default function NactvetMarksPage() {
  const qc = useQueryClient();
  const { semesterId, semesters, picker } = useSemesterChoice();
  const overview = useQuery({
    queryKey: ['staff', 'nactvet-marks', semesterId], enabled: !!semesterId,
    queryFn: () => api<Overview>(`${BASE}?semesterId=${semesterId}`, staff),
  });
  const [programmeId, setProgrammeId] = useState<number>();
  const programmes = overview.data?.programmes ?? [];
  useEffect(() => {
    if (programmes.length && !programmes.some((p) => p.id === programmeId)) {
      setProgrammeId((programmes.find((p) => p.nactvetProgrammeId) ?? programmes[0]).id);
    }
  }, [programmes, programmeId]);
  const [intake, setIntake] = useState('SEPT');
  const [outcome, setOutcome] = useState<string>('TO_FIX');
  const [module, setModule] = useState('');
  const key = ['staff', 'nactvet-marks-comparison', semesterId, programmeId];
  const comparison = useQuery({
    queryKey: key, enabled: !!semesterId && !!programmeId,
    queryFn: () => api<Comparison>(`${BASE}/comparison?semesterId=${semesterId}&programmeId=${programmeId}`, staff),
    refetchInterval: (q) => (q.state.data?.latest && ['QUEUED', 'RUNNING'].includes(q.state.data.latest.status) ? 3000 : false),
  });
  const latest = comparison.data?.latest;
  const going = !!latest && ['QUEUED', 'RUNNING'].includes(latest.status);
  const refresh = () => qc.invalidateQueries({ queryKey: key });
  const start = useMutation({ mutationFn: () => api<Check>(`${BASE}/checks`, { ...staff, method: 'POST', body: { semesterId, programmeId, intake } }), onSuccess: refresh });
  const stop = useMutation({ mutationFn: (id: number) => api<Check>(`${BASE}/checks/${id}/stop`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const resume = useMutation({ mutationFn: (id: number) => api<Check>(`${BASE}/checks/${id}/resume`, { ...staff, method: 'POST' }), onSuccess: refresh });
  const [dlError, setDlError] = useState<unknown>(null);
  const programme = programmes.find((p) => p.id === programmeId);
  const workbook = (onlyToFix: boolean) => {
    setDlError(null);
    download(`${BASE}/workbook?semesterId=${semesterId}&programmeId=${programmeId}&onlyToFix=${onlyToFix}`, 'staff',
      `NACTVET marks ${pcode(programme?.code) || 'programme'}${onlyToFix ? ' to fix' : ''}.xlsx`).catch(setDlError);
  };

  const c = comparison.data;
  const lines = (c?.lines ?? []).filter((l) => (outcome === 'TO_FIX' ? l.outcome === 'DIFFERENT' || l.outcome === 'NOT_AT_NACTVET' : !outcome || l.outcome === outcome))
    .filter((l) => !module || l.moduleCode === module);
  const shown = lines.slice(0, 500);

  return (
    <Container maxWidth="xl" sx={{ py: 3 }}>
      <PageTitle title="Marks at NACTVET" subtitle="Check that NACTVET has each student's module marks as CIMS has them, and get the file to upload what it does not have right." />
      {semesters.isLoading && <Loading />}
      <ErrorAlert error={semesters.error ?? overview.error} />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }} useFlexGap flexWrap="wrap">
        {picker}
        <TextField select size="small" label="Programme" value={programmeId ?? ''} onChange={(e) => setProgrammeId(Number(e.target.value))} sx={{ minWidth: 320 }}
          disabled={!programmes.length}>
          {programmes.map((p) => (
            <MenuItem key={p.id} value={p.id}>{pcode(p.code)}{p.nactvetProgrammeId ? '' : ' (no NACTVET programme ID)'}</MenuItem>
          ))}
        </TextField>
        <TextField select size="small" label="Intake" value={intake} onChange={(e) => setIntake(e.target.value)} sx={{ minWidth: 140 }}>
          <MenuItem value="SEPT">September</MenuItem>
          <MenuItem value="MARCH">March</MenuItem>
        </TextField>
      </Stack>
      {overview.data?.note && <Alert severity="info" sx={{ mb: 2 }}>{overview.data.note}</Alert>}
      {overview.data && !programmes.length && <Alert severity="info">No students of NTA programmes are registered for this semester.</Alert>}

      {programme && (
        <Card variant="outlined" sx={{ mb: 2 }}>
          <CardContent>
            <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }} justifyContent="space-between">
              <Box>
                <Typography variant="subtitle1">{pcode(programme.code)}</Typography>
                <Typography variant="body2" color="text.secondary">
                  {c ? `${c.students} student(s) registered · NACTVET asked about ${c.studentsAsked}${c.studentsFailed ? ` (${c.studentsFailed} could not be asked)` : ''}` : ' '}
                </Typography>
                {latest && (
                  <Typography variant="body2" color="text.secondary">
                    Last check: {STATUS[latest.status]} · {latest.asked} of {latest.students} · started by {latest.requestedBy} {formatDateTime(latest.requestedAt)}
                    {latest.message ? ` · ${latest.message}` : ''}
                  </Typography>
                )}
              </Box>
              <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
                {going ? (
                  <Button color="warning" startIcon={<StopIcon />} onClick={() => stop.mutate(latest!.id)} disabled={stop.isPending}>Stop</Button>
                ) : (
                  <>
                    <Button variant="contained" startIcon={<PlayIcon />} onClick={() => start.mutate()} disabled={start.isPending || !programme.nactvetProgrammeId}>
                      Check the class at NACTVET
                    </Button>
                    {latest && ['FAILED', 'STOPPED'].includes(latest.status) && latest.asked < latest.students && (
                      <Button onClick={() => resume.mutate(latest.id)} disabled={resume.isPending}>Carry on</Button>
                    )}
                  </>
                )}
                <Tooltip title="Only the CA and SE NACTVET does not have or has differently, as found by the last check">
                  <span><Button startIcon={<DownloadIcon />} onClick={() => workbook(true)} disabled={!c || (c.totals.DIFFERENT + c.totals.NOT_AT_NACTVET) === 0}>Marks to fix</Button></span>
                </Tooltip>
                <Button startIcon={<DownloadIcon />} onClick={() => workbook(false)} disabled={!c}>All marks</Button>
              </Stack>
            </Stack>
            {going && latest && <LinearProgress sx={{ mt: 2 }} variant={latest.students ? 'determinate' : 'indeterminate'} value={latest.students ? (100 * latest.asked) / latest.students : 0} />}
            <ErrorAlert error={start.error ?? stop.error ?? resume.error ?? dlError} />
          </CardContent>
        </Card>
      )}

      {comparison.isLoading && programmeId && <Loading />}
      <ErrorAlert error={comparison.error} />
      {c && (
        <>
          <Stack direction="row" spacing={1} sx={{ mb: 2 }} useFlexGap flexWrap="wrap">
            <Chip label={`To fix · ${c.totals.DIFFERENT + c.totals.NOT_AT_NACTVET}`} color={outcome === 'TO_FIX' ? 'primary' : 'default'} onClick={() => setOutcome('TO_FIX')} />
            {(Object.keys(OUTCOME) as Outcome[]).map((o) => (
              <Chip key={o} label={`${OUTCOME[o].label} · ${c.totals[o] ?? 0}`} color={outcome === o ? OUTCOME[o].color : 'default'}
                variant={outcome === o ? 'filled' : 'outlined'} onClick={() => setOutcome(o)} />
            ))}
            <Chip label={`All · ${c.lines.length}`} color={!outcome ? 'primary' : 'default'} onClick={() => setOutcome('')} />
          </Stack>

          <Grid container spacing={2}>
            <Grid size={{ xs: 12, lg: 4 }}>
              <TableContainer component={Card} variant="outlined">
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>Module</TableCell>
                      <TableCell align="right">Same</TableCell>
                      <TableCell align="right">Different</TableCell>
                      <TableCell align="right">Not at NACTVET</TableCell>
                      <TableCell align="right">Not checked</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {c.modules.map((m) => (
                      <TableRow key={m.moduleCode} hover selected={module === m.moduleCode} sx={{ cursor: 'pointer' }}
                        onClick={() => setModule(module === m.moduleCode ? '' : m.moduleCode)}>
                        <TableCell><Tooltip title={m.moduleName ?? ''}><span>{m.moduleCode}</span></Tooltip></TableCell>
                        <TableCell align="right">{m.same}</TableCell>
                        <TableCell align="right" sx={{ color: m.different ? 'error.main' : undefined }}>{m.different}</TableCell>
                        <TableCell align="right" sx={{ color: m.notAtNactvet ? 'warning.main' : undefined }}>{m.notAtNactvet}</TableCell>
                        <TableCell align="right">{m.notChecked}</TableCell>
                      </TableRow>
                    ))}
                    {!c.modules.length && (
                      <TableRow><TableCell colSpan={5}><Typography variant="body2" color="text.secondary">No module results in CIMS or at NACTVET yet.</Typography></TableCell></TableRow>
                    )}
                  </TableBody>
                </Table>
              </TableContainer>
            </Grid>
            <Grid size={{ xs: 12, lg: 8 }}>
              <TableContainer component={Card} variant="outlined">
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>Student</TableCell>
                      <TableCell>Module</TableCell>
                      <TableCell align="right">CA in CIMS</TableCell>
                      <TableCell align="right">CA at NACTVET</TableCell>
                      <TableCell align="right">SE in CIMS</TableCell>
                      <TableCell align="right">SE at NACTVET</TableCell>
                      <TableCell>Check</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {shown.map((l) => (
                      <TableRow key={`${l.studentId}-${l.moduleCode}`}>
                        <TableCell>
                          <Typography variant="body2">{l.name}</Typography>
                          <Typography variant="caption" color="text.secondary">{l.nactvetRegNo || l.registrationNo}{l.level ? ` · ${l.level}` : ''}</Typography>
                        </TableCell>
                        <TableCell>{l.moduleCode}</TableCell>
                        <TableCell align="right">{n(l.cimsCa)}</TableCell>
                        <TableCell align="right">{n(l.nactvetCa)}</TableCell>
                        <TableCell align="right">{n(l.cimsSe)}</TableCell>
                        <TableCell align="right">{n(l.nactvetSe)}{l.nactvetSe != null && l.nactvetSeStatus && l.nactvetSeStatus.toUpperCase() !== 'CONFIRMED' ? ' *' : ''}</TableCell>
                        <TableCell>
                          <Chip size="small" label={OUTCOME[l.outcome].label} color={OUTCOME[l.outcome].color} />
                          {l.note && <Typography variant="caption" display="block" color="text.secondary">{l.note}</Typography>}
                        </TableCell>
                      </TableRow>
                    ))}
                    {!shown.length && (
                      <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">Nothing to show here.</Typography></TableCell></TableRow>
                    )}
                  </TableBody>
                </Table>
              </TableContainer>
              {lines.length > shown.length && (
                <Typography variant="caption" color="text.secondary">The first {shown.length} of {lines.length} are shown; the workbook has them all.</Typography>
              )}
              <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>
                CA is out of the module's CA weight and SE out of its SE weight, as NACTVET keeps them. * NACTVET has not yet confirmed that SE.
              </Typography>
            </Grid>
          </Grid>
        </>
      )}
    </Container>
  );
}
