import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, IconButton, MenuItem, Stack, Table, TableBody,
  TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { api, privateImageUrl } from '../../api/client';
import type { Qualification } from '../../api/types';
import { ErrorAlert, humanise } from '../../components/common';

const staff = { realm: 'staff' as const };

type Module = { code: string; name: string; credits: string; grade: string; points: string };
const blank = (): Module => ({ code: '', name: '', credits: '', grade: '', points: '' });

/** NACTVET's grade points: A 4 to F 0 at NTA Levels 4–5; A 5, B+ 4 to F 0 from NTA Level 6 (as CIMS works them out). */
export function gradePoints(grade: string, level: number, family: string): number | null {
  if (family !== 'NTA') return null;
  const g = grade.trim().toUpperCase();
  const scale: Record<string, number> = level <= 5 ? { A: 4, B: 3, C: 2, D: 1, F: 0 } : { A: 5, 'B+': 4, B: 3, C: 2, D: 1, F: 0 };
  return g in scale ? scale[g] : null;
}

/** The GPA of the modules: weighted by credits when every module has them, else their average; one decimal. */
export function workOutGpa(modules: Module[], level: number, family: string): number | null {
  const rows = modules.filter((m) => m.name.trim() && m.grade.trim())
    .map((m) => ({ p: m.points.trim() ? Number(m.points) : gradePoints(m.grade, level, family), c: Number(m.credits) || 0 }))
    .filter((r) => r.p != null && !Number.isNaN(r.p));
  if (!rows.length) return null;
  const weighted = rows.every((r) => r.c > 0);
  const total = rows.reduce((s, r) => s + (r.p as number) * (weighted ? r.c : 1), 0);
  const weight = rows.reduce((s, r) => s + (weighted ? r.c : 1), 0);
  return Math.round((total / weight) * 10) / 10;
}

/** A suggestion of the NTA level an award stands for, from the level the applicant declared. */
function suggestLevel(otherLevel?: string): number {
  return otherLevel === 'DIPLOMA' ? 6 : otherLevel === 'ADVANCED_DIPLOMA' || otherLevel === 'DEGREE' ? 8 : otherLevel === 'MASTERS' ? 8 : 5;
}

/**
 * b335: the Admissions Office verifies another (non-NTA) award from its certificate and transcript: the award as it reads, the NTA (or NVA)
 * level it stands for, NACTVET's award code, and its modules with their grades, from which CIMS works out the GPA. The applicant's choices
 * are then checked against the award, and the applicant is told.
 */
