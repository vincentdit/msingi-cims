import AddIcon from '@mui/icons-material/Add';
import { useFilePreview } from '../../components/FilePreview';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import {
  Alert, Autocomplete, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, FormControlLabel, IconButton, MenuItem, Stack, Table, TableBody,
  TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api } from '../../api/client';
import type { Qualification } from '../../api/types';
import { ErrorAlert, humanise } from '../../components/common';

const staff = { realm: 'staff' as const };

type Module = { code: string; name: string; credits: string; grade: string; points: string; codeTouched?: boolean };
const blank = (): Module => ({ code: '', name: '', credits: '', grade: '', points: '' });

/**
 * b343: the grading scale of another award: 5 points (A 5, B+ 4, B 3, C 2, D 1, F 0) or 4 points (A 4, B 3, C 2, D 1, F 0), as on the award's
 * transcript.
 */
export const SCALES: Record<4 | 5, Record<string, number>> = {
  5: { A: 5, 'B+': 4, B: 3, C: 2, D: 1, F: 0 },
  4: { A: 4, B: 3, C: 2, D: 1, F: 0 },
};

export function gradePoints(grade: string, scale: 4 | 5): number | null {
  const g = grade.trim().toUpperCase();
  return g in SCALES[scale] ? SCALES[scale][g] : null;
}

/** The GPA of the modules, weighted by credits (a module without credits counts as 1); one decimal. */
export function workOutGpa(modules: Module[], scale: 4 | 5): number | null {
  const rows = modules.filter((m) => m.name.trim() && m.grade.trim())
    .map((m) => ({ p: gradePoints(m.grade, scale), c: Number(m.credits) > 0 ? Number(m.credits) : 1 }))
    .filter((r) => r.p != null);
  if (!rows.length) return null;
  const total = rows.reduce((s, r) => s + (r.p as number) * r.c, 0);
  const weight = rows.reduce((s, r) => s + r.c, 0);
  return Math.round((total / weight) * 10) / 10;
}

/**
 * b342: a module code made from the module's name and its place on the transcript: the initials of its words (the first three letters of
 * a one-word name) and 101, 102 …, with no space (b343): "Financial Accounting" second on the list is "FA102".
 */
export function moduleCode(name: string, index: number): string {
  const words = name.toUpperCase().replace(/[^A-Z ]+/g, ' ').split(' ')
    .filter((w) => w && !['AND', 'OF', 'IN', 'THE', 'TO', 'FOR', 'A', 'AN'].includes(w));
  if (!words.length) return '';
  const letters = words.length === 1 ? words[0].slice(0, 3) : words.slice(0, 4).map((w) => w[0]).join('');
  return `${letters}${101 + index}`;
}

/** b344: a NACTVET award (category) code with its category name and the catalogue's programmes in it. */
export type AwardCode = { code: string; name?: string; level?: number; category?: string; programmes?: string[] };
/** The code in what is typed or shown ("INFORMATION TECHNOLOGY (IT) · BT0011", "bt0011"), or ''. */
const codeIn = (v: string) => (v.toUpperCase().match(/\b[A-Z]{2}\d{3,5}\b/) ?? [''])[0];
const codeLabel = (o: AwardCode) => (o.category ? `${o.category} · ${o.code}` : o.name ? `${o.code} · ${o.name}` : o.code);

/** b353: the levels of another award as the applicant chose them. */
export const OTHER_LEVEL_LABEL: Record<string, string> = { CERTIFICATE: 'Certificate, one year', CERTIFICATE_2_YEARS: 'Certificate, two years', DIPLOMA: 'Diploma',
  ADVANCED_DIPLOMA: 'Advanced diploma', DEGREE: 'Degree', MASTERS: "Master's", OTHER: 'Other' };

/** b345: what CIMS reads in the scans: suggestions for the officers, never decisions. */
export type Reading = {
  available: boolean; note?: string; name: 'MATCH' | 'PARTIAL' | 'NOT_FOUND'; namesFound: string[]; namesMissing: string[];
  award?: string; country?: string; institution?: string; numberFound: boolean;
  modules: { code?: string; name: string; credits?: number; grade?: string | null; gradePoint?: number | null }[];
  /** b363: a teacher certificate's division read on it (DISTINCTION, CREDIT, PASS) */
  division?: string | null;
};

