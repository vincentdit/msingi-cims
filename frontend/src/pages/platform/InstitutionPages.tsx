import AddIcon from '@mui/icons-material/Add';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import LockIcon from '@mui/icons-material/LockOutlined';
import DeleteIcon from '@mui/icons-material/DeleteOutline';
import EditIcon from '@mui/icons-material/Edit';
import RadioButtonUncheckedIcon from '@mui/icons-material/RadioButtonUnchecked';
import SearchIcon from '@mui/icons-material/Search';
import SmsIcon from '@mui/icons-material/Sms';
import type { SchoolView } from './SchoolsPage';
import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, IconButton, InputAdornment,
  Link, MenuItem, Stack, Table, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Fragment, useEffect, useMemo, useState } from 'react';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { ProgrammeTable } from './CataloguePages';
import MenusCard from './MenusCard';
import ReadinessCard, { VERDICT, type Summary } from './ReadinessCard';
import { BillingCard, ONBOARD_BILLING, OnboardBillingCard, applyOnboardBilling } from './BillingPages';
import { api, formatDate, formatDateTime, formatTzs } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import {
  HealthChip, IssuedPasswordDialog, MODE_LABEL, StatusChip, actionLabel, detailsText, n, platform,
  type CatalogueDetail, type CatalogueInstitution, type ImportResult, type InstitutionDetail, type InstitutionRow, type IssuedAdmin, type PageOf,
  OWNERSHIPS, collectionText, ownershipLabel,
} from './shared';

// ============================================================ list

export function InstitutionsPage() {
  const navigate = useNavigate();
  const [q, setQ] = useState('');
  const [status, setStatus] = useState('');
  const list = useQuery({ queryKey: ['platform', 'institutions'], queryFn: () => api<InstitutionRow[]>('/api/platform/institutions', platform) });
  const ready = useQuery({ queryKey: ['platform', 'readiness'], queryFn: () => api<Summary[]>('/api/platform/readiness', platform), staleTime: 60_000 });
  const readyOf = (id: number) => ready.data?.find((x) => x.tenantId === id);
  const rows = useMemo(() => (list.data ?? []).filter((r) => (!status || r.status === status)
    && (!q || `${r.code} ${r.name} ${r.shortName ?? ''} ${r.primaryHost ?? ''} ${r.nactvetRegNo ?? ''}`.toLowerCase().includes(q.toLowerCase()))), [list.data, q, status]);
  return (
    <>
      <PageTitle title="Institutions" subtitle="Every college on the platform: status, usage, setup progress and integration problems."
        action={<Button variant="contained" startIcon={<AddIcon />} onClick={() => navigate('/platform/institutions/new')}>Onboard institution</Button>} />
      <Card>
        <CardContent sx={{ pb: 1 }}>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
            <TextField size="small" placeholder="Code, name, address or NACTVET number" value={q} onChange={(e) => setQ(e.target.value)} sx={{ flex: 1 }}
              slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
            <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} fullWidth={false} sx={{ width: { xs: "100%", sm: 200 }, flexShrink: 0 }}
              slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}>
              <MenuItem value="">All</MenuItem>
              <MenuItem value="ACTIVE">Active</MenuItem>
              <MenuItem value="SUSPENDED">Suspended</MenuItem>
            </TextField>
          </Stack>
        </CardContent>
        <ErrorAlert error={list.error} />
        {list.isLoading ? <Loading /> : (
          <TableContainer>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Institution</TableCell><TableCell>Status</TableCell><TableCell align="right">Students</TableCell>
                  <TableCell align="right">Staff</TableCell><TableCell align="right">Applications {new Date().getFullYear()}</TableCell>
                  <TableCell align="right">SMS left</TableCell><TableCell>Setup</TableCell><TableCell>Go-live</TableCell><TableCell>Last staff sign-in</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {rows.map((r) => (
                  <TableRow key={r.id} hover sx={{ cursor: 'pointer' }} onClick={() => navigate(`/platform/institutions/${r.id}`)}>
                    <TableCell>
                      <Typography fontWeight={600}>{r.name}</Typography>
                      <Typography variant="body2" color="text.secondary"><Box component="span" sx={{ fontFamily: 'monospace' }}>{r.code}</Box>{r.primaryHost ? ` · ${r.primaryHost}` : ''}</Typography>
                    </TableCell>
                    <TableCell>
                      <StatusChip status={r.status} />
                      {r.integrationFailures24h > 0 && <Chip size="small" color="warning" variant="outlined" sx={{ ml: 0.5 }} label={`${r.integrationFailures24h} failed calls`} />}
                    </TableCell>
                    <TableCell align="right">{n(r.usage.studentsActive)}</TableCell>
                    <TableCell align="right">{n(r.usage.staffActive)}</TableCell>
                    <TableCell align="right">{n(r.usage.applicationsThisYear)}</TableCell>
                    <TableCell align="right" sx={{ color: r.usage.smsBalance < 0 ? 'error.main' : r.usage.smsBalance < 500 ? 'warning.main' : undefined }}>
                      {r.usage.smsBalance < 0 ? `${n(-r.usage.smsBalance)} on credit` : n(r.usage.smsBalance)}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.setupDone} of {r.setupTotal}</TableCell>
                    <TableCell>{(() => { const g = readyOf(r.id); return g ? <Chip size="small" color={VERDICT[g.verdict].color} label={g.missing ? `${g.missing} missing` : g.warnings ? `${g.warnings} warning${g.warnings === 1 ? '' : 's'}` : 'Ready'} /> : '…'; })()}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{r.usage.lastStaffSignIn ? formatDateTime(r.usage.lastStaffSignIn) : 'Never'}</TableCell>
                  </TableRow>
                ))}
                {rows.length === 0 && (
                  <TableRow><TableCell colSpan={9}><Typography color="text.secondary" sx={{ py: 2 }}>
                    {list.data?.length ? 'No institution matches.' : 'No institution yet. Onboard the first one.'}
                  </Typography></TableCell></TableRow>
                )}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Card>
    </>
  );
}

// ============================================================ onboarding

const EMPTY = {
  code: '', name: '', shortName: '', nactvetRegNo: '', ownership: 'PRIVATE', contactEmail: '', contactPhone: '', primaryColor: '#1F4E8C',
  domains: '', notes: '', adminUsername: '', adminName: '', adminEmail: '', adminPhone: '', campusName: '', campusRegion: '', campus2Name: '', campus2Region: '',
  kind: 'COLLEGE',
};

