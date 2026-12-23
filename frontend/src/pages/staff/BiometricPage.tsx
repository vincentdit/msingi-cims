import AddIcon from '@mui/icons-material/Add';
import KeyIcon from '@mui/icons-material/KeyOutlined';
import RefreshIcon from '@mui/icons-material/Refresh';
import UploadIcon from '@mui/icons-material/UploadFileOutlined';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Switch,
  Table, TableCell, TableContainer, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, uploadForm } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { useRoles } from './MarksPages';

/**
 * b135: biometric attendance (NACTVET Std 3 asks for attendance on biometric registers). Devices post their punches to CIMS with
 * their key, or the office imports the devices' exports; CIMS marks the class register of the session the student is in.
 */
const staff = { realm: 'staff' as const };
const MANAGE = ['INSTITUTION_ADMIN', 'DEPUTY_PRINCIPAL_ACADEMIC', 'REGISTRAR'];

interface Device { id: number; name: string; serialNo?: string; venueId?: number; venue?: string; keyHint: string; active: boolean; lastSeenAt?: string; punchesToday: number;
  admsAddress?: string; admsPendingAddress?: string; admsPendingAt?: string; admsRefused: number }
interface PunchView { id: number; device?: string; personRef: string; punchedAt: string; source: string; student?: string; registrationNo?: string; module?: string; outcome: string }
interface Summary { today: number; week: number; matchedWeek: number; noPerson: number; noSession: number; linkedPeople: number; recent: PunchView[] }
interface Intake { received: number; duplicates: number; present: number; late: number; kept: number; noPerson: number; noSession: number; errors: string[]; staff: number }
interface Venue { id: number; name: string }