export function useReading(id: number) {
  return useQuery({ queryKey: ['staff', 'award-reading', id], staleTime: 600_000, retry: false,
    queryFn: () => api<Reading>(`/api/admission/qualifications/${id}/reading`, staff) });
}

const same = (a?: string | null, b?: string | null) => (a ?? '').trim().toLowerCase().replace(/\s+/g, ' ') === (b ?? '').trim().toLowerCase().replace(/\s+/g, ' ');

/** What the scans say about the applicant's name, as a coloured line. */
export function NameReading({ r, loading }: { r?: Reading; loading: boolean }) {
  if (loading) return <Typography variant="caption" color="text.secondary">Reading the scans…</Typography>;
  if (!r) return null;
  if (!r.available) return <Typography variant="caption" color="text.secondary">{r.note}</Typography>;
  const text = r.name === 'MATCH' ? `The scans show the applicant's name (${r.namesFound.join(' ')}).`
    : r.name === 'PARTIAL' ? `The scans show only part of the name: ${r.namesFound.join(' ')}; not found: ${r.namesMissing.join(' ')}. Look closely.`
      : `The applicant's name was not found on the scans (${r.namesMissing.join(' ')}). Check whose certificate it is.`;
  return <Typography variant="caption" sx={{ color: r.name === 'MATCH' ? 'success.main' : r.name === 'PARTIAL' ? 'warning.main' : 'error.main', fontWeight: 600 }}>{text}</Typography>;
}

/** A suggestion from the scans beside a field: what was read, and (when it differs) a button to use it. */
export function Suggest({ read, current, onUse }: { read?: string | null; current?: string | null; onUse?: (v: string) => void }) {
  if (!read) return null;
  if (same(read, current)) return <Typography variant="caption" color="success.main" sx={{ fontWeight: 600 }}>✓ The scans agree: {read}</Typography>;
  return (
    <Typography variant="caption" color="warning.main" sx={{ fontWeight: 600 }}>
      The scans read: {read}{onUse && <Button size="small" sx={{ ml: 1, py: 0, minWidth: 0 }} onClick={() => onUse(read)}>Use</Button>}
    </Typography>
  );
}

type AwardInstitution = { name: string; country: string; city?: string; region?: string; nactvetRegistration?: string };

/** b346: the awarding institution, searched in the list by name (any case); one not listed is typed in full. */
function InstitutionPicker({ value, onType, onPick }: { value: string; onType: (v: string) => void; onPick: (name: string, country: string) => void }) {
  const [query, setQuery] = useState('');
  useEffect(() => { const h = setTimeout(() => setQuery(value.trim()), 300); return () => clearTimeout(h); }, [value]);
  const search = useQuery({ queryKey: ['award-institutions', query], enabled: query.length >= 2, staleTime: 3600_000,
    queryFn: () => api<AwardInstitution[]>(`/api/public/award-institutions?q=${encodeURIComponent(query)}`) });
  return (
    <Autocomplete<AwardInstitution | string, false, false, true> freeSolo size="small" options={search.data ?? []} inputValue={value}
      filterOptions={(x) => x} loading={search.isFetching} getOptionLabel={(o) => (typeof o === 'string' ? o : o.name)}
      onInputChange={(_, v, reason) => { if (reason === 'input' || reason === 'clear') onType(v); }}
      onChange={(_, v) => { if (v && typeof v !== 'string') onPick(v.name, v.country); }}
      renderOption={(props, o) => {
        const { key, ...rest } = props as typeof props & { key: string };
        return typeof o === 'string' ? <li key={key} {...rest}>{o}</li> : (
          <Box component="li" key={key} {...rest} sx={{ flexDirection: 'column', alignItems: 'flex-start !important' }}>
            <Typography variant="body2">{o.name}</Typography>
            <Typography variant="caption" color="text.secondary">{[o.city, o.region, o.country, o.nactvetRegistration].filter(Boolean).join(' · ')}</Typography>
          </Box>
        );
      }}
      noOptionsText={query.length < 2 ? 'Type two letters or more' : 'Not in the list: type the name in full, as on the certificate'}
      renderInput={(p) => <TextField {...p} label="Awarding institution" placeholder="Type to search the list" />} />
  );
}

