import AddIcon from '@mui/icons-material/Add';
import CheckCircleIcon from '@mui/icons-material/CheckCircleOutline';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import PaperIcon from '@mui/icons-material/DescriptionOutlined';
import RemoveIcon from '@mui/icons-material/Remove';
import WarningIcon from '@mui/icons-material/ReportProblemOutlined';
import {
  Alert, Box, Button, Chip, Collapse, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Menu, MenuItem, Stack, Table, TableCell,
  TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { alpha } from '@mui/material/styles';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { api } from '../../api/client';
import type { AssessmentComponent, ComponentKind, Offering, Paper, PlanSuggestion, PlanTemplate } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert } from '../../components/common';
import {
  CODE_STEM, type Category, codeKey, contribution, durationWarning, example, groupLabel, groupNameOf, groupsOf, inGroup, isPractical, nextCode, paperTotal,
  planChecks, roman, shareGroup, split, stemOf, sumOf, TYPE_LABEL, TYPES,
} from './assessmentPlan';
import EditIcon from '@mui/icons-material/EditOutlined';

const staff = { realm: 'staff' as const };
const num = (n?: number | null) => (n == null ? '—' : Number(n).toLocaleString('en-GB', { maximumFractionDigits: 2 }));
const TEMPLATE_ROLES = ['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER', 'HEAD_OF_DEPARTMENT', 'DEPUTY_PRINCIPAL_ACADEMIC'];

/** A component as the dialog edits it: weight is its share of the module (Written 10% shared by WR I and WR II = 5% each). */
type Row = AssessmentComponent & { key: number };

let seq = 1;

