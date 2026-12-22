import AddIcon from '@mui/icons-material/Add';
import SearchIcon from '@mui/icons-material/Search';
import UploadIcon from '@mui/icons-material/UploadFile';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, InputAdornment, MenuItem,
  Stack, Switch, Table, TableCell, TableContainer, TableHead, TablePagination, TableRow, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink, useSearchParams } from 'react-router-dom';
import { api, formatDate, uploadForm } from '../../api/client';
import { TableBody } from '../../components/PagedTableBody';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { SchoolsMap } from './SchoolsMap';
import { platform, platformCan, usePlatformSession, type InstitutionRow } from './shared';

// b440: the national schools register - every school Msingi knows of, from NECTA's and the Ministry's lists, and the ones on CIMS

// b441: a school keeps the Ministry's name and number beside NECTA's, its other names, and how sure the tie between the two numbers is
export interface SchoolView {
  id: number; centreNumber?: string; name: string; registeredName?: string; otherNames?: string; level: Level; category?: string;
  ownership?: 'GOVERNMENT' | 'NON_GOVERNMENT'; ownerType?: string; registrationNo?: string; region?: string; district?: string; ward?: string;
  street?: string; accommodation?: Accommodation; registeredOn?: string; sasId?: string; centreMatch?: Match; source: string; sourceYear?: number;
  lastSeenAt: string; tenantId?: number; tenantCode?: string; notes?: string;
}
type Accommodation = 'DAY' | 'BOARDING' | 'DAY_AND_BOARDING';
type Match = 'CONFIRMED' | 'LIKELY' | 'NAME_ONLY';
type Level = 'PRE_PRIMARY' | 'PRIMARY' | 'SECONDARY' | 'ADVANCED';
interface Page { content: SchoolView[]; totalElements: number }
interface Count { key: string; schools: number }
interface Summary { schools: number; customers: number; withBoth: number; byMatch: Count[]; byLevel: Count[]; byOwnership: Count[]; byRegion: Count[]; bySource: Count[] }
interface Imported { source: string; year?: number; read: number; added: number; updated: number; unchanged: number; skipped: string[] }

export const LEVEL_LABEL: Record<Level, string> = { PRE_PRIMARY: 'Pre-primary', PRIMARY: 'Primary', SECONDARY: 'Secondary', ADVANCED: 'Advanced (A-level)' };
const OWNER_LABEL: Record<string, string> = { GOVERNMENT: 'Government', NON_GOVERNMENT: 'Non-government', UNKNOWN: 'Not known' };
const SOURCES = ['MOEST SAS', 'NECTA PSLE', 'NECTA CSEE', 'NECTA ACSEE', 'BMZ', 'PO-RALG', 'BEST', 'OTHER'];
const ACCOMMODATION_LABEL: Record<Accommodation, string> = { DAY: 'Day', BOARDING: 'Boarding', DAY_AND_BOARDING: 'Day and boarding' };
export const MATCH_LABEL: Record<Match, string> = { CONFIRMED: 'Confirmed', LIKELY: 'Likely', NAME_ONLY: 'Name only' };
const MATCH_HELP: Record<Match, string> = {
  CONFIRMED: 'The NECTA centre number and the Ministry registration number are confirmed to be this school (a document, or the school itself)',
  LIKELY: 'Same name (or a known other name), region and council in both lists: check before relying on it',
  NAME_ONLY: 'Same name only, unique in both lists (NECTA gives no place for secondary schools): check before relying on it',
};