/** b346: the awarding country: type and choose; names starting with what is typed come first. */
function CountryPicker({ value, options, onChange }: { value: string; options: string[]; onChange: (v: string) => void }) {
  const [input, setInput] = useState(value);
  useEffect(() => { setInput(value); }, [value]);
  const t = input.trim().toLowerCase();
  const list = !t || t === value.toLowerCase() ? options
    : [...options.filter((c) => c.toLowerCase().startsWith(t)), ...options.filter((c) => !c.toLowerCase().startsWith(t) && c.toLowerCase().includes(t))];
  return (
    <Autocomplete size="small" options={list} value={value || null} inputValue={input} filterOptions={(x) => x} autoHighlight
      onInputChange={(_, v, reason) => { if (reason === 'input' || reason === 'clear') setInput(v); }}
      onChange={(_, v) => { onChange(v ?? ''); setInput(v ?? ''); }}
      onBlur={() => { const typed = options.find((c) => c.toLowerCase() === input.trim().toLowerCase()); if (typed) onChange(typed); else setInput(value); }}
      renderInput={(p) => <TextField {...p} label="Awarding country" placeholder="Type to search" />} />
  );
}

/** b356: a NACTVET award code with its name (category) and the programmes it stands for, as NACTVET's catalogue has it. */
export function useAwardCodeName(code?: string | null) {
  return useQuery({ queryKey: ['staff', 'nactvet-award-code', code], enabled: !!code, staleTime: 3_600_000,
    queryFn: async () => (await api<AwardCode[]>(`/api/admission/nactvet-award-codes?q=${encodeURIComponent(code!)}`, staff))
      .find((c) => c.code.toUpperCase() === code!.toUpperCase()) ?? null }).data;
}

/** A suggestion of the NTA level an award stands for, from the level the applicant declared. */
/**
 * b355: the level an award's name stands for, as NACTVET names its awards (Basic Technician Certificate NTA 4, Technician Certificate
 * NTA 5, Ordinary Diploma NTA 6, Higher Diploma NTA 7, Bachelor's degree NTA 8, NVA Level I to III); null when the name does not say.
 */
export function levelOfAward(name: string): { family: 'NTA' | 'NVA'; level: number } | null {
  const n = name.toLowerCase();
  const nva = n.match(/\b(?:nva|national vocational award)\s*(?:level\s*)?(\d|iii|ii|i)\b/);
  if (nva) return { family: 'NVA', level: { i: 1, ii: 2, iii: 3 }[nva[1] as 'i' | 'ii' | 'iii'] ?? Number(nva[1]) };
  if (/basic technician certificate/.test(n)) return { family: 'NTA', level: 4 };
  if (/technician certificate/.test(n)) return { family: 'NTA', level: 5 };
  if (/ordinary diploma/.test(n)) return { family: 'NTA', level: 6 };
  if (/higher diploma|advanced diploma/.test(n)) return { family: 'NTA', level: 7 };
  if (/bachelor|degree/.test(n)) return { family: 'NTA', level: 8 };
  return null;
}

/** b355: the field of an award ("Technician Certificate in Records Management" → "Records Management"), to look its code up by. */
export function fieldOfAward(name: string): string {
  const m = name.match(/\b(?:in|of)\s+(.+)$/i);
  return (m ? m[1] : '').replace(/[()]/g, ' ').replace(/\s+/g, ' ').trim();
}

function suggestLevel(otherLevel?: string): number {
  // b353: a one-year certificate stands for NTA Level 4, a two-year one for NTA Level 5
  return otherLevel === 'CERTIFICATE' ? 4 : otherLevel === 'DIPLOMA' ? 6 : otherLevel === 'ADVANCED_DIPLOMA' || otherLevel === 'DEGREE' ? 8 : otherLevel === 'MASTERS' ? 8 : 5;
}