const escape = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** Codes of a CA group renumbered in order (WR I, WR II ... or the group's own stem: SEM I, SEM II), leaving codes typed differently as they are. */
function renumber(items: Row[], cat: Category, kind: ComponentKind, name: string | null = null, ownStem?: string): Row[] {
  const idx = items.map((c, i) => (inGroup(c, cat, kind, name) ? i : -1)).filter((i) => i >= 0);
  const stem = ownStem || stemOf(idx.map((i) => items[i]), kind);
  if (idx.length === 1 && codeKey(items[idx[0]].code) === codeKey(stem)) return items;
  const auto = new RegExp(`^${escape(stem)}\\s*([IVX]+)?$`, 'i');
  const out = [...items];
  idx.forEach((i, j) => {
    if (!out[i].code || auto.test(out[i].code ?? '')) out[i] = { ...out[i], code: `${stem} ${roman(j + 1)}` };
  });
  return out;
}

/** b371: a group being named or changed: its name, code stem and the type it counts as. */
interface GroupEdit { cat: Category; old?: { kind: ComponentKind | null; name: string | null }; name: string; stem: string; kind: ComponentKind }

/** A college's named group, from its other plans (b371). */
interface NamedGroup { category: Category; kind: ComponentKind; name: string; stem: string; uses: number }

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
    .map((g) => `${groupLabel(cat, g.kind, g.name)} (${cat}): the assessment plan asks for at least ${Math.max(...g.items.map((i) => Number(i.groupMin || 0)))} items`)), [items]);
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
            paper: c.paper ?? null, groupName: groupNameOf(c),
          })),
        },
      });
      if (submit) x = await api<Offering>(`/api/exams/offerings/${o.id}/plan/submit`, { ...staff, method: 'POST' });
      return x;
    },
    onSuccess: onSaved,
  });

  const set = (key: number, patch: Partial<Row>) => setItems(items.map((c) => (c.key === key ? { ...c, ...patch } : c)));
  const renumberCa = (rows: Row[], cat: Category, kind: ComponentKind, name: string | null = null, stem?: string) => (cat === 'CA' ? renumber(rows, cat, kind, name, stem) : rows);
  /** A new group at the weight still to share out in its part, or one more item in an existing group (sharing its weight). */
  const addItem = (cat: Category, kind: ComponentKind, name: string | null = null, ownStem?: string) => {
    const existing = items.filter((c) => inGroup(c, cat, kind, name));
    const stem = ownStem || (existing.length ? stemOf(existing, kind) : CODE_STEM[kind]);
    const groupWeight = existing.length ? sumOf(existing, cat) : Math.max(0, Math.round((partWeight(cat) - sumOf(items, cat)) * 100) / 100);
    const row: Row = { key: seq++, category: cat, kind, groupName: name, code: cat === 'SE' && !existing.length ? stem : nextCode(items, cat, kind, stem),
      name: '', weight: 0, maxScore: 100, passMark: 50, groupMin: existing[0]?.groupMin ?? null };
    const last = items.map((c, i) => (c.category === cat && (existing.length ? inGroup(c, cat, kind, name) : true) ? i : -1)).filter((i) => i >= 0).pop();
    const copy = [...items];
    copy.splice(last == null ? (cat === 'CA' ? 0 : copy.length) : last + 1, 0, row);
    setItems(renumberCa(shareGroup(copy, cat, kind, groupWeight, name), cat, kind, name, stem));
  };
  const removeItem = (c: Row) => {
    const cat = c.category as Category;
    const name = groupNameOf(c);
    const group = items.filter((x) => inGroup(x, cat, c.kind ?? null, name));
    const rest = items.filter((x) => x.key !== c.key);
    setItems(c.kind && group.length > 1 ? renumberCa(shareGroup(rest, cat, c.kind, sumOf(group, cat), name), cat, c.kind, name) : rest);
  };
  const setGroupWeight = (cat: Category, kind: ComponentKind | null, w: number, name: string | null = null) => setItems(shareGroup(items, cat, kind, w, name));
  const setGroupMin = (cat: Category, kind: ComponentKind | null, m: number | null, name: string | null = null) =>
    setItems(items.map((c) => ((kind === null ? c.category === cat && !c.kind : inGroup(c, cat, kind, name)) ? { ...c, groupMin: m } : c)));
  // b371: groups the college named itself, and naming or changing a group
  const named = useQuery({ queryKey: ['staff', 'assessment-groups'], queryFn: () => api<NamedGroup[]>('/api/exams/assessment-groups', staff) });
  const [editing, setEditing] = useState<GroupEdit | null>(null);
  const applyGroup = (e: GroupEdit) => {
    const name = e.name.trim() && e.name.trim().toLowerCase() !== TYPE_LABEL[e.cat][e.kind].toLowerCase() ? e.name.trim() : null;
    const stem = e.stem.trim() || CODE_STEM[e.kind];
    setEditing(null);
    if (!e.old) { addItem(e.cat, e.kind, name, stem); return; }
    const old = e.old;
    if (old.kind === null) return;
    const oldStem = stemOf(items.filter((c) => inGroup(c, e.cat, old.kind!, old.name)), old.kind);
    const re = new RegExp(`^${escape(oldStem)}(\\s*(?:[IVX]+|\\d+))?$`, 'i');
    const next = items.map((c) => (inGroup(c, e.cat, old.kind!, old.name)
      ? { ...c, kind: e.kind, groupName: name, code: re.test((c.code ?? '').trim()) ? (c.code ?? '').trim().replace(re, (_m, n: string | undefined) => `${stem}${n ?? ''}`) : c.code } : c));
    setItems(renumberCa(next, e.cat, e.kind, name, stem));
  };
  const applyTemplate = (t: PlanTemplate) => {
    setItems(t.items.map((i) => ({ key: seq++, category: i.category, kind: i.kind, code: i.code ?? '', name: i.name ?? '',
      weight: Math.round(Number(i.share) * partWeight(i.category)) / 100, maxScore: 100, passMark: 50, plannedWeek: i.plannedWeek ?? null })));
    setNotes([`From the template "${t.name}"`]);
    setTplMenu(null);
  };

  /** The part's weight as a bar: one segment per group (theory blue, practical green), the rest still to share out in grey. */
  const allocation = (cat: Category, w: number, groups: ReturnType<typeof groupsOf<Row>>) => (
    <Box sx={{ display: 'flex', height: 8, borderRadius: 4, overflow: 'hidden', bgcolor: 'action.hover', mt: 1 }} role="img"
      aria-label={groups.map((g) => `${groupLabel(cat, g.kind, g.name)} ${num(g.weight)}%`).join(', ')}>
      {groups.map((g, i) => (
        <Tooltip key={`${g.kind}|${g.name ?? ''}`} title={`${groupLabel(cat, g.kind, g.name)} ${num(g.weight)}%`}>
          <Box sx={{ width: `${Math.min(100, (g.weight / w) * 100)}%`, bgcolor: isPractical(g.kind) ? 'secondary.main' : 'primary.main',
            opacity: 1 - (i % 3) * 0.22, borderRight: '2px solid', borderColor: 'background.paper' }} />
        </Tooltip>
      ))}
    </Box>
  );

  const part = (cat: Category) => {
    const w = partWeight(cat);
    if (w <= 0) return null;
    const groups = groupsOf(items, cat);
    const sp = split(items, cat);
    const got = sumOf(items, cat);
    const balanced = Math.abs(got - w) < 0.005;
    const cols = { xs: '1fr 1fr', md: cat === 'CA' ? '112px minmax(160px, 1fr) 88px 76px 150px 40px' : '112px minmax(160px, 1fr) 88px 150px 40px' };
    return (
      <Box sx={{ mb: 3 }}>
        <Box sx={{ mb: 1.5 }}>
          <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'flex-end' }} spacing={0.5}>
            <Box>
              <Typography variant="overline" color="text.secondary" sx={{ lineHeight: 1.4, letterSpacing: 1 }}>{cat === 'CA' ? 'Coursework (CA)' : 'Semester examination (SE)'}</Typography>
              <Typography variant="h6" sx={{ fontWeight: 700, lineHeight: 1.2 }}>{num(w)}% of the module</Typography>
            </Box>
            <Stack direction="row" spacing={1} alignItems="center">
              {sp.practical > 0 && sp.theory > 0 && <Typography variant="caption" color="text.secondary">theory {num(sp.theory)}% · practical {num(sp.practical)}%</Typography>}
              <Chip size="small" icon={balanced ? <CheckCircleIcon /> : <WarningIcon />} color={balanced ? 'success' : 'warning'} variant="outlined"
                label={`${num(got)} of ${num(w)}% shared out`} />
            </Stack>
          </Stack>
          {allocation(cat, w, groups)}
        </Box>
        <Stack spacing={1.5}>
          {groups.map((g) => {
            const practical = isPractical(g.kind);
            const unequal = g.items.length > 1 && new Set(g.items.map((i) => Number(i.weight))).size > 1;
            return (
              <Box key={`${g.kind}|${g.name ?? ''}`} sx={{ border: 1, borderColor: 'divider', borderLeft: 4, borderLeftColor: practical ? 'secondary.main' : 'primary.main',
                borderRadius: 2, bgcolor: 'background.paper', overflow: 'hidden' }}>
                <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} alignItems={{ md: 'center' }} sx={{ px: 2, py: 1.25, bgcolor: 'action.hover' }}>
                  <Stack direction="row" spacing={1} alignItems="center" sx={{ flex: 1, minWidth: 0 }}>
                    <Typography sx={{ fontWeight: 700 }}>{groupLabel(cat, g.kind, g.name)}</Typography>
                    {g.kind && <Chip size="small" label={stemOf(g.items, g.kind)} variant="outlined" sx={{ fontFamily: 'monospace', fontWeight: 700, height: 22 }} />}
                    <Typography variant="caption" color={practical ? 'secondary.main' : 'primary.main'} sx={{ fontWeight: 600 }}>
                      {practical ? 'practical' : 'theory'}{g.name && g.kind ? ` · counts as ${TYPE_LABEL[cat][g.kind]}` : ''}</Typography>
                    {g.kind && (
                      <Tooltip title="Rename the group, change its code or what it counts as">
                        <IconButton size="small" aria-label={`Edit the group ${groupLabel(cat, g.kind, g.name)}`}
                          onClick={() => setEditing({ cat, old: { kind: g.kind, name: g.name }, name: groupLabel(cat, g.kind, g.name), stem: stemOf(g.items, g.kind), kind: g.kind! })}>
                          <EditIcon fontSize="small" />
                        </IconButton>
                      </Tooltip>
                    )}
                  </Stack>
                  <Stack direction="row" spacing={1.5} alignItems="center" useFlexGap flexWrap="wrap">
                    <TextField size="small" type="number" label="Weight (% of module)" value={g.weight || ''} placeholder="e.g. 10"
                      onChange={(e) => setGroupWeight(cat, g.kind, Number(e.target.value), g.name)} sx={{ width: 150, bgcolor: 'background.paper' }}
                      slotProps={{ inputLabel: { shrink: true }, input: { endAdornment: <Typography variant="body2" color="text.secondary">%</Typography> } }} />
                    {g.weight > 0 && <Typography variant="body2" color="text.secondary" sx={{ whiteSpace: 'nowrap', minWidth: 76 }}>= {num(g.weight / w * 100)}% of {cat}</Typography>}
                    {cat === 'CA' && (
                      <Tooltip title="The least number of items the curriculum's assessment plan asks for, e.g. a minimum of two theory tests">
                        <TextField size="small" type="number" label="Minimum items" value={g.items[0]?.groupMin ?? ''} placeholder="Any"
                          onChange={(e) => setGroupMin(cat, g.kind, e.target.value === '' ? null : Number(e.target.value), g.name)} sx={{ width: 116, bgcolor: 'background.paper' }}
                          slotProps={{ inputLabel: { shrink: true }, htmlInput: { min: 1, max: 10 } }} />
                      </Tooltip>
                    )}
                    {g.kind && (
                      <Stack direction="row" alignItems="center" sx={{ border: 1, borderColor: 'divider', borderRadius: 5, bgcolor: 'background.paper' }}>
                        <IconButton size="small" aria-label="One item fewer" disabled={g.items.length < 2 || marked(g.items[g.items.length - 1])}
                          onClick={() => removeItem(g.items[g.items.length - 1])}><RemoveIcon fontSize="small" /></IconButton>
                        <Typography variant="body2" sx={{ minWidth: 56, textAlign: 'center', fontWeight: 600 }}>{g.items.length} item{g.items.length === 1 ? '' : 's'}</Typography>
                        <IconButton size="small" aria-label="One item more" onClick={() => addItem(cat, g.kind!, g.name)}><AddIcon fontSize="small" /></IconButton>
                      </Stack>
                    )}
                  </Stack>
                </Stack>
                <Box sx={{ px: 2, pt: 1, pb: 1.25 }}>
                  <Box sx={{ display: { xs: 'none', md: 'grid' }, gridTemplateColumns: cols.md, columnGap: 1.5, pb: 0.5 }}>
                    {['NACTVET code', 'Description', 'Weight', ...(cat === 'CA' ? ['Week'] : []), 'Paper', ''].map((h) => (
                      <Typography key={h} variant="caption" color="text.secondary" sx={{ fontWeight: 600 }}>{h}</Typography>
                    ))}
                  </Box>
                  {g.items.map((c) => (
                    <Box key={c.key} sx={{ display: 'grid', gridTemplateColumns: cols, columnGap: 1.5, rowGap: 1, alignItems: 'center', py: 0.75,
                      '& + &': { borderTop: 1, borderColor: 'divider' } }}>
                      {!g.kind ? (
                        <TextField select size="small" label="Type" value="" onChange={(e) => set(c.key, { kind: e.target.value as ComponentKind, code: nextCode(items, cat, e.target.value as ComponentKind) })}>
                          {TYPES[cat].map((t) => <MenuItem key={t} value={t}>{TYPE_LABEL[cat][t]}</MenuItem>)}
                        </TextField>
                      ) : (
                        <TextField size="small" value={c.code ?? ''} onChange={(e) => set(c.key, { code: e.target.value })}
                          error={!codeKey(c.code) || items.filter((x) => x.category === cat && codeKey(x.code) === codeKey(c.code)).length > 1}
                          slotProps={{ htmlInput: { maxLength: 20, 'aria-label': 'NACTVET code', style: { fontWeight: 700 } } }} />
                      )}
                      <TextField size="small" value={c.name ?? ''} onChange={(e) => set(c.key, { name: e.target.value })} sx={{ gridColumn: { xs: 'span 2', md: 'auto' } }}
                        placeholder={g.kind ? (cat === 'CA' ? `e.g. ${TYPE_LABEL.CA[g.kind]} on wound care` : TYPE_LABEL.SE[g.kind]) : 'Description'}
                        slotProps={{ htmlInput: { 'aria-label': 'Description' } }} />
                      <Box>
                        <Chip size="small" label={`${num(Number(c.weight))}%`} title={`${num(Number(c.weight))}% of module`}
                          sx={{ fontWeight: 700, bgcolor: (t) => alpha(practical ? t.palette.secondary.main : t.palette.primary.main, 0.1) }} />
                      </Box>
                      {cat === 'CA' && (
                        <TextField size="small" type="number" value={c.plannedWeek ?? ''} placeholder="Wk" onChange={(e) => set(c.key, { plannedWeek: e.target.value === '' ? null : Number(e.target.value) })}
                          slotProps={{ htmlInput: { min: 1, max: 30, 'aria-label': 'Week' } }} />
                      )}
                      <Button size="small" variant={c.paper ? 'contained' : 'outlined'} disableElevation color={c.paper ? 'primary' : 'inherit'} startIcon={<PaperIcon fontSize="small" />}
                        onClick={() => setPaperOf(c)} sx={{ whiteSpace: 'nowrap', justifySelf: 'start', borderColor: 'divider', ...(c.paper ? {} : { color: 'text.secondary' }) }}>
                        {c.paper ? [c.paper.minutes ? `${c.paper.minutes} min` : null, c.paper.sections?.length ? `${c.paper.sections.length} sections` : null].filter(Boolean).join(' · ') || 'Paper' : 'Paper'}
                      </Button>
                      <IconButton size="small" aria-label={`Remove ${c.code}`} disabled={marked(c)} title={marked(c) ? 'It has marks' : undefined}
                        onClick={() => removeItem(c)} sx={{ justifySelf: 'end' }}><DeleteIcon fontSize="small" /></IconButton>
                    </Box>
                  ))}
                  {unequal && (
                    <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 0.5 }}>
                      <Typography variant="caption" color="warning.main">The items do not share the group's {num(g.weight)}% equally.</Typography>
                      <Button size="small" onClick={() => setGroupWeight(cat, g.kind, g.weight, g.name)}>Share equally</Button>
                    </Stack>
                  )}
                </Box>
              </Box>
            );
          })}
        </Stack>
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" alignItems="center" sx={{ mt: 1.5 }}>
          <Typography variant="caption" color="text.secondary" sx={{ mr: 0.5 }}>Add a group:</Typography>
          {TYPES[cat].filter((t) => !groups.some((g) => g.kind === t && !g.name)).map((t) => (
            <Chip key={t} icon={<AddIcon />} label={TYPE_LABEL[cat][t]} onClick={() => addItem(cat, t)} variant="outlined" clickable
              sx={{ borderStyle: 'dashed', '&:hover': { borderStyle: 'solid' } }} />
          ))}
          {/* b371: the groups the college named on its other plans */}
          {(named.data ?? []).filter((n) => n.category === cat && !groups.some((g) => g.kind === n.kind && (g.name ?? '').toLowerCase() === n.name.toLowerCase())).slice(0, 8).map((n) => (
            <Tooltip key={`${n.kind}|${n.name}`} title={`Named at this college · counts as ${TYPE_LABEL[cat][n.kind]} · code ${n.stem} I`}>
              <Chip icon={<AddIcon />} label={n.name} onClick={() => addItem(cat, n.kind, n.name, n.stem)} variant="outlined" clickable color="primary"
                sx={{ borderStyle: 'dashed', '&:hover': { borderStyle: 'solid' } }} />
            </Tooltip>
          ))}
          <Chip icon={<EditIcon />} label="New group…" variant="outlined" clickable color="primary"
            onClick={() => setEditing({ cat, name: '', stem: '', kind: TYPES[cat][0] })} />
        </Stack>
      </Box>
    );
  };

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="lg">
      <DialogTitle sx={{ pb: 1, borderBottom: 1, borderColor: 'divider' }}>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} justifyContent="space-between" alignItems={{ md: 'center' }}>
          <Box sx={{ minWidth: 0 }}>
            <Typography variant="overline" color="text.secondary" sx={{ letterSpacing: 1, lineHeight: 1.4 }}>Assessment plan</Typography>
            <Typography variant="h6" sx={{ fontWeight: 700, lineHeight: 1.25 }}>{o.code} · {o.title}</Typography>
            <Stack direction="row" spacing={0.75} useFlexGap flexWrap="wrap" alignItems="center" sx={{ mt: 0.75 }}>
              <Chip size="small" color="primary" label={`CA ${num(o.caWeight)}%`} sx={{ fontWeight: 700 }} />
              <Chip size="small" color="secondary" label={`SE ${num(o.seWeight)}%`} sx={{ fontWeight: 700 }} />
              <Chip size="small" variant="outlined" label="Marks out of 100" />
              <Chip size="small" variant="outlined" label="Pass 50% per component" />
              <Typography variant="caption" color="text.secondary">{o.regulation}</Typography>
              <Box component="button" type="button" onClick={() => setHowOpen(!howOpen)}
                sx={{ border: 0, p: 0, bgcolor: 'transparent', color: 'primary.main', cursor: 'pointer', font: 'inherit', fontSize: 12, textDecoration: 'underline' }}>
                How marks are calculated
              </Box>
            </Stack>
          </Box>
          <Stack direction="row" spacing={1} sx={{ flexShrink: 0 }}>
            <Button size="small" variant="outlined" onClick={() => suggestion.mutate()} disabled={suggestion.isPending || locked}>Load from curriculum</Button>
            <Button size="small" variant="outlined" color="inherit" onClick={(e) => setTplMenu(e.currentTarget)} disabled={locked} sx={{ borderColor: 'divider' }}>Templates</Button>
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
      </DialogTitle>
      <DialogContent sx={{ pt: '20px !important' }}>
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
        <Box sx={{ p: 2, borderRadius: 2, border: 1, borderColor: allProblems.length ? 'warning.light' : 'success.light', bgcolor: (t) => alpha(allProblems.length ? t.palette.warning.main : t.palette.success.main, 0.05), '& > .MuiStack-root + .MuiStack-root': { mt: 0.5 } }}>
          <Typography variant="subtitle2" sx={{ fontWeight: 700, mb: 0.75 }}>Checks</Typography>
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
      <DialogActions sx={{ px: 3, py: 1.5, borderTop: 1, borderColor: 'divider' }}>
        <Chip size="small" label={`Plan: ${{ DRAFT: 'draft', SUBMITTED: 'with the Head of Department', APPROVED: 'approved', RETURNED: 'returned' }[o.plan?.status ?? 'DRAFT']}`} sx={{ mr: 'auto', fontWeight: 600 }}
          color={({ DRAFT: 'default', SUBMITTED: 'info', APPROVED: 'success', RETURNED: 'warning' } as const)[o.plan?.status ?? 'DRAFT']} />
        <Button onClick={onClose}>Cancel</Button>
        <Button disabled={locked || allProblems.length > 0 || save.isPending} onClick={() => save.mutate(false)}>Save draft</Button>
        {!o.plan?.canDecide && <Button variant="contained" disabled={locked || allProblems.length > 0 || save.isPending} onClick={() => save.mutate(true)}>Save and submit to HoD</Button>}
      </DialogActions>
      {editing && <GroupDialog e={editing} taken={groupsOf(items, editing.cat).filter((g) => !(editing.old && g.kind === editing.old.kind && g.name === editing.old.name))}
        onClose={() => setEditing(null)} onDone={applyGroup} />}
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

