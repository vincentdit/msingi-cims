import KeyIcon from '@mui/icons-material/VpnKeyOutlined';
import { Waiting } from '../../components/Progress';
import PaymentsIcon from '@mui/icons-material/PaymentsOutlined';
import { Alert, Box, Button, Card, CardContent, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert } from '../../components/common';

/** b145: the institution's own NACTVET upload key: NACTVET accepts uploads only with it. Kept encrypted; only its last four shown. */
export interface UploadKeyStatus { set: boolean; last4?: string; setByName?: string; setAt?: string }
const staff = { realm: 'staff' as const };
export const UPLOAD_KEY = ['admission', 'nactvet-upload-key'];

export function useUploadKey() {
  return useQuery({ queryKey: UPLOAD_KEY, queryFn: () => api<UploadKeyStatus>('/api/admission/nactvet-upload-key', staff) });
}

export function NactvetUploadKeyCard({ canEdit }: { canEdit: boolean }) {
  return <KeyCard canEdit={canEdit} path="/api/admission/nactvet-upload-key" queryKey={UPLOAD_KEY} title="NACTVET upload key" label="Upload key from NACTVET"
    setText="Uploads to NACTVET use it."
    unsetText={'NACTVET accepts applicants only with the college\'s own upload key, which NACTVET issues to the college. Without it NACTVET refuses the upload ("Not authorized or Invalid key").'} />;
}

export const PAYMENT_KEY = ['admission', 'nactvet-payment-key'];

/** b165: the key NACTVET gives for checking the balance of the verification fee; without it the upload key is used. */
export function NactvetPaymentKeyCard({ canEdit }: { canEdit: boolean }) {
  return <KeyCard canEdit={canEdit} path="/api/admission/nactvet-payment-key" queryKey={PAYMENT_KEY} title="NACTVET payment key" label="Payment key from NACTVET"
    setText="Checking the verification fee's balance uses it."
    unsetText="The key NACTVET gives the college for checking what is left of the verification fee paid under a payment reference. Until it is entered, CIMS checks with the upload key." />;
}

/**
 * b265: the college's own NACTVET pair for its student services (status changes, next levels): the authorization key and the
 * api_code NACTVET issues to the institution. Both are needed; without them CIMS uses the server's shared pair.
 */
export function NactvetServiceKeyCards({ canEdit }: { canEdit: boolean }) {
  return (
    <Stack spacing={1.5}>
      <KeyCard canEdit={canEdit} path="/api/admission/nactvet-service-key/key" queryKey={['admission', 'nactvet-service-key', 'key']}
        title="NACTVET services key (authorization)" label="Authorization from NACTVET"
        setText="Status changes and next levels use it, with the api code."
        unsetText={'The authorization NACTVET issues to the college for its student services (change of status, next NTA level). Until it and the api code are entered, CIMS uses the server\'s shared key, which NACTVET answers with "Currently enrolled in another institution".'} />
      <KeyCard canEdit={canEdit} path="/api/admission/nactvet-service-key/code" queryKey={['admission', 'nactvet-service-key', 'code']}
        title="NACTVET services api code" label="api_code from NACTVET"
        setText="Status changes and next levels use it, with the services key."
        unsetText="The api_code NACTVET issues to the college together with its services key." />
    </Stack>
  );
}

export interface Balance {
  reference: string; found: boolean; message?: string | null; paid?: number | null; used?: number | null; balance?: number | null;
  applicants?: number | null; details: Record<string, string>;
}
const tzs = (n?: number | null) => (n == null ? '—' : `TZS ${Number(n).toLocaleString('en-US')}`);

export function useBalanceCheck(reference: string) {
  return useMutation({ mutationFn: () => api<Balance>(`/api/admission/nactvet-payment-balance?reference=${encodeURIComponent(reference)}`, staff) });
}

/** b163-b165: NACTVET's answer about a payment reference: the balance, and what to do when nothing is left. */
export function BalanceResult({ b, sending }: { b: Balance; sending?: number }) {
  // b334: a 5xx code is a failure inside NACTVET's system, not an unknown reference
  const failed = /NACTVET code 5\d\d/.test(b.message ?? '');
  if (!b.found && failed) return (
    <Alert severity="error" sx={{ mt: 1 }}>
      <Typography variant="body2" fontWeight={600}>{`NACTVET's system failed while checking payment reference ${b.reference}${b.message ? ` (${b.message})` : ''}.`}</Typography>
      <Typography variant="body2">The fault is at NACTVET, not in the reference or in CIMS, and an upload with this reference is likely to fail the same way. Ask NACTVET to check this payment reference against the college&apos;s upload key, or prepare a file and upload it on the NACTVET portal instead.</Typography>
    </Alert>
  );
  if (!b.found) return <Alert severity="warning" sx={{ mt: 1 }}>{`NACTVET does not know payment reference ${b.reference}${b.message ? `: ${b.message}` : ''}. Check the payment reference.`}</Alert>;
  const empty = b.balance != null && Number(b.balance) <= 0;
  return (
    <Alert severity={empty ? 'error' : 'success'} sx={{ mt: 1 }}>
      <Typography variant="body2" fontWeight={600}>{`Balance at NACTVET for ${b.reference}: ${b.balance == null ? '—' : Number(b.balance).toLocaleString('en-US')}`}</Typography>
      {empty && (
        <Typography variant="body2">Nothing is left under this payment reference: NACTVET will refuse the upload. Pay NACTVET&apos;s verification fee for these applicants (a new payment reference), then submit with that reference.</Typography>
      )}
      {(b.paid != null || b.used != null || b.applicants != null) && (
        <Typography variant="body2">{[b.paid != null ? `Paid ${tzs(b.paid)}` : null, b.used != null ? `used ${tzs(b.used)}` : null,
          b.applicants != null ? `enough for ${b.applicants} more applicant(s)` : null].filter(Boolean).join(' · ')}</Typography>
      )}
      {sending != null && b.applicants != null && b.applicants < sending && (
        <Typography variant="body2" sx={{ mt: 0.5 }}>{`That is fewer than the ${sending} you are about to send: tick that many, or pay the rest to NACTVET first.`}</Typography>
      )}
    </Alert>
  );
}

