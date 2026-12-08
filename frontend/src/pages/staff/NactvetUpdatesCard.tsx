import {
  Alert, Box, Button, Card, CardContent, Chip, MenuItem, Stack, Table, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import type { AcademicYear } from '../../api/types';
import { useSession } from '../../auth/session';
import { ROLES } from '../../auth/access';
import { NactvetServiceKeyCards } from './NactvetUploadKey';

const staff = { realm: 'staff' as const };

interface Update {
  id: number; studentId: number; registrationNo: string; nactvetRegNo?: string; name: string; kind: 'STATUS' | 'NEXT_LEVEL' | 'BIODATA'; nactvetStatus?: number;
  detail?: string; state: 'PENDING' | 'SENT' | 'FAILED' | 'CANCELLED'; answer?: string; createdByName: string; createdAt: string; sentByName?: string; sentAt?: string;
}
interface Overview { userAccount?: string; pending: number; failed: number; sent: number; updates: Update[] }
interface Sent { sent: number; failed: number; problems: string[] }

const KIND: Record<Update['kind'], string> = { STATUS: 'Status', NEXT_LEVEL: 'Next NTA level', BIODATA: 'Particulars' };

/** The college's user account at NACTVET, and what NACTVET must hear about its students: status changes, next levels, particulars. */
export default function NactvetUpdatesCard() {
  const qc = useQueryClient();
  const admin = (useSession().user('staff')?.roles ?? []).includes(ROLES.ADMIN);
  const q = useQuery({ queryKey: ['nactvet-updates'], queryFn: () => api<Overview>('/api/nactvet-students/updates', staff) });
  const years = useQuery({ queryKey: ['staff', 'years'], queryFn: () => api<AcademicYear[]>('/api/academic/years', staff) });
  const [account, setAccount] = useState<string | null>(null);
  const [yearId, setYearId] = useState('');
  const [result, setResult] = useState<Sent | null>(null);
  const [added, setAdded] = useState<string | null>(null);
  const done = () => qc.invalidateQueries({ queryKey: ['nactvet-updates'] });
  const saveAccount = useMutation({
    mutationFn: () => api('/api/nactvet-students/user-account', { ...staff, method: 'PUT', body: { userAccount: account ?? '' } }),
    onSuccess: () => { setAccount(null); done(); },
  });
  const prepare = useMutation({
    mutationFn: (what: 'next-level' | 'biodata') => api<{ added: number }>(`/api/nactvet-students/updates/${what}`, { ...staff, method: 'POST', body: { academicYearId: Number(year) } }),
    onSuccess: (r, what) => { setAdded(`${r.added} ${what === 'next-level' ? 'student(s) starting a new NTA level' : 'students\' particulars'} added`); done(); },
  });
  const send = useMutation({ mutationFn: () => api<Sent>('/api/nactvet-students/updates/send', { ...staff, method: 'POST' }), onSuccess: (r) => { setResult(r); done(); } });
  const cancel = useMutation({ mutationFn: (id: number) => api(`/api/nactvet-students/updates/${id}/cancel`, { ...staff, method: 'POST' }), onSuccess: done });
  const year = yearId || (years.data?.find((y) => (y as { current?: boolean }).current)?.id ?? years.data?.[0]?.id ?? '').toString();
  if (q.isLoading) return <Loading />;
  const o = q.data;
  return (
    <Card><CardContent>
      <Typography variant="subtitle2" gutterBottom>NACTVET user account</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        The college's account at NACTVET. CIMS sends it with registrations, status changes and next levels, as NACTVET asks.
      </Typography>
      {account === null ? (
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 2 }}>
          <Typography sx={{ fontFamily: o?.userAccount ? 'monospace' : undefined }} color={o?.userAccount ? 'text.primary' : 'warning.main'}>
            {o?.userAccount ?? 'Not given yet'}
          </Typography>
          <Button size="small" onClick={() => setAccount(o?.userAccount ?? '')}>{o?.userAccount ? 'Change' : 'Add'}</Button>
        </Stack>
      ) : (
        <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 2 }}>
          <TextField size="small" label="NACTVET user account" value={account} onChange={(e) => setAccount(e.target.value)} inputProps={{ maxLength: 60 }} />
          <Button size="small" variant="contained" disabled={saveAccount.isPending} onClick={() => saveAccount.mutate()}>Save</Button>
          <Button size="small" onClick={() => setAccount(null)}>Cancel</Button>
        </Stack>
      )}
      <ErrorAlert error={saveAccount.error} />

      {/* b265: the college's own pair for status changes and next levels */}
      <Box sx={{ mb: 2.5 }}><NactvetServiceKeyCards canEdit={admin} /></Box>

      <Typography variant="subtitle2" gutterBottom>Updates for NACTVET</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
        CIMS keeps what NACTVET must hear about: a student's status change (discontinued, postponed, suspended, deceased, graduated …) as it
        is approved, students starting a new NTA level, and students' particulars. Send them when ready; NACTVET's answer is kept with each.
      </Typography>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ mb: 1.5 }} useFlexGap flexWrap="wrap" alignItems={{ sm: 'center' }}>
        <TextField fullWidth={false} select size="small" label="Academic year" value={year} onChange={(e) => setYearId(e.target.value)} sx={{ minWidth: 160 }}>
          {(years.data ?? []).map((y) => <MenuItem key={y.id} value={String(y.id)}>{y.code}</MenuItem>)}
        </TextField>
        <Button size="small" disabled={!year || prepare.isPending} onClick={() => prepare.mutate('next-level')}>Add students starting a new NTA level</Button>
        <Button size="small" disabled={!year || prepare.isPending} onClick={() => prepare.mutate('biodata')}>Add new students' particulars</Button>
        <Box sx={{ flex: 1 }} />
        <Button variant="contained" disabled={!o || (o.pending + o.failed === 0) || send.isPending || !o.userAccount} onClick={() => send.mutate()}>
          {send.isPending ? 'Sending…' : `Send ${o ? o.pending + o.failed : 0} to NACTVET`}
        </Button>
      </Stack>
      {added && <Alert severity="info" sx={{ mb: 1.5 }} onClose={() => setAdded(null)}>{added}.</Alert>}
      {result && (
        <Alert severity={result.failed ? 'warning' : 'success'} sx={{ mb: 1.5 }} onClose={() => setResult(null)}>
          {result.sent} taken by NACTVET{result.failed ? `, ${result.failed} not` : ''}.
          {result.problems.map((p) => <Box key={p} component="span" sx={{ display: 'block' }}>{p}</Box>)}
        </Alert>
      )}
      <ErrorAlert error={q.error ?? prepare.error ?? send.error ?? cancel.error} />
      {o && o.updates.length > 0 && (
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small" sx={{ minWidth: 760 }}>
            <TableHead><TableRow><TableCell>Student</TableCell><TableCell>Update</TableCell><TableCell>State</TableCell><TableCell>NACTVET's answer</TableCell><TableCell /></TableRow></TableHead>
            <TableBody>
              {o.updates.map((u) => (
                <TableRow key={u.id} sx={{ verticalAlign: 'top' }}>
                  <TableCell>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{u.registrationNo}</Typography>
                    <Typography variant="caption" color="text.secondary" component="div">{u.name}</Typography>
                    {u.nactvetRegNo && <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>{u.nactvetRegNo}</Typography>}
                  </TableCell>
                  <TableCell>{KIND[u.kind]}{u.detail ? `: ${u.detail}` : ''}<Typography variant="caption" color="text.secondary" component="div">{u.createdByName} · {formatDateTime(u.createdAt)}</Typography></TableCell>
                  <TableCell><Chip size="small" color={u.state === 'SENT' ? 'success' : u.state === 'FAILED' ? 'error' : 'default'}
                    label={u.state === 'SENT' ? 'Sent' : u.state === 'FAILED' ? 'Not taken' : 'Waiting'} /></TableCell>
                  <TableCell sx={{ maxWidth: 280 }}><Typography variant="caption">{u.answer ?? '—'}</Typography>
                    {u.sentAt && <Typography variant="caption" color="text.secondary" component="div">{u.sentByName} · {formatDateTime(u.sentAt)}</Typography>}</TableCell>
                  <TableCell>{u.state !== 'SENT' && <Button size="small" onClick={() => cancel.mutate(u.id)}>Cancel</Button>}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Box>
      )}
      {o && o.updates.length === 0 && <Typography color="text.secondary" variant="body2">Nothing for NACTVET yet.</Typography>}
    </CardContent></Card>
  );
}