const OUTCOME: Record<string, [string, 'success' | 'warning' | 'default' | 'error']> = {
  PRESENT: ['Present', 'success'], LATE: ['Late', 'warning'], KEPT: ['Already marked', 'default'], NO_PERSON: ['Unknown person', 'error'], NO_SESSION: ['No class at that time', 'warning'],
  STAFF: ['Staff', 'default'],
};
const when = (s: string) => new Date(s).toLocaleString('en-GB', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
const intakeText = (r: Intake) => `${r.received} punch(es) received, ${r.duplicates} already had; ${r.present} present, ${r.late} late, ${r.kept} already marked; `
  + `${r.noPerson} unknown person(s), ${r.noSession} with no class at that time; ${r.staff} from staff.`;

export default function BiometricPage() {
  const allowed = useRoles();
  const manage = allowed(MANAGE);
  const qc = useQueryClient();
  const [outcome, setOutcome] = useState('');
  const summary = useQuery({ queryKey: ['biometric', outcome], queryFn: () => api<Summary>(`/api/biometric${outcome ? `?outcome=${outcome}` : ''}`, staff) });
  const devices = useQuery({ queryKey: ['biometric', 'devices'], queryFn: () => api<Device[]>('/api/biometric/devices', staff) });
  const venues = useQuery({ queryKey: ['staff', 'venues'], queryFn: () => api<Venue[]>('/api/timetable/venues', staff).catch(() => [] as Venue[]) });
  const [device, setDevice] = useState<Device | 'new' | null>(null);
  const [key, setKey] = useState<{ name: string; key: string } | null>(null);
  const [people, setPeople] = useState(false);
  const [importing, setImporting] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['biometric'] });
  const rematch = useMutation({ mutationFn: () => api<Intake>('/api/biometric/rematch', { ...staff, method: 'POST' }), onSuccess: (r) => { setNotice(intakeText(r)); refresh(); } });
  const newKey = useMutation({
    mutationFn: (d: Device) => api<{ device: Device; key: string }>(`/api/biometric/devices/${d.id}/key`, { ...staff, method: 'POST' }),
    onSuccess: (r) => { setKey({ name: r.device.name, key: r.key }); refresh(); },
  });
  // b467 (N-1): a device is tied to the address it first connects from; another address waits for the college to accept it
  const address = useMutation({
    mutationFn: ({ d, accept }: { d: Device; accept: boolean }) => api<Device>(`/api/biometric/devices/${d.id}/address?accept=${accept}`, { ...staff, method: 'POST' }),
    onSuccess: refresh,
  });
  const waiting = (devices.data ?? []).filter((d) => d.admsPendingAddress);
  const s = summary.data;
  return (
    <Box>
      <PageTitle title="Biometric attendance"
        subtitle="Fingerprint and face devices mark the class register: a punch from 20 minutes before a class to its end marks the student present (late after the class's late margin)." />
      {notice && <Alert severity="info" onClose={() => setNotice(null)} sx={{ mb: 2 }}>{notice}</Alert>}
      <ErrorAlert error={summary.error ?? devices.error ?? rematch.error ?? newKey.error} />
      {s && (
        <Grid container spacing={2} sx={{ mb: 2.5 }}>
          {[
            { l: 'Punches today', v: s.today },
            { l: 'Matched in the last 7 days', v: `${s.matchedWeek} of ${s.week}` },
            { l: 'Unknown person (14 days)', v: s.noPerson, bad: s.noPerson > 0 },
            { l: 'No class at that time (14 days)', v: s.noSession, bad: s.noSession > 0 },
          ].map((t) => (
            <Grid key={t.l} size={{ xs: 6, md: 3 }}>
              <Card><CardContent>
                <Typography variant="body2" color="text.secondary">{t.l}</Typography>
                <Typography variant="h5" fontWeight={700} color={t.bad ? 'warning.main' : undefined}>{t.v}</Typography>
              </CardContent></Card>
            </Grid>
          ))}
        </Grid>
      )}

      <Card sx={{ mb: 2.5 }}>
        <CardContent>
          <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1} sx={{ mb: 1.5 }}>
            <Box>
              <Typography variant="subtitle1" fontWeight={600}>Devices</Typography>
              <Typography variant="body2" color="text.secondary">
                Devices that push over ADMS (most fingerprint and face terminals): set the device's cloud server to this college's address (or the CIMS server), port 80 or 443, and register its serial number here. CIMS ties each device to the internet address it first connects from and holds anything from another address until you accept it. Others post to /api/integrations/biometric/punches with their key in the X-Device-Key header.
              </Typography>
            </Box>
            {manage && <Button startIcon={<AddIcon />} variant="contained" sx={{ flexShrink: 0, alignSelf: 'flex-start' }} onClick={() => setDevice('new')}>Add device</Button>}
          </Stack>
          {waiting.map((d) => (
            <Alert key={d.id} severity="warning" sx={{ mb: 1.5 }}
              action={manage ? <Stack direction="row" spacing={1}>
                <Button color="inherit" size="small" disabled={address.isPending} onClick={() => address.mutate({ d, accept: true })}>Accept</Button>
              </Stack> : undefined}>
              {`${d.name} is connecting from a new address, ${d.admsPendingAddress} (its address is ${d.admsAddress}). CIMS holds its attendance until you accept the new address: accept only if the device was moved or the college's internet connection changed.`}
            </Alert>
          ))}
          <ErrorAlert error={address.error} />
          {devices.isLoading ? <Loading /> : (
            <TableContainer>
              <Table size="small">
                <TableHead><TableRow><TableCell>Device</TableCell><TableCell>Where</TableCell><TableCell>Key</TableCell><TableCell>Address</TableCell><TableCell>Last heard from</TableCell><TableCell align="right">Today</TableCell><TableCell /></TableRow></TableHead>
                <TableBody>
                  {(devices.data ?? []).map((d) => (
                    <TableRow key={d.id} sx={{ opacity: d.active ? 1 : 0.6 }}>
                      <TableCell sx={{ fontWeight: 600 }}>{d.name}{d.serialNo ? ` · ${d.serialNo}` : ''}{!d.active && ' (not in use)'}</TableCell>
                      <TableCell>{d.venue ?? '—'}</TableCell>
                      <TableCell>{`…${d.keyHint}`}</TableCell>
                      <TableCell>{d.admsAddress ?? 'Taken at its first connection'}</TableCell>
                      <TableCell>{d.lastSeenAt ? when(d.lastSeenAt) : 'Never'}</TableCell>
                      <TableCell align="right">{d.punchesToday}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {manage && <Button size="small" onClick={() => setDevice(d)}>Change</Button>}
                        {manage && d.admsAddress && <Button size="small" onClick={() => { if (window.confirm('Forget this device\'s address? The next address it connects from becomes its own.')) address.mutate({ d, accept: false }); }}>Forget address</Button>}
                        {manage && <Button size="small" startIcon={<KeyIcon />} onClick={() => { if (window.confirm('Give this device a new key? The old key stops working at once.')) newKey.mutate(d); }}>New key</Button>}
                      </TableCell>
                    </TableRow>
                  ))}
                  {!devices.data?.length && <TableRow><TableCell colSpan={7}>No devices yet.</TableCell></TableRow>}
                </TableBody>
              </Table>
            </TableContainer>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardContent>
          <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={1} sx={{ mb: 1.5 }}>
            <Box>
              <Typography variant="subtitle1" fontWeight={600}>Punches</Typography>
              <Typography variant="body2" color="text.secondary">{s ? `${s.linkedPeople} person(s) enrolled on the devices under a number other than their registration or staff number.` : ''}</Typography>
            </Box>
            <Stack direction="row" spacing={1} sx={{ flexWrap: 'wrap' }} useFlexGap>
              <TextField select size="small" label="Show" value={outcome} onChange={(e) => setOutcome(e.target.value)} sx={{ minWidth: 180 }}>
                <MenuItem value="">All</MenuItem>
                {Object.entries(OUTCOME).map(([k, [l]]) => <MenuItem key={k} value={k}>{l}</MenuItem>)}
              </TextField>
              {manage && <Button variant="outlined" onClick={() => setPeople(true)}>Device numbers</Button>}
              {manage && <Button variant="outlined" startIcon={<UploadIcon />} onClick={() => setImporting(true)}>Import a device export</Button>}
              {manage && <Button variant="outlined" startIcon={<RefreshIcon />} disabled={rematch.isPending} onClick={() => rematch.mutate()}>Match again</Button>}
            </Stack>
          </Stack>
          <TableContainer>
            <Table size="small">
              <TableHead><TableRow><TableCell>When</TableCell><TableCell>Person</TableCell><TableCell>Class</TableCell><TableCell>Outcome</TableCell><TableCell>Device</TableCell></TableRow></TableHead>
              <TableBody>
                {(s?.recent ?? []).map((p) => (
                  <TableRow key={p.id}>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{when(p.punchedAt)}</TableCell>
                    <TableCell>
                      <Typography variant="body2" fontWeight={600}>{p.student ?? p.personRef}</Typography>
                      {p.registrationNo && <Typography variant="caption" color="text.secondary">{p.registrationNo}</Typography>}
                    </TableCell>
                    <TableCell>{p.module ?? '—'}</TableCell>
                    <TableCell><Chip size="small" color={OUTCOME[p.outcome]?.[1] ?? 'default'} label={OUTCOME[p.outcome]?.[0] ?? p.outcome} /></TableCell>
                    <TableCell>{p.device ?? (p.source === 'IMPORT' ? 'Imported' : '—')}</TableCell>
                  </TableRow>
                ))}
                {!s?.recent.length && <TableRow><TableCell colSpan={5}>No punches yet.</TableCell></TableRow>}
              </TableBody>
            </Table>
          </TableContainer>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
            "No class at that time": the lecturer has not recorded the session yet, or the student is not registered for a class then. Press Match again once the session is recorded.
          </Typography>
        </CardContent>
      </Card>

      {device && <DeviceDialog device={device === 'new' ? null : device} venues={venues.data ?? []} onClose={() => setDevice(null)}
        onSaved={(k) => { setDevice(null); if (k) setKey(k); refresh(); }} />}
      {key && (
        <Dialog open onClose={() => setKey(null)} fullWidth maxWidth="sm">
          <DialogTitle>{`Key for ${key.name}`}</DialogTitle>
          <DialogContent>
            <Alert severity="warning" sx={{ mb: 1.5 }}>Copy the key into the device's settings now: CIMS shows it only once.</Alert>
            <TextField fullWidth value={key.key} slotProps={{ htmlInput: { readOnly: true, style: { fontFamily: 'monospace' } } }} onFocus={(e) => e.target.select()} />
          </DialogContent>
          <DialogActions>
            <Button onClick={() => navigator.clipboard?.writeText(key.key)}>Copy</Button>
            <Button variant="contained" onClick={() => setKey(null)}>Done</Button>
          </DialogActions>
        </Dialog>
      )}
      {people && <PeopleDialog onClose={() => setPeople(false)} onDone={(m) => { setPeople(false); setNotice(m); refresh(); }} />}
      {importing && <ImportDialog devices={devices.data ?? []} onClose={() => setImporting(false)} onDone={(m) => { setImporting(false); setNotice(m); refresh(); }} />}
    </Box>
  );
}