/** Onboards an institution: its details, its address(es) and its first administrator, all at once. */
export function OnboardPage() {
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [params] = useSearchParams();
  const nactvetId = params.get('nactvet');
  // b440: a school from the national schools register
  const schoolId = params.get('school');
  const school = useQuery({ queryKey: ['platform', 'schools', 'one', schoolId], enabled: !!schoolId,
    queryFn: () => api<SchoolView>(`/api/platform/schools/${schoolId}`, platform) });
  useEffect(() => {
    const d = school.data;
    if (!d) return;
    setF((x) => ({ ...x, kind: 'SCHOOL', name: d.name, ownership: d.ownership === 'GOVERNMENT' ? 'PUBLIC' : 'PRIVATE',
      campusName: x.campusName || 'Main Campus', campusRegion: x.campusRegion || [d.district, d.region].filter(Boolean).join(', '),
      notes: x.notes || [d.centreNumber && `NECTA centre ${d.centreNumber}`, d.registrationNo && `Registration ${d.registrationNo}`,
        [d.district, d.region].filter(Boolean).join(', ')].filter(Boolean).join('. ') }));
  }, [school.data]);
  const [f, setF] = useState(EMPTY);
  const [issued, setIssued] = useState<IssuedAdmin | null>(null);
  const [billing, setBilling] = useState(ONBOARD_BILLING);
  const [billed, setBilled] = useState<{ text: string; invoiceId?: number; error?: string } | null>(null);
  const [selected, setSelected] = useState<Set<number>>(new Set());
  const source = useQuery({ queryKey: ['platform', 'nactvet', 'institution', nactvetId], enabled: !!nactvetId,
    queryFn: () => api<CatalogueDetail>(`/api/platform/nactvet/institutions/${nactvetId}`, platform) });
  useEffect(() => {
    const d = source.data;
    if (!d) return;
    const sg = d.suggestion;
    setF((x) => ({ ...x, code: sg.code, name: sg.name, shortName: sg.shortName ?? '', nactvetRegNo: sg.nactvetRegNo ?? '', ownership: sg.ownership,
      contactPhone: sg.contactPhone ?? '', campusName: x.campusName || 'Main Campus', campusRegion: x.campusRegion || d.institution.region || '',
      notes: x.notes || [d.institution.region && `Region: ${[d.institution.district, d.institution.region].filter(Boolean).join(', ')}`,
        d.institution.ownership && `NACTVET ownership: ${d.institution.ownership}`].filter(Boolean).join('. ') }));
    setSelected(new Set(d.programmes.filter((p) => p.active && !p.imported).map((p) => p.id)));
  }, [source.data]);
  const toggle = (id: number) => setSelected((x) => { const y = new Set(x); if (y.has(id)) y.delete(id); else y.add(id); return y; });
  const toggleAll = (ids: number[], on: boolean) => setSelected(on ? new Set(ids) : new Set());
  const set = (k: keyof typeof EMPTY) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  const domains = f.domains.split(/[\s,]+/).map((d) => d.trim()).filter(Boolean);
  const m = useMutation({
    mutationFn: () => api<IssuedAdmin>('/api/platform/institutions', {
      ...platform, method: 'POST', body: {
        code: f.code.trim(), name: f.name, shortName: f.shortName || null, nactvetRegNo: f.nactvetRegNo || null, ownership: f.ownership,
        contactEmail: f.contactEmail || null, contactPhone: f.contactPhone || null, primaryColor: f.primaryColor || null, domains, notes: f.notes || null,
        nactvetInstitutionId: nactvetId ? Number(nactvetId) : null, importProgrammeIds: nactvetId ? [...selected] : null,
        kind: f.kind, schoolId: schoolId ? Number(schoolId) : null,
        campuses: [[f.campusName, f.campusRegion], [f.campus2Name, f.campus2Region]].filter(([n]) => n.trim()).map(([name, region]) => ({ name, region: region || null })),
        admin: { username: f.adminUsername.trim(), fullName: f.adminName, email: f.adminEmail || null, phone: f.adminPhone || null },
      },
    }),
    onSuccess: async (r) => {
      // the contract with Msingi and the first invoice; the institution exists even if this part fails, and it can be done on its page
      try {
        setBilled(await applyOnboardBilling(r.institution.id, { ...billing, billingEmail: billing.billingEmail || f.contactEmail }));
      } catch (e) {
        setBilled({ text: '', error: e instanceof Error ? e.message : String(e) });
      }
      qc.invalidateQueries({ queryKey: ['platform'] });
      setIssued(r);
    },
  });
  const ready = /^[A-Za-z][A-Za-z0-9]{1,19}$/.test(f.code.trim()) && f.name.trim() && domains.length > 0 && f.adminUsername.trim().length >= 3 && f.adminName.trim();

  return (
    <>
      <Button component={RouterLink} to="/platform/institutions" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Institutions</Button>
      <PageTitle title="Onboard an institution" subtitle="Creates the institution, the web address(es) its portals answer on, and its first administrator. The administrator then sets up the rest." />
      {!nactvetId && !schoolId && (
        <Alert severity="info" sx={{ mb: 2.5 }} action={<Stack direction="row" spacing={1}>
          <Button color="inherit" component={RouterLink} to="/platform/nactvet">NACTVET catalogue</Button>
          <Button color="inherit" component={RouterLink} to="/platform/schools">Schools register</Button>
        </Stack>}>
          A college registered with NACTVET? Start from the NACTVET catalogue. A school? Start from the schools register. Their details are filled in for you.
        </Alert>
      )}
      {school.data && (
        <Alert severity="success" sx={{ mb: 2.5 }}>
          From the schools register: <strong>{school.data.name}</strong>{school.data.centreNumber ? ` (${school.data.centreNumber})` : ''}.
          It becomes a <strong>school</strong> on CIMS: classes and terms, no NACTVET pages.
          {school.data.tenantCode && <> It is already on CIMS as <strong>{school.data.tenantCode}</strong>.</>}
        </Alert>
      )}
      {nactvetId && source.isLoading && <Loading />}
      <ErrorAlert error={source.error ?? school.error} />
      {source.data && (
        <Alert severity="success" sx={{ mb: 2.5 }}>
          From the NACTVET catalogue: <strong>{source.data.institution.name}</strong> ({source.data.institution.registrationNumber ?? 'no registration number'}).
          Check the details, add its web address and first administrator, and choose the programmes to bring in.
          {source.data.institution.tenantId && <> It is already on CIMS as <strong>{source.data.institution.tenantCode}</strong>.</>}
        </Alert>
      )}
      <Grid container spacing={2.5}>
        <Grid size={{ xs: 12, md: 7 }}>
          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Typography variant="h6" sx={{ mb: 2 }}>Institution</Typography>
              <Grid container spacing={2}>
                <Grid size={{ xs: 12, sm: 4 }}>
                  <TextField label="Code" required fullWidth value={f.code} onChange={set('code')} inputProps={{ maxLength: 20, style: { textTransform: 'uppercase', fontFamily: 'monospace' } }}
                    helperText="Fixed for good, e.g. MDTC" />
                </Grid>
                <Grid size={{ xs: 12, sm: 8 }}>
                  <TextField label="Full name" required fullWidth value={f.name} onChange={set('name')} inputProps={{ maxLength: 200 }}
                    helperText={f.kind === 'SCHOOL' ? 'As registered with the Ministry of Education' : 'As registered with NACTVET'} />
                </Grid>
                <Grid size={{ xs: 12, sm: 4 }}>
                  <TextField select label="Kind" fullWidth value={f.kind} onChange={set('kind')} disabled={!!nactvetId || !!schoolId}
                    helperText={f.kind === 'SCHOOL' ? 'Classes and terms; no NACTVET' : 'NACTVET programmes and semesters'}>
                    <MenuItem value="COLLEGE">College</MenuItem>
                    <MenuItem value="SCHOOL">School</MenuItem>
                  </TextField>
                </Grid>
                <Grid size={{ xs: 12, sm: 4 }}><TextField label="Short name" fullWidth value={f.shortName} onChange={set('shortName')} inputProps={{ maxLength: 60 }} /></Grid>
                {f.kind !== 'SCHOOL' && <Grid size={{ xs: 12, sm: 4 }}><TextField label="NACTVET registration no." fullWidth value={f.nactvetRegNo} onChange={set('nactvetRegNo')} inputProps={{ maxLength: 40 }} /></Grid>}
                <Grid size={{ xs: 12, sm: 4 }}>
                  <TextField select label="Ownership" fullWidth value={f.ownership} onChange={set('ownership')}
                    helperText={source.data?.institution.ownership ? `NACTVET: ${source.data.institution.ownership}` : school.data?.ownership ? `Register: ${school.data.ownership === 'GOVERNMENT' ? 'government' : 'non-government'}` : f.kind === 'SCHOOL' ? 'Government or private' : 'As NACTVET lists it'}>
                    {OWNERSHIPS.map((o) => <MenuItem key={o.value} value={o.value}>{o.label}</MenuItem>)}
                  </TextField>
                </Grid>
                <Grid size={12}>
                  <Alert severity={f.ownership === 'PUBLIC' ? 'info' : 'success'} icon={false} sx={{ py: 0.25 }}>
                    <strong>Fee collection:</strong> {collectionText(f.ownership)}
                    {f.ownership !== 'PUBLIC' && ' The Bursar lists the accounts under Finance › Payment methods.'}
                  </Alert>
                </Grid>
                <Grid size={{ xs: 12, sm: 5 }}><TextField label="Contact email" type="email" fullWidth value={f.contactEmail} onChange={set('contactEmail')} /></Grid>
                <Grid size={{ xs: 12, sm: 4 }}><TextField label="Contact phone" fullWidth value={f.contactPhone} onChange={set('contactPhone')} /></Grid>
                <Grid size={{ xs: 12, sm: 3 }}>
                  <TextField label="Colour" type="color" fullWidth value={f.primaryColor} onChange={set('primaryColor')} helperText={f.primaryColor} />
                </Grid>
                <Grid size={{ xs: 12, sm: 6 }}>
                  <TextField label="Main campus" fullWidth value={f.campusName} onChange={set('campusName')} placeholder="Main Campus" helperText="Optional; more can be added later" />
                </Grid>
                <Grid size={{ xs: 12, sm: 6 }}><TextField label="Main campus region" fullWidth value={f.campusRegion} onChange={set('campusRegion')} /></Grid>
                {f.campusName.trim() && <>
                  <Grid size={{ xs: 12, sm: 6 }}><TextField label="Second campus (optional)" fullWidth value={f.campus2Name} onChange={set('campus2Name')} /></Grid>
                  <Grid size={{ xs: 12, sm: 6 }}><TextField label="Second campus region" fullWidth value={f.campus2Region} onChange={set('campus2Region')} /></Grid>
                </>}
                <Grid size={12}>
                  <TextField label="Web address(es)" required fullWidth value={f.domains} onChange={set('domains')}
                    placeholder="cims.college.ac.tz" helperText="Host names its portals answer on, separated by spaces or commas. Point DNS at CIMS first." />
                </Grid>
                <Grid size={12}>
                  <TextField label="Msingi notes (not shown to the institution)" fullWidth multiline minRows={2} value={f.notes} onChange={set('notes')} inputProps={{ maxLength: 1000 }}
                    placeholder="Contract, contact person, support arrangements…" />
                </Grid>
              </Grid>
            </CardContent>
          </Card>
        </Grid>
        <Grid size={{ xs: 12, md: 5 }}>
          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Typography variant="h6" sx={{ mb: 0.5 }}>First administrator</Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>Usually the college's ICT officer. They get a temporary password and add the other staff.</Typography>
              <Stack spacing={2}>
                <TextField label="Username" required value={f.adminUsername} onChange={set('adminUsername')} inputProps={{ maxLength: 60 }} />
                <TextField label="Full name" required value={f.adminName} onChange={set('adminName')} inputProps={{ maxLength: 150 }} />
                <TextField label="Email" type="email" value={f.adminEmail} onChange={set('adminEmail')} />
                <TextField label="Phone" value={f.adminPhone} onChange={set('adminPhone')} />
              </Stack>
            </CardContent>
          </Card>
          <OnboardBillingCard value={billing} onChange={setBilling} />
          <ErrorAlert error={m.error} />
          <Button variant="contained" size="large" fullWidth disabled={!ready || m.isPending} onClick={() => m.mutate()}>Onboard institution</Button>
        </Grid>
      </Grid>
      {source.data && (
        <Card sx={{ mt: 2.5 }}>
          <CardContent>
            <Stack direction="row" justifyContent="space-between" alignItems="baseline" sx={{ mb: 1 }}>
              <Typography variant="h6">Programmes from NACTVET</Typography>
              <Typography color="text.secondary">{selected.size} of {source.data.programmes.filter((p) => p.active).length} chosen</Typography>
            </Stack>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
              The chosen programmes are created with their NTA level, duration, capacity and NACTVET code; each NACTVET board becomes a starting department.
              Fees and entry requirements are kept in each programme's description. More can be imported later from the institution's page.
            </Typography>
            <ProgrammeTable programmes={source.data.programmes} selected={selected} onToggle={toggle} onToggleAll={toggleAll} />
          </CardContent>
        </Card>
      )}
      {issued && (
        <IssuedPasswordDialog open title={`${issued.institution.name} is on CIMS`} username={issued.username} password={issued.temporaryPassword}
          note={<>
            {issued.signInUrl && <Typography variant="body2">They sign in at <strong>{issued.signInUrl}</strong>.</Typography>}
            {billed?.text && <Alert severity="success" sx={{ mt: 1.5 }}>{billed.text}</Alert>}
            {billed?.error && <Alert severity="warning" sx={{ mt: 1.5 }}>{`Billing was not set up: ${billed.error} Set it up on the institution's page, on the Billing card.`}</Alert>}
          </>}
          onClose={() => navigate(billed?.invoiceId ? `/platform/billing/invoices/${billed.invoiceId}` : `/platform/institutions/${issued.institution.id}`, { replace: true })} />
      )}
    </>
  );
}

