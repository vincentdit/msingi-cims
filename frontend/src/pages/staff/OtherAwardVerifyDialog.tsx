import AddIcon from '@mui/icons-material/Add';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import {
  Alert, Autocomplete, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, IconButton, MenuItem, Stack, Table, TableBody,
  TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { api, privateImageUrl } from '../../api/client';
import type { Qualification } from '../../api/types';
import { ErrorAlert, humanise } from '../../components/common';

const staff = { realm: 'staff' as const };

type Module = { code: string; name: string; credits: string; grade: string; points: string; codeTouched?: boolean };
const blank = (): Module => ({ code: '', name: '', credits: '', grade: '', points: '' });

/** b342: the grades of another award's modules and their points, one scale whatever the level (as the college gives them). */
export const GRADES = ['A', 'B+', 'B', 'C', 'D', 'E', 'F'] as const;
const POINTS: Record<string, number> = { A: 5, 'B+': 4, B: 3, C: 3, D: 2, E: 1, F: 0 };

export function gradePoints(grade: string): number | null {
  const g = grade.trim().toUpperCase();
  return g in POINTS ? POINTS[g] : null;
}

/** The GPA of the modules, weighted by credits (a module without credits counts as 1); one decimal. */
export function workOutGpa(modules: Module[]): number | null {
  const rows = modules.filter((m) => m.name.trim() && m.grade.trim())
    .map((m) => ({ p: gradePoints(m.grade), c: Number(m.credits) > 0 ? Number(m.credits) : 1 }))
    .filter((r) => r.p != null);
  if (!rows.length) return null;
  const total = rows.reduce((s, r) => s + (r.p as number) * r.c, 0);
  const weight = rows.reduce((s, r) => s + r.c, 0);
  return Math.round((total / weight) * 10) / 10;
}

/**
 * b342: a module code made from the module's name and its place on the transcript: the initials of its words (the first three letters of
 * a one-word name) and 101, 102 …: "Financial Accounting" second on the list is "FA 102".
 */
export function moduleCode(name: string, index: number): string {
  const words = name.toUpperCase().replace(/[^A-Z ]+/g, ' ').split(' ')
    .filter((w) => w && !['AND', 'OF', 'IN', 'THE', 'TO', 'FOR', 'A', 'AN'].includes(w));
  if (!words.length) return '';
  const letters = words.length === 1 ? words[0].slice(0, 3) : words.slice(0, 4).map((w) => w[0]).join('');
  return `${letters} ${101 + index}`;
}

type AwardCode = { code: string; name?: string; level?: number };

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
    ? q.subjects.map((s) => ({ code: s.code, name: s.name, credits: s.credits != null ? String(s.credits) : '', grade: s.grade, points: '', codeTouched: !!s.code }))
    : [blank(), blank(), blank()]);
  const worked = workOutGpa(modules);
  // b342: NACTVET's award codes with their programmes, for the level chosen
  const [codeInput, setCodeInput] = useState(q.awardCode ?? '');
  const codes = useQuery({ queryKey: ['staff', 'nactvet-award-codes', codeInput, family === 'NTA' ? level : null], staleTime: 300_000,
    queryFn: () => api<AwardCode[]>(`/api/admission/nactvet-award-codes?q=${encodeURIComponent(codeInput.split(' · ')[0])}${family === 'NTA' ? `&level=${level}` : ''}`, staff) });
  const picked = codes.data?.find((c) => c.code === code);
  const filled = modules.filter((m) => m.name.trim() && m.grade.trim());
  const m = useMutation({
    mutationFn: () => api(`/api/admission/qualifications/${q.id}/check`, { ...staff, method: 'POST', body: {
      verified: true, note: null, awardName: awardName.trim() || null, equivalentFamily: family, equivalentLevel: level,
      awardCode: code.trim() || null, gpa: ownGpa.trim() ? Number(ownGpa) : null,
      modules: filled.map((x) => ({ code: x.code.trim() || null, name: x.name.trim(), credits: x.credits ? Number(x.credits) : 1,
        grade: x.grade.trim().toUpperCase(), points: null })),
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
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField select fullWidth size="small" label="Stands for" value={family}
              onChange={(e) => { const f = e.target.value as 'NTA' | 'NVA'; setFamily(f); setLevel(f === 'NTA' ? 5 : 3); }}>
              <MenuItem value="NTA">NTA</MenuItem><MenuItem value="NVA">NVA</MenuItem>
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField select fullWidth size="small" label="Level" value={level} onChange={(e) => setLevel(Number(e.target.value))}>
              {levels.map((l) => <MenuItem key={l} value={l}>Level {l}</MenuItem>)}
            </TextField>
          </Grid>
          {/* b342: NACTVET's award code on its own row, with the programme it stands for */}
          <Grid size={12}>
            <Autocomplete<AwardCode | string, false, false, true> freeSolo size="small" options={codes.data ?? []} filterOptions={(x) => x}
              value={code ? (picked ?? code) : null} inputValue={codeInput} loading={codes.isFetching}
              getOptionLabel={(o) => (typeof o === 'string' ? o : `${o.code}${o.name ? ` · ${o.name}` : ''}`)}
              isOptionEqualToValue={(o, v) => (typeof o === 'string' ? o : o.code) === (typeof v === 'string' ? v : v.code)}
              onInputChange={(_, v, reason) => {
                setCodeInput(v);
                // a typed code counts only when it looks like NACTVET's (two letters, then digits); a search word does not
                if (reason === 'input') { const c = v.split(' · ')[0].trim().toUpperCase(); setCode(/^[A-Z]{2}\d{3,5}$/.test(c) ? c : ''); }
                if (reason === 'clear') setCode('');
              }}
              onChange={(_, v) => { const c = v == null ? '' : typeof v === 'string' ? (/^[A-Z]{2}\d{3,5}$/i.test(v.trim()) ? v.trim().toUpperCase() : '') : v.code; setCode(c);
                setCodeInput(v == null ? '' : typeof v === 'string' ? c : `${v.code}${v.name ? ` · ${v.name}` : ''}`); }}
              renderOption={(props, o) => {
                const { key, ...rest } = props as typeof props & { key: string };
                return typeof o === 'string' ? <li key={key} {...rest}>{o}</li> : (
                  <Box component="li" key={key} {...rest} sx={{ gap: 1.5 }}>
                    <Chip size="small" variant="outlined" color="primary" label={o.code} sx={{ fontFamily: 'monospace', fontWeight: 700, minWidth: 74 }} />
                    <Typography variant="body2">{o.name ?? ''}</Typography>
                  </Box>
                );
              }}
              renderInput={(p) => <TextField {...p} label="NACTVET award code" placeholder="Type a code or a programme, e.g. TC0017 or Agriculture"
                helperText={code ? (picked?.name ? `${code} stands for ${picked.name}` : `${code}: not in NACTVET's catalogue as CIMS has it`) : 'Optional: the award NACTVET code this award matches'} />}
            />
          </Grid>
        </Grid>
        <Divider textAlign="left" sx={{ my: 2 }}><Typography variant="caption" color="text.secondary">MODULES FROM THE TRANSCRIPT</Typography></Divider>
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell sx={{ width: 120 }}>Code</TableCell><TableCell>Module / subject</TableCell><TableCell sx={{ width: 80 }}>Credits</TableCell>
              <TableCell sx={{ width: 90 }}>Grade</TableCell><TableCell sx={{ width: 70 }}>Points</TableCell><TableCell sx={{ width: 40 }} />
            </TableRow></TableHead>
            <TableBody>
              {modules.map((x, i) => {
                const pts = gradePoints(x.grade);
                return (
                  <TableRow key={i}>
                    <TableCell><TextField size="small" variant="standard" value={x.code} placeholder="Auto"
                      onChange={(e) => set(i, { code: e.target.value.toUpperCase(), codeTouched: !!e.target.value })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" fullWidth value={x.name}
                      onChange={(e) => set(i, { name: e.target.value, ...(x.codeTouched ? {} : { code: moduleCode(e.target.value, i) }) })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" value={x.credits} placeholder="1"
                      onChange={(e) => set(i, { credits: e.target.value.replace(/\D/g, '').slice(0, 2) })} /></TableCell>
                    <TableCell>
                      <TextField select size="small" variant="standard" fullWidth value={GRADES.includes(x.grade as typeof GRADES[number]) ? x.grade : ''}
                        onChange={(e) => set(i, { grade: e.target.value })} slotProps={{ select: { displayEmpty: true } }}>
                        <MenuItem value="" disabled><em>—</em></MenuItem>
                        {GRADES.map((g) => <MenuItem key={g} value={g}>{g}</MenuItem>)}
                      </TextField>
                    </TableCell>
                    <TableCell><Typography variant="body2" sx={{ fontWeight: 600, color: pts == null ? 'text.disabled' : 'text.primary' }}>{pts ?? '—'}</Typography></TableCell>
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
          Points follow the grade: A 5, B+ 4, B 3, C 3, D 2, E 1, F 0. A module without credits counts as 1 credit; the GPA is weighted by credits.
          Module codes are made from the names (change one by typing it).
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
