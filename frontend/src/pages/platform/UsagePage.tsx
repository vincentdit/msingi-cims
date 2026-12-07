import { Box, Card, CardContent, Chip, MenuItem, Stack, Table, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useQuery } from '@tanstack/react-query';
import { Fragment, useState } from 'react';
import { api, formatTzs } from '../../api/client';
import { ColumnChart } from '../../components/charts';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { platform } from './shared';

interface Usage {
  month: string; staffSignedIn: number; studentsSignedIn: number; applicantsSignedIn: number; signIns: number; applications: number; smsSent: number;
  feePayments: number; feesCollected: number; msingiInvoiced: number; msingiReceived: number;
}
interface Row { tenantId: number; code: string; name: string; status: string; usage: Usage; previous: Usage }
interface Month { month: string; rows: Row[]; total: Usage }
interface Trend { tenantId: number; code: string; name: string; months: Usage[] }

const monthName = (m: string) => new Date(`${m}-01T00:00:00`).toLocaleDateString('en-GB', { month: 'long', year: 'numeric' });
const shortMonth = (m: string) => new Date(`${m}-01T00:00:00`).toLocaleDateString('en-GB', { month: 'short' });
const lastMonths = (() => {
  const out: string[] = [];
  const d = new Date();
  for (let i = 0; i < 18; i++) {
    const x = new Date(d.getFullYear(), d.getMonth() - i, 1);
    out.push(`${x.getFullYear()}-${String(x.getMonth() + 1).padStart(2, '0')}`);
  }
  return out;
})();

/** A figure with how it moved from the month before. */
function Fig({ now, before, money }: { now: number; before: number; money?: boolean }) {
  const diff = now - before;
  return (
    <Box sx={{ whiteSpace: 'nowrap' }}>
      {money ? formatTzs(now) : now.toLocaleString()}
      {diff !== 0 && (
        <Typography component="span" variant="caption" sx={{ ml: 0.5, color: diff > 0 ? 'success.main' : 'text.secondary' }}>
          {diff > 0 ? '▲' : '▼'}{money ? '' : Math.abs(diff).toLocaleString()}
        </Typography>
      )}
    </Box>
  );
}

const MEASURES: { key: keyof Usage; label: string; money?: boolean }[] = [
  { key: 'staffSignedIn', label: 'Staff who signed in' },
  { key: 'studentsSignedIn', label: 'Students who signed in' },
  { key: 'applicantsSignedIn', label: 'Applicants who signed in' },
  { key: 'applications', label: 'Applications submitted' },
  { key: 'smsSent', label: 'SMS sent' },
  { key: 'feesCollected', label: 'Fees collected through CIMS (TZS)', money: true },
  { key: 'msingiReceived', label: 'Paid to Msingi (TZS)', money: true },
];

