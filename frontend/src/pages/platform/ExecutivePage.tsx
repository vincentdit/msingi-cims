import DownloadIcon from '@mui/icons-material/Download';
import FlagIcon from '@mui/icons-material/Flag';
import {
  Alert, Box, Button, Card, CardContent, Chip, FormControlLabel, LinearProgress, MenuItem, Stack, Tab, Table, TableCell, TableContainer, TableHead,
  Switch, TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { api, download, formatDate, formatTzs } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { platform, platformCan, usePlatformSession } from './shared';

type Status = 'GREEN' | 'AMBER' | 'RED' | 'NONE';
interface Kpi {
  key: string; label: string; unit: 'NUMBER' | 'PERCENT' | 'TZS'; lowerIsBetter: boolean; hint: string;
  actual?: number | null; target?: number | null; note?: string | null; status: Status;
}
interface College {
  tenantId: number; code: string; name: string; status: string; students: number; applications: number; staffActive: number; lastSignIn?: string | null;
  smsWaiting: number; atNactvet: number; outstanding: number; overdue: number; contract?: string | null; contractEnds?: string | null; openTickets: number;
}
interface Attention { key: string; title: string; count: number; detail: string; link: string; severity: 'error' | 'warning' | 'info' }
interface Dashboard { year: number; years: number[]; kpis: Kpi[]; colleges: College[]; attention: Attention[]; targetsSet: number }

const COLOR = { GREEN: 'success', AMBER: 'warning', RED: 'error', NONE: 'default' } as const;
const WORD = { GREEN: 'On target', AMBER: 'Close to target', RED: 'Below target', NONE: 'No target' } as const;
const LOWER_WORD = { GREEN: 'Within target', AMBER: 'Close to target', RED: 'Above target', NONE: 'No target' } as const;

function fmt(v: number | null | undefined, unit: Kpi['unit']) {
  if (v == null) return '—';
  if (unit === 'PERCENT') return `${Number(v).toLocaleString('en-GB', { maximumFractionDigits: 1 })}%`;
  if (unit === 'TZS') return `TZS ${Number(v).toLocaleString('en-GB', { maximumFractionDigits: 0 })}`;
  return Number(v).toLocaleString('en-GB', { maximumFractionDigits: 0 });
}

/** b171: Msingi's executive page - the business across every college against Msingi's targets, the colleges side by side, and what needs attention. */
export function PlatformExecutivePage() {
  const [year, setYear] = useState<number | ''>('');
  const [tab, setTab] = useState(0);
  // b430: everyone sees the dashboard; only administrators change targets and the briefing
  const admin = platformCan(usePlatformSession().me, 'admin');
  const q = useQuery({
    queryKey: ['platform', 'executive', year],
    queryFn: () => api<Dashboard>(`/api/platform/executive${year ? `?year=${year}` : ''}`, platform),
  });
  const d = q.data;
  return (
    <Box>
      <PageTitle title="Executive" subtitle="Msingi's key figures across every college for the year, against the targets Msingi set, the colleges side by side, and what needs attention." />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }} sx={{ mb: 2 }}>
        {d && (
          <TextField select size="small" label="Year" value={year || d.year} onChange={(e) => setYear(Number(e.target.value))} sx={{ minWidth: 140 }}>
            {d.years.map((y) => <MenuItem key={y} value={y}>{y}</MenuItem>)}
          </TextField>
        )}
        {d && (
          <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/platform/executive/report.xlsx?year=${d.year}`, 'platform', `msingi-cims-executive-${d.year}.xlsx`)}>
            Report (Excel)
          </Button>
        )}
        {d && (
          <Button variant="outlined" startIcon={<DownloadIcon />} onClick={() => download(`/api/platform/executive/report.pdf?year=${d.year}`, 'platform', `msingi-cims-executive-${d.year}.pdf`)}>
            Report (PDF)
          </Button>
        )}
      </Stack>
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2 }} variant="scrollable">
        <Tab label="Key figures" />
        <Tab label={`Colleges${d ? ` (${d.colleges.length})` : ''}`} />
        <Tab label={`Needs attention${d?.attention.length ? ` (${d.attention.length})` : ''}`} />
        <Tab label="Targets" />
        {admin && <Tab label="Weekly briefing" />}
      </Tabs>
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {d && tab === 0 && <Figures d={d} toTargets={() => setTab(3)} />}
      {d && tab === 1 && <Colleges d={d} />}
      {d && tab === 2 && <AttentionList items={d.attention} />}
      {d && tab === 3 && <Targets d={d} canEdit={admin} />}
      {admin && tab === 4 && <Briefing />}
    </Box>
  );
}

function Figures({ d, toTargets }: { d: Dashboard; toTargets: () => void }) {
  const counts = { GREEN: 0, AMBER: 0, RED: 0 };
  d.kpis.forEach((k) => { if (k.status !== 'NONE') counts[k.status] += 1; });
  return (
    <Stack spacing={2}>
      {d.targetsSet === 0 ? (
        <Alert severity="info" action={<Button size="small" onClick={toTargets}>Set targets</Button>}>
          No targets are set for {d.year}: the figures show without a comparison.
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

function Colleges({ d }: { d: Dashboard }) {
  const total = (f: (c: College) => number) => d.colleges.reduce((s, c) => s + f(c), 0);
  return (
    <Card>
      <TableContainer sx={{ overflowX: 'auto' }}>
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>College</TableCell><TableCell align="right">Students</TableCell><TableCell align="right">{`Applications ${d.year}`}</TableCell>
              <TableCell align="right">Staff active (30 days)</TableCell><TableCell>Last sign-in</TableCell><TableCell align="right">At NACTVET</TableCell>
              <TableCell align="right">SMS waiting</TableCell><TableCell align="right">Owed to Msingi</TableCell><TableCell>Contract</TableCell><TableCell align="right">Support open</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {d.colleges.map((c) => (
              <TableRow key={c.tenantId} hover>
                <TableCell>
                  <RouterLink to={`/platform/institutions/${c.tenantId}`}><Typography variant="body2" fontWeight={700} component="span">{c.code}</Typography></RouterLink>
                  <Typography variant="caption" color="text.secondary" component="div">{c.name}</Typography>
                  {c.status !== 'ACTIVE' && <Chip size="small" label={c.status} sx={{ mt: 0.5 }} />}
                </TableCell>
                <TableCell align="right">{c.students.toLocaleString('en-GB')}</TableCell>
                <TableCell align="right">{c.applications.toLocaleString('en-GB')}</TableCell>
                <TableCell align="right">{c.staffActive}</TableCell>
                <TableCell>{c.lastSignIn ? formatDate(c.lastSignIn) : 'never'}</TableCell>
                <TableCell align="right">{c.atNactvet || '—'}</TableCell>
                <TableCell align="right">{c.smsWaiting ? <Chip size="small" color="warning" label={c.smsWaiting} /> : '—'}</TableCell>
                <TableCell align="right">
                  {c.outstanding ? formatTzs(c.outstanding) : '—'}
                  {c.overdue > 0 && <Typography variant="caption" color="error.main" component="div">{`${formatTzs(c.overdue)} overdue`}</Typography>}
                </TableCell>
                <TableCell>
                  {c.contract ? <Chip size="small" color={c.contract === 'ACTIVE' ? 'success' : 'default'} label={c.contract} /> : <Chip size="small" color="warning" label="None" />}
                  {c.contractEnds && <Typography variant="caption" color="text.secondary" component="div">{`ends ${formatDate(c.contractEnds)}`}</Typography>}
                </TableCell>
                <TableCell align="right">{c.openTickets || '—'}</TableCell>
              </TableRow>
            ))}
            <TableRow>
              <TableCell><Typography variant="body2" fontWeight={700}>All colleges</Typography></TableCell>
              <TableCell align="right"><strong>{total((c) => c.students).toLocaleString('en-GB')}</strong></TableCell>
              <TableCell align="right"><strong>{total((c) => c.applications).toLocaleString('en-GB')}</strong></TableCell>
              <TableCell align="right"><strong>{total((c) => c.staffActive)}</strong></TableCell>
              <TableCell />
              <TableCell align="right"><strong>{total((c) => c.atNactvet)}</strong></TableCell>
              <TableCell align="right"><strong>{total((c) => c.smsWaiting)}</strong></TableCell>
              <TableCell align="right"><strong>{formatTzs(total((c) => Number(c.outstanding)))}</strong></TableCell>
              <TableCell />
              <TableCell align="right"><strong>{total((c) => c.openTickets)}</strong></TableCell>
            </TableRow>
          </TableBody>
        </Table>
      </TableContainer>
    </Card>
  );
}

function AttentionList({ items }: { items: Attention[] }) {
  if (!items.length) return <Alert severity="success">Nothing needs Msingi&apos;s attention right now.</Alert>;
  return (
    <Stack spacing={1.5}>
      {items.map((a) => (
        <Alert key={a.key} severity={a.severity} icon={<FlagIcon />} action={<Button size="small" component={RouterLink} to={a.link}>Open</Button>}>
          <Typography variant="body2" fontWeight={700}>{`${a.title}: ${a.count.toLocaleString('en-GB')}`}</Typography>
          <Typography variant="body2">{a.detail}</Typography>
        </Alert>
      ))}
    </Stack>
  );
}

function Targets({ d, canEdit }: { d: Dashboard; canEdit: boolean }) {
  const qc = useQueryClient();
  const [rows, setRows] = useState<Record<string, { target: string; note: string }>>({});
  useEffect(() => {
    const r: Record<string, { target: string; note: string }> = {};
    d.kpis.forEach((k) => { r[k.key] = { target: k.target == null ? '' : String(k.target), note: k.note ?? '' }; });
    setRows(r);
  }, [d]);
  const save = useMutation({
    mutationFn: () => api<Dashboard>(`/api/platform/executive/targets?year=${d.year}`, {
      ...platform, method: 'PUT',
      body: d.kpis.map((k) => ({ kpi: k.key, target: rows[k.key]?.target === '' ? null : Number(rows[k.key]?.target), note: rows[k.key]?.note || null })),
    }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['platform', 'executive'] }),
  });
  return (
    <Card>
      <CardContent sx={{ pb: 0 }}>
        <Typography variant="body2" color="text.secondary">
          {`Msingi's targets for ${d.year}, from its business plan. Leave a target empty to track the figure without one.`}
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
                <TableCell sx={{ width: 190 }}>
                  <TextField size="small" type="number" value={rows[k.key]?.target ?? ''}
                    onChange={(e) => setRows({ ...rows, [k.key]: { ...rows[k.key], target: e.target.value } })}
                    slotProps={{ input: { endAdornment: k.unit === 'PERCENT' ? '%' : undefined, startAdornment: k.unit === 'TZS' ? 'TZS ' : undefined } }} />
                </TableCell>
                <TableCell sx={{ minWidth: 200 }}>
                  <TextField size="small" fullWidth value={rows[k.key]?.note ?? ''} inputProps={{ maxLength: 300 }}
                    placeholder={k.lowerIsBetter ? 'At most' : 'e.g. Business plan 2027'}
                    onChange={(e) => setRows({ ...rows, [k.key]: { ...rows[k.key], note: e.target.value } })} />
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
      <CardContent>
        <ErrorAlert error={save.error} />
        {canEdit
          ? <Box sx={{ textAlign: 'right' }}><Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save targets</Button></Box>
          : <Typography variant="body2" color="text.secondary" sx={{ textAlign: 'right' }}>A platform administrator sets the targets.</Typography>}
      </CardContent>
    </Card>
  );
}

interface Recipient { name: string; email?: string | null; phone?: string | null }
interface BriefingSettings {
  enabled: boolean; dayOfWeek: number; sendHour: number; sms: boolean; extraEmails?: string | null; lastSentAt?: string | null; lastStatus?: string | null;
  updatedByName?: string | null; recipients: Recipient[];
}
const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

/** b172: the weekly briefing to Msingi's management - the key figures and what needs attention by email (report attached) and SMS. */
function Briefing() {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['platform', 'executive', 'briefing'], queryFn: () => api<BriefingSettings>('/api/platform/executive/briefing', platform) });
  const [f, setF] = useState<BriefingSettings | null>(null);
  useEffect(() => { if (q.data) setF(q.data); }, [q.data]);
  const save = useMutation({
    mutationFn: () => api<BriefingSettings>('/api/platform/executive/briefing', { ...platform, method: 'PUT', body: f }),
    onSuccess: (x) => qc.setQueryData(['platform', 'executive', 'briefing'], x),
  });
  const send = useMutation({
    mutationFn: () => api<BriefingSettings>('/api/platform/executive/briefing/send', { ...platform, method: 'POST' }),
    onSuccess: (x) => qc.setQueryData(['platform', 'executive', 'briefing'], x),
  });
  if (q.isLoading || !f) return <><ErrorAlert error={q.error} />{q.isLoading && <Loading />}</>;
  return (
    <Stack spacing={2}>
      <Card>
        <CardContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Once a week Msingi&apos;s management get the key figures against targets and what needs attention by email, with the executive report attached as a PDF,
            and a short SMS. It goes through Msingi&apos;s own mail server and SMS provider, not any college&apos;s bundle.
          </Typography>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }}>
            <FormControlLabel control={<Switch checked={f.enabled} onChange={(e) => setF({ ...f, enabled: e.target.checked })} />} label="Send the weekly briefing" />
            <TextField select size="small" label="Day" value={f.dayOfWeek} onChange={(e) => setF({ ...f, dayOfWeek: Number(e.target.value) })} sx={{ minWidth: 150 }}>
              {DAYS.map((x, i) => <MenuItem key={x} value={i + 1}>{x}</MenuItem>)}
            </TextField>
            <TextField select size="small" label="From" value={f.sendHour} onChange={(e) => setF({ ...f, sendHour: Number(e.target.value) })} sx={{ minWidth: 110 }}>
              {Array.from({ length: 16 }, (_, i) => i + 5).map((h) => <MenuItem key={h} value={h}>{`${String(h).padStart(2, '0')}:00`}</MenuItem>)}
            </TextField>
            <FormControlLabel control={<Switch checked={f.sms} onChange={(e) => setF({ ...f, sms: e.target.checked })} />} label="SMS too" />
          </Stack>
          <TextField size="small" fullWidth sx={{ mt: 2 }} label="Other email addresses (comma-separated)" value={f.extraEmails ?? ''}
            onChange={(e) => setF({ ...f, extraEmails: e.target.value })} helperText="Board members or directors who are not platform users" />
          <ErrorAlert error={save.error ?? send.error} />
          <Stack direction="row" spacing={1} justifyContent="flex-end" sx={{ mt: 2 }}>
            <Button variant="outlined" disabled={send.isPending} onClick={() => send.mutate()}>{send.isPending ? 'Sending…' : 'Send now'}</Button>
            <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
          </Stack>
          {q.data?.lastStatus && <Alert severity={q.data.lastStatus.startsWith('Sent') && !q.data.lastStatus.includes('refused') ? 'success' : 'warning'} sx={{ mt: 2 }}>{q.data.lastStatus}</Alert>}
        </CardContent>
      </Card>
      <Card>
        <CardContent sx={{ pb: 0 }}><Typography variant="subtitle2">{`Who gets it (${q.data?.recipients.length ?? 0})`}</Typography>
          <Typography variant="caption" color="text.secondary">Active platform users with an email or phone, and the other addresses. Add a phone to a platform user to send them the SMS.</Typography>
        </CardContent>
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow><TableCell>Name</TableCell><TableCell>Email</TableCell><TableCell>Phone (SMS)</TableCell></TableRow></TableHead>
            <TableBody>
              {(q.data?.recipients ?? []).map((r, i) => (
                <TableRow key={`${r.name}-${i}`}><TableCell>{r.name}</TableCell><TableCell>{r.email ?? '—'}</TableCell><TableCell>{r.phone ?? '—'}</TableCell></TableRow>
              ))}
              {!q.data?.recipients.length && <TableRow><TableCell colSpan={3}>Nobody yet: add an email to a platform user, or another address above.</TableCell></TableRow>}
            </TableBody>
          </Table>
        </TableContainer>
      </Card>
    </Stack>
  );
}