// ============================================================ detail

export function InstitutionDetailPage() {
  const { id } = useParams();
  const qc = useQueryClient();
  const key = ['platform', 'institution', id];
  const q = useQuery({ queryKey: key, queryFn: () => api<InstitutionDetail>(`/api/platform/institutions/${id}`, platform) });
  const [dialog, setDialog] = useState<null | 'edit' | 'suspend' | 'reactivate' | 'domain' | 'admin' | 'sms'>(null);
  const [issued, setIssued] = useState<IssuedAdmin | null>(null);
  const [confirmReset, setConfirmReset] = useState<{ id: number; name: string } | null>(null);
  const done = (d: InstitutionDetail) => { qc.setQueryData(key, d); qc.invalidateQueries({ queryKey: ['platform', 'institutions'] }); qc.invalidateQueries({ queryKey: ['platform', 'overview'] }); setDialog(null); };
  const askHttps = useMutation({ mutationFn: (domainId: number) => api<InstitutionDetail>(`/api/platform/institutions/${id}/domains/${domainId}/https`, { ...platform, method: 'POST' }), onSuccess: done });
  const removeDomain = useMutation({ mutationFn: (domainId: number) => api<InstitutionDetail>(`/api/platform/institutions/${id}/domains/${domainId}`, { ...platform, method: 'DELETE' }), onSuccess: done });
  // b440: a college or a school (classes, terms, no NACTVET pages)
  const setKind = useMutation({ mutationFn: (kind: string) => api<InstitutionDetail>(`/api/platform/institutions/${id}/kind`, { ...platform, method: 'PUT', body: { kind } }), onSuccess: done });
  const reset = useMutation({
    mutationFn: (userId: number) => api<IssuedAdmin>(`/api/platform/institutions/${id}/administrators/${userId}/reset-password`, { ...platform, method: 'POST' }),
    onSuccess: (r) => { done(r.institution); setConfirmReset(null); setIssued(r); },
  });

  if (q.isLoading) return <Loading />;
  const d = q.data;
  if (!d) return <ErrorAlert error={q.error} />;
  const setupDone = d.setup.filter((s) => s.done).length;

  return (
    <>
      <Button component={RouterLink} to="/platform/institutions" startIcon={<ArrowBackIcon />} sx={{ mb: 1 }}>Institutions</Button>
      <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" alignItems={{ md: 'flex-start' }} spacing={1.5} sx={{ mb: 3 }}>
        <Stack direction="row" spacing={2} alignItems="center">
          <Box sx={{ width: 52, height: 52, borderRadius: '50%', bgcolor: d.primaryColor, color: '#fff', display: 'flex', alignItems: 'center',
            justifyContent: 'center', fontWeight: 700, fontSize: 14, flexShrink: 0 }}>{(d.shortName ?? d.code).slice(0, 5)}</Box>
          <Box>
            <Typography variant="h5" component="h1">{d.name}</Typography>
            <Typography color="text.secondary"><Box component="span" sx={{ fontFamily: 'monospace' }}>{d.code}</Box>
              {d.kind === 'SCHOOL' ? ' · School' : ''}{d.school?.centreNumber ? ` · NECTA ${d.school.centreNumber}` : ''}{d.school?.registrationNo ? ` · Ministry ${d.school.registrationNo}` : ''}
              {d.kind !== 'SCHOOL' && d.nactvetRegNo ? ` · NACTVET ${d.nactvetRegNo}` : ''} · {ownershipLabel(d.ownership)} ({d.ownership === 'PUBLIC' ? 'GePG' : 'own accounts'}) · on CIMS since {formatDate(d.createdAt)}</Typography>
          </Box>
        </Stack>
        <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
          <StatusChip status={d.status} />
          <Button variant="outlined" startIcon={<EditIcon />} onClick={() => setDialog('edit')}>Edit details</Button>
          <Button variant="outlined" disabled={setKind.isPending} onClick={() => setKind.mutate(d.kind === 'SCHOOL' ? 'COLLEGE' : 'SCHOOL')}
            title="A school has classes and terms and no NACTVET pages">{d.kind === 'SCHOOL' ? 'Make it a college' : 'Make it a school'}</Button>
          {d.status === 'SUSPENDED'
            ? <Button variant="contained" color="success" onClick={() => setDialog('reactivate')}>Reactivate</Button>
            : <Button variant="outlined" color="error" onClick={() => setDialog('suspend')}>Suspend</Button>}
        </Stack>
      </Stack>

      <ErrorAlert error={setKind.error} />
      {/* b442: a school is registered by the Ministry and NECTA; its entry in the schools register carries both numbers */}
      {d.kind === 'SCHOOL' && !d.school && (
        <Alert severity="info" sx={{ mb: 2.5 }}>
          A school, not yet tied to its entry in the schools register (its NECTA centre number and Ministry registration number).
          {' '}<Button size="small" component={RouterLink} to={`/platform/schools?q=${encodeURIComponent(d.name.split(' ')[0])}`}>Find it in the register</Button>
          and use <strong>Link to this institution</strong> on its entry.
        </Alert>
      )}
      {d.status === 'SUSPENDED' && (
        <Alert severity="error" sx={{ mb: 2.5 }}>
          <strong>Suspended</strong> {d.statusChangedAt && <>on {formatDateTime(d.statusChangedAt)} by {d.statusChangedBy}</>}: {d.statusReason}.
          Its portals answer "temporarily unavailable"; its data is kept and {d.ownership === 'PUBLIC' ? 'GePG payments are' : 'payments are'} still recorded.
        </Alert>
      )}

      <Grid container spacing={2.5}>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}><Stat label="Students studying" value={n(d.usage.studentsActive)} sub={`${n(d.usage.studentsTotal)} records in all`} /></Grid>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}><Stat label={`Applications ${new Date().getFullYear()}`} value={n(d.usage.applicationsThisYear)} sub={`${n(d.usage.programmes)} programmes`} /></Grid>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}><Stat label="Staff accounts" value={n(d.usage.staffActive)} sub={d.usage.lastStaffSignIn ? `Last sign-in ${formatDateTime(d.usage.lastStaffSignIn)}` : 'No staff sign-in yet'} /></Grid>
        <Grid size={{ xs: 12, sm: 6, lg: 3 }}>
          <Stat label={d.usage.smsBalance < 0 ? 'SMS sent on credit' : 'SMS left'} value={n(Math.abs(d.usage.smsBalance))}
            sub={d.usage.smsBalance < 0 ? `Not paid for yet: taken off the next bundle · ${n(d.usage.smsPartsThisMonth)} sent this month`
              : `${n(d.usage.smsPartsThisMonth)} sent this month`} warn={d.usage.smsBalance < 500}
            action={<Button size="small" startIcon={<SmsIcon />} onClick={() => setDialog('sms')}>Credit</Button>} />
        </Grid>

        {/* b323: the institution's testing period: payments simulated with the portals' buttons, without money */}
        <Grid size={12}><PaymentSimulationCard d={d} onDone={done} /></Grid>

        <Grid size={{ xs: 12, md: 7 }}>
          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
                <Typography variant="h6">Administrators</Typography>
                <Button size="small" startIcon={<AddIcon />} onClick={() => setDialog('admin')}>Add administrator</Button>
              </Stack>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
                The institution's administrators manage its staff. Msingi resets an administrator's password only when they are locked out; other staff are reset by the administrator.
                {d.staffSignInUrl && <> Staff sign in at <Link href={d.staffSignInUrl} target="_blank" rel="noreferrer">{d.staffSignInUrl}</Link>.</>}
              </Typography>
              {d.administrators.map((a) => (
                <Stack key={a.id} direction="row" justifyContent="space-between" alignItems="center" spacing={1} sx={{ py: 1, borderTop: 1, borderColor: 'divider' }}>
                  <Box sx={{ minWidth: 0 }}>
                    <Typography fontWeight={600}>{a.fullName} <Box component="span" sx={{ fontFamily: 'monospace', fontWeight: 400, color: 'text.secondary' }}>· {a.username}</Box></Typography>
                    <Typography variant="body2" color="text.secondary">
                      {[a.email, a.phone].filter(Boolean).join(' · ') || 'No contact on record'} · {a.lastLoginAt ? `last signed in ${formatDateTime(a.lastLoginAt)}` : 'never signed in'}
                    </Typography>
                  </Box>
                  <Stack direction="row" spacing={1} alignItems="center">
                    {a.status !== 'ACTIVE' && <Chip size="small" color={a.status === 'LOCKED' ? 'warning' : 'default'} label={a.status === 'LOCKED' ? 'Locked' : 'Disabled'} />}
                    {a.mustChangePassword && <Chip size="small" variant="outlined" label="Temporary password" />}
                    <Button size="small" onClick={() => { reset.reset(); setConfirmReset({ id: a.id, name: a.fullName }); }}>Reset password</Button>
                  </Stack>
                </Stack>
              ))}
            </CardContent>
          </Card>

          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 1 }}>
                <Typography variant="h6">Web addresses</Typography>
                <Button size="small" startIcon={<AddIcon />} onClick={() => setDialog('domain')}>Add address</Button>
              </Stack>
              <ErrorAlert error={removeDomain.error ?? askHttps.error} />
              {d.domains.map((x, i) => (
                <Stack key={x.id} direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'center' }} spacing={1}
                  sx={{ py: 1, borderTop: 1, borderColor: 'divider' }}>
                  <Box sx={{ minWidth: 0 }}>
                    <Stack direction="row" spacing={1} alignItems="center" useFlexGap flexWrap="wrap">
                      <Typography sx={{ fontFamily: 'monospace' }}>{x.host}</Typography>
                      <HttpsChip state={x.https} />
                    </Stack>
                    <Typography variant="caption" color="text.secondary" component="div">{x.purpose === 'ALL' ? 'All portals' : `${x.purpose.charAt(0)}${x.purpose.slice(1).toLowerCase()} portal`}
                      {i === 0 ? ' · used in links printed on documents' : ''} · added {formatDate(x.createdAt)}
                      {x.httpsCheckedAt ? ` · HTTPS checked ${formatDateTime(x.httpsCheckedAt)}` : ''}</Typography>
                    {x.https !== 'COVERED' && (
                      <Typography variant="caption" component="div" color={x.pointsHere === false || x.https === 'FAILED' ? 'warning.main' : 'text.secondary'}>
                        {x.pointsHere === false
                          ? `DNS: point an A record for ${x.host} to ${x.serverIp ?? 'the server'} (it points to ${x.pointsTo ?? 'nothing'} now). HTTPS follows by itself within minutes.`
                          : x.https === 'FAILED' ? (x.httpsDetail ?? "Let's Encrypt refused the address.")
                          : 'DNS points here: the server adds the address to the certificate within 5 minutes.'}
                      </Typography>
                    )}
                  </Box>
                  <Stack direction="row" spacing={1} alignItems="center" sx={{ flexShrink: 0 }}>
                    {x.https !== 'COVERED' && (
                      <Button size="small" variant="outlined" startIcon={<LockIcon />} disabled={askHttps.isPending} onClick={() => askHttps.mutate(x.id)}>
                        {x.https === 'FAILED' ? 'Try HTTPS again' : 'Check now'}
                      </Button>
                    )}
                    <Tooltip title={d.domains.length <= 1 ? 'An institution keeps at least one address' : 'Remove'}>
                      <span><IconButton size="small" disabled={d.domains.length <= 1 || removeDomain.isPending} onClick={() => removeDomain.mutate(x.id)} aria-label={`Remove ${x.host}`}>
                        <DeleteIcon fontSize="small" /></IconButton></span>
                    </Tooltip>
                  </Stack>
                </Stack>
              ))}
            </CardContent>
          </Card>

          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Typography variant="h6" sx={{ mb: 1 }}>Integrations (last 7 days)</Typography>
              <Table size="small">
                <TableHead><TableRow><TableCell>System</TableCell><TableCell>Mode</TableCell><TableCell align="right">Calls</TableCell><TableCell align="right">Failed</TableCell><TableCell>State</TableCell></TableRow></TableHead>
                <TableBody>
                  {d.health.map((h) => (
                    <TableRow key={h.system}>
                      <TableCell>{h.label}{h.lastError && <Typography variant="caption" color="error" sx={{ display: 'block' }}>{h.lastError}</Typography>}</TableCell>
                      <TableCell>{MODE_LABEL[h.mode] ?? h.mode}</TableCell>
                      <TableCell align="right">{n(h.calls)}</TableCell>
                      <TableCell align="right">{n(h.failures)}</TableCell>
                      <TableCell><HealthChip status={h.status} /></TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
              <Button component={RouterLink} to={`/platform/integrations?tenantId=${d.id}`} size="small" sx={{ mt: 1 }}>See the calls</Button>
            </CardContent>
          </Card>
        </Grid>

        <Grid size={{ xs: 12, md: 5 }}>
          <BillingCard tenantId={d.id} name={d.name} />
          {d.kind !== 'SCHOOL' && <NactvetCard d={d} onDone={done} />}
          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Stack direction="row" justifyContent="space-between" alignItems="baseline" sx={{ mb: 1 }}>
                <Typography variant="h6">Setup</Typography>
                <Typography color="text.secondary">{setupDone} of {d.setup.length}</Typography>
              </Stack>
              <Box sx={{ height: 6, borderRadius: 3, bgcolor: 'action.hover', mb: 1.5, overflow: 'hidden' }}>
                <Box sx={{ height: '100%', width: `${(setupDone / d.setup.length) * 100}%`, bgcolor: 'success.main' }} />
              </Box>
              {d.setup.map((s) => (
                <Stack key={s.key} direction="row" spacing={1.25} sx={{ py: 0.6 }}>
                  {s.done ? <CheckCircleIcon color="success" fontSize="small" sx={{ mt: 0.2 }} /> : <RadioButtonUncheckedIcon color="disabled" fontSize="small" sx={{ mt: 0.2 }} />}
                  <Box>
                    <Typography variant="body2" fontWeight={600} color={s.done ? 'text.primary' : 'text.secondary'}>{s.label}</Typography>
                    {!s.done && <Typography variant="caption" color="text.secondary">{s.hint}</Typography>}
                  </Box>
                </Stack>
              ))}
            </CardContent>
          </Card>

          <Card sx={{ mb: 2.5 }}>
            <CardContent>
              <Typography variant="h6" sx={{ mb: 1 }}>Contact</Typography>
              <Field label="Email" value={d.contactEmail} />
              <Field label="Phone" value={d.contactPhone} />
              <Field label="Onboarded by" value={d.onboardedBy} />
              {d.notes && <><Divider sx={{ my: 1.5 }} /><Typography variant="body2" color="text.secondary">Msingi notes</Typography><Typography sx={{ whiteSpace: 'pre-wrap' }}>{d.notes}</Typography></>}
            </CardContent>
          </Card>

          <Card>
            <CardContent>
              <Typography variant="h6" sx={{ mb: 1 }}>Recent platform actions</Typography>
              {d.recentActions.length === 0 && <Typography variant="body2" color="text.secondary">None yet.</Typography>}
              {d.recentActions.map((a) => (
                <Box key={a.id} sx={{ py: 0.75, borderTop: 1, borderColor: 'divider' }}>
                  <Typography variant="body2"><strong>{actionLabel(a.action)}</strong> · {a.actorName}</Typography>
                  <Typography variant="caption" color="text.secondary">{formatDateTime(a.occurredAt)}{a.details ? ` · ${detailsText(a.details)}` : ''}</Typography>
                </Box>
              ))}
              <Button component={RouterLink} to={`/platform/audit?tenantId=${d.id}`} size="small" sx={{ mt: 1 }}>Full audit trail</Button>
            </CardContent>
          </Card>
        </Grid>
      </Grid>

      <ReadinessCard id={d.id} />
      <MenusCard id={d.id} />

      {dialog === 'edit' && <EditDialog d={d} onClose={() => setDialog(null)} onDone={done} />}
      {(dialog === 'suspend' || dialog === 'reactivate') && <StatusDialog d={d} action={dialog} onClose={() => setDialog(null)} onDone={done} />}
      {dialog === 'domain' && <DomainDialog id={d.id} onClose={() => setDialog(null)} onDone={done} />}
      {dialog === 'sms' && <SmsDialog id={d.id} onClose={() => setDialog(null)} onDone={done} />}
      {dialog === 'admin' && <AdminDialog id={d.id} onClose={() => setDialog(null)} onDone={(r) => { done(r.institution); setIssued(r); }} />}
      <Dialog open={!!confirmReset} onClose={() => setConfirmReset(null)} maxWidth="xs" fullWidth>
        <DialogTitle>Reset {confirmReset?.name}'s password?</DialogTitle>
        <DialogContent>
          <Typography>They get a temporary password, are unlocked and signed out everywhere. Do this only after confirming who is asking, by phone to the college.</Typography>
          <ErrorAlert error={reset.error} />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmReset(null)}>Cancel</Button>
          <Button variant="contained" disabled={reset.isPending} onClick={() => confirmReset && reset.mutate(confirmReset.id)}>Reset password</Button>
        </DialogActions>
      </Dialog>
      {issued && <IssuedPasswordDialog open title="Temporary password" username={issued.username} password={issued.temporaryPassword}
        note={issued.signInUrl && <Typography variant="body2">They sign in at <strong>{issued.signInUrl}</strong>.</Typography>} onClose={() => setIssued(null)} />}
    </>
  );
}

