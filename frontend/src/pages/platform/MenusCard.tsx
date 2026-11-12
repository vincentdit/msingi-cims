import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Switch, TextField, Tooltip, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { platform } from './shared';

interface PageState {
  key: string; group: string; label: string; alwaysOn: boolean; on: boolean; reason?: string; reasonText?: string; note?: string; turnedOffBy?: string;
  turnedOffAt?: string; byPlan: boolean;
}
interface Pages { pages: PageState[]; reasons: { code: string; text: string }[]; plan?: { id: number; code: string; name: string } | null }

/**
 * The parts of CIMS (staff menu items) for one institution, each switched on or off with a reason (FR-ADM-S10). A part that is off
 * leaves the college's menu, its page says why, and its API is refused (the student portal's matching parts too).
 */
export default function MenusCard({ id }: { id: number }) {
  const qc = useQueryClient();
  const key = ['platform', 'institution-pages', id];
  const q = useQuery({ queryKey: key, queryFn: () => api<Pages>(`/api/platform/institutions/${id}/pages`, platform) });
  const [turningOff, setTurningOff] = useState<PageState | null>(null);
  const [reason, setReason] = useState('');
  const [note, setNote] = useState('');
  const m = useMutation({
    mutationFn: (v: { page: string; on: boolean; reason?: string; note?: string }) =>
      api<Pages>(`/api/platform/institutions/${id}/pages/${v.page}`, { ...platform, method: 'PUT', body: { on: v.on, reason: v.reason, note: v.note } }),
    onSuccess: (d) => { qc.setQueryData(key, d); setTurningOff(null); qc.invalidateQueries({ queryKey: ['platform', 'institution', String(id)] }); },
  });

  const groups: [string, PageState[]][] = [];
  for (const p of q.data?.pages ?? []) {
    const g = p.group || 'Home';
    const last = groups[groups.length - 1];
    if (last && last[0] === g) last[1].push(p); else groups.push([g, [p]]);
  }
  const off = (q.data?.pages ?? []).filter((p) => !p.on).length;

  return (
    <Card sx={{ mt: 2.5 }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="baseline" sx={{ mb: 0.5 }}>
          <Typography variant="h6">Menus</Typography>
          <Typography color="text.secondary">{off ? `${off} turned off` : 'All on'}</Typography>
        </Stack>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          Turn a part of CIMS off for this college: it leaves every staff member's menu, its page tells them why, and CIMS refuses its use (the
          matching parts of the student portal too). Nothing is deleted; turning it on again brings it back as it was. Dashboard, Users &amp;
          roles, Security, Institution, Msingi subscription and Ask for help are always on.
        </Typography>
        {q.data && (
          <Alert severity="info" sx={{ mb: 2 }}>
            {q.data.plan
              ? <>Menu plan on the contract: <b>{q.data.plan.name}</b>. Parts outside it are off as not subscribed; change the plan on the contract
                (Billing) or the plan itself (Billing › Menu plans).</>
              : 'No menu plan on the contract: only the switches below decide.'}
          </Alert>
        )}
        {q.isLoading && <Loading />}
        <ErrorAlert error={q.error ?? (turningOff ? null : m.error)} />
        <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr', lg: '1fr 1fr 1fr' }, gap: 2 }}>
          {groups.map(([g, pages]) => (
            <Box key={g}>
              <Typography variant="overline" color="text.secondary">{g}</Typography>
              {pages.map((p) => (
                <Box key={p.key} sx={{ py: 0.5, borderTop: 1, borderColor: 'divider' }}>
                  <Stack direction="row" alignItems="center" justifyContent="space-between" spacing={1}>
                    <Typography variant="body2" sx={{ fontWeight: p.on ? 400 : 600 }}>{p.label}</Typography>
                    {p.alwaysOn ? <Chip size="small" label="Always on" variant="outlined" />
                      : (
                        <Tooltip title={p.on ? 'Turn off for this college' : 'Turn on again'}>
                          <Switch size="small" checked={p.on} disabled={m.isPending}
                            onChange={(e) => {
                              if (e.target.checked) m.mutate({ page: p.key, on: true });
                              else { setReason(''); setNote(''); m.reset(); setTurningOff(p); }
                            }} />
                        </Tooltip>
                      )}
                  </Stack>
                  {!p.on && (
                    <Typography variant="caption" color="warning.main" component="div">
                      {p.byPlan ? `${p.note ?? 'Not in the plan'}` : <>{p.reasonText}{p.note ? ` · ${p.note}` : ''} · {p.turnedOffBy} {p.turnedOffAt ? formatDateTime(p.turnedOffAt) : ''}</>}
                    </Typography>
                  )}
                </Box>
              ))}
            </Box>
          ))}
        </Box>
      </CardContent>
      <Dialog open={!!turningOff} onClose={() => setTurningOff(null)} maxWidth="xs" fullWidth>
        <DialogTitle>Turn off {turningOff?.label}?</DialogTitle>
        <DialogContent>
          <Typography variant="body2" sx={{ mb: 2 }}>The college's staff see the reason when they open it.</Typography>
          <TextField select fullWidth label="Why" value={reason} onChange={(e) => setReason(e.target.value)} sx={{ mb: 2 }}>
            {(q.data?.reasons ?? []).map((r) => <MenuItem key={r.code} value={r.code}>{r.text}</MenuItem>)}
          </TextField>
          <TextField fullWidth label="Note for the college (optional)" value={note} onChange={(e) => setNote(e.target.value)} inputProps={{ maxLength: 300 }}
            placeholder="e.g. Invoice MSG-2026-0012 due 30 November" />
          {turningOff?.key === 'finance' || turningOff?.key === 'students' ? (
            <Alert severity="warning" sx={{ mt: 2 }}>Only the menu item goes: other parts of CIMS still use these records.</Alert>
          ) : null}
          <ErrorAlert error={m.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setTurningOff(null)}>Cancel</Button>
          <Button variant="contained" color="warning" disabled={!reason || m.isPending}
            onClick={() => turningOff && m.mutate({ page: turningOff.key, on: false, reason, note })}>Turn off</Button>
        </DialogActions>
      </Dialog>
    </Card>
  );
}
