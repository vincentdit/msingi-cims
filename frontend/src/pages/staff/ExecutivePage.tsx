import FlagIcon from '@mui/icons-material/FlagOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, LinearProgress, MenuItem, Stack, Tab, Table, TableCell, TableContainer, TableHead,
  TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { Responsible, WaitingStrip, type Person, type Pipeline, type Stage } from '../../components/WaitingFor';
import Tooltip from '@mui/material/Tooltip';
import Dialog from '@mui/material/Dialog';
import DialogActions from '@mui/material/DialogActions';
import DialogContent from '@mui/material/DialogContent';
import DialogTitle from '@mui/material/DialogTitle';
import { MSINGI_CATEGORIES, STATUS_LABEL, SuggestionCard, SuggestionsBox, type Suggestion } from '../../components/SuggestionsBox';
import { api, download, formatDate } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import Checkbox from '@mui/material/Checkbox';
import FormControlLabel from '@mui/material/FormControlLabel';
import { StaffLink } from '../../components/StaffLink';

/** b147: the executives module - the Principal's page: key figures against the year's targets, and what needs attention. */
const staff = { realm: 'staff' as const };

interface Year { id: number; code: string; current: boolean }
interface Kpi {
  key: string; label: string; unit: 'NUMBER' | 'PERCENT' | 'TZS'; lowerIsBetter: boolean; hint: string;
  actual?: number | null; target?: number | null; note?: string | null; status: 'GREEN' | 'AMBER' | 'RED' | 'NONE';
}
interface Attention { key: string; title: string; count: number; detail: string; link: string; severity: 'error' | 'warning' | 'info' }
interface Dashboard {
  year?: Year; years: Year[]; kpis: Kpi[]; attention: Attention[]; strategicPlan?: { title: string; approvedOn: string; reviewDueOn?: string } | null;
  targetsSet: number; canSetTargets: boolean;
}

const COLOR = { GREEN: 'success', AMBER: 'warning', RED: 'error', NONE: 'default' } as const;
const WORD = { GREEN: 'On target', AMBER: 'Close to target', RED: 'Below target', NONE: 'No target' } as const;
const LOWER_WORD = { GREEN: 'Within target', AMBER: 'Close to target', RED: 'Above target', NONE: 'No target' } as const;

export function fmt(v: number | null | undefined, unit: Kpi['unit']) {
  if (v == null) return '—';
  if (unit === 'PERCENT') return `${Number(v).toLocaleString('en-GB', { maximumFractionDigits: 1 })}%`;
  if (unit === 'TZS') return `TZS ${Number(v).toLocaleString('en-GB', { maximumFractionDigits: 0 })}`;
  return Number(v).toLocaleString('en-GB', { maximumFractionDigits: 0 });
}

export default function ExecutivePage() {
  const [yearId, setYearId] = useState<number | ''>('');
  const [params] = useSearchParams();
  const [tab, setTab] = useState(params.get('tab') === 'suggestions' ? 4 : 0);
  useEffect(() => { if (params.get('tab') === 'suggestions') setTab(4); }, [params]);
  const q = useQuery({
    queryKey: ['executive', yearId],
    queryFn: () => api<Dashboard>(`/api/executive${yearId ? `?academicYearId=${yearId}` : ''}`, staff),
  });
  const d = q.data;
  return (
    <Box>
      <PageTitle title="Executive" subtitle="The institution's key figures for the year against the targets set from the strategic plan, and what needs your attention." />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }} sx={{ mb: 2 }}>
        {d && (
          <TextField select size="small" label="Academic year" value={yearId || d.year?.id || ''} onChange={(e) => setYearId(Number(e.target.value))} sx={{ minWidth: 180 }}>
            {d.years.map((y) => <MenuItem key={y.id} value={y.id}>{y.code}{y.current ? ' (current)' : ''}</MenuItem>)}
          </TextField>
        )}
        {d?.strategicPlan && (
          <Typography variant="body2" color="text.secondary">
            {`Strategic plan: ${d.strategicPlan.title}, approved ${formatDate(d.strategicPlan.approvedOn)}${d.strategicPlan.reviewDueOn ? `, review due ${formatDate(d.strategicPlan.reviewDueOn)}` : ''}`}
          </Typography>
        )}
      </Stack>
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }} variant="scrollable">
        <Tab label="Key figures" /><Tab label={`Needs attention${d?.attention.length ? ` (${d.attention.length})` : ''}`} /><Tab label="Targets" /><Tab label="Reports and briefing" /><Tab label="Suggestions" /><Tab label="Waiting for sign-off" />
      </Tabs>
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {d && tab === 0 && <Figures d={d} toTargets={() => setTab(2)} />}
      {d && tab === 1 && <AttentionList items={d.attention} />}
      {d && tab === 2 && <Targets d={d} />}
      {d && tab === 3 && <Reports d={d} />}
      {d && tab === 4 && <ExecSuggestions canAnswer={d.canSetTargets} />}
      {d && tab === 5 && <ExecSignoffs />}
    </Box>
  );
}