/**
 * b335: the Admissions Office verifies another (non-NTA) award from its certificate and transcript: the award as it reads, the NTA (or NVA)
 * level it stands for, NACTVET's award code, and its modules with their grades, from which CIMS works out the GPA. The applicant's choices
 * are then checked against the award, and the applicant is told.
 */
export function OtherAwardVerifyDialog({ q, onClose, onDone, applicant }: { q: Qualification; onClose: () => void; onDone: () => void; applicant?: string }) {
  const [awardName, setAwardName] = useState(q.awardName ?? '');
  // b345: the name on the certificate first; then the award and the country, corrected from the scans where they differ
  const reading = useReading(q.id);
  const r = reading.data;
  const [nameOk, setNameOk] = useState(false);
  const [awardOk, setAwardOk] = useState(false);
  const [country, setCountry] = useState(q.country ?? '');
  const [institution, setInstitution] = useState(q.institution ?? '');
  const [countryOk, setCountryOk] = useState(false);
  const countries = useQuery({ queryKey: ['countries'], staleTime: Infinity, queryFn: () => api<string[]>('/api/public/countries') });
  const reject = useMutation({
    mutationFn: () => api(`/api/admission/qualifications/${q.id}/check`, { ...staff, method: 'POST',
      body: { verified: false, note: `The name on the certificate is not the applicant's (${applicant ?? q.candidateName ?? ''}).` } }),
    onSuccess: () => { onDone(); onClose(); },
  });
  // b355: the level follows the award as on the certificate (until the officer chooses one)
  const fromName = levelOfAward(q.awardName ?? '');
  const [family, setFamily] = useState<'NTA' | 'NVA'>(q.equivalentFamily ?? fromName?.family ?? 'NTA');
  const [level, setLevel] = useState<number>(q.equivalentLevel ?? fromName?.level ?? suggestLevel(q.otherLevel));
  const [levelChosen, setLevelChosen] = useState(q.equivalentLevel != null);
  const applyAward = (name: string) => {
    setAwardName(name);
    setAwardOk(false);
    const l = levelOfAward(name);
    if (l && !levelChosen && (l.family !== family || l.level !== level)) {
      setFamily(l.family);
      setLevel(l.level);
      setCode('');
      setCodeInput('');
    }
  };
  // b355: the award as the certificate shows it takes the place of the one the applicant typed, once the scans are read
  const [awardFromScan, setAwardFromScan] = useState(false);
  useEffect(() => {
    if (r?.award && !awardFromScan && q.checkStatus !== 'RECORDED' && r.award.trim().toLowerCase() !== awardName.trim().toLowerCase()) {
      applyAward(r.award);
      setAwardFromScan(true);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [r?.award]);
  const [code, setCode] = useState(q.awardCode ?? '');
  const [ownGpa, setOwnGpa] = useState('');
  const [modules, setModules] = useState<Module[]>(q.subjects.length
    ? q.subjects.map((s) => ({ code: s.code, name: s.name, credits: s.credits != null ? String(s.credits) : '', grade: s.grade, points: '', codeTouched: !!s.code }))
    : [blank(), blank(), blank()]);
  // b354: the modules CIMS reads on the transcript fill the table by themselves when it is empty, to be checked row by row
  const [fromScan, setFromScan] = useState(false);
  const readModules = () => {
    if (!r?.modules.length) return;
    // a B+ (or a grade point of 5) on the transcript means the award is graded on 5 points
    const five = r.modules.some((x) => (x.grade ?? '').toUpperCase() === 'B+' || x.gradePoint === 5);
    if (five) setScaleChosen(5);
    // b365: a grade the scan did not show, named from its grade points (credits × grade point) on the award's scale
    const named = (gp?: number | null) => (gp == null ? '' : (five || scale === 5 ? ['F', 'D', 'C', 'B', 'B+', 'A'] : ['F', 'D', 'C', 'B', 'A'])[gp] ?? '');
    setModules(r.modules.map((x, i) => ({ code: x.code ?? moduleCode(x.name, i), name: x.name,
      credits: x.credits ? String(x.credits) : '', grade: (x.grade ?? named(x.gradePoint)).replace(/-$/, ''), points: '', codeTouched: !!x.code })));
    setFromScan(true);
  };
  // b343: the award's grading scale: 4 points up to NTA Level 5, 5 points from Level 6, unless the officer chooses
  const [scaleChosen, setScaleChosen] = useState<4 | 5 | null>(q.gradingScale ?? null);
  useEffect(() => {
    if (!fromScan && r?.modules.length && modules.every((m) => !m.name.trim())) readModules();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [r]);
  const scale: 4 | 5 = scaleChosen ?? (family === 'NTA' && level <= 5 ? 4 : 5);
  const grades = Object.keys(SCALES[scale]);
  const worked = workOutGpa(modules, scale);
  // b342: NACTVET's award codes with their programmes, for the level chosen
  const [codeInput, setCodeInput] = useState(q.awardCode ?? '');
  // b344: searched by code, category or programme; b346: only the codes of the NTA level chosen (none for an NVA level)
  // b355: with nothing typed, the codes of the award's field come first (e.g. Records Management), then the level's others
  const field = fieldOfAward(awardName);
  const search = codeIn(codeInput) || codeInput.trim();
  const codes = useQuery({ queryKey: ['staff', 'nactvet-award-codes', search, family, level, search ? '' : field], staleTime: 300_000,
    queryFn: async () => {
      if (family !== 'NTA') return [] as AwardCode[];
      const get = (q: string) => api<AwardCode[]>(`/api/admission/nactvet-award-codes?q=${encodeURIComponent(q)}&level=${level}`, staff);
      if (search || !field) return get(search);
      const [mine, all] = await Promise.all([get(field), get('')]);
      return [...mine, ...all.filter((a) => !mine.some((b) => b.code === a.code))];
    } });
  const fieldCodes = !search && field ? (codes.data ?? []).filter((c) => [c.category, c.name, ...(c.programmes ?? [])].some((x) => x?.toLowerCase().includes(field.toLowerCase()))).length : 0;
  const clearCode = () => { setCode(''); setCodeInput(''); };
  const picked = codes.data?.find((c) => c.code === code);
  const filled = modules.filter((m) => m.name.trim() && m.grade.trim());
  const m = useMutation({
    mutationFn: () => api(`/api/admission/qualifications/${q.id}/check`, { ...staff, method: 'POST', body: {
      verified: true, note: null, awardName: awardName.trim() || null, equivalentFamily: family, equivalentLevel: level,
      country: country || null, institution: institution.trim() || null, nameConfirmed: nameOk, awardConfirmed: awardOk, countryConfirmed: countryOk,
      awardCode: code.trim() || null, gpa: ownGpa.trim() ? Number(ownGpa) : null, gradingScale: scale,
      modules: filled.map((x) => ({ code: x.code.trim() || null, name: x.name.trim(), credits: x.credits ? Number(x.credits) : 1,
        grade: x.grade.trim().toUpperCase(), points: null })),
    } }),
    onSuccess: () => { onDone(); onClose(); },
  });
  // b357: the scan is shown beside the record, with Download for whoever needs the file
  const [preview, showFile] = useFilePreview();
  const open = (kind: 'certificate' | 'transcript') => showFile(`${kind === 'certificate' ? 'Certificate' : 'Transcript'} · ${q.awardName ?? ''}`,
    `/api/admission/qualifications/${q.id}/files/${kind}`, 'staff');
  const set = (i: number, patch: Partial<Module>) => setModules(modules.map((x, j) => (j === i ? { ...x, ...patch } : x)));
  const levels = family === 'NTA' ? [4, 5, 6, 7, 8] : [1, 2, 3];

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      {preview}
      <DialogTitle>Record award · {q.awardName}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Read the certificate and transcript, then record the award as they show it. Another officer then signs it off: only then it counts for
          eligibility as the level you choose, the applicant&apos;s programme choices are checked against it and the applicant is told by SMS.
          Once the application is submitted, opening a scan starts the check: the applicant can no longer change the award (until you do not accept it).
        </Typography>
        <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap', mb: 2 }}>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasCertificate} onClick={() => open('certificate')}>Certificate</Button>
          <Button size="small" variant="outlined" startIcon={<OpenInNewIcon />} disabled={!q.hasTranscript} onClick={() => open('transcript')}>Transcript</Button>
          <Chip size="small" label={`Declared: ${OTHER_LEVEL_LABEL[q.otherLevel ?? 'OTHER'] ?? humanise(q.otherLevel ?? 'OTHER')} · ${q.institution ?? ''}${q.country ? `, ${q.country}` : ''} · ${q.examYear ?? ''} · No. ${q.indexNumber}`} />
        </Stack>
        {(!q.hasCertificate || !q.hasTranscript) && <Alert severity="warning" sx={{ mb: 2 }}>The applicant has not uploaded both scans yet.</Alert>}
        <Box sx={{ p: 1.5, mb: 2, borderRadius: 2, border: 1, borderColor: nameOk ? 'success.main' : 'divider', bgcolor: 'action.hover' }}>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }} justifyContent="space-between">
            <FormControlLabel control={<Checkbox checked={nameOk} onChange={(e) => setNameOk(e.target.checked)} />}
              label={<span>The name on the certificate is the applicant&apos;s: <strong>{applicant ?? q.candidateName ?? '—'}</strong></span>} />
            {!nameOk && <Button size="small" color="error" disabled={reject.isPending} onClick={() => reject.mutate()}>It is not: do not accept</Button>}
          </Stack>
          <Box sx={{ pl: 4 }}><NameReading r={r} loading={reading.isLoading} />
            {r?.available && <Typography variant="caption" color={r.numberFound ? 'success.main' : 'text.secondary'} sx={{ display: 'block' }}>
              {r.numberFound ? `✓ Certificate number ${q.indexNumber} is on the scans.` : `Certificate number ${q.indexNumber} was not read on the scans: small handwriting is not always read, so look for it by eye.`}</Typography>}
          </Box>
        </Box>
        <Box sx={{ opacity: nameOk ? 1 : 0.45, pointerEvents: nameOk ? 'auto' : 'none', transition: 'opacity .2s' }} aria-disabled={!nameOk}>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 6 }}>
            <TextField fullWidth size="small" label="Award, as on the certificate" value={awardName} onChange={(e) => applyAward(e.target.value)}
              helperText={awardFromScan && q.awardName && q.awardName.trim().toLowerCase() !== awardName.trim().toLowerCase()
                ? `From the certificate scan (the applicant typed “${q.awardName}”): complete it if the scan cut it short` : undefined} />
            <Suggest read={r?.award} current={awardName} onUse={applyAward} />
            <FormControlLabel sx={{ display: 'flex', mt: -0.5 }} control={<Checkbox size="small" checked={awardOk} onChange={(e) => setAwardOk(e.target.checked)} />}
              label={<Typography variant="body2">The award matches the certificate</Typography>} />
          </Grid>
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField select fullWidth size="small" label="Stands for" value={family}
              onChange={(e) => { const f = e.target.value as 'NTA' | 'NVA'; setFamily(f); setLevel(f === 'NTA' ? 5 : 3); setLevelChosen(true); clearCode(); }}>
              <MenuItem value="NTA">NTA</MenuItem><MenuItem value="NVA">NVA</MenuItem>
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, md: 3 }}>
            <TextField select fullWidth size="small" label="Level" value={level} onChange={(e) => { const l = Number(e.target.value); if (l !== level) clearCode(); setLevel(l); setLevelChosen(true); }}>
              {levels.map((l) => <MenuItem key={l} value={l}>Level {l}</MenuItem>)}
            </TextField>
          </Grid>
          {/* b342: NACTVET's award code on its own row, with the programme it stands for; b343: the grading scale beside it */}
          <Grid size={{ xs: 12, md: 8 }}>
            <Autocomplete<AwardCode | string, false, false, true> freeSolo size="small" options={codes.data ?? []} filterOptions={(x) => x}
              value={code ? (picked ?? code) : null} inputValue={codeInput} loading={codes.isFetching}
              getOptionLabel={(o) => (typeof o === 'string' ? o : codeLabel(o))}
              isOptionEqualToValue={(o, v) => (typeof o === 'string' ? o : o.code) === (typeof v === 'string' ? v : v.code)}
              onInputChange={(_, v, reason) => {
                setCodeInput(v);
                // a typed code counts only when it looks like NACTVET's (two letters, then digits); a search word does not
                if (reason === 'input') setCode(codeIn(v));
                if (reason === 'clear') setCode('');
              }}
              onChange={(_, v) => {
                const c = v == null ? '' : typeof v === 'string' ? codeIn(v) : v.code;
                setCode(c);
                setCodeInput(v == null ? '' : typeof v === 'string' ? c : codeLabel(v));
                // the code tells the level: BT NTA 4, TC NTA 5, OD NTA 6
                if (v && typeof v !== 'string' && v.level) { setFamily('NTA'); setLevel(v.level); }
              }}
              renderOption={(props, o) => {
                const { key, ...rest } = props as typeof props & { key: string };
                return typeof o === 'string' ? <li key={key} {...rest}>{o}</li> : (
                  <Box component="li" key={key} {...rest} sx={{ gap: 1.5, alignItems: 'flex-start !important' }}>
                    <Chip size="small" variant="outlined" color="primary" label={o.code} sx={{ fontFamily: 'monospace', fontWeight: 700, minWidth: 74, mt: '2px' }} />
                    <Box sx={{ minWidth: 0 }}>
                      <Typography variant="body2" sx={{ fontWeight: 600 }}>{o.category ?? o.name ?? ''}{o.level ? <Typography component="span" variant="caption" color="text.secondary"> · NTA Level {o.level}</Typography> : null}</Typography>
                      {!!o.programmes?.length && <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{o.programmes.join(' · ')}</Typography>}
                    </Box>
                  </Box>
                );
              }}
              renderInput={(p) => <TextField {...p} label="NACTVET award code" placeholder="Type a code, category or programme, e.g. BT0011, Information Technology"
                helperText={code ? (picked ? `${code}: ${[picked.category, picked.level ? `NTA Level ${picked.level}` : null, picked.programmes?.[0] ?? picked.name].filter(Boolean).join(' · ')}`
                  : `${code}: not in NACTVET's catalogue as CIMS has it`) : (family === 'NTA' ? (fieldCodes ? `${fieldCodes} code(s) at NTA Level ${level} for ${field} come first; programmes whose entry names the code take it` : `Optional: NACTVET's award codes at NTA Level ${level}; programmes whose entry names the code take it`) : 'NACTVET award codes are for NTA levels')} />}
            />
          </Grid>
          <Grid size={{ xs: 12, md: 4 }}>
            <TextField select fullWidth size="small" label="Grading system" value={scale} onChange={(e) => setScaleChosen(Number(e.target.value) as 4 | 5)}
              helperText={scale === 5 ? 'A 5, B+ 4, B 3, C 2, D 1, F 0' : 'A 4, B 3, C 2, D 1, F 0'}>
              <MenuItem value={5}>5-point (A, B+, B, C, D, F)</MenuItem>
              <MenuItem value={4}>4-point (A, B, C, D, F)</MenuItem>
            </TextField>
          </Grid>
          {/* b346: the institution and the country as on the certificate, searched in the list as the applicant does; picking an institution sets its country */}
          <Grid size={{ xs: 12, md: 7 }}>
            <InstitutionPicker value={institution} onType={(v) => { setInstitution(v); setCountryOk(false); }}
              onPick={(name, c) => { setInstitution(name); if (c) setCountry(c); setCountryOk(false); }} />
            <Suggest read={r?.institution} current={institution} onUse={(v) => { setInstitution(v); setCountryOk(false); }} />
          </Grid>
          <Grid size={{ xs: 12, md: 5 }}>
            <CountryPicker value={country} options={countries.data ?? []} onChange={(v) => { setCountry(v); setCountryOk(false); }} />
            <Suggest read={r?.country} current={country} onUse={(v) => { setCountry(v); setCountryOk(false); }} />
          </Grid>
          <Grid size={12} sx={{ mt: -1.5 }}>
            <FormControlLabel control={<Checkbox size="small" checked={countryOk} disabled={!country || !institution.trim()} onChange={(e) => setCountryOk(e.target.checked)} />}
              label={<Typography variant="body2">The institution and the country match the certificate</Typography>} />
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
                const pts = gradePoints(x.grade, scale);
                return (
                  <TableRow key={i}>
                    <TableCell><TextField size="small" variant="standard" value={x.code} placeholder="Auto"
                      onChange={(e) => set(i, { code: e.target.value.toUpperCase(), codeTouched: !!e.target.value })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" fullWidth value={x.name}
                      onChange={(e) => set(i, { name: e.target.value, ...(x.codeTouched ? {} : { code: moduleCode(e.target.value, i) }) })} /></TableCell>
                    <TableCell><TextField size="small" variant="standard" value={x.credits} placeholder="1"
                      onChange={(e) => set(i, { credits: e.target.value.replace(/\D/g, '').slice(0, 2) })} /></TableCell>
                    <TableCell>
                      <TextField select size="small" variant="standard" fullWidth value={grades.includes(x.grade) ? x.grade : ''}
                        // b365: a row read from the scan without its grade is marked, for the officer to fill in from the transcript
                        error={fromScan && !!x.name.trim() && !grades.includes(x.grade)}
                        onChange={(e) => set(i, { grade: e.target.value })} slotProps={{ select: { displayEmpty: true } }}>
                        <MenuItem value="" disabled><em>{fromScan && x.name.trim() ? 'Grade?' : '—'}</em></MenuItem>
                        {grades.map((g) => <MenuItem key={g} value={g}>{g}</MenuItem>)}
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
      {fromScan && r && (
        <Alert severity="info" sx={{ mt: 1.5, py: 0 }}>Filled in from the transcript: {r.modules.length} module{r.modules.length === 1 ? '' : 's'}. Check each row against the scan and correct what CIMS misread{r.modules.some((x) => !x.grade) ? '; on a faint scan some grades and rows could not be read: add them from the scan' : ''}.</Alert>
      )}
      {r?.available && !r.modules.length && modules.every((m) => !m.name.trim()) && (
        <Alert severity="warning" sx={{ mt: 1.5, py: 0 }}>CIMS could not read the modules on the transcript. Type them from the scan.</Alert>
      )}
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }} justifyContent="space-between" sx={{ mt: 1.5 }}>
          <Stack direction="row" spacing={1}>
            <Button size="small" startIcon={<AddIcon />} onClick={() => setModules([...modules, blank()])}>Add module</Button>
            {!!r?.modules.length && (
              <Button size="small" variant="outlined" onClick={readModules}>
                {fromScan ? 'Read the transcript again' : `Use the ${r.modules.length} module${r.modules.length === 1 ? '' : 's'} read from the transcript`}
              </Button>
            )}
          </Stack>
          <Stack direction="row" spacing={2} alignItems="center">
            <Typography variant="body2">GPA worked out: <strong>{worked ?? '—'}</strong></Typography>
            <TextField size="small" label="GPA on the transcript" value={ownGpa} onChange={(e) => setOwnGpa(e.target.value.replace(/[^\d.]/g, ''))}
              helperText="Optional: used instead" sx={{ width: 170 }} />
          </Stack>
        </Stack>
        <Typography variant="caption" color="text.secondary">
          Points follow the grade on the award&apos;s grading system. A module without credits counts as 1 credit; the GPA is weighted by credits.
          Module codes are made from the names (change one by typing it).
        </Typography>
        </Box>
        <ErrorAlert error={m.error ?? reject.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Back</Button>
        <Button variant="contained" color="success" disabled={m.isPending || !nameOk || !awardOk || !countryOk || !filled.length || !awardName.trim() || filled.some((x) => !grades.includes(x.grade))} onClick={() => m.mutate()}>
          Record for sign-off ({filled.length} module{filled.length === 1 ? '' : 's'})
        </Button>
      </DialogActions>
    </Dialog>
  );
}
