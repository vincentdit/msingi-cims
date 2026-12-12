import AddIcon from '@mui/icons-material/Add';
import BlockIcon from '@mui/icons-material/Block';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/Edit';
import RestoreIcon from '@mui/icons-material/Restore';
import {
  Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Link, MenuItem, Stack, Table, TableCell,
  TableHead, TableRow, TextField, Tooltip, Typography, useMediaQuery, useTheme,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { CATEGORIES, CATEGORY_LABEL } from '../../components/moduleCategories';

const staff = { realm: 'staff' as const };

interface EntryModule {
  id: number; moduleId: number; year: number; semester: number; level?: string; code: string; title: string; credits: number; category: 'CORE' | 'FUNDAMENTAL' | 'ELECTIVE';
  caWeight?: number; seWeight?: number; caPassMark?: number; sePassMark?: number; active: boolean; fixed: boolean;
}
interface SlotTotal { year: number; semester: number; level?: string; core: number; electives: number; coreCredits: number }
interface Entry {
  programmeId: number; programme: string; years: number; semesters: number; levels: string[]; curriculumId?: number; version?: number;
  status: 'NONE' | 'DRAFT'; effectiveYear?: string; modules: EntryModule[]; slots: SlotTotal[]; problems: string[];
}
interface Form {
  year: string; semester: string; code: string; title: string; credits: string; category: string; caWeight: string; seWeight: string; caPassMark: string; sePassMark: string;
}

/** Module codes as NACTVET writes them: letters then digits, e.g. CDT 04101 (the server checks the same). */
const CODE = /^(?=(?:.*[A-Z]){2})(?=(?:.*\d){3})[A-Z][A-Z0-9 /-]{2,18}[A-Z0-9]$/;
const num = (s: string) => (s.trim() === '' || Number.isNaN(Number(s)) ? null : Number(s));
const twoPlaces = (n: number) => Math.round(n * 100) === n * 100;

/** Every field checked as the server does, so the form says what is wrong before saving. */
export function checkModule(f: Form, e: Entry, editing?: string): Partial<Record<keyof Form, string>> {
  const err: Partial<Record<keyof Form, string>> = {};
  const y = Number(f.year), s = Number(f.semester);
  if (!y || y < 1 || y > e.years) err.year = `1 to ${e.years}`;
  if (s !== 1 && s !== 2) err.semester = '1 or 2';
  else if (!err.year && (y - 1) * 2 + s > e.semesters) err.semester = `The programme has ${e.semesters} semesters`;
  const code = f.code.trim().toUpperCase().replace(/\s+/g, ' ');
  if (!code) err.code = 'Required';
  else if (!CODE.test(code)) err.code = 'Letters then digits as in the curriculum, e.g. CDT 04101 (4–20 characters)';
  const title = f.title.trim().replace(/\s+/g, ' ');
  if (title.length < 3 || title.length > 200) err.title = '3 to 200 characters';
  else if (title.replace(/[^A-Za-z]/g, '').length < 3) err.title = 'Words, as in the curriculum';
  else if (title.toUpperCase() === code) err.title = 'The module name, not its code';
  const cr = num(f.credits);
  if (cr === null) err.credits = 'Required';
  else if (cr < 0.5 || cr > 60 || !Number.isInteger(cr * 2)) err.credits = '0.5 to 60, in steps of 0.5';
  if (!CATEGORIES.includes(f.category as never)) err.category = 'Choose one';
  const ca = num(f.caWeight), se = num(f.seWeight), caP = num(f.caPassMark), seP = num(f.sePassMark);
  if (ca === null) err.caWeight = 'Required';
  else if (ca < 0 || ca > 100 || !twoPlaces(ca)) err.caWeight = '0 to 100';
  if (se === null) err.seWeight = 'Required';
  else if (se < 0 || se > 100 || !twoPlaces(se)) err.seWeight = '0 to 100';
  if (ca !== null && se !== null && !err.caWeight && !err.seWeight && Math.abs(ca + se - 100) > 1e-9) err.seWeight = `CA + SE must be 100 (now ${ca + se})`;
  if (caP === null) err.caPassMark = 'Required';
  else if (caP < 0 || !twoPlaces(caP)) err.caPassMark = '0 or more';
  else if (ca !== null && caP > ca) err.caPassMark = `At most the CA weight (${ca})`;
  else if (ca !== null && ca > 0 && caP === 0) err.caPassMark = 'Above 0 when there is coursework';
  if (seP === null) err.sePassMark = 'Required';
  else if (seP < 0 || !twoPlaces(seP)) err.sePassMark = '0 or more';
  else if (se !== null && seP > se) err.sePassMark = `At most the SE weight (${se})`;
  else if (se !== null && se > 0 && seP === 0) err.sePassMark = 'Above 0 when there is an examination';
  const clash = e.modules.find((m) => m.code === code);
  if (!err.code && clash && clash.code !== editing) err.code = `${code} is already in this curriculum`;
  return err;
}

const blank = (year = 1, semester = 1): Form => ({ year: String(year), semester: String(semester), code: '', title: '', credits: '', category: 'CORE',
  caWeight: '40', seWeight: '60', caPassMark: '20', sePassMark: '30' });

/**
 * b191: a programme's curriculum entered by hand from its NACTVET-approved curriculum document, module by module: add, edit,
 * disable and delete, every field checked. The modules go into the programme's draft curriculum, approved as usual.
 */
export default function CurriculumEntryDialog({ programmeId, effectiveYearId, onClose }: { programmeId: number; effectiveYearId?: string; onClose: () => void }) {
  const qc = useQueryClient();
  const navigate = useNavigate();
  const theme = useTheme();
  const phone = useMediaQuery(theme.breakpoints.down('sm'));
  const base = `/api/academic/programmes/${programmeId}/curriculum-entry`;
  const q = useQuery({ queryKey: ['staff', 'curriculum-entry', programmeId], queryFn: () => api<Entry>(base, staff) });
  const [form, setForm] = useState<(Form & { _editing?: string; rowId?: number }) | null>(null);
  const [touched, setTouched] = useState(false);
  const done = (e: Entry) => {
    qc.setQueryData(['staff', 'curriculum-entry', programmeId], e);
    qc.invalidateQueries({ queryKey: ['staff', 'curricula'] });
  };
  const save = useMutation({
    mutationFn: (f: Form & { rowId?: number }) => {
      const body = { effectiveYearId: effectiveYearId ? Number(effectiveYearId) : null, year: Number(f.year), semester: Number(f.semester),
        code: f.code.trim().toUpperCase().replace(/\s+/g, ' '), title: f.title.trim().replace(/\s+/g, ' '), credits: Number(f.credits), category: f.category,
        caWeight: Number(f.caWeight), seWeight: Number(f.seWeight), caPassMark: Number(f.caPassMark), sePassMark: Number(f.sePassMark) };
      return f.rowId ? api<Entry>(`${base}/modules/${f.rowId}`, { ...staff, method: 'PUT', body }) : api<Entry>(`${base}/modules`, { ...staff, method: 'POST', body });
    },
    onSuccess: (e) => { done(e); setForm(null); },
  });
  const act = useMutation({
    mutationFn: ({ m, what }: { m: EntryModule; what: 'disable' | 'enable' | 'delete' }) => what === 'delete'
      ? api<Entry>(`${base}/modules/${m.id}`, { ...staff, method: 'DELETE' })
      : api<Entry>(`${base}/modules/${m.id}/${what}`, { ...staff, method: 'POST' }),
    onSuccess: done,
  });

  const e = q.data;
  const errors = form && e ? checkModule(form, e, form._editing) : {};
  const valid = Object.keys(errors).length === 0;
  const field = (k: keyof Form, label: string, extra: object = {}) => (
    <TextField label={label} required value={form?.[k] ?? ''} error={touched && !!errors[k]} helperText={touched ? errors[k] : undefined}
      onChange={(ev) => { const v = ev.target.value; setForm((x) => x && ({ ...x, [k]: v,
        ...(k === 'caWeight' && num(v) !== null && num(v)! >= 0 && num(v)! <= 100 ? { seWeight: String(100 - Number(v)) } : {}) })); }}
      onBlur={() => setTouched(true)} {...extra} />
  );
  const open = (f: Form & { _editing?: string; rowId?: number }) => { save.reset(); setTouched(false); setForm(f); };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg" fullScreen={phone}>
      <DialogTitle>Enter the curriculum{e ? `: ${e.programme}` : ''}</DialogTitle>
      <DialogContent>
        {!e ? (q.error ? <ErrorAlert error={q.error} /> : <Loading />) : (
          <Stack spacing={2}>
            <Typography variant="body2" color="text.secondary">
              Enter each module from the programme's NACTVET-approved curriculum document. Every field is checked; the modules go into the programme's
              draft curriculum, which the Deputy Principal (Academic) approves as usual.
            </Typography>
            <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
              {e.status === 'DRAFT'
                ? <Chip color="warning" label={`Draft v${e.version} · ${e.effectiveYear}`} />
                : <Chip label="No curriculum yet: the first module starts the draft" />}
              {e.curriculumId && <Link component="button" variant="body2" onClick={() => navigate(`/staff/curricula/${e.curriculumId}`)}>Open the draft to send for approval</Link>}
            </Stack>
            {e.problems.length > 0 && (
              <Alert severity="warning">
                Before approval:
                <Box component="ul" sx={{ m: 0, pl: 2.5 }}>{e.problems.map((p) => <li key={p}>{p}</li>)}</Box>
              </Alert>
            )}
            <ErrorAlert error={act.error} />
            {e.slots.map((s) => {
              const rows = e.modules.filter((m) => m.year === s.year && m.semester === s.semester);
              return (
                <Box key={`${s.year}/${s.semester}`} sx={{ border: 1, borderColor: 'divider', borderRadius: 2, overflow: 'hidden' }}>
                  <Stack direction="row" alignItems="center" sx={{ px: 1.5, py: 1, bgcolor: 'action.hover' }} spacing={1}>
                    <Typography variant="subtitle2" sx={{ flex: 1 }}>
                      Year {s.year} · Semester {s.semester}{s.level ? ` · ${s.level}` : ''}
                    </Typography>
                    <Typography variant="caption" color="text.secondary">{s.core} core · {s.electives} elective · {s.coreCredits} core credits</Typography>
                    <Button size="small" startIcon={<AddIcon />} onClick={() => open(blank(s.year, s.semester))}>Add module</Button>
                  </Stack>
                  {rows.length === 0 ? <Typography variant="body2" color="text.secondary" sx={{ px: 1.5, py: 1 }}>No modules yet.</Typography> : (
                    <Box sx={{ overflowX: 'auto' }}>
                      <Table size="small">
                        <TableHead><TableRow><TableCell>Code</TableCell><TableCell>Title</TableCell><TableCell align="right">Credits</TableCell><TableCell>Core / elective</TableCell>
                          <TableCell align="right">CA / SE</TableCell><TableCell align="right">Pass CA / SE</TableCell><TableCell align="right" /></TableRow></TableHead>
                        <TableBody>
                          {rows.map((m) => (
                            <TableRow key={m.id} sx={{ opacity: m.active ? 1 : 0.55 }}>
                              <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{m.code}</TableCell>
                              <TableCell>{m.title}{!m.active && <Chip size="small" label="Disabled" sx={{ ml: 1 }} />}{m.fixed && <Tooltip title="Taught under an approved curriculum: its details stay as they are"><Chip size="small" variant="outlined" label="In use" sx={{ ml: 1 }} /></Tooltip>}</TableCell>
                              <TableCell align="right">{m.credits}</TableCell>
                              <TableCell>{CATEGORY_LABEL[m.category]}</TableCell>
                              <TableCell align="right">{m.caWeight ?? '—'} / {m.seWeight ?? '—'}</TableCell>
                              <TableCell align="right">{m.caPassMark ?? '—'} / {m.sePassMark ?? '—'}</TableCell>
                              <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                                <Tooltip title="Edit"><IconButton size="small" onClick={() => open({ year: String(m.year), semester: String(m.semester), code: m.code, title: m.title,
                                  credits: String(m.credits), category: m.category, caWeight: String(m.caWeight ?? ''), seWeight: String(m.seWeight ?? ''),
                                  caPassMark: String(m.caPassMark ?? ''), sePassMark: String(m.sePassMark ?? ''), _editing: m.code, rowId: m.id })}><EditIcon fontSize="small" /></IconButton></Tooltip>
                                {m.active
                                  ? <Tooltip title={m.fixed ? 'In use under an approved curriculum: delete it from this draft instead' : 'Disable: stays listed but stops approval until enabled or deleted'}>
                                    <span><IconButton size="small" disabled={m.fixed || act.isPending} onClick={() => act.mutate({ m, what: 'disable' })}><BlockIcon fontSize="small" /></IconButton></span></Tooltip>
                                  : <Tooltip title="Enable"><IconButton size="small" disabled={act.isPending} onClick={() => act.mutate({ m, what: 'enable' })}><RestoreIcon fontSize="small" /></IconButton></Tooltip>}
                                <Tooltip title="Delete from this curriculum"><IconButton size="small" color="error" disabled={act.isPending}
                                  onClick={() => { if (window.confirm(`Delete ${m.code} ${m.title} from this curriculum?`)) act.mutate({ m, what: 'delete' }); }}><DeleteIcon fontSize="small" /></IconButton></Tooltip>
                              </TableCell>
                            </TableRow>
                          ))}
                        </TableBody>
                      </Table>
                    </Box>
                  )}
                </Box>
              );
            })}
          </Stack>
        )}
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Close</Button></DialogActions>

      <Dialog open={!!form} onClose={() => setForm(null)} maxWidth="sm" fullWidth>
        <DialogTitle>{form?.rowId ? `Edit ${form._editing}` : 'Add a module'}</DialogTitle>
        <DialogContent>
          {form && e && (
            <Grid container spacing={2} sx={{ mt: 0.5 }}>
              <Grid size={{ xs: 6 }}>{field('year', 'Year of study', { select: true, children: Array.from({ length: e.years }, (_, i) => <MenuItem key={i} value={String(i + 1)}>Year {i + 1}{e.levels[i] ? ` · ${e.levels[i]}` : ''}</MenuItem>) })}</Grid>
              <Grid size={{ xs: 6 }}>{field('semester', 'Semester', { select: true, children: [1, 2].map((x) => <MenuItem key={x} value={String(x)}>Semester {x}</MenuItem>) })}</Grid>
              <Grid size={{ xs: 12, sm: 5 }}>{field('code', 'Module code', { placeholder: 'CDT 04101', inputProps: { maxLength: 20, style: { textTransform: 'uppercase', fontFamily: 'monospace' } } })}</Grid>
              <Grid size={{ xs: 12, sm: 7 }}>{field('title', 'Module title', { inputProps: { maxLength: 200 } })}</Grid>
              <Grid size={{ xs: 6 }}>{field('credits', 'Credits', { type: 'number', inputProps: { min: 0.5, max: 60, step: 0.5 } })}</Grid>
              <Grid size={{ xs: 6 }}>{field('category', 'Core, fundamental or elective', { select: true, children: CATEGORIES.map((k) => <MenuItem key={k} value={k}>{CATEGORY_LABEL[k]}</MenuItem>) })}</Grid>
              <Grid size={{ xs: 6, sm: 3 }}>{field('caWeight', 'CA weight %', { type: 'number', inputProps: { min: 0, max: 100 } })}</Grid>
              <Grid size={{ xs: 6, sm: 3 }}>{field('seWeight', 'SE weight %', { type: 'number', inputProps: { min: 0, max: 100 } })}</Grid>
              <Grid size={{ xs: 6, sm: 3 }}>{field('caPassMark', 'CA pass mark', { type: 'number', inputProps: { min: 0, max: 100 } })}</Grid>
              <Grid size={{ xs: 6, sm: 3 }}>{field('sePassMark', 'SE pass mark', { type: 'number', inputProps: { min: 0, max: 100 } })}</Grid>
              <Grid size={12}><Typography variant="caption" color="text.secondary">As in the curriculum document. CA and SE weights add up to 100; each pass mark is at most its weight (e.g. CA 40 / SE 60, pass 20 / 30).</Typography></Grid>
              <Grid size={12}><ErrorAlert error={save.error} /></Grid>
            </Grid>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setForm(null)}>Cancel</Button>
          <Button variant="contained" disabled={save.isPending || (touched && !valid)} onClick={() => { setTouched(true); if (valid && form) save.mutate(form); }}>
            {form?.rowId ? 'Save' : 'Add'}
          </Button>
        </DialogActions>
      </Dialog>
    </Dialog>
  );
}
