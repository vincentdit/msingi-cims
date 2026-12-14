import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, IconButton, LinearProgress, MenuItem,
  Stack, Switch, Table, TableBody, TableCell, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import CopyIcon from '@mui/icons-material/ContentCopy';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { tzs } from '../../components/billing/billing';

export interface CrdbView {
  set: boolean; active: boolean; billerCode?: string; billerName?: string; accountNumber?: string; allowedIps?: string;
  addresses?: { verify: string; payment: string; status: string }; keyEnding?: string; lastCallAt?: string; counts: Record<string, number>;
  gepg: boolean; newKey?: string;
}

type Line = { id: number; transactionId: string; reference?: string; amount: number; paidAt?: string; channel?: string; payerName?: string; payerPhone?: string;
  status: 'RECORDED' | 'UNKNOWN_REFERENCE' | 'INVALID_BILL' | 'SET_ASIDE'; receiptNo?: string; note?: string; receivedAt: string };

type Answer = { status: string; reference: string; payerName?: string; description?: string; institution?: string; currency?: string;
  totalAmount?: number; paidAmount?: number; amountDue?: number; partialPaymentAllowed?: boolean; expiresAt?: string; message: string };

const STATUS: Record<Line['status'], { label: string; color: 'success' | 'warning' | 'error' | 'default' }> = {
  RECORDED: { label: 'Recorded', color: 'success' }, UNKNOWN_REFERENCE: { label: 'Unknown reference', color: 'error' },
  INVALID_BILL: { label: 'Cancelled bill', color: 'warning' }, SET_ASIDE: { label: 'Set aside', color: 'default' },
};
const ANSWER_COLOUR: Record<string, 'success' | 'warning' | 'error' | 'info'> = { VALID: 'success', PAID: 'info', EXPIRED: 'warning', CANCELLED: 'warning', INVALID: 'error' };

function Copyable({ label, value }: { label: string; value: string }) {
  const [done, setDone] = useState(false);
  return (
    <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, py: 0.5 }}>
      <Typography variant="body2" sx={{ minWidth: 70, fontWeight: 600 }}>{label}</Typography>
      <Typography variant="body2" sx={{ fontFamily: 'monospace', overflowWrap: 'anywhere', flex: 1, bgcolor: 'action.hover', px: 1, py: 0.5, borderRadius: 1 }}>{value}</Typography>
      <Tooltip title={done ? 'Copied' : 'Copy'}>
        <IconButton size="small" onClick={() => { void navigator.clipboard?.writeText(value); setDone(true); setTimeout(() => setDone(false), 1500); }}><CopyIcon fontSize="small" /></IconButton>
      </Tooltip>
    </Box>
  );
}

/**
 * b348: CRDB Bank as a biller, for a college (Integrations › CRDB Bank) or for Msingi (console). Payers pay at a CRDB branch, CRDB Wakala,
 * SimBanking or internet banking with the CIMS payment reference; CRDB verifies the reference with CIMS and tells CIMS of the payment.
 */