/** How each college uses CIMS, month by month (b87): for follow-up, billing and the pilot report. */
export function UsagePage() {
  const [month, setMonth] = useState(lastMonths[0]);
  const [open, setOpen] = useState<number | null>(null);
  const q = useQuery({ queryKey: ['platform', 'usage', month], queryFn: () => api<Month>(`/api/platform/usage?month=${month}`, platform) });
  const m = q.data;
  return (
    <>
      <PageTitle title="Usage" subtitle="How each college uses CIMS in a month: who signed in, applications, SMS, fees collected and what it paid Msingi. Arrows compare with the month before; click a college for its last 12 months." />
      <Stack direction="row" spacing={1.5} sx={{ mb: 2 }}>
        <TextField fullWidth={false} select size="small" label="Month" value={month} onChange={(e) => { setMonth(e.target.value); setOpen(null); }} sx={{ minWidth: 200 }}>
          {lastMonths.map((x) => <MenuItem key={x} value={x}>{monthName(x)}</MenuItem>)}
        </TextField>
      </Stack>
      <ErrorAlert error={q.error} />
      {q.isLoading && <Loading />}
      {m && (
        <Card><Box sx={{ overflowX: 'auto' }}>
          <Table size="small" sx={{ minWidth: 980 }}>
            <TableHead><TableRow>
              <TableCell>College</TableCell><TableCell align="right">Staff</TableCell><TableCell align="right">Students</TableCell>
              <TableCell align="right">Applicants</TableCell><TableCell align="right">Applications</TableCell><TableCell align="right">SMS sent</TableCell>
              <TableCell align="right">Fees collected</TableCell><TableCell align="right">Msingi invoiced</TableCell><TableCell align="right">Paid to Msingi</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {m.rows.map((r) => (
                <Fragment key={r.tenantId}>
                  <TableRow hover onClick={() => setOpen(open === r.tenantId ? null : r.tenantId)} sx={{ cursor: 'pointer' }}>
                    <TableCell>
                      <Typography variant="body2" sx={{ fontWeight: 600 }}>{r.code}</Typography>
                      <Typography variant="caption" color="text.secondary">{r.name}</Typography>
                      {r.status !== 'ACTIVE' && <Chip size="small" label={r.status.toLowerCase()} sx={{ ml: 1 }} />}
                    </TableCell>
                    <TableCell align="right"><Fig now={r.usage.staffSignedIn} before={r.previous.staffSignedIn} /></TableCell>
                    <TableCell align="right"><Fig now={r.usage.studentsSignedIn} before={r.previous.studentsSignedIn} /></TableCell>
                    <TableCell align="right"><Fig now={r.usage.applicantsSignedIn} before={r.previous.applicantsSignedIn} /></TableCell>
                    <TableCell align="right"><Fig now={r.usage.applications} before={r.previous.applications} /></TableCell>
                    <TableCell align="right"><Fig now={r.usage.smsSent} before={r.previous.smsSent} /></TableCell>
                    <TableCell align="right"><Fig now={r.usage.feesCollected} before={r.previous.feesCollected} money />
                      <Typography variant="caption" color="text.secondary">{r.usage.feePayments.toLocaleString()} payments</Typography></TableCell>
                    <TableCell align="right">{formatTzs(r.usage.msingiInvoiced)}</TableCell>
                    <TableCell align="right">{formatTzs(r.usage.msingiReceived)}</TableCell>
                  </TableRow>
                  {open === r.tenantId && <TableRow><TableCell colSpan={9} sx={{ bgcolor: 'action.hover' }}><TrendPanel id={r.tenantId} month={month} /></TableCell></TableRow>}
                </Fragment>
              ))}
              <TableRow sx={{ '& td': { fontWeight: 700 } }}>
                <TableCell>All colleges</TableCell>
                <TableCell align="right">{m.total.staffSignedIn.toLocaleString()}</TableCell><TableCell align="right">{m.total.studentsSignedIn.toLocaleString()}</TableCell>
                <TableCell align="right">{m.total.applicantsSignedIn.toLocaleString()}</TableCell><TableCell align="right">{m.total.applications.toLocaleString()}</TableCell>
                <TableCell align="right">{m.total.smsSent.toLocaleString()}</TableCell><TableCell align="right">{formatTzs(m.total.feesCollected)}</TableCell>
                <TableCell align="right">{formatTzs(m.total.msingiInvoiced)}</TableCell><TableCell align="right">{formatTzs(m.total.msingiReceived)}</TableCell>
              </TableRow>
            </TableBody>
          </Table>
        </Box></Card>
      )}
    </>
  );
}

function TrendPanel({ id, month }: { id: number; month: string }) {
  const q = useQuery({ queryKey: ['platform', 'usage-trend', id, month], queryFn: () => api<Trend>(`/api/platform/institutions/${id}/usage?month=${month}&months=12`, platform) });
  const [measure, setMeasure] = useState<keyof Usage>('staffSignedIn');
  if (q.isLoading) return <Loading />;
  if (!q.data) return <ErrorAlert error={q.error} />;
  const m = MEASURES.find((x) => x.key === measure)!;
  return (
    <CardContent sx={{ p: 1 }}>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }} sx={{ mb: 1 }}>
        <Typography variant="subtitle2">{q.data.name}, last 12 months</Typography>
        <TextField fullWidth={false} select size="small" value={measure} onChange={(e) => setMeasure(e.target.value as keyof Usage)} sx={{ minWidth: 260 }}>
          {MEASURES.map((x) => <MenuItem key={x.key} value={x.key}>{x.label}</MenuItem>)}
        </TextField>
      </Stack>
      <ColumnChart ariaLabel={`${m.label} by month`} format={(v) => (m.money ? formatTzs(v) : v.toLocaleString())}
        points={q.data.months.map((u) => ({ key: u.month, label: shortMonth(u.month), value: Number(u[measure]), tooltip: `${monthName(u.month)}: ${m.money ? formatTzs(Number(u[measure])) : Number(u[measure]).toLocaleString()}` }))} />
    </CardContent>
  );
}
