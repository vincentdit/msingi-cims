import AddIcon from '@mui/icons-material/Add';
import CheckCircleIcon from '@mui/icons-material/CheckCircleOutline';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import RemoveIcon from '@mui/icons-material/Remove';
import WarningIcon from '@mui/icons-material/ReportProblemOutlined';
import {
  Alert, Box, Button, Chip, Collapse, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Menu, MenuItem, Stack, Table, TableBody, TableCell,
  TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { api } from '../../api/client';
import type { AssessmentComponent, ComponentKind, Offering, Paper, PlanSuggestion, PlanTemplate } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert } from '../../components/common';
import {
  CODE_STEM, type Category, codeKey, contribution, durationWarning, example, groupsOf, isPractical, nextCode, paperTotal, planChecks, roman, shareGroup,
  split, sumOf, TYPE_LABEL, TYPES,
} from './assessmentPlan';

const staff = { realm: 'staff' as const };
const num = (n?: number | null) => (n == null ? '—' : Number(n).toLocaleString('en-GB', { maximumFractionDigits: 2 }));
const TEMPLATE_ROLES = ['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER', 'HEAD_OF_DEPARTMENT', 'DEPUTY_PRINCIPAL_ACADEMIC'];

/** A component as the dialog edits it: weight is its share of the module (Written 10% shared by WR I and WR II = 5% each). */
type Row = AssessmentComponent & { key: number };

let seq = 1;

/** Codes of a CA group renumbered in order (WR I, WR II ...), leaving codes the user typed differently as they are. */
function renumber(items: Row[], cat: Category, kind: ComponentKind): Row[] {
  const idx = items.map((c, i) => (c.category === cat && c.kind === kind ? i : -1)).filter((i) => i >= 0);
  if (idx.length === 1 && codeKey(items[idx[0]].code) === codeKey(CODE_STEM[kind])) return items;
  const auto = new RegExp(`^${CODE_STEM[kind]}\\s*([IVX]+)?$`, 'i');
  const out = [...items];
  idx.forEach((i, j) => {
    if (!out[i].code || auto.test(out[i].code ?? '')) out[i] = { ...out[i], code: `${CODE_STEM[kind]} ${roman(j + 1)}` };
  });
  return out;
}

/**
 * b213/b214: a module's assessment plan as the curriculum's assessment plan and NACTVET's CA template set it. Components are grouped
 * by type (Written, Assignment, Practical (OSPE), Clinical (OSCE) ...); each group has a weight in the module (Written 10%,
 * Clinical 25%) that its items share equally, NACTVET codes (WR I, WR II), an optional minimum number of items, and each item an
 * optional paper structure (duration, stations, sections making 100). Marks are entered out of 100 and weighted by the system; the
 * minimum pass is 50%. The lecturer submits the plan to the Head of Department, who approves it before marks are entered.
 */