export default function CrdbTab({ canEdit, base = '/api/finance/crdb', realm = 'staff', msingi = false }:
  { canEdit: boolean; base?: string; realm?: 'staff' | 'platform'; msingi?: boolean }) {
  const qc = useQueryClient();
  const opts = { realm };
  const key = [realm, 'crdb'];
  const q = useQuery({ queryKey: key, queryFn: () => api<CrdbView>(base, opts) });
  const [f, setF] = useState({ active: false, billerCode: '', billerName: '', accountNumber: '', allowedIps: '' });
  const [shownKey, setShownKey] = useState<string | null>(null);
  useEffect(() => {
    const v = q.data;
    if (v) setF({ active: v.active, billerCode: v.billerCode ?? '', billerName: v.billerName ?? '', accountNumber: v.accountNumber ?? '', allowedIps: v.allowedIps ?? '' });
  }, [q.data]);
  const done = (v: CrdbView) => { if (v.newKey) setShownKey(v.newKey); qc.setQueryData(key, { ...v, newKey: undefined }); };
  const save = useMutation({ mutationFn: () => api<CrdbView>(base, { method: 'PUT', ...opts, body: f }), onSuccess: done });
  const newKey = useMutation({ mutationFn: () => api<CrdbView>(`${base}/key`, { method: 'POST', ...opts }), onSuccess: done });
  const newAddress = useMutation({ mutationFn: () => api<CrdbView>(`${base}/address`, { method: 'POST', ...opts }), onSuccess: done });
  const [reference, setReference] = useState('');
  const tryIt = useMutation({ mutationFn: () => api<Answer>(`${base}/try`, { method: 'POST', ...opts, body: { reference } }) });
  if (q.isLoading) return <Loading />;
  const v = q.data;
  const set = (p: Partial<typeof f>) => setF({ ...f, ...p });
  const busy = save.isPending || newKey.isPending || newAddress.isPending;
  if (v?.gepg && !msingi) {
    return <Alert severity="info">This college is paid through GePG control numbers, which CRDB already collects as a GePG bank. CRDB as a biller is for colleges paid with CIMS payment references.</Alert>;
  }
  const a = tryIt.data;
  return (
    <Stack spacing={2}>
      <Card><CardContent>
        <Typography variant="h6" gutterBottom>{msingi ? 'Msingi as a CRDB biller' : 'CRDB Bank'}</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          {msingi
            ? <>Institutions pay Msingi invoices at any CRDB branch, CRDB Wakala, on SimBanking or internet banking: they choose Msingi as the biller and type the
              invoice&apos;s payment reference. CRDB asks CIMS to confirm the reference (institution and amount due), takes the money into Msingi&apos;s CRDB account and
              tells CIMS, which records it against the invoice at once and delivers what was paid for.</>
            : <>Payers pay at any CRDB branch, CRDB Wakala, on SimBanking or internet banking: they choose the college as the biller and type the CIMS payment
              reference of their invoice. CRDB asks CIMS to confirm it (the payer&apos;s name and the amount due), takes the money into the college&apos;s CRDB account and
              tells CIMS, which records the payment at once with its receipt and SMS. Part payments are taken; anything beyond the balance is kept as credit.</>}
        </Typography>
        <ErrorAlert error={q.error ?? save.error ?? newKey.error ?? newAddress.error} />
        {busy && <LinearProgress sx={{ mb: 2 }} />}
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" label="Biller code" value={f.billerCode} disabled={!canEdit} onChange={(e) => set({ billerCode: e.target.value })}
            helperText="The code CRDB assigned" /></Grid>
          <Grid size={{ xs: 12, md: 8 }}><TextField fullWidth size="small" label="Biller name" value={f.billerName} disabled={!canEdit} onChange={(e) => set({ billerName: e.target.value })}
            helperText="As payers find it on SimBanking and at agents" /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" label="CRDB collection account" value={f.accountNumber} disabled={!canEdit} onChange={(e) => set({ accountNumber: e.target.value })}
            placeholder="e.g. 0150…" /></Grid>
          <Grid size={{ xs: 12, md: 8 }}><TextField fullWidth size="small" label="CRDB's addresses (optional)" value={f.allowedIps} disabled={!canEdit} onChange={(e) => set({ allowedIps: e.target.value })}
            helperText="Take calls only from these, e.g. 196.41.60.10, 196.41.61.*; empty: any address (the key still has to be right)" /></Grid>
          <Grid size={12}><FormControlLabel control={<Switch checked={f.active} disabled={!canEdit} onChange={(e) => set({ active: e.target.checked })} />}
            label="Take payments through CRDB" /></Grid>
        </Grid>
        {canEdit && <Button variant="contained" sx={{ mt: 1 }} disabled={busy} onClick={() => save.mutate()}>Save</Button>}
      </CardContent></Card>

      {v?.set && v.addresses && (
        <Card><CardContent>
          <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }} useFlexGap flexWrap="wrap">
            <Typography variant="subtitle1" fontWeight={700}>What to give CRDB</Typography>
            <Typography variant="caption" color="text.secondary">{v.lastCallAt ? `CRDB last called ${formatDateTime(v.lastCallAt)}` : 'CRDB has not called yet'}</Typography>
          </Stack>
          <Copyable label="Verify" value={v.addresses.verify} />
          <Copyable label="Payment" value={v.addresses.payment} />
          <Copyable label="Status" value={v.addresses.status} />
          {shownKey ? (
            <Alert severity="warning" sx={{ mt: 1.5 }}>
              <Typography variant="body2" fontWeight={700}>The key, shown once: copy it now and give it to CRDB securely (not by plain email).</Typography>
              <Copyable label="Key" value={shownKey} />
            </Alert>
          ) : (
            <Typography variant="body2" sx={{ mt: 1 }}>Key: <strong>{v.keyEnding}</strong> <Typography component="span" variant="caption" color="text.secondary">(only its end is shown; make a new one if it was lost)</Typography></Typography>
          )}
          <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 1 }}>
            Each call is a JSON POST proved with the key: the body&apos;s HMAC-SHA256 in hex in the <code>X-Signature</code> header (or the key itself in
            <code> X-Api-Key</code>). CIMS signs its answers the same way. Verify: <code>{'{"reference":"812345678901"}'}</code>. Payment:
            <code> {'{"reference", "transactionId", "amount", "paidAt", "channel", "payerName", "payerPhone"}'}</code>. Status: <code>{'{"transactionId"}'}</code>.
          </Typography>
          {canEdit && (
            <Stack direction="row" spacing={1} sx={{ mt: 1.5 }} useFlexGap flexWrap="wrap">
              <Button size="small" disabled={busy} onClick={() => newKey.mutate()}>New key (the old one stops working)</Button>
              <Button size="small" disabled={busy} onClick={() => newAddress.mutate()}>New addresses (the old ones stop working)</Button>
            </Stack>
          )}
        </CardContent></Card>
      )}

      {v?.set && (
        <Card><CardContent>
          <Typography variant="subtitle1" fontWeight={700}>Try a payment reference</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>What CRDB is told when a payer types it. Nothing is recorded.</Typography>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
            <TextField size="small" label="Payment reference" value={reference} onChange={(e) => setReference(e.target.value)} sx={{ minWidth: 240 }}
              onKeyDown={(e) => { if (e.key === 'Enter' && reference.trim()) tryIt.mutate(); }} />
            <Button variant="outlined" disabled={!reference.trim() || tryIt.isPending} onClick={() => tryIt.mutate()}>Verify</Button>
          </Stack>
          <ErrorAlert error={tryIt.error} />
          {a && (
            <Alert severity={ANSWER_COLOUR[a.status] ?? 'info'} sx={{ mt: 1.5 }}>
              <Typography variant="body2" fontWeight={700}>{a.status} · {a.message}</Typography>
              {a.status !== 'INVALID' && (
                <Typography variant="body2">
                  {a.payerName} · {a.description}<br />
                  Due {a.currency} {tzs(a.amountDue)} of {tzs(a.totalAmount)} (paid {tzs(a.paidAmount)}){a.partialPaymentAllowed ? ' · part payments taken' : ''}
                  {a.expiresAt ? ` · reference valid until ${formatDateTime(a.expiresAt)}` : ''}
                </Typography>
              )}
            </Alert>
          )}
        </CardContent></Card>
      )}

      {v?.set && <Transactions base={base} realm={realm} counts={v.counts} />}
    </Stack>
  );
}

