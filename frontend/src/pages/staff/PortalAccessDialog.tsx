import {
  Alert, Box, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Table,
  TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { PercentBar } from '../../components/JobProgress';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, download, formatDateTime } from '../../api/client';
import { Clamp, ErrorAlert, Loading } from '../../components/common';
import { StaffLink } from '../../components/StaffLink';
import type { Programme } from '../../api/types';
import { pcode } from '../../components/programmeCodes';

const staff = { realm: 'staff' as const };

interface Send {
  id: number; scope: string; status: 'RUNNING' | 'DONE' | 'FAILED' | 'STOPPED'; students: number; done: number; sent: number; notSent: number;
  message?: string; startedByName: string; startedAt: string; finishedAt?: string;
}
interface Overview { active: number; signedIn: number; notSignedIn: number; withoutPhone: number; linkSent: number; toSend: number; latest: Send | null }
interface Line { studentId: number; registrationNo: string; name: string; programme?: string; yearOfStudy?: number; phone?: string; reason: string }

/**
 * Sends students who have never signed in to the student portal a personal link by SMS to set their own password (no password travels
 * by SMS). Students without a phone are listed as a file to fill in and bring back through Data import.
 */
export default function PortalAccessDialog({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const programmes = useQuery({ queryKey: ['staff', 'programmes'], queryFn: () => api<Programme[]>('/api/academic/programmes', staff) });
  const [programmeId, setProgrammeId] = useState('');
  const [year, setYear] = useState('');
  const [again, setAgain] = useState(false);
  const params = new URLSearchParams();
  if (programmeId) params.set('programmeId', programmeId);
  if (year) params.set('yearOfStudy', year);
  const q = useQuery({
    queryKey: ['portal-access', programmeId, year, again],
    queryFn: () => api<Overview>(`/api/registry/portal-access?${params.toString()}${params.size ? '&' : ''}again=${again}`, staff),
    refetchInterval: (x) => (x.state.data?.latest?.status === 'RUNNING' ? 2000 : false),
  });
  const latest = q.data?.latest ?? null;
  const running = latest?.status === 'RUNNING';
  const lines = useQuery({
    queryKey: ['portal-access-lines', latest?.id, latest?.done], enabled: !!latest && latest.notSent > 0,
    queryFn: () => api<Line[]>(`/api/registry/portal-access/sends/${latest!.id}/lines`, staff),
  });
  const done = () => qc.invalidateQueries({ queryKey: ['portal-access'] });
  const start = useMutation({
    mutationFn: () => api<Send>('/api/registry/portal-access/sends', { ...staff, method: 'POST', body: { programmeId: programmeId ? Number(programmeId) : null, yearOfStudy: year ? Number(year) : null, again } }),
    onSuccess: done,
  });
  const stop = useMutation({ mutationFn: () => api<Send>(`/api/registry/portal-access/sends/${latest!.id}/stop`, { ...staff, method: 'POST' }), onSuccess: done });
  const [csvError, setCsvError] = useState<unknown>(null);
  const o = q.data;
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>Student portal sign-in</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Students who have never signed in to the student portal (for example those brought in from a file or from NACTVET) get an SMS with a
          personal link to set their own password, valid 30 days. They then sign in with their registration number. No password is sent by SMS,
          and students who have signed in already are never sent one.
        </Typography>
        <Grid container spacing={1.5} sx={{ mb: 2 }}>
          <Grid size={{ xs: 12, sm: 6 }}>
            <TextField select fullWidth size="small" label="Programme" value={programmeId} disabled={running} onChange={(e) => setProgrammeId(e.target.value)}>
              <MenuItem value="">All programmes</MenuItem>
              {(programmes.data ?? []).map((p) => <MenuItem key={p.id} value={String(p.id)}>{pcode(p.code)}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, sm: 3 }}>
            <TextField select fullWidth size="small" label="Year of study" value={year} disabled={running} onChange={(e) => setYear(e.target.value)}>
              <MenuItem value="">Every year</MenuItem>
              {[1, 2, 3, 4, 5, 6].map((y) => <MenuItem key={y} value={String(y)}>{y}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, sm: 3 }}>
            <FormControlLabel control={<Checkbox checked={again} disabled={running} onChange={(e) => setAgain(e.target.checked)} />} label="Send again" />
          </Grid>
        </Grid>
        <ErrorAlert error={q.error ?? programmes.error ?? start.error ?? stop.error ?? lines.error ?? csvError} />
        {q.isLoading && <Loading />}
        {o && (
          <Box sx={{ mb: 2 }}>
            <Typography variant="body2">
              <b>{o.active}</b> active students · <b>{o.signedIn}</b> have signed in · <b>{o.notSignedIn}</b> not yet
              {o.linkSent > 0 && <> (<b>{o.linkSent}</b> sent a link)</>}
            </Typography>
            {o.withoutPhone > 0 && (
              <Alert severity="warning" sx={{ mt: 1 }} action={
                <Button color="inherit" size="small" onClick={() => { setCsvError(null); download(`/api/registry/portal-access/without-phone.csv?${params.toString()}`, 'staff', 'students-without-phone.csv').catch(setCsvError); }}>
                  Download the list
                </Button>}>
                {o.withoutPhone} not signed in have no phone. Fill in the phone column of the list and bring it back in{' '}
                <StaffLink to="/staff/imports">Data import</StaffLink>, kind Student details.
              </Alert>
            )}
            <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 1 }}>
              {again ? 'Send again: students not signed in yet, including those sent a link before (their earlier link stops working).'
                : 'Students not signed in and not sent a link before. Tick Send again to include those sent a link already.'}
            </Typography>
          </Box>
        )}
        {latest && (
          <Box sx={{ mb: 2, p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1 }}>
            <Typography variant="body2">
              {latest.scope}: {latest.done} of {latest.students} done · <b>{latest.sent}</b> sent · <b>{latest.notSent}</b> not sent
            </Typography>
            <Typography variant="caption" color="text.secondary">
              Started by {latest.startedByName}, {formatDateTime(latest.startedAt)}{latest.finishedAt ? ` · finished ${formatDateTime(latest.finishedAt)}` : ''}
            </Typography>
            {running && <PercentBar percent={latest.students ? (100 * latest.done) / latest.students : 0} title="Sending portal sign-in details"
              detail={`${latest.sent} sent · ${latest.notSent} not sent`} done={latest.done} total={latest.students} />}
            {latest.status === 'FAILED' && <Alert severity="error" sx={{ mt: 1 }}>{latest.message ?? 'The sending stopped.'}</Alert>}
            {latest.status === 'STOPPED' && <Alert severity="info" sx={{ mt: 1 }}>{latest.message ?? 'Stopped.'}</Alert>}
          </Box>
        )}
        {(lines.data ?? []).length > 0 && (
          <Box sx={{ overflowX: 'auto' }}>
            <Typography variant="subtitle2" gutterBottom>Not sent</Typography>
            <Table size="small" sx={{ minWidth: 560 }}>
              <TableHead><TableRow><TableCell>Student</TableCell><TableCell>Programme</TableCell><TableCell>Why</TableCell></TableRow></TableHead>
              <TableBody>
                {lines.data!.map((l) => (
                  <TableRow key={l.studentId}>
                    <TableCell><StaffLink to={`/staff/students/${l.studentId}`}>{l.registrationNo}</StaffLink>
                      <Typography variant="caption" color="text.secondary" component="div">{l.name}</Typography></TableCell>
                    <TableCell>{l.programme ?? '—'}{l.yearOfStudy ? `, year ${l.yearOfStudy}` : ''}</TableCell>
                    <TableCell><Clamp text={l.reason} /></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        {running
          ? <Button color="warning" disabled={stop.isPending} onClick={() => stop.mutate()}>Stop</Button>
          : <Button variant="contained" disabled={!o || o.toSend === 0 || start.isPending} onClick={() => start.mutate()}>
            {`Send links to ${o?.toSend ?? 0} student${o?.toSend === 1 ? '' : 's'}`}
          </Button>}
      </DialogActions>
    </Dialog>
  );
}

interface Access { hasAccount: boolean; lastSignIn?: string; linkSentAt?: string; linkUsedAt?: string; linkExpiresAt?: string; phone?: string }

/** On the student's page: whether the student has signed in to the portal, and a button to send them their link. */
export function PortalAccessCard({ studentId }: { studentId: number }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['portal-access-one', studentId], queryFn: () => api<Access>(`/api/registry/students/${studentId}/portal-link`, staff) });
  const send = useMutation({
    mutationFn: () => api<{ maskedPhone: string }>(`/api/registry/students/${studentId}/portal-link`, { ...staff, method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['portal-access-one', studentId] }),
  });
  const a = q.data;
  if (!a) return null;
  return (
    <Box sx={{ border: 1, borderColor: 'divider', borderRadius: 1, p: 2, mb: 2 }}>
      <Typography variant="subtitle2" gutterBottom>Student portal</Typography>
      <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
        <Box sx={{ flex: 1, minWidth: 180 }}>
          <Typography variant="body2">
            {a.lastSignIn ? `Last signed in ${formatDateTime(a.lastSignIn)}` : a.linkUsedAt ? `Password set ${formatDateTime(a.linkUsedAt)}; not signed in yet`
              : a.linkSentAt ? `Link sent ${formatDateTime(a.linkSentAt)}; not used yet` : 'Has not signed in yet'}
          </Typography>
          {!a.lastSignIn && a.linkSentAt && !a.linkUsedAt && a.linkExpiresAt && (
            <Typography variant="caption" color="text.secondary">The link works until {formatDateTime(a.linkExpiresAt)}</Typography>
          )}
        </Box>
        {!a.lastSignIn && (
          <Button size="small" disabled={send.isPending || !a.phone} onClick={() => send.mutate()}>
            {a.linkSentAt ? 'Send a new link' : 'Send the link'}{a.phone ? ` to ${a.phone}` : ''}
          </Button>
        )}
      </Stack>
      {!a.lastSignIn && !a.phone && <Typography variant="caption" color="warning.main">Add the student's phone to send the link.</Typography>}
      {send.data && <Alert severity="success" sx={{ mt: 1 }}>Link sent to {send.data.maskedPhone}.</Alert>}
      <ErrorAlert error={send.error} />
    </Box>
  );
}