export default function PlanDialog({ o, onClose, onSaved }: { o: Offering; onClose: () => void; onSaved: (x: Offering) => void }) {
  const { user } = useSession();
  const canTemplate = (user('staff')?.roles ?? []).some((r) => TEMPLATE_ROLES.includes(r));
  const partWeight = (cat: string) => Number(cat === 'CA' ? o.caWeight : o.seWeight);
  const marked = (c: AssessmentComponent) => c.id != null && o.rows.some((r) => { const x = r.scores[String(c.id)]; return !!x && (x.absent || x.score != null); });
  const [items, setItems] = useState<Row[]>(o.components.map((c) => ({ ...c, key: seq++, weight: Number(c.weight) })));
  const [notes, setNotes] = useState<string[]>([]);
  const [howOpen, setHowOpen] = useState(false);
  const [tplMenu, setTplMenu] = useState<HTMLElement | null>(null);
  const [tplName, setTplName] = useState<string | null>(null);
  const [paperOf, setPaperOf] = useState<Row | null>(null);
  const [practicalPaper, setPracticalPaper] = useState(false);
  const { problems, checks } = useMemo(() => planChecks(items, {
    caWeight: Number(o.caWeight), seWeight: Number(o.seWeight), practicalPaper, semesterStart: o.plan?.semesterStart, examStart: o.plan?.examStart,
  }), [items, o, practicalPaper]);
  const groupProblems = useMemo(() => (['CA', 'SE'] as Category[]).flatMap((cat) => groupsOf(items, cat)
    .filter((g) => g.kind && g.items.length < Math.max(0, ...g.items.map((i) => Number(i.groupMin || 0))))
    .map((g) => `${TYPE_LABEL[cat][g.kind!]} (${cat}): the assessment plan asks for at least ${Math.max(...g.items.map((i) => Number(i.groupMin || 0)))} items`)), [items]);
  const allProblems = [...problems, ...groupProblems];
  const ex = example(70, Number(o.caWeight), Number(o.seWeight));
  const locked = o.plan?.status === 'SUBMITTED' && !o.plan?.canDecide;

  const suggestion = useMutation({
    mutationFn: () => api<PlanSuggestion>(`/api/exams/offerings/${o.id}/plan/suggestion`, staff),
    onSuccess: (s) => {
      setItems(s.components.map((c) => ({ ...c, key: seq++, weight: Number(c.weight) })));
      setNotes(s.notes);
      setPracticalPaper(s.components.some((c) => c.category === 'SE' && isPractical(c.kind)));
    },
  });
  const templates = useQuery({ queryKey: ['staff', 'plan-templates'], queryFn: () => api<PlanTemplate[]>('/api/exams/plan-templates', staff) });
  const saveTemplate = useMutation({
    mutationFn: (name: string) => api<PlanTemplate[]>('/api/exams/plan-templates', {
      ...staff, method: 'POST', body: {
        name, items: items.map((c) => ({ category: c.category, kind: c.kind, code: c.code, name: c.name || undefined,
          share: Math.round(Number(c.weight) / partWeight(c.category) * 10000) / 100, plannedWeek: c.plannedWeek || null })),
      },
    }),
    onSuccess: () => { setTplName(null); templates.refetch(); },
  });
  const save = useMutation({
    mutationFn: async (submit: boolean) => {
      let x = await api<Offering>(`/api/exams/offerings/${o.id}/plan`, {
        ...staff, method: 'PUT', body: {
          components: items.map((c) => ({
            id: c.id ?? null, category: c.category, kind: c.kind, code: (c.code ?? '').trim(), name: (c.name ?? '').trim() || null, weight: Number(c.weight),
            maxScore: marked(c) ? Number(c.maxScore) : 100, plannedWeek: c.plannedWeek ? Number(c.plannedWeek) : null, groupMin: c.groupMin || null,
            paper: c.paper ?? null,
          })),
        },
      });
      if (submit) x = await api<Offering>(`/api/exams/offerings/${o.id}/plan/submit`, { ...staff, method: 'POST' });
      return x;
    },
    onSuccess: onSaved,
  });

  const set = (key: number, patch: Partial<Row>) => setItems(items.map((c) => (c.key === key ? { ...c, ...patch } : c)));
  const renumberCa = (rows: Row[], cat: Category, kind: ComponentKind) => (cat === 'CA' ? renumber(rows, cat, kind) : rows);
  /** A new group at the weight still to share out in its part, or one more item in an existing group (sharing its weight). */
  const addItem = (cat: Category, kind: ComponentKind) => {
    const existing = items.filter((c) => c.category === cat && c.kind === kind);
    const groupWeight = existing.length ? sumOf(existing, cat) : Math.max(0, Math.round((partWeight(cat) - sumOf(items, cat)) * 100) / 100);
    const row: Row = { key: seq++, category: cat, kind, code: existing.length ? nextCode(items, cat, kind) : (cat === 'SE' ? CODE_STEM[kind] : `${CODE_STEM[kind]} I`),
      name: '', weight: 0, maxScore: 100, passMark: 50, groupMin: existing[0]?.groupMin ?? null };
    const last = items.map((c, i) => (c.category === cat && (c.kind === kind || !existing.length) ? i : -1)).filter((i) => i >= 0).pop();
    const copy = [...items];
    copy.splice(last == null ? (cat === 'CA' ? 0 : copy.length) : last + 1, 0, row);
    setItems(renumberCa(shareGroup(copy, cat, kind, groupWeight), cat, kind));
  };
  const removeItem = (c: Row) => {
    const cat = c.category as Category;
    const group = items.filter((x) => x.category === cat && x.kind === c.kind);
    const rest = items.filter((x) => x.key !== c.key);
    setItems(c.kind && group.length > 1 ? renumberCa(shareGroup(rest, cat, c.kind, sumOf(group, cat)), cat, c.kind) : rest);
  };
  const setGroupWeight = (cat: Category, kind: ComponentKind | null, w: number) => setItems(shareGroup(items, cat, kind, w));
  const setGroupMin = (cat: Category, kind: ComponentKind | null, m: number | null) => setItems(items.map((c) => (c.category === cat && (c.kind ?? null) === kind ? { ...c, groupMin: m } : c)));
  const applyTemplate = (t: PlanTemplate) => {
    setItems(t.items.map((i) => ({ key: seq++, category: i.category, kind: i.kind, code: i.code ?? '', name: i.name ?? '',
      weight: Math.round(Number(i.share) * partWeight(i.category)) / 100, maxScore: 100, passMark: 50, plannedWeek: i.plannedWeek ?? null })));
    setNotes([`From the template "${t.name}"`]);
    setTplMenu(null);
  };

  const part = (cat: Category) => {
    const w = partWeight(cat);
    if (w <= 0) return null;
    const groups = groupsOf(items, cat);
    const sp = split(items, cat);
    const got = sumOf(items, cat);
    return (
      <Box sx={{ mb: 2.5 }}>
        <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'baseline' }} sx={{ pb: 0.5, mb: 1.5, borderBottom: 2, borderColor: cat === 'CA' ? 'primary.main' : 'secondary.main' }}>
          <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>{cat === 'CA' ? 'Coursework (CA)' : 'Semester examination (SE)'} · {num(w)}% of the module</Typography>
          <Typography variant="caption" color={got === w ? 'text.secondary' : 'warning.main'}>
            {groups.map((g) => `${g.kind ? TYPE_LABEL[cat][g.kind] : 'Type not set'} ${num(g.weight)}%`).join(' + ') || 'No groups yet'} = {num(got)}% of {num(w)}%
            {sp.practical > 0 && sp.theory > 0 && ` (theory ${num(sp.theory)}%, practical ${num(sp.practical)}%)`}
          </Typography>
        </Stack>
        <Stack spacing={1.5}>
          {groups.map((g) => (
            <Box key={g.kind ?? 'none'} sx={{ border: 1, borderColor: 'divider', borderRadius: 1, p: 1.25 }}>
              <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} alignItems={{ md: 'center' }} sx={{ mb: 1.25 }}>
                <Typography sx={{ fontWeight: 700, flex: 1 }}>{g.kind ? `${TYPE_LABEL[cat][g.kind]} · ${CODE_STEM[g.kind]}` : 'Type not set'}</Typography>
                <TextField size="small" type="number" label="Weight (% of module)" value={g.weight || ''} placeholder="e.g. 10"
                  onChange={(e) => setGroupWeight(cat, g.kind, Number(e.target.value))} sx={{ width: { md: 220 } }}
                  slotProps={{ inputLabel: { shrink: true }, input: { endAdornment: g.weight > 0
                    ? <Typography variant="caption" color="text.secondary" sx={{ whiteSpace: 'nowrap' }}>= {num(g.weight / w * 100)}% of {cat}</Typography> : undefined } }} />
                {cat === 'CA' && (
                  <Tooltip title="The least number of items the curriculum's assessment plan asks for, e.g. a minimum of two theory tests">
                    <TextField size="small" type="number" label="Minimum items" value={g.items[0]?.groupMin ?? ''} placeholder="—"
                      onChange={(e) => setGroupMin(cat, g.kind, e.target.value === '' ? null : Number(e.target.value))} sx={{ width: { md: 120 } }}
                      slotProps={{ inputLabel: { shrink: true }, htmlInput: { min: 1, max: 10 } }} />
                  </Tooltip>
                )}
                {g.kind && (
                  <Stack direction="row" alignItems="center" spacing={0.5}>
                    <IconButton size="small" aria-label="One item fewer" disabled={g.items.length < 2 || marked(g.items[g.items.length - 1])}
                      onClick={() => removeItem(g.items[g.items.length - 1])}><RemoveIcon fontSize="small" /></IconButton>
                    <Typography variant="body2" sx={{ minWidth: 64, textAlign: 'center' }}>{g.items.length} item{g.items.length === 1 ? '' : 's'}</Typography>
                    <IconButton size="small" aria-label="One item more" onClick={() => addItem(cat, g.kind!)}><AddIcon fontSize="small" /></IconButton>
                  </Stack>
                )}
              </Stack>
              <Stack spacing={1}>
                {g.items.map((c) => (
                  <Stack key={c.key} direction={{ xs: 'column', md: 'row' }} spacing={1} alignItems={{ md: 'center' }}>
                    {!g.kind && (
                      <TextField select size="small" label="Type" value="" onChange={(e) => set(c.key, { kind: e.target.value as ComponentKind, code: nextCode(items, cat, e.target.value as ComponentKind) })}
                        sx={{ width: { md: 170 } }}>{TYPES[cat].map((t) => <MenuItem key={t} value={t}>{TYPE_LABEL[cat][t]}</MenuItem>)}</TextField>
                    )}
                    <TextField size="small" label="NACTVET code" value={c.code ?? ''} onChange={(e) => set(c.key, { code: e.target.value })} sx={{ width: { md: 130 } }}
                      error={!codeKey(c.code) || items.filter((x) => x.category === cat && codeKey(x.code) === codeKey(c.code)).length > 1}
                      slotProps={{ inputLabel: { shrink: true }, htmlInput: { maxLength: 20, style: { fontWeight: 700 } } }} />
                    <TextField size="small" label="Description" value={c.name ?? ''} onChange={(e) => set(c.key, { name: e.target.value })} sx={{ flex: 1, minWidth: 160 }}
                      placeholder={g.kind ? (cat === 'CA' ? `e.g. ${TYPE_LABEL.CA[g.kind]} on wound care` : TYPE_LABEL.SE[g.kind]) : ''} slotProps={{ inputLabel: { shrink: true } }} />
                    <Typography variant="body2" color="text.secondary" sx={{ width: { md: 120 }, whiteSpace: 'nowrap' }}>{num(Number(c.weight))}% of module</Typography>
                    {cat === 'CA' && (
                      <TextField size="small" type="number" label="Week" value={c.plannedWeek ?? ''} placeholder="e.g. 6" onChange={(e) => set(c.key, { plannedWeek: e.target.value === '' ? null : Number(e.target.value) })}
                        sx={{ width: { md: 80 } }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { min: 1, max: 30 } }} />
                    )}
                    <Button size="small" onClick={() => setPaperOf(c)} sx={{ whiteSpace: 'nowrap' }} color={c.paper ? 'primary' : 'inherit'}>
                      {c.paper ? `Paper${c.paper.minutes ? ` · ${c.paper.minutes} min` : ''}${c.paper.sections?.length ? ` · ${c.paper.sections.length} sections` : ''}` : 'Paper'}
                    </Button>
                    <IconButton aria-label={`Remove ${c.code}`} disabled={marked(c)} title={marked(c) ? 'It has marks' : undefined}
                      onClick={() => removeItem(c)}><DeleteIcon fontSize="small" /></IconButton>
                  </Stack>
                ))}
              </Stack>
            </Box>
          ))}
        </Stack>
        <Stack direction="row" spacing={0.75} useFlexGap flexWrap="wrap" sx={{ mt: 1.25 }}>
          {TYPES[cat].filter((t) => !groups.some((g) => g.kind === t)).map((t) => <Button key={t} size="small" variant="outlined" startIcon={<AddIcon />} onClick={() => addItem(cat, t)}>{TYPE_LABEL[cat][t]}</Button>)}
        </Stack>
      </Box>
    );
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle sx={{ pb: 0.5 }}>Assessment plan · {o.code} {o.title}</DialogTitle>
      <DialogContent>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} justifyContent="space-between" alignItems={{ md: 'center' }} sx={{ mb: 2 }}>
          <Typography variant="body2" color="text.secondary">
            CA {num(o.caWeight)}% · SE {num(o.seWeight)}% of the module ({o.regulation}) · marks out of 100 · every component: minimum pass 50%
            {' · '}<Box component="span" sx={{ color: 'primary.main', cursor: 'pointer' }} onClick={() => setHowOpen(!howOpen)}>How marks are calculated</Box>
          </Typography>
          <Stack direction="row" spacing={1}>
            <Button size="small" variant="outlined" onClick={() => suggestion.mutate()} disabled={suggestion.isPending || locked}>Load from curriculum</Button>
            <Button size="small" onClick={(e) => setTplMenu(e.currentTarget)} disabled={locked}>Templates</Button>
            <Menu anchorEl={tplMenu} open={!!tplMenu} onClose={() => setTplMenu(null)}>
              {(templates.data ?? []).map((t) => (
                <MenuItem key={t.id} onClick={() => applyTemplate(t)}>
                  <Box><Typography variant="body2">{t.name}</Typography>
                    <Typography variant="caption" color="text.secondary">{t.departmentName ?? 'Whole college'} · {t.items.map((i) => i.code).join(', ')}</Typography></Box>
                </MenuItem>
              ))}
              {!templates.data?.length && <MenuItem disabled>No templates yet</MenuItem>}
              {canTemplate && <MenuItem onClick={() => { setTplMenu(null); setTplName(`${o.code} plan`); }} disabled={allProblems.length > 0}>Save this plan as a template…</MenuItem>}
            </Menu>
          </Stack>
        </Stack>
        <Collapse in={howOpen}>
          <Alert severity="info" sx={{ mb: 2 }}>
            As in the curriculum's assessment plan and NACTVET's CA template, each group has a weight in the module (e.g. Written 10%, Assignment 5%, Clinical 25%)
            that its items share equally: two written tests in a 10% group count 5% each. Each component is marked out of 100 and weighted: 75 on a test worth 5% of the
            module counts {num(contribution(75, 5, 100))} towards the total. A student must reach 50 on every component, and the regulations' CA and SE pass marks
            ({num(o.caPassMark)} and {num(o.sePassMark)}), to pass. Theory tests, assignments and projects make up the theory component; oral, practical, clinical,
            field work and logbooks the practical component.
          </Alert>
        </Collapse>
        {o.plan?.status === 'RETURNED' && o.plan.note && <Alert severity="warning" sx={{ mb: 2 }}><strong>Returned by {o.plan.decidedByName}:</strong> {o.plan.note}</Alert>}
        {locked && <Alert severity="info" sx={{ mb: 2 }}>The plan is with the Head of Department. It can change once approved or returned.</Alert>}
        {notes.length > 0 && <Alert severity="info" sx={{ mb: 2 }} onClose={() => setNotes([])}>{notes.map((n) => <div key={n}>{n}</div>)}</Alert>}
        {part('CA')}
        {part('SE')}
        <Box sx={{ p: 1.5, borderRadius: 1, bgcolor: 'action.hover' }}>
          {allProblems.map((p) => <Stack key={p} direction="row" spacing={1} alignItems="center"><WarningIcon fontSize="small" color="warning" /><Typography variant="body2">{p}</Typography></Stack>)}
          {checks.map((c) => <Stack key={c.text} direction="row" spacing={1} alignItems="center">{c.ok ? <CheckCircleIcon fontSize="small" color="success" /> : <WarningIcon fontSize="small" color="warning" />}<Typography variant="body2">{c.text}</Typography></Stack>)}
          {items.map((c) => ({ c, w: durationWarning(c.kind, c.paper?.minutes, o.plan?.ntaLevel) })).filter((x) => x.w).map(({ c, w }) => (
            <Stack key={c.key} direction="row" spacing={1} alignItems="center"><WarningIcon fontSize="small" color="warning" /><Typography variant="body2">{c.code}: {w}</Typography></Stack>
          ))}
          {!allProblems.length && <Stack direction="row" spacing={1} alignItems="center"><CheckCircleIcon fontSize="small" color="success" /><Typography variant="body2">CA groups make {num(o.caWeight)}% and SE groups {num(o.seWeight)}% of the module; every component has its type and code</Typography></Stack>}
          <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
            Example: 70 on every component gives CA {num(ex.ca)} of {num(o.caWeight)}, SE {num(ex.se)} of {num(o.seWeight)}, total {num(ex.total)}.
          </Typography>
        </Box>
        <ErrorAlert error={save.error ?? suggestion.error ?? saveTemplate.error} />
        {tplName != null && (
          <Stack direction="row" spacing={1} sx={{ mt: 2 }} alignItems="center">
            <TextField size="small" label="Template name" value={tplName} onChange={(e) => setTplName(e.target.value)} sx={{ flex: 1 }} autoFocus />
            <Button onClick={() => setTplName(null)}>Cancel</Button>
            <Button variant="outlined" disabled={!tplName.trim() || saveTemplate.isPending} onClick={() => saveTemplate.mutate(tplName.trim())}>Save template</Button>
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Chip size="small" label={`Plan: ${{ DRAFT: 'draft', SUBMITTED: 'with the Head of Department', APPROVED: 'approved', RETURNED: 'returned' }[o.plan?.status ?? 'DRAFT']}`} sx={{ mr: 'auto', ml: 2 }} />
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={locked || allProblems.length > 0 || save.isPending} onClick={() => save.mutate(false)}>Save draft</Button>
        {!o.plan?.canDecide && <Button variant="contained" disabled={locked || allProblems.length > 0 || save.isPending} onClick={() => save.mutate(true)}>Save and submit to HoD</Button>}
      </DialogActions>
      {paperOf && <PaperDialog c={paperOf} ntaLevel={o.plan?.ntaLevel} onClose={() => setPaperOf(null)} onDone={(p) => { set(paperOf.key, { paper: p }); setPaperOf(null); }} />}
    </Dialog>
  );
}