function Transactions({ base, realm, counts }: { base: string; realm: 'staff' | 'platform'; counts: Record<string, number> }) {
  const qc = useQueryClient();
  const [status, setStatus] = useState('');
  const q = useQuery({ queryKey: [realm, 'crdb-lines', status], queryFn: () => api<Line[]>(`${base}/transactions${status ? `?status=${status}` : ''}`, { realm }) });
  const [aside, setAside] = useState<Line | null>(null);
  const [reason, setReason] = useState('');
  const m = useMutation({
    mutationFn: () => api(`${base}/transactions/${aside!.id}/aside`, { method: 'POST', realm, body: { reason } }),
    onSuccess: () => { setAside(null); setReason(''); void qc.invalidateQueries({ queryKey: [realm, 'crdb-lines'] }); void qc.invalidateQueries({ queryKey: [realm, 'crdb'] }); },
  });
  const waiting = (counts.UNKNOWN_REFERENCE ?? 0) + (counts.INVALID_BILL ?? 0);
  return (
    <Card><CardContent>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'center' }} spacing={1} sx={{ mb: 1 }}>
        <Box>
          <Typography variant="subtitle1" fontWeight={700}>Payments CRDB reported</Typography>
          <Stack direction="row" spacing={1} sx={{ mt: 0.5 }} useFlexGap flexWrap="wrap">
            <Chip size="small" color="success" label={`${counts.RECORDED ?? 0} recorded`} />
            <Chip size="small" color={waiting ? 'error' : 'default'} variant="outlined" label={`${waiting} refused, to look at`} />
            <Chip size="small" variant="outlined" label={`${counts.SET_ASIDE ?? 0} set aside`} />
          </Stack>
        </Box>
        <TextField select size="small" label="Show" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ width: { xs: '100%', sm: 220 }, flexShrink: 0 }}>
          <MenuItem value="">All</MenuItem>
          {Object.entries(STATUS).map(([k, s]) => <MenuItem key={k} value={k}>{s.label}</MenuItem>)}
        </TextField>
      </Stack>
      <ErrorAlert error={q.error} />
      {q.isLoading ? <Loading /> : !q.data?.length ? (
        <Typography variant="body2" color="text.secondary">No payments from CRDB yet.</Typography>
      ) : (
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Paid</TableCell><TableCell>CRDB transaction</TableCell><TableCell>Reference</TableCell><TableCell>Payer</TableCell>
              <TableCell>Channel</TableCell><TableCell align="right">Amount</TableCell><TableCell>Status</TableCell><TableCell>Receipt / note</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>
              {q.data.map((l) => (
                <TableRow key={l.id}>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(l.paidAt ?? l.receivedAt)}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{l.transactionId}</TableCell>
                  <TableCell sx={{ fontFamily: 'monospace' }}>{l.reference}</TableCell>
                  <TableCell>{l.payerName}{l.payerPhone && <Typography variant="caption" color="text.secondary" display="block">{l.payerPhone}</Typography>}</TableCell>
                  <TableCell>{l.channel ?? '—'}</TableCell>
                  <TableCell align="right">{tzs(l.amount)}</TableCell>
                  <TableCell><Chip size="small" color={STATUS[l.status].color} label={STATUS[l.status].label} /></TableCell>
                  <TableCell>{l.receiptNo ?? l.note}</TableCell>
                  <TableCell>{(l.status === 'UNKNOWN_REFERENCE' || l.status === 'INVALID_BILL') && <Button size="small" onClick={() => setAside(l)}>Set aside</Button>}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Box>
      )}
      <Dialog open={!!aside} onClose={() => setAside(null)} fullWidth maxWidth="xs">
        <DialogTitle>Set aside a refused payment</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
            CIMS refused CRDB transaction {aside?.transactionId} ({aside ? tzs(aside.amount) : ''}). Say what was done, e.g. CRDB reversed it to the payer.
          </Typography>
          <TextField autoFocus fullWidth multiline minRows={2} label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} />
          <ErrorAlert error={m.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setAside(null)}>Back</Button>
          <Button variant="contained" disabled={!reason.trim() || m.isPending} onClick={() => m.mutate()}>Set aside</Button>
        </DialogActions>
      </Dialog>
    </CardContent></Card>
  );
}