function Stat({ label, value, sub, warn, action }: { label: string; value: string; sub?: string; warn?: boolean; action?: React.ReactNode }) {
  return (
    <Card sx={{ height: '100%' }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="flex-start">
          <Typography variant="body2" color="text.secondary">{label}</Typography>
          {action}
        </Stack>
        <Typography sx={{ fontFamily: 'Sora', fontSize: 28, fontWeight: 700, color: warn ? 'warning.main' : 'text.primary' }}>{value}</Typography>
        {sub && <Typography variant="caption" color="text.secondary">{sub}</Typography>}
      </CardContent>
    </Card>
  );
}

function Field({ label, value }: { label: string; value?: string | null }) {
  return (
    <Stack direction="row" spacing={2} sx={{ py: 0.5 }}>
      <Typography variant="body2" color="text.secondary" sx={{ width: 110, flexShrink: 0 }}>{label}</Typography>
      <Typography variant="body2">{value || '—'}</Typography>
    </Stack>
  );
}

// ============================================================ dialogs

function EditDialog({ d, onClose, onDone }: { d: InstitutionDetail; onClose: () => void; onDone: (d: InstitutionDetail) => void }) {
  const [f, setF] = useState({ name: d.name, shortName: d.shortName ?? '', nactvetRegNo: d.nactvetRegNo ?? '', ownership: d.ownership,
    contactEmail: d.contactEmail ?? '', contactPhone: d.contactPhone ?? '', primaryColor: d.primaryColor, notes: d.notes ?? '' });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  const m = useMutation({
    mutationFn: () => api<InstitutionDetail>(`/api/platform/institutions/${d.id}`, { ...platform, method: 'PUT', body: {
      ...f, shortName: f.shortName || null, nactvetRegNo: f.nactvetRegNo || null, contactEmail: f.contactEmail || null, contactPhone: f.contactPhone || null, notes: f.notes || null } }),
    onSuccess: onDone,
  });
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Edit {d.code}</DialogTitle>
      <DialogContent>
        <Grid container spacing={2} sx={{ mt: 0.5 }}>
          <Grid size={12}><TextField label="Full name" required fullWidth value={f.name} onChange={set('name')} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Short name" fullWidth value={f.shortName} onChange={set('shortName')} /></Grid>
          {d.kind !== 'SCHOOL' && <Grid size={{ xs: 12, sm: 6 }}><TextField label="NACTVET registration no." fullWidth value={f.nactvetRegNo} onChange={set('nactvetRegNo')} /></Grid>}
          <Grid size={{ xs: 12, sm: 6 }}>
            <TextField select label="Ownership" fullWidth value={f.ownership} onChange={set('ownership')}
              helperText={f.ownership !== d.ownership ? (f.ownership === 'PUBLIC' ? 'New payment numbers will be GePG control numbers' : 'New payment numbers will be CIMS references, not GePG') : undefined}>
              {OWNERSHIPS.map((o) => <MenuItem key={o.value} value={o.value}>{o.label}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Colour" type="color" fullWidth value={f.primaryColor} onChange={set('primaryColor')} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Contact email" fullWidth value={f.contactEmail} onChange={set('contactEmail')} /></Grid>
          <Grid size={{ xs: 12, sm: 6 }}><TextField label="Contact phone" fullWidth value={f.contactPhone} onChange={set('contactPhone')} /></Grid>
          <Grid size={12}><TextField label="Msingi notes" fullWidth multiline minRows={3} value={f.notes} onChange={set('notes')} inputProps={{ maxLength: 1000 }} /></Grid>
        </Grid>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.name.trim() || m.isPending} onClick={() => m.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function StatusDialog({ d, action, onClose, onDone }: { d: InstitutionDetail; action: 'suspend' | 'reactivate'; onClose: () => void; onDone: (d: InstitutionDetail) => void }) {
  const [reason, setReason] = useState('');
  const [confirm, setConfirm] = useState('');
  const suspend = action === 'suspend';
  const m = useMutation({ mutationFn: () => api<InstitutionDetail>(`/api/platform/institutions/${d.id}/${action}`, { ...platform, method: 'POST', body: { reason } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{suspend ? `Suspend ${d.name}?` : `Reactivate ${d.name}?`}</DialogTitle>
      <DialogContent>
        {suspend ? (
          <Alert severity="warning" sx={{ mb: 2 }}>
            Every portal of the institution (applicants, students and staff) shows "service temporarily unavailable" within a few minutes, and everyone signed in is stopped.
            Its data is kept, scheduled jobs pause and {d.ownership === 'PUBLIC' ? 'GePG payments are' : 'payments are'} still recorded. The institution's audit trail records the suspension.
          </Alert>
        ) : <Typography sx={{ mb: 2 }}>Its portals open again within a few minutes.</Typography>}
        <TextField label={suspend ? 'Reason' : 'Note (optional)'} required={suspend} fullWidth multiline minRows={2} value={reason} onChange={(e) => setReason(e.target.value)} inputProps={{ maxLength: 300 }} />
        {suspend && <TextField label={`Type ${d.code} to confirm`} fullWidth sx={{ mt: 2 }} value={confirm} onChange={(e) => setConfirm(e.target.value)} />}
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" color={suspend ? 'error' : 'success'} disabled={m.isPending || (suspend && (!reason.trim() || confirm.trim().toUpperCase() !== d.code))}
          onClick={() => m.mutate()}>{suspend ? 'Suspend' : 'Reactivate'}</Button>
      </DialogActions>
    </Dialog>
  );
}

function DomainDialog({ id, onClose, onDone }: { id: number; onClose: () => void; onDone: (d: InstitutionDetail) => void }) {
  const [host, setHost] = useState('');
  const [purpose, setPurpose] = useState('ALL');
  const m = useMutation({ mutationFn: () => api<InstitutionDetail>(`/api/platform/institutions/${id}/domains`, { ...platform, method: 'POST', body: { host, purpose } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Add a web address</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 0.5 }}>
          <TextField label="Host name" required value={host} onChange={(e) => setHost(e.target.value)} placeholder="apply.college.ac.tz" helperText="Point its DNS at CIMS first." />
          <TextField select label="Used for" value={purpose} onChange={(e) => setPurpose(e.target.value)}>
            <MenuItem value="ALL">All portals</MenuItem><MenuItem value="ADMISSION">Admission portal</MenuItem>
            <MenuItem value="STUDENT">Student portal</MenuItem><MenuItem value="STAFF">Staff back-office</MenuItem>
          </TextField>
        </Stack>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!host.trim() || m.isPending} onClick={() => m.mutate()}>Add</Button>
      </DialogActions>
    </Dialog>
  );
}

/**
 * b323: payment simulation for one institution while it tests CIMS: applicants and students see a Simulate payment button that records
 * the payment without money (reference starting SIM). At most 30 days; Msingi can stop it at once. Never for real use.
 */
function PaymentSimulationCard({ d, onDone }: { d: InstitutionDetail; onDone: (d: InstitutionDetail) => void }) {
  const [days, setDays] = useState('7');
  const m = useMutation({
    mutationFn: (n: number) => api<InstitutionDetail>(`/api/platform/institutions/${d.id}/payment-simulation`, { ...platform, method: 'POST', body: { days: n } }),
    onSuccess: onDone,
  });
  const on = !!d.paymentSimulationUntil;
  return (
    <Card sx={{ borderColor: on ? 'warning.main' : undefined }}>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} justifyContent="space-between" alignItems={{ sm: 'center' }}>
          <Box>
            <Typography variant="h6">Payment simulation (testing)</Typography>
            <Typography variant="body2" color="text.secondary">
              {on ? `On until ${formatDateTime(d.paymentSimulationUntil!)}: applicants and students of ${d.shortName ?? d.name} see a Simulate payment button that records payments without money (references start with SIM). Stop it before real applicants pay.`
                : 'Off: only real payments are recorded. Turn it on while the institution tests applications and fees; it stops by itself at the end.'}
            </Typography>
          </Box>
          <Stack direction="row" spacing={1} alignItems="center" sx={{ flexShrink: 0 }}>
            {on ? <Button color="warning" variant="contained" disabled={m.isPending} onClick={() => m.mutate(0)}>Stop now</Button> : (
              <>
                <TextField fullWidth={false} select size="small" label="For" value={days} onChange={(e) => setDays(e.target.value)} sx={{ width: 110 }}>
                  {['1', '3', '7', '14', '30'].map((x) => <MenuItem key={x} value={x}>{x} day{x === '1' ? '' : 's'}</MenuItem>)}
                </TextField>
                <Button variant="outlined" disabled={m.isPending} onClick={() => m.mutate(Number(days))}>Allow simulation</Button>
              </>
            )}
          </Stack>
        </Stack>
        <ErrorAlert error={m.error} />
      </CardContent>
    </Card>
  );
}

function SmsDialog({ id, onClose, onDone }: { id: number; onClose: () => void; onDone: (d: InstitutionDetail) => void }) {
  const [units, setUnits] = useState('');
  const [amount, setAmount] = useState('');
  const [reference, setReference] = useState('');
  const m = useMutation({ mutationFn: () => api<InstitutionDetail>(`/api/platform/institutions/${id}/sms-credit`, { ...platform, method: 'POST',
    body: { units: Number(units), amountPaid: Number(amount || 0), reference } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Credit an SMS bundle</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>For a bundle Msingi sold to the institution. It shows on the institution's messaging page as a top-up.</Typography>
        <Stack spacing={2}>
          <TextField label="SMS units" type="number" required value={units} onChange={(e) => setUnits(e.target.value)} inputProps={{ min: 1 }} />
          <TextField label="Amount paid (TZS)" type="number" value={amount} onChange={(e) => setAmount(e.target.value)} inputProps={{ min: 0 }}
            helperText={amount ? formatTzs(Number(amount)) : undefined} />
          <TextField label="Reference (invoice or receipt)" required value={reference} onChange={(e) => setReference(e.target.value)} inputProps={{ maxLength: 80 }} />
        </Stack>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!(Number(units) > 0) || !reference.trim() || m.isPending} onClick={() => m.mutate()}>Credit</Button>
      </DialogActions>
    </Dialog>
  );
}

function AdminDialog({ id, onClose, onDone }: { id: number; onClose: () => void; onDone: (r: IssuedAdmin) => void }) {
  const [f, setF] = useState({ username: '', fullName: '', email: '', phone: '' });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  const m = useMutation({ mutationFn: () => api<IssuedAdmin>(`/api/platform/institutions/${id}/administrators`, { ...platform, method: 'POST',
    body: { username: f.username.trim(), fullName: f.fullName, email: f.email || null, phone: f.phone || null } }), onSuccess: onDone });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Add an administrator</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>For example when the institution's only administrator has left. Confirm the request with the college first.</Typography>
        <Stack spacing={2}>
          <TextField label="Username" required value={f.username} onChange={set('username')} />
          <TextField label="Full name" required value={f.fullName} onChange={set('fullName')} />
          <TextField label="Email" value={f.email} onChange={set('email')} />
          <TextField label="Phone" value={f.phone} onChange={set('phone')} />
        </Stack>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={f.username.trim().length < 3 || !f.fullName.trim() || m.isPending} onClick={() => m.mutate()}>Add</Button>
      </DialogActions>
    </Dialog>
  );
}

// ============================================================ NACTVET link on the institution page

/** The institution's entry in the NACTVET catalogue: link it, and import programmes NACTVET lists that are not yet on CIMS. */
function NactvetCard({ d, onDone }: { d: InstitutionDetail; onDone: (d: InstitutionDetail) => void }) {
  const [linking, setLinking] = useState(false);
  const [importing, setImporting] = useState<number | null>(null);
  const [result, setResult] = useState<ImportResult | null>(null);
  const qc = useQueryClient();
  const unlink = useMutation({ mutationFn: () => api<InstitutionDetail>(`/api/platform/institutions/${d.id}/nactvet`, { ...platform, method: 'DELETE' }), onSuccess: onDone });
  const x = d.nactvet;
  return (
    <Card sx={{ mb: 2.5 }}>
      <CardContent>
        <Typography variant="h6" sx={{ mb: 1 }}>NACTVET</Typography>
        {x ? (
          <>
            <Typography fontWeight={600}>{x.name}</Typography>
            <Typography variant="body2" color="text.secondary">
              {[x.registrationNumber, x.ownership, [x.district, x.region].filter(Boolean).join(', ')].filter(Boolean).join(' · ')}
            </Typography>
            {!x.active && <Alert severity="warning" sx={{ mt: 1 }}>NACTVET no longer lists this institution (last seen {formatDate(x.lastSeenAt)}).</Alert>}
            <Typography variant="body2" sx={{ mt: 1 }}>
              {n(x.programmesOnNactvet)} programmes on NACTVET · {x.notImported ? <strong>{n(x.notImported)} not yet on CIMS</strong> : 'all on CIMS'}
            </Typography>
            {result && <Alert severity="success" sx={{ mt: 1 }} onClose={() => setResult(null)}>
              {result.created} programme{result.created === 1 ? '' : 's'} imported{result.departmentsCreated.length ? `; new department${result.departmentsCreated.length === 1 ? '' : 's'}: ${result.departmentsCreated.join(', ')}` : ''}.
            </Alert>}
            <Stack direction="row" spacing={1} sx={{ mt: 1.5 }}>
              <Button size="small" variant="contained" disabled={!x.notImported} onClick={() => setImporting(x.id)}>Import programmes</Button>
              <Button size="small" component={RouterLink} to={`/platform/nactvet`}>Catalogue</Button>
              <Button size="small" color="inherit" disabled={unlink.isPending} onClick={() => unlink.mutate()}>Unlink</Button>
            </Stack>
          </>
        ) : (
          <>
            <Typography variant="body2" color="text.secondary">Not linked to an entry in the NACTVET catalogue. Link it to import the programmes NACTVET has accredited.</Typography>
            <Button size="small" variant="outlined" sx={{ mt: 1.5 }} onClick={() => setLinking(true)}>Link to NACTVET</Button>
          </>
        )}
      </CardContent>
      {linking && <LinkDialog name={d.name} onClose={() => setLinking(false)} onPick={(id) => { setLinking(false); setImporting(id); }} />}
      {importing != null && (
        <ImportDialog institutionId={d.id} nactvetId={importing} linked={!!x} onClose={() => setImporting(null)}
          onDone={(r) => { setImporting(null); setResult(r.result); onDone(r.institution); qc.invalidateQueries({ queryKey: ['platform', 'nactvet'] }); }} />
      )}
    </Card>
  );
}

function LinkDialog({ name, onClose, onPick }: { name: string; onClose: () => void; onPick: (id: number) => void }) {
  const [q, setQ] = useState(name.split(' ').slice(0, 2).join(' '));
  const list = useQuery({ queryKey: ['platform', 'nactvet', 'institutions', 'link', q], enabled: q.trim().length >= 2,
    queryFn: () => api<PageOf<CatalogueInstitution>>(`/api/platform/nactvet/institutions?onboarded=no&size=20&q=${encodeURIComponent(q.trim())}`, platform) });
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Link to the NACTVET catalogue</DialogTitle>
      <DialogContent>
        <TextField autoFocus fullWidth size="small" sx={{ mt: 0.5 }} label="Search the catalogue" value={q} onChange={(e) => setQ(e.target.value)}
          slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
        <ErrorAlert error={list.error} />
        <Box sx={{ mt: 1 }}>
          {(list.data?.content ?? []).map((r) => (
            <Stack key={r.id} direction="row" justifyContent="space-between" alignItems="center" sx={{ py: 1, borderTop: 1, borderColor: 'divider' }}>
              <Box>
                <Typography fontWeight={600}>{r.name}</Typography>
                <Typography variant="body2" color="text.secondary">{[r.registrationNumber, r.region, `${r.programmes} programmes`].filter(Boolean).map((x, i) => <Fragment key={i}>{i > 0 && ' · '}{x}</Fragment>)}</Typography>
              </Box>
              <Button size="small" onClick={() => onPick(r.id)}>Choose</Button>
            </Stack>
          ))}
          {list.data && list.data.content.length === 0 && <Typography color="text.secondary" sx={{ py: 2 }}>No institution that is not yet on CIMS matches. Sync the catalogue if it is new.</Typography>}
        </Box>
      </DialogContent>
      <DialogActions><Button onClick={onClose}>Cancel</Button></DialogActions>
    </Dialog>
  );
}

function ImportDialog({ institutionId, nactvetId, linked, onClose, onDone }: {
  institutionId: number; nactvetId: number; linked: boolean; onClose: () => void;
  onDone: (r: { institution: InstitutionDetail; result: ImportResult }) => void;
}) {
  const q = useQuery({ queryKey: ['platform', 'nactvet', 'institution', nactvetId, 'for', institutionId],
    queryFn: () => api<CatalogueDetail>(`/api/platform/nactvet/institutions/${nactvetId}`, platform) });
  const [selected, setSelected] = useState<Set<number>>(new Set());
  useEffect(() => { if (q.data) setSelected(new Set(q.data.programmes.filter((p) => p.active && !p.imported).map((p) => p.id))); }, [q.data]);
  const m = useMutation({
    mutationFn: () => api<{ institution: InstitutionDetail; result: ImportResult }>(`/api/platform/institutions/${institutionId}/nactvet`,
      { ...platform, method: 'POST', body: { nactvetInstitutionId: linked ? null : nactvetId, programmeIds: [...selected] } }),
    onSuccess: onDone,
  });
  const toggle = (id: number) => setSelected((x) => { const y = new Set(x); if (y.has(id)) y.delete(id); else y.add(id); return y; });
  return (
    <Dialog open onClose={onClose} maxWidth="lg" fullWidth>
      <DialogTitle>Import programmes from NACTVET{q.data ? `: ${q.data.institution.name}` : ''}</DialogTitle>
      <DialogContent>
        {!linked && <Alert severity="info" sx={{ mb: 2 }}>The institution will be linked to this NACTVET entry.</Alert>}
        {q.isLoading ? <Loading /> : q.data && (
          <ProgrammeTable programmes={q.data.programmes} selected={selected} onToggle={toggle} onToggleAll={(ids, on) => setSelected(on ? new Set(ids) : new Set())} />
        )}
        <ErrorAlert error={q.error ?? m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={m.isPending || (linked && selected.size === 0)} onClick={() => m.mutate()}>
          {selected.size ? `Import ${selected.size}` : 'Link only'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}

/** An address's HTTPS state (b100), from the server's certificate sync. */
function HttpsChip({ state }: { state?: string }) {
  if (state === 'COVERED') return <Chip size="small" color="success" icon={<LockIcon />} label="HTTPS" />;
  if (state === 'DNS_ELSEWHERE') return <Chip size="small" color="warning" label="DNS not pointing here" />;
  if (state === 'FAILED') return <Chip size="small" color="error" label="HTTPS failed" />;
  return <Chip size="small" variant="outlined" label="HTTPS pending" />;
}