/** b214: a paper's structure as the assessment plan sets it: duration, OSPE/OSCE stations, sections making 100 marks. */
function PaperDialog({ c, ntaLevel, onClose, onDone }: { c: Row; ntaLevel?: number | null; onClose: () => void; onDone: (p: Paper | null) => void }) {
  const [minutes, setMinutes] = useState<string>(c.paper?.minutes ? String(c.paper.minutes) : '');
  const [stations, setStations] = useState<string>(c.paper?.stations ? String(c.paper.stations) : '');
  const [stationMinutes, setStationMinutes] = useState<string>(c.paper?.stationMinutes ? String(c.paper.stationMinutes) : '');
  const [sections, setSections] = useState(c.paper?.sections?.length ? c.paper.sections.map((s) => ({ ...s })) : []);
  const total = paperTotal(sections);
  const practical = isPractical(c.kind);
  const warn = durationWarning(c.kind, Number(minutes) || null, ntaLevel);
  const ok = !sections.length || total === 100;
  const set = (i: number, patch: object) => setSections(sections.map((s, j) => (j === i ? { ...s, ...patch } : s)));
  const LETTERS = 'ABCDEFGHIJKL';
  const usual = [['Multiple choice', 20, 1], ['True/false (5 options)', 4, 2.5], ['Short answer', 4, 5], ['Essay', 2, 10], ['Problem-based scenario', 3, 10]] as const;
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Paper · {c.code}{c.name ? ` ${c.name}` : ''}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          As the module's assessment plan sets it. The paper is marked out of 100 and converted to the component's weight.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }}>
          <TextField size="small" type="number" label="Duration (minutes)" value={minutes} onChange={(e) => setMinutes(e.target.value)} sx={{ width: 220 }}
            helperText={warn ?? (c.kind === 'THEORY' ? 'At least 120 (NTA 4–5) or 150 (NTA 6)' : c.kind === 'ORAL' ? 'At most 15' : ' ')} error={!!warn} />
          {practical && (
            <>
              <TextField size="small" type="number" label="Stations" value={stations} onChange={(e) => setStations(e.target.value)} sx={{ width: 120 }} helperText=" " />
              <TextField size="small" type="number" label="Minutes per station" value={stationMinutes} onChange={(e) => setStationMinutes(e.target.value)} sx={{ width: 170 }} helperText=" " />
            </>
          )}
        </Stack>
        <Table size="small">
          <TableHead><TableRow><TableCell>Section</TableCell><TableCell>Type of questions</TableCell><TableCell align="right">Questions</TableCell><TableCell align="right">Marks each</TableCell><TableCell align="right">Marks</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {sections.map((s, i) => (
              <TableRow key={i}>
                <TableCell sx={{ width: 80 }}><TextField size="small" value={s.label ?? ''} onChange={(e) => set(i, { label: e.target.value })} slotProps={{ htmlInput: { maxLength: 10 } }} /></TableCell>
                <TableCell><TextField size="small" fullWidth value={s.type ?? ''} onChange={(e) => set(i, { type: e.target.value })} placeholder="e.g. Multiple choice" /></TableCell>
                <TableCell sx={{ width: 110 }}><TextField size="small" type="number" value={s.questions ?? ''} onChange={(e) => set(i, { questions: e.target.value === '' ? null : Number(e.target.value) })} /></TableCell>
                <TableCell sx={{ width: 110 }}><TextField size="small" type="number" value={s.marks ?? ''} onChange={(e) => set(i, { marks: e.target.value === '' ? null : Number(e.target.value) })} /></TableCell>
                <TableCell align="right">{num(Number(s.questions || 0) * Number(s.marks || 0))}</TableCell>
                <TableCell><IconButton size="small" aria-label="Remove section" onClick={() => setSections(sections.filter((_, j) => j !== i))}><DeleteIcon fontSize="small" /></IconButton></TableCell>
              </TableRow>
            ))}
            <TableRow><TableCell colSpan={4} sx={{ fontWeight: 700 }}>Total</TableCell><TableCell align="right" sx={{ fontWeight: 700, color: ok ? 'success.main' : 'error.main' }}>{num(total)} of 100</TableCell><TableCell /></TableRow>
          </TableBody>
        </Table>
        <Stack direction="row" spacing={0.75} useFlexGap flexWrap="wrap" sx={{ mt: 1 }}>
          <Button size="small" startIcon={<AddIcon />} onClick={() => setSections([...sections, { label: LETTERS[sections.length] ?? '', type: '', questions: null, marks: null }])}>Section</Button>
          {!sections.length && (
            <Button size="small" onClick={() => setSections(usual.map(([t, q, m], i) => ({ label: LETTERS[i], type: t, questions: q, marks: m })))}>
              Use the usual A–E layout (MCQ, true/false, short answer, essay, scenarios)
            </Button>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button color="inherit" onClick={() => onDone(null)} sx={{ mr: 'auto' }}>Clear paper</Button>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!ok || sections.some((s) => !s.questions || !s.marks)} onClick={() => onDone({
          minutes: minutes ? Number(minutes) : null, stations: practical && stations ? Number(stations) : null,
          stationMinutes: practical && stationMinutes ? Number(stationMinutes) : null,
          sections: sections.map((s) => ({ label: s.label, type: s.type, questions: Number(s.questions), marks: Number(s.marks) })),
        })}>Done</Button>
      </DialogActions>
    </Dialog>
  );
}
