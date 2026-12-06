import VisibilityIcon from '@mui/icons-material/Visibility';
import VisibilityOffIcon from '@mui/icons-material/VisibilityOff';
import {
  Alert, Box, Button, IconButton, InputAdornment, Dialog, DialogActions, DialogContent, DialogTitle, Divider, FormControlLabel, MenuItem, Radio, RadioGroup, Stack,
  TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';

const staff = { realm: 'staff' as const };
const SENDER = /^(?=.*[A-Za-z])[A-Za-z0-9][A-Za-z0-9 ._-]{1,9}[A-Za-z0-9.]$/;

interface Field { name: string; label: string; secret: boolean; choice?: string | null }
interface FieldView extends Field { value?: string | null; set: boolean }
interface ProviderView { code: string; label: string; fields: Field[]; baseUrl: string; reportUrl?: string | null }
export interface SmsAccountView {
  ownAccount: boolean; provider?: string | null; providerLabel?: string | null; environment: string; active: boolean; fields: FieldView[];
  baseUrl?: string | null; reportUrl?: string | null; senderId?: string | null; notifyUrl?: string | null; lastTestAt?: string | null;
  lastTestOk?: boolean | null; lastTestNote?: string | null; updatedByName?: string | null; updatedAt?: string | null; providers: ProviderView[];
  msingiSender: string;
}

/**
 * b174: which SMS account the institution's messages go through: its own account with an SMS provider (NextSMS or Beem), when it has
 * one, or Msingi's (the default, paid from the bundles bought from Msingi).
 */
export function SmsAccountDialog({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['staff', 'messaging', 'sms-account'], queryFn: () => api<SmsAccountView>('/api/messaging/sms-account', staff) });
  const [choice, setChoice] = useState<'MSINGI' | 'OWN'>('MSINGI');
  const [f, setF] = useState({ provider: 'NEXTSMS', environment: 'LIVE', baseUrl: '', reportUrl: '', senderId: '', fields: {} as Record<string, string> });
  const [phone, setPhone] = useState('');
  // b223a: NextSMS by username and password (most accounts) or by API token: only the chosen way's fields are shown and sent
  const [method, setMethod] = useState<string>('login');
  const [shown, setShown] = useState<Record<string, boolean>>({});
  useEffect(() => {
    if (!q.data) return;
    setChoice(q.data.ownAccount ? 'OWN' : 'MSINGI');
    if (q.data.provider) {
      setF({ provider: q.data.provider, environment: q.data.environment, baseUrl: q.data.baseUrl ?? '', reportUrl: q.data.reportUrl ?? '', senderId: q.data.senderId ?? '',
        fields: Object.fromEntries(q.data.fields.filter((x) => !x.secret).map((x) => [x.name, x.value ?? ''])) });
      setMethod(q.data.fields.find((x) => x.name === 'apiToken')?.set ? 'token' : 'login');
    }
  }, [q.data]);
  const done = (v: SmsAccountView) => {
    qc.setQueryData(['staff', 'messaging', 'sms-account'], v);
    qc.invalidateQueries({ queryKey: ['staff', 'messaging', 'overview'] });
  };
  const save = useMutation({
    mutationFn: () => choice === 'MSINGI'
      ? api<SmsAccountView>('/api/messaging/sms-account/use-msingi', { ...staff, method: 'POST' })
      : api<SmsAccountView>('/api/messaging/sms-account', { ...staff, method: 'PUT',
        body: { ...f, fields: Object.fromEntries(Object.entries(f.fields).filter(([k]) => inUse(k))), active: true, baseUrl: f.baseUrl || null, reportUrl: f.reportUrl || null } }),
    onSuccess: (v) => { done(v); setF((x) => ({ ...x, fields: Object.fromEntries(Object.entries(x.fields).filter(([k]) => !v.fields.find((y) => y.name === k)?.secret)) })); },
  });
  const test = useMutation({ mutationFn: () => api<SmsAccountView>('/api/messaging/sms-account/test', { ...staff, method: 'POST' }), onSuccess: done });
  const testSms = useMutation({ mutationFn: () => api<SmsAccountView>('/api/messaging/sms-account/test-sms', { ...staff, method: 'POST', body: { phone } }), onSuccess: done });
  const renew = useMutation({ mutationFn: () => api<SmsAccountView>('/api/messaging/sms-account/notify-address', { ...staff, method: 'POST' }), onSuccess: done });

  const d = q.data;
  const p = d?.providers.find((x) => x.code === f.provider);
  const senderOk = SENDER.test(f.senderId);
  const inUse = (name: string) => {
    const x = p?.fields.find((y) => y.name === name);
    return !x || !x.choice || x.choice === method;
  };
  const has = (x: Field) => !!(f.fields[x.name]?.trim() || (d?.provider === p?.code && d?.fields.find((y) => y.name === x.name)?.set));
  // b223: fields with a choice are alternatives (NextSMS: an API token, or the username and password); one choice complete is enough
  const choices = Array.from(new Set((p?.fields ?? []).filter((x) => x.choice).map((x) => x.choice as string)));
  const missing = !p || p.fields.some((x) => !x.choice && !has(x))
    || (choices.length > 0 && !p.fields.filter((x) => x.choice === method).every(has));
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>SMS account</DialogTitle>
      <DialogContent>
        {!d ? (q.error ? <ErrorAlert error={q.error} /> : <Loading />) : (
          <Stack spacing={2} sx={{ mt: 0.5 }}>
            <RadioGroup value={choice} onChange={(e) => setChoice(e.target.value as 'MSINGI' | 'OWN')}>
              <FormControlLabel value="MSINGI" control={<Radio />} label={
                <Box><Typography>Msingi's SMS account (default)</Typography>
                  <Typography variant="caption" color="text.secondary">Messages go through Msingi Technologies, paid from the SMS bundles bought here; phones
                    show your approved sender name, or {d.msingiSender} until it is approved.</Typography></Box>} sx={{ mb: 1 }} />
              <FormControlLabel value="OWN" control={<Radio />} label={
                <Box><Typography>Our own SMS account</Typography>
                  <Typography variant="caption" color="text.secondary">For a college that already has an account with NextSMS or Beem: messages go through it
                    under the sender name registered on it, and are paid to the provider directly. No bundle from Msingi is needed.</Typography></Box>} />
            </RadioGroup>
            {choice === 'OWN' && (
              <>
                <Divider />
                <Grid container spacing={2}>
                  <Grid size={{ xs: 12, sm: 6, md: 4 }}>
                    <TextField select fullWidth label="Provider" value={f.provider} onChange={(e) => setF({ ...f, provider: e.target.value, fields: {}, baseUrl: '', reportUrl: '' })}>
                      {d.providers.map((x) => <MenuItem key={x.code} value={x.code}>{x.label}</MenuItem>)}
                    </TextField>
                  </Grid>
                  <Grid size={{ xs: 12, sm: 6, md: 4 }}>
                    <TextField select fullWidth label="Mode" value={f.environment} onChange={(e) => setF({ ...f, environment: e.target.value })}
                      helperText={f.provider === 'BEEM' ? 'Beem has no test mode: every message is sent' : f.environment === 'LIVE' ? 'Messages are really sent' : 'NextSMS accepts and answers but sends nothing'}>
                      <MenuItem value="LIVE">Live</MenuItem>
                      <MenuItem value="SANDBOX">Test</MenuItem>
                    </TextField>
                  </Grid>
                  <Grid size={{ xs: 12, sm: 6, md: 4 }}>
                    <TextField fullWidth label="Sender name on your account" value={f.senderId} onChange={(e) => setF({ ...f, senderId: e.target.value.replace(/\s+/g, ' ').trimStart().slice(0, 11) })}
                      error={!!f.senderId && !senderOk} helperText={f.senderId && !senderOk ? '3 to 11 letters, digits, - . _ or spaces, exactly as registered (e.g. Tbr-Polytec)' : 'As approved on your provider account, e.g. TEAPCT'} />
                  </Grid>
                  {f.provider === 'NEXTSMS' && (
                    <Grid size={12}>
                      <Typography variant="body2" color="text.secondary">CIMS signs in to NextSMS with</Typography>
                      <RadioGroup row value={method} onChange={(e) => setMethod(e.target.value)}>
                        <FormControlLabel value="login" control={<Radio size="small" />} label="The NextSMS username and password" />
                        <FormControlLabel value="token" control={<Radio size="small" />} label="An API token" />
                      </RadioGroup>
                      <Typography variant="caption" color="text.secondary">
                        {method === 'login' ? "The NextSMS account's username as shown under My Profile › Profile Information (e.g. Tbr-Polytechnic), not the email address, and its password. Give the account a password used nowhere else; change it here too if it is changed at NextSMS."
                          : 'Only for NextSMS accounts that show an API token (profile › Customization › API Keys).'}
                      </Typography>
                    </Grid>
                  )}
                  {p?.fields.filter((x) => !x.choice || x.choice === method).map((x) => {
                    const old = d.fields.find((y) => y.name === x.name && d.provider === p.code);
                    return (
                      <Grid key={x.name} size={{ xs: 12, sm: 6 }}>
                        <TextField fullWidth label={x.label.replace(/ \(API v[12][^)]*\)/, '')} type={x.secret && !shown[x.name] ? 'password' : 'text'} autoComplete={x.secret ? 'new-password' : 'off'}
                          slotProps={x.secret ? { input: { endAdornment: (
                            <InputAdornment position="end">
                              <IconButton size="small" aria-label={shown[x.name] ? 'Hide' : 'Show'} onClick={() => setShown({ ...shown, [x.name]: !shown[x.name] })}>
                                {shown[x.name] ? <VisibilityOffIcon fontSize="small" /> : <VisibilityIcon fontSize="small" />}
                              </IconButton>
                            </InputAdornment>) } } : undefined}
                          value={f.fields[x.name] ?? ''} onChange={(e) => setF({ ...f, fields: { ...f.fields, [x.name]: e.target.value } })}
                          helperText={x.secret ? (old?.set ? 'Saved (never shown). Leave blank to keep it.' : 'Not saved yet') : undefined} />
                      </Grid>
                    );
                  })}
                  {p && (
                    <Grid size={{ xs: 12, sm: 6 }}>
                      <TextField fullWidth label="API address (optional)" value={f.baseUrl} onChange={(e) => setF({ ...f, baseUrl: e.target.value })} helperText={`Leave blank for ${p.baseUrl}`} />
                    </Grid>
                  )}
                </Grid>
              </>
            )}
            <ErrorAlert error={save.error ?? test.error ?? testSms.error ?? renew.error} />
            {save.isSuccess && <Alert severity="success">{d.ownAccount ? `Saved: messages now go through your ${d.providerLabel} account.` : 'Saved: messages go through Msingi\'s account.'}</Alert>}
            {d.ownAccount && (
              <>
                {d.lastTestAt && <Alert severity={d.lastTestOk ? 'success' : 'error'}>{`${d.lastTestNote ?? ''} (${formatDateTime(d.lastTestAt)})`}</Alert>}
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }} sx={{ '& .MuiButton-root': { whiteSpace: 'nowrap', flexShrink: 0 } }}>
                  <Button variant="outlined" disabled={test.isPending} onClick={() => test.mutate()}>Test the credentials</Button>
                  <Box sx={{ flex: 1 }} />
                  <TextField size="small" label="Phone for a test SMS" placeholder="0712 345 678" value={phone} onChange={(e) => setPhone(e.target.value)} />
                  <Button variant="outlined" disabled={testSms.isPending || !phone.trim()} onClick={() => testSms.mutate()}>Send a test SMS</Button>
                </Stack>
                {d.notifyUrl && (
                  <Box>
                    <Typography variant="subtitle2">Delivery-report address (optional)</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                      Only if your provider's dashboard has a place for a delivery report (DLR) or webhook address (newer NextSMS accounts: Customer Profile ›
                      Customization › Webhooks): enter it there so CIMS hears at once whether each message reached the phone. Without it (e.g. NextSMS user
                      portal 1.9) CIMS asks the provider about each message itself, a little later. It contains a secret part: share it only with the provider.
                    </Typography>
                    <Typography variant="body2" sx={{ fontFamily: 'monospace', wordBreak: 'break-all', p: 1, bgcolor: 'action.hover', borderRadius: 1 }}>{d.notifyUrl}</Typography>
                    <Button size="small" sx={{ mt: 1 }} disabled={renew.isPending} onClick={() => renew.mutate()}>Make a new address</Button>
                  </Box>
                )}
              </>
            )}
            {d.updatedByName && <Typography variant="caption" color="text.secondary">Last changed by {d.updatedByName} on {formatDateTime(d.updatedAt ?? undefined)}.</Typography>}
          </Stack>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={!d || save.isPending || (choice === 'OWN' && (!senderOk || missing))} onClick={() => save.mutate()}>
          {choice === 'OWN' ? 'Save and use our account' : 'Use Msingi\'s account'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