/** b165: check a payment reference's balance at NACTVET any time, before paying more or submitting. */
export function PaymentBalanceCard() {
  const [ref, setRef] = useState('');
  const check = useBalanceCheck(ref.trim());
  return (
    <Card variant="outlined">
      <CardContent>
        <Stack direction="row" spacing={1.5} alignItems="flex-start">
          <PaymentsIcon color="primary" sx={{ mt: 0.25 }} />
          <Box sx={{ flex: 1 }}>
            <Typography fontWeight={600}>NACTVET verification fee balance</Typography>
            <Typography variant="body2" color="text.secondary">
              NACTVET charges the verification fee per applicant against the payment reference it was paid under. Check what is left before submitting.
            </Typography>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ mt: 1.5 }}>
              <TextField size="small" label="Payment reference" value={ref} onChange={(e) => { setRef(e.target.value); check.reset(); }}
                inputProps={{ maxLength: 40 }} sx={{ flex: 1, maxWidth: 360 }} onKeyDown={(e) => { if (e.key === 'Enter' && ref.trim()) check.mutate(); }} />
              <Button variant="contained" disabled={!ref.trim() || check.isPending} onClick={() => check.mutate()}>
                {check.isPending ? 'Asking NACTVET…' : 'Check balance'}
              </Button>
            </Stack>
            <Waiting active={check.isPending} message="Asking NACTVET for the balance" expected={10} />
            <ErrorAlert error={check.error} />
            {check.data && <BalanceResult b={check.data} />}
          </Box>
        </Stack>
      </CardContent>
    </Card>
  );
}

/** b165: a NACTVET key the college keeps (upload, or payment check): set, replace, remove; never shown again. */
function KeyCard({ canEdit, path, queryKey, title, setText, unsetText, label }: {
  canEdit: boolean; path: string; queryKey: string[]; title: string; setText: string; unsetText: string; label: string;
}) {
  const q = useQuery({ queryKey, queryFn: () => api<UploadKeyStatus>(path, staff) });
  const qc = useQueryClient();
  const [editing, setEditing] = useState(false);
  const [key, setKey] = useState('');
  const done = (s: UploadKeyStatus) => { qc.setQueryData(queryKey, s); setEditing(false); setKey(''); };
  const save = useMutation({ mutationFn: () => api<UploadKeyStatus>(path, { ...staff, method: 'PUT', body: { key } }), onSuccess: done });
  const remove = useMutation({ mutationFn: () => api<UploadKeyStatus>(path, { ...staff, method: 'DELETE' }), onSuccess: done });
  const s = q.data;
  return (
    <Card variant="outlined">
      <CardContent>
        <Stack direction="row" spacing={1.5} alignItems="flex-start">
          <KeyIcon color={s?.set ? 'success' : 'warning'} sx={{ mt: 0.25 }} />
          <Box sx={{ flex: 1 }}>
            <Typography fontWeight={600}>{title}</Typography>
            {s?.set ? (
              <Typography variant="body2" color="text.secondary">
                {`Set, ending in ${s.last4}${s.setByName ? `, by ${s.setByName}` : ''}${s.setAt ? ` on ${formatDateTime(s.setAt)}` : ''}. ${setText} It is kept encrypted and never shown again.`}
              </Typography>
            ) : (
              <Typography variant="body2" color="text.secondary">
                {unsetText}
              </Typography>
            )}
            {editing && (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ mt: 1.5 }}>
                <TextField size="small" type="password" label={label} value={key} onChange={(e) => setKey(e.target.value)} sx={{ flex: 1 }}
                  autoComplete="off" inputProps={{ maxLength: 200 }} />
                <Button variant="contained" disabled={save.isPending || key.trim().length < 8} onClick={() => save.mutate()}>Save</Button>
                <Button onClick={() => { setEditing(false); setKey(''); }}>Cancel</Button>
              </Stack>
            )}
            <ErrorAlert error={save.error ?? remove.error ?? q.error} />
          </Box>
          {canEdit && !editing && (
            <Stack direction="row" spacing={1}>
              <Button size="small" onClick={() => setEditing(true)}>{s?.set ? 'Replace' : 'Enter the key'}</Button>
              {s?.set && <Button size="small" color="error" disabled={remove.isPending} onClick={() => remove.mutate()}>Remove</Button>}
            </Stack>
          )}
        </Stack>
        {!canEdit && !s?.set && <Alert severity="info" sx={{ mt: 1.5 }}>The institution&apos;s administrator enters the key.</Alert>}
      </CardContent>
    </Card>
  );
}
