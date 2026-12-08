import { Alert, Box, Button, Card, CardContent, Chip, FormControlLabel, LinearProgress, Stack, Switch, TextField, Typography } from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';


export interface NmbView {
  set?: boolean; active: boolean; baseUrl: string; apiVersion: string; bankId?: string; accountId?: string; viewId: string; username?: string;
  passwordSet: boolean; consumerKeySet: boolean; notifyUrl?: string; readFrom?: string; lastFetchAt?: string; lastFetchOk?: boolean; lastFetchNote?: string;
  lastTestAt?: string; lastTestOk?: boolean; lastTestNote?: string; counts: Record<string, number>; sandboxUrl?: string;
}

/**
 * b253: the college's account at NMB Bank, read through NMB's Open Banking API. Payers pay into it at a branch, an NMB Wakala, on NMB
 * Mkononi or from any bank or mobile money through TIPS, quoting the CIMS payment reference; CIMS records those payments by itself.
 */
export default function NmbTab({ canEdit, base = '/api/finance/nmb', realm = 'staff', msingi = false }:
  { canEdit: boolean; base?: string; realm?: 'staff' | 'platform'; msingi?: boolean }) {
  const qc = useQueryClient();
  const staff = { realm };
  const key = [realm, 'nmb'];
  const q = useQuery({ queryKey: key, queryFn: () => api<NmbView>(base, staff) });
  const [f, setF] = useState({ active: false, baseUrl: '', apiVersion: 'v4.0.0', bankId: '', accountId: '', viewId: 'owner', username: '', password: '', consumerKey: '', readFrom: '' });
  useEffect(() => {
    const v = q.data;
    if (v) setF({ active: v.active, baseUrl: v.baseUrl, apiVersion: v.apiVersion, bankId: v.bankId ?? '', accountId: v.accountId ?? '', viewId: v.viewId,
      username: v.username ?? '', password: '', consumerKey: '', readFrom: v.readFrom ? v.readFrom.slice(0, 10) : '' });
  }, [q.data]);
  const done = (v: NmbView) => qc.setQueryData(key, v);
  const save = useMutation({
    mutationFn: () => api<NmbView>(base, { method: 'PUT', ...staff, body: { ...f, password: f.password || undefined, consumerKey: f.consumerKey || undefined,
      readFrom: f.readFrom ? `${f.readFrom}T00:00:00+03:00` : undefined } }),
    onSuccess: (v) => { done(v); setF((x) => ({ ...x, password: '', consumerKey: '' })); },
  });
  const test = useMutation({ mutationFn: () => api<NmbView>(`${base}/test`, { method: 'POST', ...staff }), onSuccess: done });
  const address = useMutation({ mutationFn: () => api<NmbView>(`${base}/notify-address`, { method: 'POST', ...staff }), onSuccess: done });
  const fetch = useMutation({
    mutationFn: () => api<{ read: number; recorded: number; waiting: number; already: number }>(`${base}/fetch`, { method: 'POST', ...staff }),
    onSuccess: () => qc.invalidateQueries({ queryKey: key }),
  });
  if (q.isLoading) return <Loading />;
  const v = q.data;
  const set = (p: Partial<typeof f>) => setF({ ...f, ...p });
  const busy = save.isPending || test.isPending || fetch.isPending || address.isPending;
  return (
    <Stack spacing={2}>
      <Card><CardContent>
        <Typography variant="h6" gutterBottom>{msingi ? "Msingi's NMB account" : 'NMB Bank'}</Typography>
        {msingi ? (
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Institutions pay Msingi invoices (licences, usage, SMS bundles) into Msingi&apos;s NMB account, quoting the invoice&apos;s payment reference. CIMS reads the
            account from NMB&apos;s Open Banking API every five minutes (and at once when NMB calls the address below): a payment that quotes a Msingi invoice is
            recorded and delivers what was paid for; the others are listed below to look at. CIMS only reads the account; it never moves money.
          </Typography>
        ) : <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Payers pay into the college&apos;s NMB account at a branch, an NMB Wakala, on NMB Mkononi, or from any bank or mobile money through TIPS, quoting
          the CIMS payment reference of their invoice. CIMS reads the account from NMB&apos;s Open Banking API every five minutes (and at once when NMB calls the
          address below): a payment that carries a reference is recorded with its receipt and SMS; the others wait under Collections › Bank statements for
          the bursary to match to a student. CIMS only reads the account; it never moves money.
        </Typography>}
        <ErrorAlert error={q.error ?? save.error ?? test.error ?? address.error ?? fetch.error} />
        {busy && <LinearProgress sx={{ mb: 2 }} />}
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 8 }}><TextField fullWidth size="small" label="NMB API address" value={f.baseUrl} disabled={!canEdit} onChange={(e) => set({ baseUrl: e.target.value })}
            helperText="Sandbox: https://obp-api-sandbox.nmbbank.co.tz. NMB gives the live address with the live credentials." /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" label="API version" value={f.apiVersion} disabled={!canEdit} onChange={(e) => set({ apiVersion: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" label="Bank id" placeholder="e.g. nmb.01.tz.nmbb" value={f.bankId} disabled={!canEdit} onChange={(e) => set({ bankId: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" label="Account id" value={f.accountId} disabled={!canEdit} onChange={(e) => set({ accountId: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" label="View" value={f.viewId} disabled={!canEdit} onChange={(e) => set({ viewId: e.target.value })} helperText="Usually owner" /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" label="User" value={f.username} disabled={!canEdit} onChange={(e) => set({ username: e.target.value })} /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" type="password" label="Password" value={f.password} disabled={!canEdit} onChange={(e) => set({ password: e.target.value })}
            placeholder={v?.passwordSet ? 'Saved: type to replace' : ''} autoComplete="new-password" /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" type="password" label="Consumer key" value={f.consumerKey} disabled={!canEdit} onChange={(e) => set({ consumerKey: e.target.value })}
            placeholder={v?.consumerKeySet ? 'Saved: type to replace' : ''} autoComplete="new-password" /></Grid>
          <Grid size={{ xs: 12, md: 4 }}><TextField fullWidth size="small" type="date" label="Read payments from" value={f.readFrom} disabled={!canEdit} onChange={(e) => set({ readFrom: e.target.value })}
            slotProps={{ inputLabel: { shrink: true } }} helperText="The first time; then from the last reading" /></Grid>
          <Grid size={{ xs: 12, md: 8 }}><FormControlLabel control={<Switch checked={f.active} disabled={!canEdit} onChange={(e) => set({ active: e.target.checked })} />}
            label="Read the account and record payments" /></Grid>
        </Grid>
        {canEdit && (
          <Stack direction="row" spacing={1} sx={{ mt: 2 }} useFlexGap flexWrap="wrap">
            <Button variant="contained" disabled={busy} onClick={() => save.mutate()}>Save</Button>
            <Button disabled={busy || (!msingi && !v?.set)} onClick={() => test.mutate()}>Test with NMB</Button>
            <Button disabled={busy || !v?.active} onClick={() => fetch.mutate()}>Read the account now</Button>
          </Stack>
        )}
        {v?.lastTestAt && <Alert severity={v.lastTestOk ? 'success' : 'error'} sx={{ mt: 2 }}>Test {formatDateTime(v.lastTestAt)}: {v.lastTestNote}</Alert>}
        {fetch.data && <Alert severity="success" sx={{ mt: 2 }}>Read {fetch.data.read} transaction(s): {fetch.data.recorded} payment(s) recorded, {fetch.data.waiting} waiting for a student, {fetch.data.already} already taken.</Alert>}
      </CardContent></Card>
      {(v?.set || msingi) && v && (
        <Card><CardContent>
          <Typography variant="subtitle1" fontWeight={700}>Readings</Typography>
          <Typography variant="body2" color="text.secondary">
            {v.lastFetchAt ? <>Last read {formatDateTime(v.lastFetchAt)}{v.lastFetchOk === false ? ' (failed)' : ''}: {v.lastFetchNote}</> : 'Not read yet.'}
          </Typography>
          <Stack direction="row" spacing={1} sx={{ mt: 1 }} useFlexGap flexWrap="wrap">
            <Chip color="success" label={`${v.counts.RECORDED ?? 0} recorded`} />
            <Chip color="warning" variant="outlined" label={`${(v.counts.NO_REFERENCE ?? 0) + (v.counts.NOT_FOUND ?? 0) + (v.counts.UNKNOWN_REFERENCE ?? 0)} ${msingi ? 'to look at' : 'waiting for a student'}`} />
            {!msingi && <Chip variant="outlined" label={`${v.counts.SENT ?? 0} sent for approval`} />}
            <Chip variant="outlined" label={`${v.counts.SET_ASIDE ?? 0} set aside`} />
          </Stack>
          <Box sx={{ mt: 2 }}>
            <Typography variant="subtitle2">Address NMB can call when money arrives</Typography>
            <Typography variant="body2" sx={{ fontFamily: 'monospace', overflowWrap: 'anywhere' }}>{v.notifyUrl}</Typography>
            <Typography variant="caption" color="text.secondary" display="block">
              Give it to NMB for an account web hook (credit transactions). CIMS does not believe what the call says: it reads the account from NMB at once.
            </Typography>
            {canEdit && <Button size="small" sx={{ mt: 0.5 }} disabled={busy} onClick={() => address.mutate()}>New address (the old one stops working)</Button>}
          </Box>
        </CardContent></Card>
      )}
    </Stack>
  );
}
