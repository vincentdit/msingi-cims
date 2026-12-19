import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Table, TableCell, TableHead,
  TableRow, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime, formatTzs } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { TableBody } from '../../components/PagedTableBody';

const staff = { realm: 'staff' as const };

interface Named { id: number; name: string }
interface Link { kind: 'ACCOUNT' | 'BANK'; account: string; usedFor: string; sageId?: number | null; sageName?: string | null }
export interface SageOneConnection {
  simulated: boolean; connected: boolean; username?: string; companyId?: number; companyName?: string; taxTypeId?: number; taxTypeName?: string;
  updatedByName?: string; updatedAt?: string; links: Link[]; missing: string[];
}
interface Options { companies: Named[]; accounts: Named[]; bankAccounts: Named[]; taxTypes: Named[] }
interface Post { id: number; docIndex: number; docType: string; reference?: string; customerCode?: string; amount: number; status: 'SENT' | 'FAILED' | 'UNSURE' | 'MANUAL'; message?: string; sentByName: string; sentAt: string }
interface SendResult { exportNo: string; documents: number; sent: number; failed: number; unsure: number; manual: number; alreadySent: number; posts: Post[] }

const STATUS: Record<Post['status'], { label: string; color: 'success' | 'error' | 'warning' | 'default' }> = {
  SENT: { label: 'In Sage One', color: 'success' },
  FAILED: { label: 'Refused', color: 'error' },
  UNSURE: { label: 'No answer', color: 'warning' },
  MANUAL: { label: 'Enter by hand', color: 'default' },
};