function Figures({ d, toTargets }: { d: Dashboard; toTargets: () => void }) {
  const counts = { GREEN: 0, AMBER: 0, RED: 0 };
  d.kpis.forEach((k) => { if (k.status !== 'NONE') counts[k.status] += 1; });
  return (
    <Stack spacing={2}>
      {d.targetsSet === 0 ? (
        <Alert severity="info" action={d.canSetTargets ? <Button size="small" onClick={toTargets}>Set targets</Button> : undefined}>
          No targets are set for {d.year?.code ?? 'the year'}: the figures show without a comparison.
        </Alert>
      ) : (
        <Stack direction="row" spacing={1}>
          <Chip color="success" label={`${counts.GREEN} on target`} />
          <Chip color="warning" label={`${counts.AMBER} close`} />
          <Chip color="error" label={`${counts.RED} below`} />
        </Stack>
      )}
      <Grid container spacing={2}>
        {d.kpis.map((k) => {
          const progress = k.actual != null && k.target ? Math.min(100, (Number(k.actual) / Number(k.target)) * 100) : null;
          return (
            <Grid key={k.key} size={{ xs: 12, sm: 6, md: 4 }}>
              <Card sx={{ height: '100%' }}>
                <CardContent>
                  <Stack direction="row" justifyContent="space-between" alignItems="flex-start" spacing={1}>
                    <Typography variant="body2" color="text.secondary">{k.label}</Typography>
                    {k.status !== 'NONE' && <Chip size="small" color={COLOR[k.status]} label={(k.lowerIsBetter ? LOWER_WORD : WORD)[k.status]} />}
                  </Stack>
                  <Typography variant="h5" fontWeight={700} sx={{ my: 0.5 }}>{fmt(k.actual, k.unit)}</Typography>
                  {k.target != null && (
                    <>
                      {progress != null && !k.lowerIsBetter && <LinearProgress variant="determinate" value={progress} color={k.status === 'NONE' ? 'inherit' : COLOR[k.status] as 'success'} sx={{ mb: 0.75 }} />}
                      <Typography variant="caption" color="text.secondary">{`Target ${fmt(k.target, k.unit)}${k.note ? ` · ${k.note}` : ''}`}</Typography>
                    </>
                  )}
                  <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 0.5 }}>{k.actual == null ? `No figure yet: ${k.hint.toLowerCase()}` : k.hint}</Typography>
                </CardContent>
              </Card>
            </Grid>
          );
        })}
      </Grid>
    </Stack>
  );
}