export function SchoolsPage() {
  const { me } = usePlatformSession();
  const keeps = platformCan(me, 'support');
  const [params] = useSearchParams();
  const [q, setQ] = useState(params.get('q') ?? '');
  const [level, setLevel] = useState('');
  const [ownership, setOwnership] = useState('');
  const [region, setRegion] = useState('');
  const [customers, setCustomers] = useState(false);
  const [showMap, setShowMap] = useState(false);
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<SchoolView | 'new' | null>(null);
  const [importing, setImporting] = useState(false);
  const qs = new URLSearchParams({ page: String(page), size: '50' });
  if (q.trim()) qs.set('q', q.trim());
  if (level) qs.set('level', level);
  if (ownership) qs.set('ownership', ownership);
  if (region) qs.set('region', region);
  if (customers) qs.set('customer', 'true');
  const list = useQuery({ queryKey: ['platform', 'schools', qs.toString()], queryFn: () => api<Page>(`/api/platform/schools?${qs}`, platform) });
  const summary = useQuery({ queryKey: ['platform', 'schools', 'summary'], queryFn: () => api<Summary>('/api/platform/schools/summary', platform) });
  const reset = () => setPage(0);
  const sm = summary.data;

  return (
    <>
      <PageTitle title="Schools register"
        subtitle="Every school Msingi knows of: the Ministry's registered schools (SaS) and NECTA's examination centres, under both names and both numbers, and those on CIMS. Names, places and registration facts only, never candidates or results."
        action={keeps && <Stack direction="row" spacing={1}>
          <Button variant="outlined" startIcon={<UploadIcon />} onClick={() => setImporting(true)}>Bring in a list</Button>
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add a school</Button>
        </Stack>} />
      <ErrorAlert error={list.error ?? summary.error} />
      {sm && (
        <Grid container spacing={2} sx={{ mb: 2 }}>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="Schools" value={sm.schools.toLocaleString()} sub={sm.bySource.map((x) => `${x.key}: ${x.schools.toLocaleString()}`).join(' · ') || 'No list brought in yet'} /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="With both numbers" value={sm.withBoth.toLocaleString()}
            sub={sm.byMatch.map((x) => `${MATCH_LABEL[x.key as Match] ?? x.key}: ${x.schools.toLocaleString()}`).join(' · ') || 'NECTA centre and Ministry registration'} /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="By level" value={sm.byLevel.map((x) => x.schools.toLocaleString()).join(' / ') || '0'}
            sub={sm.byLevel.map((x) => LEVEL_LABEL[x.key as Level] ?? x.key).join(' / ') || '-'} /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="Non-government" value={(sm.byOwnership.find((x) => x.key === 'NON_GOVERNMENT')?.schools ?? 0).toLocaleString()}
            sub={`on CIMS: ${sm.customers.toLocaleString()} · ownership not known: ${(sm.byOwnership.find((x) => x.key === 'UNKNOWN')?.schools ?? 0).toLocaleString()}`} /></Grid>
        </Grid>
      )}
      {sm && sm.schools === 0 && keeps && (
        <Alert severity="info" sx={{ mb: 2 }}>
          The register is empty. Bring in a list as a CSV file with a header row: the columns are found by name (NECTA centre number, school name,
          registered name, other names, level, ownership, registration number, region, district or council, ward, street, day or boarding, registration
          date, centre match, source). Lists: the Ministry's School Accreditation System (sas.moe.go.tz) and NECTA's results pages, by council.
        </Alert>
      )}
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} sx={{ mb: 2 }} alignItems={{ md: 'center' }} useFlexGap flexWrap="wrap">
        <TextField size="small" placeholder="Either name, centre or registration number" value={q} onChange={(e) => { setQ(e.target.value); reset(); }} sx={{ minWidth: 300 }}
          slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
        <TextField select size="small" label="Level" value={level} onChange={(e) => { setLevel(e.target.value); reset(); }} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {Object.entries(LEVEL_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </TextField>
        <TextField select size="small" label="Ownership" value={ownership} onChange={(e) => { setOwnership(e.target.value); reset(); }} sx={{ minWidth: 170 }}>
          <MenuItem value="">All</MenuItem>
          {Object.entries(OWNER_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </TextField>
        <TextField select size="small" label="Region" value={region} onChange={(e) => { setRegion(e.target.value); reset(); }} sx={{ minWidth: 170 }}>
          <MenuItem value="">All</MenuItem>
          {(sm?.byRegion ?? []).filter((r) => !r.key.startsWith('(')).map((r) => <MenuItem key={r.key} value={r.key}>{r.key} ({r.schools.toLocaleString()})</MenuItem>)}
        </TextField>
        <FormControlLabel control={<Switch checked={customers} onChange={(e) => { setCustomers(e.target.checked); reset(); }} />} label="On CIMS only" />
        <FormControlLabel control={<Switch checked={showMap} onChange={(e) => setShowMap(e.target.checked)} />} label="Map" />
      </Stack>
      {showMap && <SchoolsMap region={region} level={level} />}
      <Card>
        {list.isLoading ? <Loading /> : (
          <TableContainer>
            <Table size="small">
              <TableHead><TableRow>
                <TableCell>Centre · registration</TableCell><TableCell>School</TableCell><TableCell>Level</TableCell><TableCell>Ownership</TableCell>
                <TableCell>Region · district</TableCell><TableCell>From</TableCell><TableCell>On CIMS</TableCell><TableCell align="right" />
              </TableRow></TableHead>
              <TableBody>
                {(list.data?.content ?? []).map((s) => (
                  <TableRow key={s.id} hover>
                    <TableCell sx={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>
                      <div>{s.centreNumber ?? '-'}</div>
                      <Typography variant="caption" color="text.secondary" sx={{ fontFamily: 'monospace' }}>{s.registrationNo ?? '-'}</Typography>
                      {s.centreMatch && <div><Chip size="small" variant={s.centreMatch === 'CONFIRMED' ? 'filled' : 'outlined'}
                        color={s.centreMatch === 'CONFIRMED' ? 'success' : 'warning'} label={MATCH_LABEL[s.centreMatch]} title={MATCH_HELP[s.centreMatch]} /></div>}
                    </TableCell>
                    <TableCell>
                      <Typography fontWeight={600}>{s.name}</Typography>
                      {s.registeredName && s.registeredName.toLowerCase() !== s.name.toLowerCase()
                        && <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>Ministry: {s.registeredName}</Typography>}
                      {s.otherNames && <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>Also: {s.otherNames}</Typography>}
                    </TableCell>
                    <TableCell>{LEVEL_LABEL[s.level]}{s.category && <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{s.category}</Typography>}</TableCell>
                    <TableCell>{s.ownership ? OWNER_LABEL[s.ownership] : <Typography variant="body2" color="text.secondary">Not known</Typography>}</TableCell>
                    <TableCell>{[s.region, s.district].filter(Boolean).join(' · ') || '-'}{s.ward ? ` · ${s.ward}` : ''}
                      {(s.accommodation || s.registeredOn) && <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>
                        {[s.accommodation && ACCOMMODATION_LABEL[s.accommodation], s.registeredOn && `registered ${formatDate(s.registeredOn)}`].filter(Boolean).join(' · ')}
                      </Typography>}</TableCell>
                    <TableCell><Typography variant="body2">{s.source}{s.sourceYear ? ` ${s.sourceYear}` : ''}</Typography>
                      <Typography variant="caption" color="text.secondary">seen {formatDate(s.lastSeenAt)}</Typography></TableCell>
                    <TableCell>{s.tenantId
                      ? <Chip size="small" color="success" label={s.tenantCode} component={RouterLink} to={`/platform/institutions/${s.tenantId}`} clickable />
                      : keeps && <Button size="small" component={RouterLink} to={`/platform/institutions/new?school=${s.id}`}>Onboard</Button>}</TableCell>
                    <TableCell align="right">{keeps && <Button size="small" onClick={() => setEditing(s)}>Edit</Button>}</TableCell>
                  </TableRow>
                ))}
                {list.data && list.data.content.length === 0 && (
                  <TableRow><TableCell colSpan={8}><Typography color="text.secondary" sx={{ py: 2 }}>No school matches.</Typography></TableCell></TableRow>
                )}
              </TableBody>
            </Table>
          </TableContainer>
        )}
        <TablePagination component="div" count={list.data?.totalElements ?? 0} page={page} onPageChange={(_, p) => setPage(p)} rowsPerPage={50} rowsPerPageOptions={[50]} />
      </Card>
      {editing && <SchoolDialog school={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {importing && <ImportDialog onClose={() => setImporting(false)} />}
    </>
  );
}

function Figure({ label, value, sub }: { label: string; value: string; sub: string }) {
  return (
    <Card variant="outlined" sx={{ height: '100%' }}>
      <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography variant="h5" fontWeight={700}>{value}</Typography>
        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }} title={sub}>{sub}</Typography>
      </CardContent>
    </Card>
  );
}

function SchoolDialog({ school, onClose }: { school: SchoolView | null; onClose: () => void }) {
  const qc = useQueryClient();
  const [f, setF] = useState({
    centreNumber: school?.centreNumber ?? '', name: school?.name ?? '', registeredName: school?.registeredName ?? '', otherNames: school?.otherNames ?? '',
    level: school?.level ?? 'PRIMARY', category: school?.category ?? '', ownership: school?.ownership ?? '', ownerType: school?.ownerType ?? '',
    registrationNo: school?.registrationNo ?? '', region: school?.region ?? '', district: school?.district ?? '', ward: school?.ward ?? '',
    street: school?.street ?? '', accommodation: school?.accommodation ?? '', registeredOn: school?.registeredOn ?? '', centreMatch: school?.centreMatch ?? '',
    notes: school?.notes ?? '',
  });
  const both = !!f.centreNumber.trim() && !!f.registrationNo.trim();
  // b442: tie the entry to the school already on CIMS (a school institution), or untie it
  const schools = useQuery({ queryKey: ['platform', 'institutions'], enabled: !!school, queryFn: () => api<InstitutionRow[]>('/api/platform/institutions', platform) });
  const [tenantId, setTenantId] = useState<string>(school?.tenantId ? String(school.tenantId) : '');
  const link = useMutation({
    mutationFn: (id: number | null) => api<SchoolView>(`/api/platform/schools/${school?.id}/institution`, { ...platform, method: 'PUT', body: { tenantId: id } }),
    onSuccess: (s) => { qc.invalidateQueries({ queryKey: ['platform', 'schools'] }); qc.invalidateQueries({ queryKey: ['platform', 'institution'] }); setTenantId(s.tenantId ? String(s.tenantId) : ''); },
  });
  const linked = link.data ? link.data.tenantId : school?.tenantId;
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  const m = useMutation({
    mutationFn: () => api<SchoolView>(school ? `/api/platform/schools/${school.id}` : '/api/platform/schools', { ...platform, method: school ? 'PUT' : 'POST',
      body: { ...f, centreNumber: f.centreNumber || null, ownership: f.ownership || null, accommodation: f.accommodation || null,
        registeredOn: f.registeredOn || null, centreMatch: both && f.centreMatch ? f.centreMatch : null } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['platform', 'schools'] }); onClose(); },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{school ? school.name : 'Add a school'}</DialogTitle>
      <DialogContent>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          <Grid size={{ xs: 12, sm: 5 }}>
            <TextField label="NECTA centre no." fullWidth value={f.centreNumber} onChange={set('centreNumber')} placeholder="PS1601001 or S0101"
              helperText="Leave empty when it has none (e.g. pre-primary only)" slotProps={{ htmlInput: { style: { textTransform: 'uppercase', fontFamily: 'monospace' } } }} />
          </Grid>
          <Grid size={{ xs: 12, sm: 7 }}><TextField label="School name" required fullWidth value={f.name} onChange={set('name')} helperText="As the school and NECTA write it" /></Grid>
          <Grid size={{ xs: 12, sm: 5 }}><TextField label="Registration no. (Ministry)" fullWidth value={f.registrationNo} onChange={set('registrationNo')} placeholder="EM.19566"
            slotProps={{ htmlInput: { style: { textTransform: 'uppercase', fontFamily: 'monospace' } } }} /></Grid>
          <Grid size={{ xs: 12, sm: 7 }}><TextField label="Registered name (Ministry)" fullWidth value={f.registeredName} onChange={set('registeredName')}
            helperText="As the Ministry's register writes it, when it differs" /></Grid>
          <Grid size={{ xs: 12, sm: 5 }}>
            <TextField select label="Centre and registration numbers" fullWidth value={both ? f.centreMatch : ''} onChange={set('centreMatch')} disabled={!both}
              helperText={both ? (f.centreMatch ? MATCH_HELP[f.centreMatch as Match] : 'How sure is it that both numbers are this school?') : 'Needs both numbers'}>
              <MenuItem value="">Not said</MenuItem>
              {Object.entries(MATCH_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, sm: 7 }}><TextField label="Other names" fullWidth value={f.otherNames} onChange={set('otherNames')}
            helperText="Other spellings and former names, separated by ;" slotProps={{ htmlInput: { maxLength: 400 } }} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}>
            <TextField select label="Level" fullWidth value={f.level} onChange={set('level')}>
              {Object.entries(LEVEL_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, sm: 6 }}>
            <TextField select label="Ownership" fullWidth value={f.ownership} onChange={set('ownership')}>
              <MenuItem value="">Not known</MenuItem>
              <MenuItem value="GOVERNMENT">Government</MenuItem>
              <MenuItem value="NON_GOVERNMENT">Non-government</MenuItem>
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Registered category" fullWidth value={f.category} onChange={set('category')} placeholder="Awali na Msingi" /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Owner type" fullWidth value={f.ownerType} onChange={set('ownerType')} placeholder="Mtu binafsi" /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}>
            <TextField select label="Day or boarding" fullWidth value={f.accommodation} onChange={set('accommodation')}>
              <MenuItem value="">Not known</MenuItem>
              {Object.entries(ACCOMMODATION_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Registered on" type="date" fullWidth value={f.registeredOn} onChange={set('registeredOn')}
            slotProps={{ inputLabel: { shrink: true } }} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Region" fullWidth value={f.region} onChange={set('region')} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="District / council" fullWidth value={f.district} onChange={set('district')} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Ward" fullWidth value={f.ward} onChange={set('ward')} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Street or village" fullWidth value={f.street} onChange={set('street')} /></Grid>
          <Grid size={12}><TextField label="Msingi notes" fullWidth multiline minRows={2} value={f.notes} onChange={set('notes')} slotProps={{ htmlInput: { maxLength: 500 } }} /></Grid>
        </Grid>
        {school && (
          <Box sx={{ mt: 2.5, p: 2, border: 1, borderColor: 'divider', borderRadius: 1 }}>
            <Typography fontWeight={600} sx={{ mb: 1 }}>On CIMS</Typography>
            {linked
              ? <Stack direction="row" spacing={1.5} alignItems="center">
                <Typography>Linked to <strong>{schools.data?.find((x) => x.id === linked)?.code ?? link.data?.tenantCode ?? school.tenantCode}</strong>: its page shows this school's NECTA and Ministry numbers.</Typography>
                <Button size="small" color="warning" disabled={link.isPending} onClick={() => link.mutate(null)}>Unlink</Button>
              </Stack>
              : <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }}>
                <TextField select size="small" label="School institution on CIMS" value={tenantId} onChange={(e) => setTenantId(e.target.value)} sx={{ minWidth: 280 }}
                  helperText="Only schools: make a college a school on its page first">
                  {(schools.data ?? []).filter((x) => x.kind === 'SCHOOL').map((x) => <MenuItem key={x.id} value={String(x.id)}>{x.code} · {x.name}</MenuItem>)}
                </TextField>
                <Button variant="outlined" disabled={!tenantId || link.isPending} onClick={() => link.mutate(Number(tenantId))}>Link to this institution</Button>
              </Stack>}
            <ErrorAlert error={link.error} />
          </Box>
        )}
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.name.trim() || m.isPending} onClick={() => m.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function ImportDialog({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const [file, setFile] = useState<File | null>(null);
  const [source, setSource] = useState('MOEST SAS');
  const [year, setYear] = useState(String(new Date().getFullYear()));
  const [level, setLevel] = useState('');
  const m = useMutation({
    mutationFn: () => {
      const form = new FormData();
      form.append('file', file as File);
      const qs = new URLSearchParams({ source });
      if (year) qs.set('year', year);
      if (level) qs.set('level', level);
      return uploadForm<Imported>(`/api/platform/schools/import?${qs}`, 'platform', form, 'POST');
    },
    onSuccess: () => qc.invalidateQueries({ queryKey: ['platform', 'schools'] }),
  });
  const r = m.data;
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Bring in a list of schools</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          A CSV file with a header row. Schools are matched on their NECTA centre number, else on their Ministry registration number, else on name
          and district: new ones are added, known ones get what the list gives (a name they no longer go by is kept as another name), and a blank field
          never wipes what another list gave. A row may name its own source. Nothing is removed.
        </Typography>
        <Stack spacing={2}>
          <Button variant="outlined" component="label" startIcon={<UploadIcon />}>
            {file ? file.name : 'Choose the CSV file'}
            <input hidden type="file" accept=".csv,text/csv" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
          <Stack direction="row" spacing={2}>
            <TextField select label="Where the list comes from" fullWidth value={source} onChange={(e) => setSource(e.target.value)}>
              {SOURCES.map((x) => <MenuItem key={x} value={x}>{x}</MenuItem>)}
            </TextField>
            <TextField label="Year" value={year} onChange={(e) => setYear(e.target.value.replace(/\D/g, '').slice(0, 4))} sx={{ width: 120 }} />
          </Stack>
          <TextField select label="Level, for rows that give none" value={level} onChange={(e) => setLevel(e.target.value)}
            helperText="A centre number already tells it: PS… and ZP… primary, S… and ZS… secondary">
            <MenuItem value="">From the centre number</MenuItem>
            {Object.entries(LEVEL_LABEL).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
          </TextField>
        </Stack>
        <ErrorAlert error={m.error} />
        {r && (
          <Alert severity={r.skipped.length ? 'warning' : 'success'} sx={{ mt: 2 }}>
            <strong>{r.read.toLocaleString()} rows read:</strong> {r.added.toLocaleString()} added, {r.updated.toLocaleString()} updated,
            {' '}{r.unchanged.toLocaleString()} unchanged{r.skipped.length ? `, ${r.skipped.length} left out` : ''}.
            {r.skipped.length > 0 && <Box component="ul" sx={{ m: 0, pl: 2, mt: 1, maxHeight: 160, overflow: 'auto' }}>
              {r.skipped.map((x) => <li key={x}>{x}</li>)}
            </Box>}
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>{r ? 'Close' : 'Cancel'}</Button>
        {!r && <Button variant="contained" disabled={!file || m.isPending} onClick={() => m.mutate()}>Bring in</Button>}
      </DialogActions>
    </Dialog>
  );
}
