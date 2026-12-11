import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, LinearProgress, MenuItem, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert } from '../../components/common';

const staff = { realm: 'staff' as const };

/** b288: what CIMS found for an address: the provider behind its mail servers and each outgoing server tried from the CIMS server. */
interface Found {
  domain: string; mailServers: string[]; provider?: string | null; advice: string;
  candidates: { host: string; port: number; security: 'SSL' | 'STARTTLS'; reachable: boolean; why: string }[];
}
const PATH = '/api/messaging/mail-account';

export interface MailAccount {
  set: boolean; active: boolean; host?: string; port?: number; security?: 'STARTTLS' | 'SSL' | 'NONE'; username?: string; passwordSet: boolean;
  fromAddress?: string; fromName?: string; lastTestAt?: string; lastTestOk?: boolean; lastTestError?: string; updatedByName?: string;
  updatedAt?: string; platformFrom: string;
}

export function useMailAccount(enabled: boolean) {
  return useQuery({ queryKey: ['messaging', 'mail-account'], enabled, queryFn: () => api<MailAccount>(PATH, staff) });
}

/**
 * b272: the institution's own mail server (SMTP). Saved, it stays off until a test e-mail goes through; then the institution's e-mails
 * go out through it, from its own address. The password is kept encrypted and never shown again.
 */