function AttentionList({ items }: { items: Attention[] }) {
  if (!items.length) return <Alert severity="success">Nothing needs your attention right now.</Alert>;
  return (
    <Stack spacing={1.5}>
      {items.map((a) => (
        <Alert key={a.key} severity={a.severity} icon={<FlagIcon />}
          action={<Button size="small" component={StaffLink} to={a.link}>Open</Button>}>
          <Typography variant="body2" fontWeight={700}>{`${a.title}: ${a.count.toLocaleString('en-GB')}`}</Typography>
          <Typography variant="body2">{a.detail}</Typography>
        </Alert>
      ))}
    </Stack>
  );
}

function Targets({ d }: { d: Dashboard }) {
  const qc = useQueryClient();
  const [rows, setRows] = useState<Record<string, { target: string; note: string }>>({});
  useEffect(() => {
    const r: Record<string, { target: string; note: string }> = {};
    d.kpis.forEach((k) => { r[k.key] = { target: k.target == null ? '' : String(k.target), note: k.note ?? '' }; });
    setRows(r);
  }, [d]);
  const save = useMutation({
    mutationFn: () => api<Dashboard>(`/api/executive/targets?academicYearId=${d.year?.id}`, {
      ...staff, method: 'PUT',
      body: d.kpis.map((k) => ({ kpi: k.key, target: rows[k.key]?.target === '' ? null : Number(rows[k.key]?.target), note: rows[k.key]?.note || null })),
    }),
    onSuccess: (x) => { qc.setQueryData(['executive', d.year?.id], x); qc.invalidateQueries({ queryKey: ['executive'] }); },
  });
  if (!d.year) return <Alert severity="info">Set up an academic year first.</Alert>;
  return (
    <Card>
      <CardContent sx={{ pb: 0 }}>
        <Typography variant="body2" color="text.secondary">
          {`Targets for ${d.year.code}, from the strategic plan. Leave a target empty to track the figure without one. ${d.canSetTargets ? '' : 'Only the Principal or the administrator changes them.'}`}
        </Typography>
      </CardContent>
      <TableContainer>
        <Table size="small">
          <TableHead><TableRow><TableCell>Figure</TableCell><TableCell align="right">Now</TableCell><TableCell>Target</TableCell><TableCell>Note</TableCell></TableRow></TableHead>
          <TableBody>
            {d.kpis.map((k) => (
              <TableRow key={k.key}>
                <TableCell><Typography variant="body2" fontWeight={600}>{k.label}</Typography><Typography variant="caption" color="text.secondary">{k.hint}</Typography></TableCell>
                <TableCell align="right">{fmt(k.actual, k.unit)}</TableCell>
                <TableCell sx={{ width: 170 }}>
                  <TextField size="small" type="number" disabled={!d.canSetTargets} value={rows[k.key]?.target ?? ''}
                    onChange={(e) => setRows({ ...rows, [k.key]: { ...rows[k.key], target: e.target.value } })}
                    slotProps={{ input: { endAdornment: k.unit === 'PERCENT' ? '%' : undefined, startAdornment: k.unit === 'TZS' ? 'TZS ' : undefined } }} />
                </TableCell>
                <TableCell sx={{ minWidth: 200 }}>
                  <TextField size="small" fullWidth disabled={!d.canSetTargets} value={rows[k.key]?.note ?? ''} inputProps={{ maxLength: 300 }}
                    placeholder={k.lowerIsBetter ? 'At most' : 'e.g. Strategic plan objective 2.1'}
                    onChange={(e) => setRows({ ...rows, [k.key]: { ...rows[k.key], note: e.target.value } })} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
      {d.canSetTargets && (
        <CardContent>
          <ErrorAlert error={save.error} />
          <Box sx={{ textAlign: 'right' }}><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save targets</Button></Box>
        </CardContent>
      )}
    </Card>
  );
}

interface Briefing {
  enabled: boolean; dayOfWeek: number; sendHour: number; sms: boolean; includeManagement: boolean;
  lastSentAt?: string | null; lastStatus?: string | null; updatedByName?: string | null; recipients: string[];
}
const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

/** b148: the board report as PDF or Excel, and the weekly briefing to the Principal by email (with the report) and SMS. */
function Reports({ d }: { d: Dashboard }) {
  const qc = useQueryClient();
  const [error, setError] = useState<unknown>(null);
  const q = useQuery({ queryKey: ['executive-briefing'], queryFn: () => api<Briefing>('/api/executive/briefing', staff) });
  const [b, setB] = useState<Briefing | null>(null);
  useEffect(() => { if (q.data) setB(q.data); }, [q.data]);
  const save = useMutation({
    mutationFn: () => api<Briefing>('/api/executive/briefing', { ...staff, method: 'PUT', body: b }),
    onSuccess: (x) => qc.setQueryData(['executive-briefing'], x),
  });
  const send = useMutation({
    mutationFn: () => api<Briefing>('/api/executive/briefing/send', { ...staff, method: 'POST' }),
    onSuccess: (x) => qc.setQueryData(['executive-briefing'], x),
  });
  const year = d.year ? `?academicYearId=${d.year.id}` : '';
  const file = d.year ? `-${d.year.code.replace('/', '-')}` : '';
  const get = (ext: 'pdf' | 'xlsx') => download(`/api/executive/report.${ext}${year}`, 'staff', `executive-report${file}.${ext}`).catch(setError);
  return (
    <Stack spacing={2}>
      <Card>
        <CardContent>
          <Typography variant="h6" gutterBottom>Board report</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            {`For the Governing Board and management meetings: the key figures for ${d.year?.code ?? 'the year'} against the targets, what needs attention, and the figures by programme.`}
          </Typography>
          <ErrorAlert error={error} />
          <Stack direction="row" spacing={1}>
            <Button variant="contained" onClick={() => { setError(null); get('pdf'); }}>Download PDF</Button>
            <Button variant="outlined" onClick={() => { setError(null); get('xlsx'); }}>Download Excel</Button>
          </Stack>
        </CardContent>
      </Card>
      <Card>
        <CardContent>
          <Typography variant="h6" gutterBottom>Weekly briefing</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Once a week the Principal gets the key figures and what needs attention by email, with the board report attached, and a short SMS (from the institution's SMS bundle).
          </Typography>
          <ErrorAlert error={q.error ?? save.error ?? send.error} />
          {q.isLoading && <Loading />}
          {b && (
            <Stack spacing={2}>
              <FormControlLabel control={<Checkbox checked={b.enabled} disabled={!d.canSetTargets} onChange={(e) => setB({ ...b, enabled: e.target.checked })} />} label="Send the weekly briefing" />
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                <TextField select size="small" label="Day" value={b.dayOfWeek} disabled={!d.canSetTargets || !b.enabled} sx={{ minWidth: 160 }}
                  onChange={(e) => setB({ ...b, dayOfWeek: Number(e.target.value) })}>
                  {DAYS.map((x, i) => <MenuItem key={x} value={i + 1}>{x}</MenuItem>)}
                </TextField>
                <TextField select size="small" label="From" value={b.sendHour} disabled={!d.canSetTargets || !b.enabled} sx={{ minWidth: 120 }}
                  onChange={(e) => setB({ ...b, sendHour: Number(e.target.value) })}>
                  {Array.from({ length: 16 }, (_, i) => i + 5).map((h) => <MenuItem key={h} value={h}>{`${String(h).padStart(2, '0')}:00`}</MenuItem>)}
                </TextField>
              </Stack>
              <FormControlLabel control={<Checkbox checked={b.sms} disabled={!d.canSetTargets || !b.enabled} onChange={(e) => setB({ ...b, sms: e.target.checked })} />} label="Also send a short SMS" />
              <FormControlLabel control={<Checkbox checked={b.includeManagement} disabled={!d.canSetTargets || !b.enabled} onChange={(e) => setB({ ...b, includeManagement: e.target.checked })} />}
                label="Also send it to Management (view only) staff" />
              <Typography variant="body2">
                {`Goes to: ${q.data?.recipients.length ? q.data.recipients.join(', ') : 'nobody yet — give the head of the institution the Principal role under Users.'}`}
              </Typography>
              {q.data?.lastStatus && <Typography variant="body2" color="text.secondary">{`Last: ${q.data.lastStatus}`}</Typography>}
              {d.canSetTargets ? (
                <Stack direction="row" spacing={1} justifyContent="flex-end">
                  <Button variant="outlined" disabled={send.isPending} onClick={() => send.mutate()}>Send now</Button>
                  <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
                </Stack>
              ) : <Typography variant="caption" color="text.secondary">Only the Principal or the administrator changes the briefing.</Typography>}
            </Stack>
          )}
        </CardContent>
      </Card>
    </Stack>
  );
}

/**
 * b155: suggestions from staff, students and families to management, answered by the Principal or the administrator; and the
 * college's own suggestions to Msingi Technologies.
 */
function ExecSuggestions({ canAnswer }: { canAnswer: boolean }) {
  const qc = useQueryClient();
  const [status, setStatus] = useState<string>('OPEN');
  const q = useQuery({ queryKey: ['executive-suggestions'], queryFn: () => api<{ rows: Suggestion[]; counts: Record<string, number> }>('/api/executive/suggestions', staff) });
  const [answering, setAnswering] = useState<Suggestion | null>(null);
  const [next, setNext] = useState<Suggestion['status']>('ANSWERED');
  const [text, setText] = useState('');
  const answer = useMutation({
    mutationFn: () => api<Suggestion>(`/api/executive/suggestions/${answering!.id}`, { ...staff, method: 'PUT', body: { status: next, response: text } }),
    onSuccess: () => { setAnswering(null); qc.invalidateQueries({ queryKey: ['executive-suggestions'] }); qc.invalidateQueries({ queryKey: ['executive'] }); },
  });
  const rows = (q.data?.rows ?? []).filter((r) => status === 'ALL' || (status === 'OPEN' ? r.status === 'NEW' || r.status === 'IN_REVIEW' : r.status === status));
  const c = q.data?.counts ?? {};
  const open = (s: Suggestion) => { setAnswering(s); setNext(s.status === 'NEW' ? 'ANSWERED' : s.status); setText(s.response ?? ''); answer.reset(); };
  return (
    <Stack spacing={3}>
      <Box>
        <Typography variant="h6" gutterBottom>From staff, students and families</Typography>
        <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
          {([['OPEN', `Waiting (${(c.NEW ?? 0) + (c.IN_REVIEW ?? 0)})`], ['ANSWERED', `Answered (${c.ANSWERED ?? 0})`], ['CLOSED', `Closed (${c.CLOSED ?? 0})`], ['ALL', 'All']] as const)
            .map(([k, l]) => <Chip key={k} label={l} color={status === k ? 'primary' : 'default'} onClick={() => setStatus(k)} />)}
        </Stack>
        <ErrorAlert error={q.error} />
        {q.isLoading && <Loading />}
        {q.data && rows.length === 0 && <Typography variant="body2" color="text.secondary">No suggestions here.</Typography>}
        <Stack spacing={1.5}>
          {rows.map((s) => (
            <SuggestionCard key={s.id} s={s} showFrom
              action={canAnswer ? <Button size="small" variant={s.status === 'NEW' || s.status === 'IN_REVIEW' ? 'contained' : 'outlined'} onClick={() => open(s)}>
                {s.response ? 'Change answer' : 'Answer'}</Button> : undefined} />
          ))}
        </Stack>
        {!canAnswer && <Typography variant="caption" color="text.secondary">Only the Principal or the administrator answers suggestions.</Typography>}
      </Box>
      <Box>
        <Typography variant="h6" gutterBottom>To Msingi Technologies</Typography>
        <SuggestionsBox realm="staff" sendPath="/api/executive/suggestions-to-msingi" listPath="/api/executive/suggestions-to-msingi" categories={MSINGI_CATEGORIES}
          allowAnonymous={false} to="Msingi Technologies"
          intro="Suggest how CIMS, its training or Msingi's support could serve the college better. Msingi Technologies answers here; all the college's executives see the answers." />
      </Box>
      <Dialog open={!!answering} onClose={() => setAnswering(null)} maxWidth="sm" fullWidth>
        <DialogTitle>{answering ? `${answering.refNo}: ${answering.subject}` : ''}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', mb: 2 }} color="text.secondary">{answering?.body}</Typography>
          <ErrorAlert error={answer.error} />
          <Stack spacing={2}>
            <TextField select size="small" label="Status" value={next} onChange={(e) => setNext(e.target.value as Suggestion['status'])} sx={{ maxWidth: 240 }}>
              {(['IN_REVIEW', 'ANSWERED', 'CLOSED'] as const).map((k) => <MenuItem key={k} value={k}>{STATUS_LABEL[k]}</MenuItem>)}
            </TextField>
            <TextField label="Answer the sender will read" multiline minRows={4} value={text} onChange={(e) => setText(e.target.value)} inputProps={{ maxLength: 4000 }}
              helperText={next === 'ANSWERED' ? 'Needed to mark it answered.' : 'Optional.'} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setAnswering(null)}>Cancel</Button>
          <Button variant="contained" disabled={answer.isPending || (next === 'ANSWERED' && !text.trim())} onClick={() => answer.mutate()}>Save</Button>
        </DialogActions>
      </Dialog>
    </Stack>
  );
}

interface SignoffGroup { kind: string; label: string; responsible: string; count: number; people: Person[]; since?: string | null; link: string; examples: string[] }
interface College { groups: SignoffGroup[]; total: number; admissions: Pipeline; registrations: Stage }

/** b160: everything in the college waiting for a sign-off: how many, who gives it (by name), since when, and where. */
function ExecSignoffs() {
  const q = useQuery({ queryKey: ['executive', 'signoffs'], queryFn: () => api<College>('/api/executive/signoffs', staff) });
  const c = q.data;
  const steps = c ? [...c.admissions.stages, ...(c.registrations.count ? [c.registrations] : [])] : [];
  return (
    <Stack spacing={2}>
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {c && steps.length > 0 && <WaitingStrip title="Applicants on their way to becoming students, and registrations" stages={steps} />}
      {c && (
        <Card>
          <CardContent sx={{ pb: 0 }}>
            <Typography variant="h6">{`Decisions waiting for a sign-off (${c.total})`}</Typography>
            <Typography variant="body2" color="text.secondary">Results, curricula, transfers, payments and more, by the role that must sign them off.</Typography>
          </CardContent>
          {c.groups.length === 0 ? <CardContent><Typography color="text.secondary">Nothing is waiting for a sign-off.</Typography></CardContent> : (
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Waiting</TableCell><TableCell align="right">How many</TableCell><TableCell>Signed off by</TableCell><TableCell>Since</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {c.groups.map((g) => (
                    <TableRow key={g.kind}>
                      <TableCell>
                        <Typography variant="body2" fontWeight={600}>{g.label}</Typography>
                        <Typography variant="caption" color="text.secondary">{g.examples.join(' · ')}{g.count > g.examples.length ? ' …' : ''}</Typography>
                      </TableCell>
                      <TableCell align="right">{g.count}</TableCell>
                      <TableCell>
                        <Tooltip arrow title={<Responsible responsible={g.responsible} people={g.people} since={g.since} />}>
                          <Box>
                            <Typography variant="body2">{g.responsible}</Typography>
                            <Typography variant="caption" color="text.secondary">{g.people.length ? g.people.map((p) => p.role).join(' or ') : 'No one holds this role yet'}</Typography>
                          </Box>
                        </Tooltip>
                      </TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{g.since ? formatDate(g.since) : '—'}</TableCell>
                      <TableCell align="right"><Button size="small" component={StaffLink} to={g.link}>Open</Button></TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )}
        </Card>
      )}
    </Stack>
  );
}