/**
 * b371: a group named or changed: what it is called (Seminar presentation, Quiz), the code its items take (SEM → SEM I, SEM II) and the
 * type it counts as, which says whether it is theory or practical and how its marks are weighted as before.
 */
function GroupDialog({ e, taken, onClose, onDone }: { e: GroupEdit; taken: { kind: ComponentKind | null; name: string | null; items: { code?: string | null }[] }[];
  onClose: () => void; onDone: (e: GroupEdit) => void }) {
  const [f, setF] = useState(e);
  const [stemTouched, setStemTouched] = useState(!!e.old);
  const name = f.name.trim();
  const stem = f.stem.trim();
  const sameName = taken.some((g) => g.kind && groupLabel(f.cat, g.kind, g.name).toLowerCase() === name.toLowerCase());
  const sameStem = !!stem && taken.some((g) => g.kind && codeKey(stemOf(g.items, g.kind)) === codeKey(stem));
  // a code stem from the name: Seminar presentation → SP, Quiz → QZ
  const stemFrom = (n: string) => {
    const w = n.trim().split(/\s+/).filter((x) => x && !/^(of|and|the|for|in|a|an|on)$/i.test(x));
    if (!w.length) return '';
    return (w.length === 1 ? w[0].replace(/[aeiou]/gi, '').slice(0, 3) || w[0].slice(0, 3) : w.map((x) => x[0]).join('')).toUpperCase().slice(0, 6);
  };
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{e.old ? 'Change the group' : `New group in ${e.cat === 'CA' ? 'coursework (CA)' : 'the examination (SE)'}`}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField label="Group name" value={f.name} autoFocus placeholder="e.g. Seminar presentation"
            onChange={(x) => setF({ ...f, name: x.target.value, stem: stemTouched ? f.stem : stemFrom(x.target.value) })}
            error={sameName} helperText={sameName ? 'The plan has a group of that name already' : 'As it appears on the plan and the mark sheets'} />
          <TextField label="NACTVET code" value={f.stem} onChange={(x) => { setStemTouched(true); setF({ ...f, stem: x.target.value.replace(/[^A-Za-z]/g, '').slice(0, 8) }); }}
            error={sameStem} helperText={sameStem ? 'Another group uses this code' : `Its items are numbered ${stem || '…'} I, ${stem || '…'} II as on NACTVET's Form 2`}
            slotProps={{ htmlInput: { style: { fontFamily: 'monospace', fontWeight: 700 } } }} />
          <TextField select label="Counts as" value={f.kind} onChange={(x) => setF({ ...f, kind: x.target.value as ComponentKind })}
            helperText={isPractical(f.kind) ? 'Practical: counts in the practical share of the module' : 'Theory: counts in the theory share of the module'}>
            {TYPES[f.cat].map((t) => <MenuItem key={t} value={t}>{TYPE_LABEL[f.cat][t]} ({isPractical(t) ? 'practical' : 'theory'})</MenuItem>)}
          </TextField>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!name || !stem || sameName || sameStem} onClick={() => onDone({ ...f, name, stem })}>{e.old ? 'Change' : 'Add the group'}</Button>
      </DialogActions>
    </Dialog>
  );
}