/** b413: Sage One (South Africa) — the connection and the Sage One account each account code goes to. */
export function SageOneCard({ canEdit }: { canEdit: boolean }) {
  const qc = useQueryClient();
  const conn = useQuery({ queryKey: ['sage-one'], queryFn: () => api<SageOneConnection>('/api/sage/one', staff) });
  const [user, setUser] = useState('');
  const [password, setPassword] = useState('');
  const [companyId, setCompanyId] = useState<number | ''>('');
  const [taxTypeId, setTaxTypeId] = useState<number | ''>('');
  const [opts, setOpts] = useState<Options | null>(null);
  const [links, setLinks] = useState<Record<string, number | ''>>({});
  useEffect(() => {
    const c = conn.data;
    if (!c) return;
    setUser(c.username ?? '');
    setCompanyId(c.companyId ?? '');
    setTaxTypeId(c.taxTypeId ?? '');
    const m: Record<string, number | ''> = {};
    c.links.forEach((l) => { m[`${l.kind}:${l.account}`] = l.sageId ?? ''; });
    setLinks(m);
  }, [conn.data]);
  const options = useQuery({
    queryKey: ['sage-one-options'], enabled: !!conn.data?.connected && canEdit,
    queryFn: () => api<Options>('/api/sage/one/options', staff), retry: false,
  });
  useEffect(() => { if (options.data) setOpts(options.data); }, [options.data]);
  const connect = useMutation({
    mutationFn: () => api<Options>('/api/sage/one', {
      ...staff, method: 'PUT', body: { username: user, password: password || null, companyId: companyId || null, taxTypeId: taxTypeId || null },
    }),
    onSuccess: (o) => { setOpts(o); setPassword(''); qc.invalidateQueries({ queryKey: ['sage-one'] }); },
  });
  const saveLinks = useMutation({
    mutationFn: () => api<SageOneConnection>('/api/sage/one/links', {
      ...staff, method: 'PUT', body: Object.entries(links).map(([k, v]) => ({ kind: k.split(':')[0], account: k.substring(k.indexOf(':') + 1), sageId: v || null })),
    }),
    onSuccess: (d) => qc.setQueryData(['sage-one'], d),
  });
  if (conn.isLoading) return <Loading />;
  if (conn.error) return <ErrorAlert error={conn.error} />;
  const c = conn.data!;
  return (
    <Card><CardContent>
      <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} sx={{ mb: 1 }}>
        <Typography variant="subtitle2">Sage One (South Africa): send directly</Typography>
        {c.connected
          ? <Chip size="small" color="success" label={`Connected to ${c.companyName}`} />
          : <Chip size="small" label="Not connected" />}
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Sage One sends each export straight into the company&apos;s books: invoices and credit notes on the accounts linked below, receipts into the linked
        bank accounts, each payer as a Sage One customer. Use a Sage One user that may enter customer documents; the password is kept encrypted.
      </Typography>
      {c.simulated && <Alert severity="info" sx={{ mb: 2 }}>Test mode: nothing reaches Sage One until Msingi switches this server to live.</Alert>}
      <Grid container spacing={2}>
        <Grid size={{ xs: 12, sm: 6, md: 3 }}>
          <TextField fullWidth size="small" label="Sage One user (email)" value={user} disabled={!canEdit} onChange={(e) => setUser(e.target.value)} />
        </Grid>
        <Grid size={{ xs: 12, sm: 6, md: 3 }}>
          <TextField fullWidth size="small" type="password" label="Sage One password" value={password} disabled={!canEdit} autoComplete="new-password"
            helperText={c.username ? 'Leave empty to keep the one saved' : undefined} onChange={(e) => setPassword(e.target.value)} />
        </Grid>
        {opts && opts.companies.length > 0 && <Grid size={{ xs: 12, sm: 6, md: 3 }}>
          <TextField select fullWidth size="small" label="Company" value={companyId} disabled={!canEdit} onChange={(e) => setCompanyId(Number(e.target.value))}>
            {opts.companies.map((x) => <MenuItem key={x.id} value={x.id}>{x.name}</MenuItem>)}
          </TextField>
        </Grid>}
        {opts && opts.taxTypes.length > 0 && <Grid size={{ xs: 12, sm: 6, md: 3 }}>
          <TextField select fullWidth size="small" label="Tax type on fee lines" value={taxTypeId} disabled={!canEdit}
            helperText="Usually exempt: fees carry no VAT" onChange={(e) => setTaxTypeId(Number(e.target.value))}>
            {opts.taxTypes.map((x) => <MenuItem key={x.id} value={x.id}>{x.name}</MenuItem>)}
          </TextField>
        </Grid>}
      </Grid>
      <ErrorAlert error={connect.error} />
      {canEdit && <Box sx={{ mt: 1 }}>
        <Button variant="outlined" disabled={!user || connect.isPending} onClick={() => connect.mutate()}>
          {opts?.companies.length ? 'Save the connection' : 'Sign in to Sage One'}
        </Button>
      </Box>}
      {c.connected && c.links.length > 0 && <>
        <Typography variant="subtitle2" sx={{ mt: 3 }} gutterBottom>Accounts in Sage One</Typography>
        {c.missing.length > 0 && <Alert severity="warning" sx={{ mb: 1 }}>{`Link every account before sending: ${c.missing.length} still to link.`}</Alert>}
        <Box sx={{ overflowX: 'auto' }}><Table size="small">
          <TableHead><TableRow><TableCell>Account in the Sage mapping</TableCell><TableCell>Used for</TableCell><TableCell>Sage One account</TableCell></TableRow></TableHead>
          <TableBody>{c.links.map((l) => {
            const k = `${l.kind}:${l.account}`;
            const list = l.kind === 'BANK' ? opts?.bankAccounts : opts?.accounts;
            return (
              <TableRow key={k}>
                <TableCell>{l.account}</TableCell><TableCell>{l.usedFor}</TableCell>
                <TableCell sx={{ minWidth: 240 }}>
                  {canEdit && list ? (
                    <TextField select fullWidth size="small" value={links[k] ?? ''} label={l.kind === 'BANK' ? 'Bank account' : 'Account'}
                      onChange={(e) => setLinks({ ...links, [k]: Number(e.target.value) })}>
                      {list.map((x) => <MenuItem key={x.id} value={x.id}>{x.name}</MenuItem>)}
                    </TextField>
                  ) : (l.sageName ?? '—')}
                </TableCell>
              </TableRow>
            );
          })}</TableBody>
        </Table></Box>
        <ErrorAlert error={options.error ?? saveLinks.error} />
        {canEdit && <Box sx={{ mt: 1 }}><Button variant="contained" disabled={saveLinks.isPending || !opts} onClick={() => saveLinks.mutate()}>Save the links</Button></Box>}
      </>}
      {c.updatedByName && <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1 }}>
        {`Last changed by ${c.updatedByName} · ${formatDateTime(c.updatedAt!)}`}
      </Typography>}
    </CardContent></Card>
  );
}