export function MailAccountDialog({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const q = useMailAccount(true);
  const d = q.data;
  const [f, setF] = useState({ host: '', port: '587', security: 'STARTTLS', username: '', password: '', fromAddress: '', fromName: '' });
  const [to, setTo] = useState('');
  useEffect(() => {
    if (d?.set) setF({ host: d.host ?? '', port: String(d.port ?? 587), security: d.security ?? 'STARTTLS', username: d.username ?? '', password: '',
      fromAddress: d.fromAddress ?? '', fromName: d.fromName ?? '' });
  }, [d?.set]); // eslint-disable-line react-hooks/exhaustive-deps
  const done = (v: MailAccount) => { qc.setQueryData(['messaging', 'mail-account'], v); qc.invalidateQueries({ queryKey: ['messaging'] }); };
  const save = useMutation({
    mutationFn: () => api<MailAccount>(PATH, { ...staff, method: 'PUT', body: { ...f, port: Number(f.port), password: f.password || null, username: f.username || null, fromName: f.fromName || null } }),
    onSuccess: (v) => { setF((x) => ({ ...x, password: '' })); done(v); },
  });
  const test = useMutation({ mutationFn: () => api<MailAccount>(`${PATH}/test`, { ...staff, method: 'POST', body: { to: to.trim() } }), onSuccess: done });
  const off = useMutation({ mutationFn: () => api<MailAccount>(`${PATH}/use-msingi`, { ...staff, method: 'POST' }), onSuccess: done });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF((x) => {
    const n = { ...x, [k]: e.target.value };
    if (k === 'security') n.port = e.target.value === 'SSL' ? '465' : e.target.value === 'STARTTLS' ? '587' : '25';
    return n;
  });
  const find = useMutation({ mutationFn: () => api<Found>(`${PATH}/find?email=${encodeURIComponent(f.fromAddress.trim())}`, staff) });
  const use = (c: Found['candidates'][number]) => setF((x) => ({ ...x, host: c.host, port: String(c.port), security: c.security,
    username: x.username || x.fromAddress.trim() }));
  const busy = save.isPending || test.isPending || off.isPending;
  const changed = !d?.set || f.host !== (d.host ?? '') || f.port !== String(d.port ?? '') || f.security !== d.security || f.username !== (d.username ?? '')
    || !!f.password || f.fromAddress !== (d.fromAddress ?? '') || f.fromName !== (d.fromName ?? '');
  return (
    <Dialog open onClose={busy ? undefined : onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Mail server</DialogTitle>
      <DialogContent>
        {(q.isLoading || busy) && <LinearProgress sx={{ mb: 2 }} />}
        {d && (
          <Stack spacing={2}>
            <Typography variant="body2" color="text.secondary">
              CIMS sends the college&apos;s e-mails (letters, receipts, reports, verification codes) through Msingi&apos;s mail server, from {d.platformFrom}.
              With the college&apos;s own mail server, they go out from the college&apos;s own address instead. Your e-mail provider or IT office gives these
              settings (often under &quot;SMTP&quot; or &quot;outgoing mail&quot;).
            </Typography>
            <Stack direction="row" spacing={1} alignItems="center">
              <Chip size="small" color={d.active ? 'success' : 'default'} label={d.active ? `In use: ${d.host}` : 'Not in use: Msingi\'s mail server sends'} />
              {d.lastTestAt && <Typography variant="caption" color="text.secondary">Last test {formatDateTime(d.lastTestAt)}: {d.lastTestOk ? 'went through' : 'failed'}</Typography>}
            </Stack>
            {d.lastTestOk === false && d.lastTestError && <Alert severity="error" sx={{ overflowWrap: 'anywhere' }}>{d.lastTestError}</Alert>}
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
              <TextField size="small" label="Mail server (SMTP host)" placeholder="mail.college.ac.tz" value={f.host} onChange={set('host')} sx={{ flex: 2 }} />
              <TextField size="small" select label="Security" value={f.security} onChange={set('security')} sx={{ flex: 1 }}>
                <MenuItem value="STARTTLS">STARTTLS (587)</MenuItem>
                <MenuItem value="SSL">SSL/TLS (465)</MenuItem>
                <MenuItem value="NONE">None (not advised)</MenuItem>
              </TextField>
              <TextField size="small" label="Port" value={f.port} onChange={set('port')} sx={{ width: 90 }} slotProps={{ htmlInput: { inputMode: 'numeric' } }} />
            </Stack>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
              <TextField size="small" label="User name" value={f.username} onChange={set('username')} sx={{ flex: 1 }} autoComplete="off" />
              <TextField size="small" type="password" label="Password" value={f.password} onChange={set('password')} sx={{ flex: 1 }} autoComplete="new-password"
                helperText={d.passwordSet ? 'Set. Leave empty to keep it.' : undefined} />
            </Stack>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
              <TextField size="small" label="Send from (address)" placeholder="registry@college.ac.tz" value={f.fromAddress} onChange={set('fromAddress')} sx={{ flex: 1 }} />
              <TextField size="small" label="Sender name" placeholder="the college's name" value={f.fromName} onChange={set('fromName')} sx={{ flex: 1 }} />
            </Stack>
            <Box>
              <Button size="small" variant="outlined" disabled={!f.fromAddress.includes('@') || find.isPending} onClick={() => find.mutate()}>
                {find.isPending ? 'Looking…' : 'Find the settings for this address'}
              </Button>
              <Typography variant="caption" color="text.secondary" sx={{ ml: 1 }}>
                From the address&apos;s mail servers; each outgoing server is tried from the CIMS server. Nothing is sent.
              </Typography>
            </Box>
            <ErrorAlert error={find.error} />
            {find.data && (
              <Alert severity={find.data.candidates.some((c) => c.reachable) ? 'info' : 'warning'}>
                <Typography variant="body2" sx={{ mb: 1 }}>
                  {find.data.domain}: {find.data.mailServers.length ? `mail is received by ${find.data.mailServers.join(', ')}` : 'no mail servers found'}
                  {find.data.provider ? ` (${find.data.provider})` : ''}. {find.data.advice}
                </Typography>
                <Stack spacing={0.5}>
                  {find.data.candidates.map((c) => (
                    <Stack key={`${c.host}:${c.port}`} direction="row" spacing={1} alignItems="center">
                      <Chip size="small" color={c.reachable ? 'success' : 'default'} variant={c.reachable ? 'filled' : 'outlined'}
                        label={c.reachable ? 'answers' : 'no answer'} />
                      <Typography variant="body2" sx={{ fontFamily: 'monospace' }}>{c.host}:{c.port}</Typography>
                      <Typography variant="caption" color="text.secondary">{c.security === 'SSL' ? 'SSL/TLS' : 'STARTTLS'}</Typography>
                      {c.reachable && <Button size="small" onClick={() => use(c)}>Use</Button>}
                    </Stack>
                  ))}
                </Stack>
              </Alert>
            )}
            {f.security === 'NONE' && <Alert severity="warning">Without security the password and every e-mail cross the internet readable. Use STARTTLS or SSL/TLS if the server offers it.</Alert>}
            <ErrorAlert error={save.error ?? test.error ?? off.error} />
            {d.set && !changed && (
              <Box sx={{ p: 1.5, borderRadius: 1, bgcolor: 'action.hover' }}>
                <Typography variant="subtitle2" sx={{ mb: 1 }}>Test it</Typography>
                <Typography variant="caption" color="text.secondary" display="block" sx={{ mb: 1 }}>
                  A test e-mail goes through the college&apos;s server. Once it goes through, the college&apos;s e-mails use it.
                </Typography>
                <Stack direction="row" spacing={1}>
                  <TextField size="small" label="Send the test to" placeholder="you@college.ac.tz" value={to} onChange={(e) => setTo(e.target.value)} sx={{ flex: 1 }} />
                  <Button variant="outlined" disabled={!to.includes('@') || busy} onClick={() => test.mutate()}>Send test</Button>
                </Stack>
              </Box>
            )}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        {d?.active && <Button color="warning" disabled={busy} onClick={() => off.mutate()} sx={{ mr: 'auto' }}>Use Msingi&apos;s server</Button>}
        <Button onClick={onClose} disabled={busy}>Close</Button>
        <Button variant="contained" disabled={busy || !changed || !f.host.trim() || !f.fromAddress.includes('@') || !Number(f.port)} onClick={() => save.mutate()}>
          Save
        </Button>
      </DialogActions>
    </Dialog>
  );
}
