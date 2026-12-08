import UploadIcon from '@mui/icons-material/UploadFileOutlined';
import {
  Alert, Autocomplete, Box, Button, Card, CardContent, Checkbox, Chip, LinearProgress, Stack, Table, TableCell, TableContainer, TableHead, TableRow,
  TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { api, formatDate, formatTzs, uploadForm } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { StaffLink } from '../../components/StaffLink';

const staff = { realm: 'staff' as const };

type Student = { studentId?: number; id?: number; registrationNo: string; name: string; programme?: string; how?: string; status?: string };
type Line = { row: number; date: string; amount: number; reference?: string; narration?: string; recorded: boolean; match?: Student; others: Student[] };
type Matched = { fileName: string; credits: number; matched: number; unclear: number; recorded: number; total: number; lines: Line[]; columns: string[] };
type Batch = { id: number; batchNo: string; totalRows: number; errorRows: number; status: string };

/**
 * b248: the bank's statement (old account, deposits at the bank) matched to students: by registration number, control number, phone or
 * names in the narration. The bursary checks each line and sends the ticked ones to Data import, where the Bursar and the Internal
 * Auditor approve them before they are posted to the students' accounts.
 */
type NmbLine = { id: number; transactionId: string; postedAt?: string; amount: number; description?: string; counterparty?: string; reference?: string;
  status: 'RECORDED' | 'NO_REFERENCE' | 'NOT_FOUND' | 'SENT' | 'SET_ASIDE'; note?: string };

/** b253: credits read from the college's NMB account that carried no CIMS reference: matched to students here and sent for approval. */
function NmbCredits() {
  const qc = useQueryClient();
  const nmb = useQuery({ queryKey: ['staff', 'nmb'], queryFn: () => api<{ set: boolean; active: boolean; lastFetchAt?: string; lastFetchNote?: string }>('/api/finance/nmb', staff) });
  const list = useQuery({ queryKey: ['staff', 'nmb-credits'], enabled: !!nmb.data?.set, queryFn: () => api<NmbLine[]>('/api/finance/nmb/credits', staff) });
  const [who, setWho] = useState<Record<number, Student | null>>({});
  const refresh = () => qc.invalidateQueries({ queryKey: ['staff', 'nmb-credits'] });
  const read = useMutation({ mutationFn: () => api('/api/finance/nmb/fetch', { method: 'POST', ...staff }), onSuccess: () => { refresh(); qc.invalidateQueries({ queryKey: ['staff', 'nmb'] }); } });
  const waiting = list.data?.filter((l) => l.status === 'NO_REFERENCE' || l.status === 'NOT_FOUND') ?? [];
  const picked = waiting.filter((l) => who[l.id]);
  const send = useMutation({
    mutationFn: () => api<Batch>('/api/finance/nmb/credits/send', { method: 'POST', ...staff, body: { lines: picked.map((l) => ({ id: l.id, registrationNo: who[l.id]!.registrationNo })) } }),
    onSuccess: () => { setWho({}); refresh(); },
  });
  const aside = useMutation({
    mutationFn: (l: NmbLine) => {
      const reason = window.prompt('Why is this credit not a student\'s payment?');
      if (!reason) return Promise.resolve(null);
      return api(`/api/finance/nmb/credits/${l.id}/aside`, { method: 'POST', ...staff, body: { reason } });
    },
    onSuccess: refresh,
  });
  if (!nmb.data?.set) return null;
  const recorded = list.data?.filter((l) => l.status === 'RECORDED').length ?? 0;
  return (
    <Card sx={{ mb: 2 }}>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} justifyContent="space-between" alignItems={{ sm: 'center' }}>
          <Box>
            <Typography variant="subtitle1" fontWeight={700}>Received at NMB</Typography>
            <Typography variant="body2" color="text.secondary">
              Read from the college&apos;s NMB account{nmb.data.lastFetchAt ? `, last ${formatDate(nmb.data.lastFetchAt)} ${new Date(nmb.data.lastFetchAt).toLocaleTimeString()}` : ''}:
              {` ${recorded} recorded by their CIMS reference; ${waiting.length} without one wait for a student below.`}
            </Typography>
          </Box>
          <Stack direction="row" spacing={1}>
            <Button disabled={read.isPending || !nmb.data.active} onClick={() => read.mutate()}>Read NMB now</Button>
            <Button variant="contained" disabled={!picked.length || send.isPending} onClick={() => send.mutate()}>Send {picked.length} for approval</Button>
          </Stack>
        </Stack>
        {(read.isPending || send.isPending) && <LinearProgress sx={{ mt: 1 }} />}
        <Box sx={{ mt: 1 }}><ErrorAlert error={list.error ?? read.error ?? send.error ?? aside.error} /></Box>
        {send.data && <Alert severity="success" sx={{ mt: 1 }}>Sent as {send.data.batchNo}: approve it in <StaffLink to="/staff/imports">Data import</StaffLink>.</Alert>}
      </CardContent>
      {waiting.length > 0 && (
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow><TableCell>Date</TableCell><TableCell>NMB narration</TableCell><TableCell align="right">Amount</TableCell><TableCell sx={{ minWidth: 320 }}>Student</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {waiting.map((l) => (
                <TableRow key={l.id}>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{l.postedAt ? formatDate(l.postedAt) : '—'}</TableCell>
                  <TableCell sx={{ maxWidth: 360 }}>
                    <Typography variant="body2">{l.description ?? '—'}</Typography>
                    <Typography variant="caption" color="text.secondary">{[l.counterparty, l.transactionId, l.status === 'NOT_FOUND' ? l.note : null].filter(Boolean).join(' · ')}</Typography>
                  </TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(l.amount)}</TableCell>
                  <TableCell><StudentPicker value={who[l.id] ?? null} options={[]} disabled={false} onChange={(st) => setWho({ ...who, [l.id]: st })} /></TableCell>
                  <TableCell align="right"><Button size="small" color="inherit" onClick={() => aside.mutate(l)}>Not fees</Button></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}
    </Card>
  );
}

export default function BankStatementTab() {
  const [m, setM] = useState<Matched | null>(null);
  const [who, setWho] = useState<Record<number, Student | null>>({});
  const [keep, setKeep] = useState<Record<number, boolean>>({});
  const [bank, setBank] = useState('');
  const [filter, setFilter] = useState<'all' | 'matched' | 'unclear' | 'none'>('all');
  const read = useMutation({
    mutationFn: (f: File) => { const form = new FormData(); form.append('file', f); return uploadForm<Matched>('/api/finance/statement-match', 'staff', form, 'POST'); },
    onSuccess: (d) => {
      setM(d);
      setWho(Object.fromEntries(d.lines.map((l) => [l.row, l.match ?? null])));
      setKeep(Object.fromEntries(d.lines.map((l) => [l.row, !!l.match && !l.recorded])));
      send.reset();
    },
  });
  const kept = m?.lines.filter((l) => keep[l.row] && who[l.row] && !l.recorded) ?? [];
  const send = useMutation({
    mutationFn: () => api<Batch>('/api/finance/statement-match/send', { method: 'POST', ...staff, body: { fileName: m?.fileName, bank: bank || undefined,
      lines: kept.map((l) => ({ registrationNo: who[l.row]!.registrationNo, amount: l.amount, paidDate: l.date, reference: l.reference, narration: l.narration })) } }),
  });
  const shown = useMemo(() => m?.lines.filter((l) => filter === 'all' || (filter === 'matched' ? !!l.match : filter === 'unclear' ? !l.match && l.others.length > 0
    : !l.match && !l.others.length)) ?? [], [m, filter]);
  return (
    <>
    <NmbCredits />
    <Card>
      <CardContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Load the bank&apos;s statement as the bank gives it (Excel or CSV): money paid into the college&apos;s account, including the old account, is matched to
          students by the registration number, control number, phone number or names in the narration. Check each line, choose the student where CIMS could
          not, and send the ticked lines for approval: they go to <StaffLink to="/staff/imports">Data import</StaffLink> as a payments file, approved by the
          Bursar and then the Internal Auditor before they reach the students&apos; accounts.
        </Typography>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }}>
          <Button variant="contained" component="label" startIcon={<UploadIcon />} disabled={read.isPending}>
            Load a statement
            <input hidden type="file" accept=".xlsx,.xls,.csv" onChange={(e) => { const f = e.target.files?.[0]; if (f) read.mutate(f); e.target.value = ''; }} />
          </Button>
          {m && <Typography variant="body2" color="text.secondary">{m.fileName} · columns read: {m.columns.join(' · ')}</Typography>}
        </Stack>
        {read.isPending && <LinearProgress sx={{ mt: 2 }} />}
        <Box sx={{ mt: 2 }}><ErrorAlert error={read.error ?? send.error} /></Box>
        {send.data && (
          <Alert severity="success" sx={{ mt: 2 }}>
            Sent as {send.data.batchNo}: {send.data.totalRows} payment{send.data.totalRows === 1 ? '' : 's'}{send.data.errorRows ? `, ${send.data.errorRows} with problems to fix` : ''}.
            Open <StaffLink to="/staff/imports">Data import</StaffLink> for the Bursar&apos;s and the Internal Auditor&apos;s approval.
          </Alert>
        )}
      </CardContent>
      {m && (
        <>
          <CardContent sx={{ pt: 0 }}>
            <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" alignItems="center">
              <Chip label={`${m.credits} credits · ${formatTzs(m.total)}`} />
              <Chip color="success" variant={filter === 'matched' ? 'filled' : 'outlined'} onClick={() => setFilter(filter === 'matched' ? 'all' : 'matched')} label={`${m.matched} matched`} />
              <Chip color="warning" variant={filter === 'unclear' ? 'filled' : 'outlined'} onClick={() => setFilter(filter === 'unclear' ? 'all' : 'unclear')} label={`${m.unclear} to choose`} />
              <Chip variant={filter === 'none' ? 'filled' : 'outlined'} onClick={() => setFilter(filter === 'none' ? 'all' : 'none')} label={`${m.credits - m.matched - m.unclear} not found`} />
              {m.recorded > 0 && <Chip variant="outlined" label={`${m.recorded} already in CIMS`} />}
              <Box sx={{ flexGrow: 1 }} />
              <TextField fullWidth={false} size="small" label="Bank" placeholder="e.g. NMB" value={bank} onChange={(e) => setBank(e.target.value)} sx={{ width: 140 }} />
              <Button variant="contained" disabled={!kept.length || send.isPending} onClick={() => send.mutate()}>
                Send {kept.length} for approval ({formatTzs(kept.reduce((a, l) => a + Number(l.amount), 0))})
              </Button>
            </Stack>
          </CardContent>
          <TableContainer>
            <Table size="small">
              <TableHead><TableRow>
                <TableCell padding="checkbox" /><TableCell>Date</TableCell><TableCell>Narration and reference</TableCell><TableCell align="right">Amount</TableCell>
                <TableCell sx={{ minWidth: 320 }}>Student</TableCell>
              </TableRow></TableHead>
              <TableBody>
                {shown.map((l) => (
                  <TableRow key={l.row} sx={{ opacity: l.recorded ? 0.55 : 1 }}>
                    <TableCell padding="checkbox">
                      <Checkbox size="small" checked={!!keep[l.row] && !l.recorded} disabled={l.recorded || !who[l.row]} onChange={(e) => setKeep({ ...keep, [l.row]: e.target.checked })} />
                    </TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(l.date)}</TableCell>
                    <TableCell sx={{ maxWidth: 380 }}>
                      <Typography variant="body2">{l.narration ?? '—'}</Typography>
                      <Typography variant="caption" color="text.secondary">{l.reference ?? 'no reference'} · row {l.row}{l.recorded ? ' · already recorded in CIMS' : ''}</Typography>
                    </TableCell>
                    <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(l.amount)}</TableCell>
                    <TableCell>
                      <StudentPicker value={who[l.row] ?? null} options={l.others} how={l.match && who[l.row]?.registrationNo === l.match.registrationNo ? l.match.how : undefined}
                        disabled={l.recorded} onChange={(s) => { setWho({ ...who, [l.row]: s }); setKeep({ ...keep, [l.row]: !!s }); }} />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        </>
      )}
    </Card>
    </>
  );
}

function StudentPicker({ value, options, how, disabled, onChange }: { value: Student | null; options: Student[]; how?: string; disabled: boolean; onChange: (s: Student | null) => void }) {
  const [q, setQ] = useState('');
  const found = useQuery({ queryKey: ['staff', 'statement-students', q], enabled: q.trim().length >= 3, staleTime: 60_000,
    queryFn: () => api<Student[]>(`/api/finance/statement-match/students?q=${encodeURIComponent(q.trim())}`, staff) });
  const list = q.trim().length >= 3 ? found.data ?? [] : options;
  return (
    <Stack spacing={0.25}>
      <Autocomplete size="small" disabled={disabled} value={value} options={list} filterOptions={(x) => x}
        getOptionLabel={(s) => `${s.registrationNo} · ${s.name}`} isOptionEqualToValue={(a, b) => a.registrationNo === b.registrationNo}
        onInputChange={(_, v, reason) => { if (reason === 'input') setQ(v); }} onChange={(_, v) => onChange(v)} loading={found.isFetching}
        noOptionsText={q.trim().length < 3 ? 'Type 3 letters of a name or registration number' : 'No student found'}
        renderOption={(props, s) => <li {...props} key={s.registrationNo}><Box><Typography variant="body2">{s.name}</Typography>
          <Typography variant="caption" color="text.secondary">{s.registrationNo}{s.programme ? ` · ${s.programme}` : ''}</Typography></Box></li>}
        renderInput={(p) => <TextField {...p} placeholder={options.length ? `${options.length} possible students: choose` : 'Find the student'} />} />
      {how && <Typography variant="caption" color="success.main">Matched by {how}</Typography>}
      {!value && options.length > 0 && <Typography variant="caption" color="warning.main">Several students fit: choose one</Typography>}
    </Stack>
  );
}