/** b413: an export's documents in Sage One, and the button that sends what is not there yet. */
export function SageOneSend({ exportId, exportNo, canSend }: { exportId: number; exportNo: string; canSend: boolean }) {
  const qc = useQueryClient();
  const [open, setOpen] = useState(false);
  const posts = useQuery({ queryKey: ['sage-one-posts', exportId], enabled: open, queryFn: () => api<Post[]>(`/api/sage/exports/${exportId}/sage-one`, staff) });
  const [result, setResult] = useState<SendResult | null>(null);
  const send = useMutation({
    mutationFn: () => api<SendResult>(`/api/sage/exports/${exportId}/sage-one`, { ...staff, method: 'POST' }),
    onSuccess: (r) => { setResult(r); qc.setQueryData(['sage-one-posts', exportId], r.posts); },
  });
  const resolve = useMutation({
    mutationFn: ({ id, action }: { id: number; action: 'FOUND' | 'RETRY' }) => api(`/api/sage/one/posts/${id}?action=${action}`, { ...staff, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['sage-one-posts', exportId] }),
  });
  const rows = posts.data ?? [];
  return (
    <>
      <Button size="small" onClick={() => setOpen(true)}>Sage One</Button>
      <Dialog open={open} onClose={() => setOpen(false)} maxWidth="md" fullWidth>
        <DialogTitle>{`${exportNo} in Sage One`}</DialogTitle>
        <DialogContent>
          {result && <Alert severity={result.failed || result.unsure ? 'warning' : 'success'} sx={{ mb: 2 }}>
            {`Sent ${result.sent}, already there ${result.alreadySent}, refused ${result.failed}, no answer ${result.unsure}, to enter by hand ${result.manual} (of ${result.documents}).`}
          </Alert>}
          <ErrorAlert error={send.error ?? resolve.error ?? posts.error} />
          {posts.isLoading ? <Loading /> : rows.length === 0 ? <Typography color="text.secondary">Nothing sent to Sage One yet.</Typography> : (
            <Box sx={{ overflowX: 'auto' }}><Table size="small">
              <TableHead><TableRow><TableCell>Reference</TableCell><TableCell>Customer</TableCell><TableCell align="right">Amount</TableCell>
                <TableCell>In Sage One</TableCell><TableCell /></TableRow></TableHead>
              <TableBody>{rows.map((p) => (
                <TableRow key={p.id}>
                  <TableCell>{p.reference}</TableCell><TableCell>{p.customerCode}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>{formatTzs(p.amount)}</TableCell>
                  <TableCell>
                    <Chip size="small" color={STATUS[p.status].color} label={STATUS[p.status].label} />
                    {p.message && <Typography variant="caption" color="text.secondary" component="div">{p.message}</Typography>}
                  </TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>
                    {canSend && p.status === 'UNSURE' && <>
                      <Button size="small" onClick={() => resolve.mutate({ id: p.id, action: 'FOUND' })}>It is in Sage One</Button>
                      <Button size="small" onClick={() => resolve.mutate({ id: p.id, action: 'RETRY' })}>Send it again</Button>
                    </>}
                  </TableCell>
                </TableRow>
              ))}</TableBody>
            </Table></Box>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>Close</Button>
          {canSend && <Button variant="contained" disabled={send.isPending} onClick={() => send.mutate()}>{send.isPending ? 'Sending…' : 'Send what is not in Sage One yet'}</Button>}
        </DialogActions>
      </Dialog>
    </>
  );
}
