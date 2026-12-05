import AddIcon from '@mui/icons-material/Add';
import CheckCircleIcon from '@mui/icons-material/CheckCircleOutline';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import WarningIcon from '@mui/icons-material/ReportProblemOutlined';
import {
  Alert, Box, Button, Chip, Collapse, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, Menu, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { api } from '../../api/client';
import type { AssessmentComponent, ComponentKind, Offering, PlanSuggestion, PlanTemplate } from '../../api/types';
import { useSession } from '../../auth/session';
import { ErrorAlert } from '../../components/common';
import {
  CODE_STEM, type Category, codeKey, contribution, example, isPractical, nextCode, planChecks, split, sumOf, toTotalWeights, toWithin, TYPE_LABEL, TYPES,
} from './assessmentPlan';

const staff = { realm: 'staff' as const };
const num = (n?: number | null) => (n == null ? '—' : Number(n).toLocaleString('en-GB', { maximumFractionDigits: 2 }));
const TEMPLATE_ROLES = ['INSTITUTION_ADMIN', 'EXAMINATIONS_OFFICER', 'HEAD_OF_DEPARTMENT', 'DEPUTY_PRINCIPAL_ACADEMIC'];

/** A component as the dialog edits it: weight is its percentage of CA or of SE. */
type Row = AssessmentComponent & { key: number };

let seq = 1;

/**
 * b213: a module's assessment plan as its curriculum sets it (HTI Examination Guidelines 2.3; NACTVET Form 2). Components are grouped
 * by type, each with NACTVET's item code (WR I, WR II, Assgm I, PR I ...), its percentage of CA or SE and, for coursework, the week
 * it is planned for. Marks are entered out of 100 and weighted by the system; the minimum pass is 50%. The lecturer submits the plan
 * to the Head of Department, who approves it before marks are entered.
 */
export default function PlanDialog({ o, onClose, onSaved }: { o: Offering; onClose: () => void; onSaved: (x: Offering) => void }) {
  const { user } = useSession();
  const canTemplate = (user('staff')?.roles ?? []).some((r) => TEMPLATE_ROLES.includes(r));
  const partWeight = (cat: string) => Number(cat === 'CA' ? o.caWeight : o.seWeight);
  const marked = (c: AssessmentComponent) => c.id != null && o.rows.some((r) => { const x = r.scores[String(c.id)]; return !!x && (x.absent || x.score != null); });
  const [items, setItems] = useState<Row[]>(toWithin(o.components.map((c) => ({ ...c, key: seq++ })), Number(o.caWeight), Number(o.seWeight)));
  const [notes, setNotes] = useState<string[]>([]);
  const [howOpen, setHowOpen] = useState(false);
  const [tplMenu, setTplMenu] = useState<HTMLElement | null>(null);
  const [tplName, setTplName] = useState<string | null>(null);
  const [focusKey, setFocusKey] = useState<number | null>(null);
  // the curriculum's examination has a practical paper (known once the plan is loaded from the curriculum)
  const [practicalPaper, setPracticalPaper] = useState(false);
  const { problems, checks } = useMemo(() => planChecks(items, {
    caWeight: Number(o.caWeight), seWeight: Number(o.seWeight), practicalPaper, semesterStart: o.plan?.semesterStart, examStart: o.plan?.examStart,
  }), [items, o, practicalPaper]);
  const ex = example(70, Number(o.caWeight), Number(o.seWeight));
  const locked = o.plan?.status === 'SUBMITTED' && !o.plan?.canDecide;

  const suggestion = useMutation({
    mutationFn: () => api<PlanSuggestion>(`/api/exams/offerings/${o.id}/plan/suggestion`, staff),
    onSuccess: (s) => {
      setItems(toWithin(s.components.map((c) => ({ ...c, key: seq++ })), Number(o.caWeight), Number(o.seWeight)));
      setNotes(s.notes);
      setPracticalPaper(s.components.some((c) => c.category === 'SE' && isPractical(c.kind)));
    },
  });
  const templates = useQuery({ queryKey: ['staff', 'plan-templates'], queryFn: () => api<PlanTemplate[]>('/api/exams/plan-templates', staff) });
  const saveTemplate = useMutation({
    mutationFn: (name: string) => api<PlanTemplate[]>('/api/exams/plan-templates', {
      ...staff, method: 'POST', body: {
        name, items: items.map((c) => ({ category: c.category, kind: c.kind, code: c.code, name: c.name || undefined, share: Number(c.weight), plannedWeek: c.plannedWeek || null })),
      },
    }),
    onSuccess: () => { setTplName(null); templates.refetch(); },
  });
  const save = useMutation({
    mutationFn: async (submit: boolean) => {
      const totals = toTotalWeights(items, Number(o.caWeight), Number(o.seWeight));
      let x = await api<Offering>(`/api/exams/offerings/${o.id}/plan`, {
        ...staff, method: 'PUT', body: {
          components: items.map((c, k) => ({
            id: c.id ?? null, category: c.category, kind: c.kind, code: (c.code ?? '').trim(), name: (c.name ?? '').trim() || null, weight: totals[k],
            maxScore: marked(c) ? Number(c.maxScore) : 100, plannedWeek: c.plannedWeek ? Number(c.plannedWeek) : null,
          })),
        },
      });
      if (submit) x = await api<Offering>(`/api/exams/offerings/${o.id}/plan/submit`, { ...staff, method: 'POST' });
      return x;
    },
    onSuccess: onSaved,
  });

  const set = (key: number, patch: Partial<Row>) => setItems(items.map((c) => (c.key === key ? { ...c, ...patch } : c)));
  const add = (cat: Category, kind: ComponentKind) => {
    const left = Math.max(0, Math.round((100 - sumOf(items, cat)) * 100) / 100);
    const row: Row = { key: seq++, category: cat, kind, code: nextCode(items, cat, kind), name: '', weight: (left || '') as unknown as number, maxScore: 100, passMark: 50 };
    const lastOfType = items.map((c, i) => (c.category === cat && c.kind === kind ? i : -1)).filter((i) => i >= 0).pop();
    const lastOfCat = items.map((c, i) => (c.category === cat ? i : -1)).filter((i) => i >= 0).pop();
    const at = (lastOfType ?? lastOfCat ?? (cat === 'CA' ? -1 : items.length - 1)) + 1;
    const copy = [...items];
    copy.splice(at, 0, row);
    setItems(copy);
    setFocusKey(row.key);
  };
  const applyTemplate = (t: PlanTemplate) => {
    setItems(t.items.map((i) => ({ key: seq++, category: i.category, kind: i.kind, code: i.code ?? '', name: i.name ?? '', weight: Number(i.share), maxScore: 100, passMark: 50, plannedWeek: i.plannedWeek ?? null })));
    setNotes([`From the template "${t.name}"`]);
    setTplMenu(null);
  };

  const part = (cat: Category) => {
    const w = partWeight(cat);
    if (w <= 0) return null;
    const rows = items.filter((c) => c.category === cat);
    const kinds = TYPES[cat].filter((k) => rows.some((r) => r.kind === k));
    const untyped = rows.filter((r) => !r.kind);
    const sp = split(items, cat);
    return (
      <Box sx={{ mb: 2.5 }}>
        <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'baseline' }} sx={{ pb: 0.5, mb: 1, borderBottom: 2, borderColor: cat === 'CA' ? 'primary.main' : 'secondary.main' }}>
          <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>{cat === 'CA' ? 'Coursework (CA)' : 'Semester examination (SE)'} · {num(w)}%</Typography>
          <Typography variant="caption" color={sumOf(items, cat) === 100 ? 'text.secondary' : 'warning.main'}>
            {kinds.map((k) => `${TYPE_LABEL[cat][k]} ${num(sumOf(rows.filter((r) => r.kind === k), cat))}%`).join(' · ') || 'No components yet'}
            {sp.practical > 0 && sp.theory > 0 && ` (theory ${num(sp.theory)}%, practical ${num(sp.practical)}%)`}
            {sumOf(items, cat) !== 100 && ` · ${num(sumOf(items, cat))}% of 100%`}
          </Typography>
        </Stack>
        {[...kinds.map((k) => ({ k: k as ComponentKind | null, rs: rows.filter((r) => r.kind === k) })), ...(untyped.length ? [{ k: null, rs: untyped }] : [])].map(({ k, rs }) => (
          <Box key={k ?? 'none'} sx={{ mb: 1 }}>
            <Typography variant="caption" sx={{ fontWeight: 700, color: 'text.secondary', textTransform: 'uppercase', letterSpacing: 0.4 }}>
              {k ? `${TYPE_LABEL[cat][k]} · ${CODE_STEM[k]} · ${num(sumOf(rs, cat))}% of ${cat}` : 'Type not set'}
            </Typography>
            <Stack spacing={1.25} sx={{ mt: 1 }}>
              {rs.map((c) => (
                <Stack key={c.key} direction={{ xs: 'column', md: 'row' }} spacing={1} alignItems={{ md: 'center' }}>
                  {!k && (
                    <TextField select size="small" label="Type" value="" onChange={(e) => set(c.key, { kind: e.target.value as ComponentKind, code: nextCode(items, cat, e.target.value as ComponentKind) })}
                      sx={{ width: { md: 170 } }}>{TYPES[cat].map((t) => <MenuItem key={t} value={t}>{TYPE_LABEL[cat][t]}</MenuItem>)}</TextField>
                  )}
                  <TextField size="small" label="NACTVET code" value={c.code ?? ''} onChange={(e) => set(c.key, { code: e.target.value })} sx={{ width: { md: 130 } }}
                    error={!codeKey(c.code) || items.filter((x) => x.category === cat && codeKey(x.code) === codeKey(c.code)).length > 1}
                    slotProps={{ inputLabel: { shrink: true }, htmlInput: { maxLength: 20, style: { fontWeight: 700 } } }} />
                  <TextField size="small" label="Description" value={c.name ?? ''} onChange={(e) => set(c.key, { name: e.target.value })} sx={{ flex: 1, minWidth: 160 }}
                    autoFocus={focusKey === c.key}
                    placeholder={k ? (cat === 'CA' ? `e.g. ${TYPE_LABEL.CA[k]} on wound care` : TYPE_LABEL.SE[k]) : ''} slotProps={{ inputLabel: { shrink: true } }} />
                  <TextField size="small" type="number" label={`% of ${cat}`} value={c.weight} placeholder="e.g. 25" onChange={(e) => set(c.key, { weight: e.target.value as unknown as number })}
                    sx={{ width: { md: 170 } }} slotProps={{ inputLabel: { shrink: true }, input: { endAdornment: Number(c.weight) > 0
                      ? <Typography variant="caption" color="text.secondary" sx={{ whiteSpace: 'nowrap' }}>= {num(Number(c.weight) * w / 100)} of 100</Typography> : undefined } }} />
                  {cat === 'CA' && (
                    <TextField size="small" type="number" label="Week" value={c.plannedWeek ?? ''} placeholder="e.g. 6" onChange={(e) => set(c.key, { plannedWeek: e.target.value === '' ? null : Number(e.target.value) })}
                      sx={{ width: { md: 85 } }} slotProps={{ inputLabel: { shrink: true }, htmlInput: { min: 1, max: 30 } }} />
                  )}
                  <IconButton aria-label={`Remove ${c.code}`} disabled={marked(c)} title={marked(c) ? 'It has marks' : undefined}
                    onClick={() => setItems(items.filter((x) => x.key !== c.key))}><DeleteIcon fontSize="small" /></IconButton>
                </Stack>
              ))}
            </Stack>
          </Box>
        ))}
        <Stack direction="row" spacing={0.75} useFlexGap flexWrap="wrap" sx={{ mt: 1 }}>
          {TYPES[cat].map((t) => <Button key={t} size="small" variant="outlined" startIcon={<AddIcon />} onClick={() => add(cat, t)}>{TYPE_LABEL[cat][t]}</Button>)}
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
            CA {num(o.caWeight)}% · SE {num(o.seWeight)}% ({o.regulation}) · marks out of 100 · every component: minimum pass 50%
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
              {canTemplate && <MenuItem onClick={() => { setTplMenu(null); setTplName(`${o.code} plan`); }} disabled={problems.length > 0}>Save this plan as a template…</MenuItem>}
            </Menu>
          </Stack>
        </Stack>
        <Collapse in={howOpen}>
          <Alert severity="info" sx={{ mb: 2 }}>
            Each component is marked out of 100. The system weights the mark by the component's percentage of CA or SE and by the CA or SE weight:
            75 on a component of 50% of CA counts 75 × 50% × {num(o.caWeight)}% = {num(contribution(75, 50, Number(o.caWeight)))} towards the total.
            A student must reach 50 on every component, and the regulations' CA and SE pass marks ({num(o.caPassMark)} and {num(o.sePassMark)}), to pass.
            Theory tests, assignments and projects make up the theory component; oral, practical, clinical, field work and logbooks the practical component.
          </Alert>
        </Collapse>
        {o.plan?.status === 'RETURNED' && o.plan.note && <Alert severity="warning" sx={{ mb: 2 }}><strong>Returned by {o.plan.decidedByName}:</strong> {o.plan.note}</Alert>}
        {locked && <Alert severity="info" sx={{ mb: 2 }}>The plan is with the Head of Department. It can change once approved or returned.</Alert>}
        {notes.length > 0 && <Alert severity="info" sx={{ mb: 2 }} onClose={() => setNotes([])}>{notes.map((n) => <div key={n}>{n}</div>)}</Alert>}
        {part('CA')}
        {part('SE')}
        <Box sx={{ p: 1.5, borderRadius: 1, bgcolor: 'action.hover' }}>
          {problems.map((p) => <Stack key={p} direction="row" spacing={1} alignItems="center"><WarningIcon fontSize="small" color="warning" /><Typography variant="body2">{p}</Typography></Stack>)}
          {checks.map((c) => <Stack key={c.text} direction="row" spacing={1} alignItems="center">{c.ok ? <CheckCircleIcon fontSize="small" color="success" /> : <WarningIcon fontSize="small" color="warning" />}<Typography variant="body2">{c.text}</Typography></Stack>)}
          {!problems.length && <Stack direction="row" spacing={1} alignItems="center"><CheckCircleIcon fontSize="small" color="success" /><Typography variant="body2">CA and SE components each make 100%; every component has its type and code</Typography></Stack>}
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
        <Button disabled={locked || problems.length > 0 || save.isPending} onClick={() => save.mutate(false)}>Save draft</Button>
        {!o.plan?.canDecide && <Button variant="contained" disabled={locked || problems.length > 0 || save.isPending} onClick={() => save.mutate(true)}>Save and submit to HoD</Button>}
      </DialogActions>
    </Dialog>
  );
}