function DeviceDialog({ device, venues, onClose, onSaved }: { device: Device | null; venues: Venue[]; onClose: () => void; onSaved: (key?: { name: string; key: string }) => void }) {
  const [f, setF] = useState({ name: device?.name ?? '', serialNo: device?.serialNo ?? '', venueId: device?.venueId ? String(device.venueId) : '', active: device?.active ?? true });
  const save = useMutation({
    mutationFn: () => {
      const body = { name: f.name, serialNo: f.serialNo || null, venueId: f.venueId ? Number(f.venueId) : null, active: f.active };
      return device ? api<Device>(`/api/biometric/devices/${device.id}`, { ...staff, method: 'PUT', body }).then(() => undefined)
        : api<{ device: Device; key: string }>('/api/biometric/devices', { ...staff, method: 'POST', body }).then((r) => ({ name: r.device.name, key: r.key }));
    },
    onSuccess: (k) => onSaved(k),
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>{device ? 'Change device' : 'Add device'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 1 }}>
          <TextField label="Name" required value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} placeholder="Workshop block entrance" />
          <TextField label="Serial number" value={f.serialNo} onChange={(e) => setF({ ...f, serialNo: e.target.value })} />
          <TextField select label="Where" value={f.venueId} onChange={(e) => setF({ ...f, venueId: e.target.value })}>
            <MenuItem value="">—</MenuItem>
            {venues.map((v) => <MenuItem key={v.id} value={String(v.id)}>{v.name}</MenuItem>)}
          </TextField>
          {device && <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="In use" />}
        </Stack>
        <Box sx={{ mt: 1.5 }}><ErrorAlert error={save.error} /></Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function PeopleDialog({ onClose, onDone }: { onClose: () => void; onDone: (m: string) => void }) {
  const [text, setText] = useState('');
  const save = useMutation({
    mutationFn: () => api<{ linked: number; changed: number; notFound: string[] }>('/api/biometric/people', { ...staff, method: 'POST', body: { text } }),
    onSuccess: (r) => onDone(`${r.linked} device number(s) linked, ${r.changed} unchanged${r.notFound.length ? `; registration numbers not found: ${r.notFound.join(', ')}` : ''}.`),
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Device numbers</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          Only for people enrolled on the devices under a number other than their registration or staff number: one a line, the number on the device then the student's registration number or the staff number.
        </Typography>
        <TextField fullWidth multiline minRows={6} value={text} onChange={(e) => setText(e.target.value)} placeholder="1024, NS9999/0001/2026" />
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={save.isPending || !text.trim()} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function ImportDialog({ devices, onClose, onDone }: { devices: Device[]; onClose: () => void; onDone: (m: string) => void }) {
  const [file, setFile] = useState<File | null>(null);
  const [deviceId, setDeviceId] = useState('');
  const go = useMutation({
    mutationFn: () => {
      const form = new FormData();
      form.append('file', file!);
      if (deviceId) form.append('deviceId', deviceId);
      return uploadForm<Intake>('/api/biometric/import', 'staff', form, 'POST');
    },
    onSuccess: (r) => onDone(intakeText(r) + (r.errors.length ? ` ${r.errors.join('; ')}` : '')),
  });
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <DialogTitle>Import a device export</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
          The device's attendance log (e.g. attlog.dat), or a CSV with the person's number, then the date and time. Punches already received are skipped.
        </Typography>
        <Stack spacing={2}>
          <TextField select label="From device" value={deviceId} onChange={(e) => setDeviceId(e.target.value)}>
            <MenuItem value="">—</MenuItem>
            {devices.map((d) => <MenuItem key={d.id} value={String(d.id)}>{d.name}</MenuItem>)}
          </TextField>
          <Button variant="outlined" component="label" startIcon={<UploadIcon />}>
            {file ? file.name : 'Choose the file'}
            <input type="file" hidden accept=".dat,.txt,.csv" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
        </Stack>
        <Box sx={{ mt: 1.5 }}><ErrorAlert error={go.error} /></Box>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={go.isPending || !file} onClick={() => go.mutate()}>Import</Button>
      </DialogActions>
    </Dialog>
  );
}