export function OtherAwardVerifyDialog({ q, onClose, onDone }: { q: Qualification; onClose: () => void; onDone: () => void }) {
  const [awardName, setAwardName] = useState(q.awardName ?? '');
  const [family, setFamily] = useState<'NTA' | 'NVA'>(q.equivalentFamily ?? 'NTA');
  const [level, setLevel] = useState<number>(q.equivalentLevel ?? suggestLevel(q.otherLevel));
  const [code, setCode] = useState(q.awardCode ?? '');
  const [ownGpa, setOwnGpa] = useState('');
  const [modules, setModules] = useState<Module[]>(q.subjects.length
    ? q.subjects.map((s) => ({ code: s.code, name: s.name, credits: s.credits != null ? String(s.credits) : '', grade: s.grade, points: s.points != null ? String(s.points) : '' }))
    : [blank(), blank(), blank()]);
  const worked = workOutGpa(modules, level, family);
  const filled = modules.filter((m) => m.name.trim() && m.grade.trim());
  const m = useMutation({
    mutationFn: () => api(`/api/admission/qualifications/${q.id}/check`, { ...staff, method: 'POST', body: {
      verified: true, note: null, awardName: awardName.trim() || null, equivalentFamily: family, equivalentLevel: level,
      awardCode: code.trim() || null, gpa: ownGpa.trim() ? Number(ownGpa) : null,
      modules: filled.map((x) => ({ code: x.code.trim() || null, name: x.name.trim(), credits: x.credits ? Number(x.credits) : null,
        grade: x.grade.trim().toUpperCase(), points: x.points.trim() ? Number(x.points) : null })),
    } }),
    onSuccess: () => { onDone(); onClose(); },
  });
  const open = async (kind: 'certificate' | 'transcript') => {
    const w = window.open('', '_blank');
    const url = await privateImageUrl(`/api/admission/qualifications/${q.id}/files/${kind}`, 'staff');
    if (w) w.location.href = url; else window.location.href = url;
  };
  const set = (i: number, patch: Partial<Module>) => setModules(modules.map((x, j) => (j === i ? { ...x, ...patch } : x)));
  const levels = family === 'NTA' ? [4, 5, 6, 7, 8] : [1, 2, 3];

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Verify award · {q.awardName}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Read the certificate and transcript, then record the award as they show it. Once verified, it counts for eligibility as the level you
          choose; the applicant&apos;s programme choices are checked against it and the applicant is told by SMS how many they qualify for.
          Once the application is submitted, opening a scan starts the check: the applicant can no longer change the award (until you do not accept it).
        </Typography>
        <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap', mb: 2 }}>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasCertificate} onClick={() => open('certificate')}>Certificate</Button>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasTranscript} onClick={() => open('transcript')}>Transcript</Button>
          <Chip size="small" label={`Declared: ${humanise(q.otherLevel ?? 'OTHER')} · ${q.institution ?? ''}${q.country ? `, ${q.country}` : ''} · ${q.examYear ?? ''} · No. ${q.indexNumber}`} />
        </Stack>
        {(!q.hasCertificate || !q.hasTranscript) && <Alert severity="warning" sx={{ mb: 2 }}>The applicant has not uploaded both scans yet.</Alert>}
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 6 }}><TextField fullWidth size="small" label="Award, as on the certificate" value={awardName} onChange={(e) => setAwardName(e.target.value)} /></Grid>
          <Grid size={{ xs: 6, md: 2 }}>
            <TextField select fullWidth size="small" label="Stands for" value={family}
              onChange={(e) => { const f = e.target.value as 'NTA' | 'NVA'; setFamily(f); setLevel(f === 'NTA' ? 5 : 3); }}>
              <MenuItem value="NTA">NTA</MenuItem><MenuItem value="NVA">NVA</MenuItem>
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, md: 2 }}>
            <TextField select fullWidth size="small" label="Level" value={level} onChange={(e) => setLevel(Number(e.target.value))}>
              {levels.map((l) => <MenuItem key={l} value={l}>Level {l}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, md: 2 }}>
            <TextField fullWidth size="small" label="Award code" placeholder="e.g. TC0017" value={code} onChange={(e) => setCode(e.target.value.toUpperCase())}
              helperText="NACTVET's code" />
          </Grid>
        </Grid>
        <Divider textAlign="left" sx={{ my: 2 }}><Typography variant="caption" color="text.secondary">MODULES FROM THE TRANSCRIPT</Typography></Divider>
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell sx={{ width: 110 }}>Code</TableCell><TableCell>Module / subject</TableCell><TableCell sx={{ width: 80 }}>Credits</TableCell>
              <TableCell sx={{ width: 80 }}>Grade</TableCell><TableCell sx={{ width: 90 }}>Points</TableCell><TableCell sx={{ width: 40 }} />
            </TableRow></TableHead>
            <TableBody>
              {modules.map((x, i) => {
                const auto = gradePoints(x.grade, level, family);
                return (
                  <TableRow key={i}>
                    <TableCell><TextField size="small" variant="standard" value={x.code} onChange={(e) => set(i, { code: e.target.value })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" fullWidth value={x.name} onChange={(e) => set(i, { name: e.target.value })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" value={x.credits} onChange={(e) => set(i, { credits: e.target.value.replace(/\D/g, '') })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" value={x.grade} onChange={(e) => set(i, { grade: e.target.value.toUpperCase().slice(0, 3) })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" value={x.points} placeholder={auto != null ? String(auto) : ''}
                      onChange={(e) => set(i, { points: e.target.value.replace(/[^\d.]/g, '') })} /></TableCell>
                    <TableCell><IconButton size="small" aria-label="Remove module" onClick={() => setModules(modules.filter((_, j) => j !== i))}><DeleteIcon fontSize="small" /></IconButton></TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
        </Box>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }} justifyContent="space-between" sx={{ mt: 1.5 }}>
          <Button size="small" startIcon={<AddIcon />} onClick={() => setModules([...modules, blank()])}>Add module</Button>
          <Stack direction="row" spacing={2} alignItems="center">
            <Typography variant="body2">GPA worked out: <strong>{worked ?? '—'}</strong></Typography>
            <TextField size="small" label="GPA on the transcript" value={ownGpa} onChange={(e) => setOwnGpa(e.target.value.replace(/[^\d.]/g, ''))}
              helperText="Optional: used instead" sx={{ width: 170 }} />
          </Stack>
        </Stack>
        <Typography variant="caption" color="text.secondary">
          Points follow the grade ({family === 'NTA' ? (level <= 5 ? 'A 4, B 3, C 2, D 1, F 0' : 'A 5, B+ 4, B 3, C 2, D 1, F 0') : 'no points for NVA'}) unless you type them.
          The GPA is weighted by credits when every module has them.
        </Typography>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Back</Button>
        <Button variant="contained" color="success" disabled={m.isPending || !filled.length || !awardName.trim()} onClick={() => m.mutate()}>
          Verify award ({filled.length} module{filled.length === 1 ? '' : 's'})
        </Button>
      </DialogActions>
    </Dialog>
  );
}
