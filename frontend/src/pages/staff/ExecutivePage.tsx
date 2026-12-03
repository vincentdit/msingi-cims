import FlagIcon from '@mui/icons-material/FlagOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, LinearProgress, MenuItem, Stack, Tab, Table, TableBody, TableCell, TableContainer, TableHead,
  TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDate } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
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
  const [tab, setTab] = useState(0);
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
        <Tab label="Key figures" /><Tab label={`Needs attention${d?.attention.length ? ` (${d.attention.length})` : ''}`} /><Tab label="Targets" />
      </Tabs>
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {d && tab === 0 && <Figures d={d} toTargets={() => setTab(2)} />}
      {d && tab === 1 && <AttentionList items={d.attention} />}
      {d && tab === 2 && <Targets d={d} />}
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
