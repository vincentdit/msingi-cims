import AddIcon from '@mui/icons-material/Add';
import MoreIcon from '@mui/icons-material/MoreVert';
import SearchIcon from '@mui/icons-material/Search';
import MailIcon from '@mui/icons-material/MailOutline';
import AlertIcon from '@mui/icons-material/NotificationsActiveOutlined';
import {
  Alert, Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Divider, Drawer, FormControlLabel,
  IconButton, InputAdornment, ListItemText, Menu, MenuItem, Stack, Switch, Table, TableCell, TableContainer, TableHead, TablePagination,
  TableRow, TextField, ToggleButton, ToggleButtonGroup, Tooltip, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { api, formatDateTime } from '../../api/client';
import { TableBody } from '../../components/PagedTableBody';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import {
  IssuedPasswordDialog, PLATFORM_ROLE_LABEL, actionLabel, detailsText, platform,
  type AuditEntry, type PageOf, type PlatformRoleCode,
} from './shared';

// b430: Msingi's own staff in the console, with roles, and each person's own account

export interface PlatformUserView {
  id: number; username: string; fullName: string; email?: string; phone?: string; status: 'ACTIVE' | 'LOCKED' | 'DISABLED';
  mustChangePassword: boolean; lastLoginAt?: string; createdByName?: string; createdAt: string; updatedAt?: string; self: boolean;
  /** b376: an authenticator app is set up */
  mfaEnabled: boolean;
  role: PlatformRoleCode; roleLabel: string;
  /** b483: every role the person holds, widest first */
  roles?: PlatformRoleCode[];
  receivesBriefing: boolean; receivesAlerts: boolean; failedLogins: number;
}
interface IssuedPlatform { user: PlatformUserView; temporaryPassword: string }
interface RoleView { code: PlatformRoleCode; label: string; description: string }

const ROLE_COLOUR: Record<PlatformRoleCode, 'primary' | 'secondary' | 'success' | 'default'> = {
  ADMINISTRATOR: 'primary', SUPPORT: 'secondary', FINANCE: 'success', VIEWER: 'default',
};
type Action = 'disable' | 'enable' | 'reset-password' | 'mfa/reset' | 'unlock' | 'sign-out';
const CONFIRM: Partial<Record<Action, (u: PlatformUserView) => string>> = {
  disable: (u) => `Disable ${u.fullName}? They are signed out now and cannot sign in until an administrator enables the account.`,
  'sign-out': (u) => `End every session of ${u.fullName} now? They sign in again with their password and code.`,
  'reset-password': (u) => `Give ${u.fullName} a new temporary password? Their sessions end and they choose a new password at sign-in.`,
  'mfa/reset': (u) => `Clear ${u.fullName}'s authenticator app (a lost phone)? They set a new one up at their next sign-in.`,
};

function useRoles() {
  return useQuery({ queryKey: ['platform', 'users', 'roles'], staleTime: Infinity,
    queryFn: () => api<RoleView[]>('/api/platform/users/roles', platform) });
}

export function RoleChip({ role }: { role: PlatformRoleCode }) {
  return <Chip size="small" color={ROLE_COLOUR[role]} variant={role === 'VIEWER' ? 'outlined' : 'filled'} label={PLATFORM_ROLE_LABEL[role]} />;
}

/** b483: the roles a person holds (one chip each). */
const rolesOf = (u: PlatformUserView): PlatformRoleCode[] => (u.roles && u.roles.length ? u.roles : [u.role]);
export function RoleChips({ user }: { user: PlatformUserView }) {
  return <Stack direction="row" spacing={0.5} useFlexGap sx={{ flexWrap: 'wrap' }}>{rolesOf(user).map((r) => <RoleChip key={r} role={r} />)}</Stack>;
}

/** b483: an administrator holds that role alone; Viewer goes when another role covers it. */
function tidyRoles(picked: PlatformRoleCode[]): PlatformRoleCode[] {
  const order: PlatformRoleCode[] = ['ADMINISTRATOR', 'SUPPORT', 'FINANCE', 'VIEWER'];
  if (picked.includes('ADMINISTRATOR')) return ['ADMINISTRATOR'];
  const rest = order.filter((r) => picked.includes(r) && r !== 'VIEWER');
  return rest.length ? rest : ['VIEWER'];
}

export function PlatformUsersPage() {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['platform', 'users'], queryFn: () => api<PlatformUserView[]>('/api/platform/users', platform) });
  const roles = useRoles();
  const [editing, setEditing] = useState<PlatformUserView | 'new' | null>(null);
  const [activity, setActivity] = useState<PlatformUserView | null>(null);
  const [issued, setIssued] = useState<IssuedPlatform | null>(null);
  const [confirm, setConfirm] = useState<{ u: PlatformUserView; action: Action } | null>(null);
  const [menu, setMenu] = useState<{ el: HTMLElement; u: PlatformUserView } | null>(null);
  const [search, setSearch] = useState('');
  const [role, setRole] = useState<PlatformRoleCode | 'ALL'>('ALL');
  const refresh = () => qc.invalidateQueries({ queryKey: ['platform', 'users'] });
  const act = useMutation({
    mutationFn: ({ id, action }: { id: number; action: Action }) =>
      api<PlatformUserView | IssuedPlatform>(`/api/platform/users/${id}/${action}`, { ...platform, method: 'POST' }),
    onSuccess: (r) => { refresh(); setConfirm(null); if ('temporaryPassword' in r) setIssued(r); },
  });
  const run = (u: PlatformUserView, action: Action) => { setMenu(null); if (CONFIRM[action]) setConfirm({ u, action }); else act.mutate({ id: u.id, action }); };

  const all = q.data ?? [];
  const word = search.trim().toLowerCase();
  const rows = all.filter((u) => (role === 'ALL' || rolesOf(u).includes(role))
    && (!word || [u.fullName, u.username, u.email, u.phone].some((v) => v?.toLowerCase().includes(word))));
  const active = all.filter((u) => u.status === 'ACTIVE');
  const count = (r: PlatformRoleCode) => all.filter((u) => rolesOf(u).includes(r)).length;
  const noMail = active.filter((u) => !u.email).length;
  const noApp = active.filter((u) => !u.mfaEnabled).length;

  return (
    <>
      <PageTitle title="Platform users" subtitle="Msingi Technologies staff who can use this console, what each may do, and which of Msingi's mails they receive."
        action={<Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add platform user</Button>} />
      <ErrorAlert error={q.error ?? act.error} />
      {q.isLoading && <Loading />}
      {q.data && (
        <Grid container spacing={2} sx={{ mb: 2 }}>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="Active" value={active.length} sub={`of ${all.length} accounts`} /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="Administrators" value={active.filter((u) => u.role === 'ADMINISTRATOR').length} sub="keep at least two" /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="No e-mail" value={noMail} sub="receive no briefing or alerts" warn={noMail > 0} /></Grid>
          <Grid size={{ xs: 6, md: 3 }}><Figure label="No authenticator yet" value={noApp} sub="set up at next sign-in" warn={noApp > 0} /></Grid>
        </Grid>
      )}
      <Stack direction={{ xs: 'column', md: 'row' }} spacing={1.5} sx={{ mb: 2 }} alignItems={{ md: 'center' }}>
        <TextField size="small" placeholder="Name, username, e-mail or phone" value={search} onChange={(e) => setSearch(e.target.value)} sx={{ minWidth: 300 }}
          slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
        <ToggleButtonGroup size="small" exclusive value={role} onChange={(_, v) => v && setRole(v)}>
          <ToggleButton value="ALL">All ({all.length})</ToggleButton>
          {(['ADMINISTRATOR', 'SUPPORT', 'FINANCE', 'VIEWER'] as PlatformRoleCode[]).map((r) => (
            <ToggleButton key={r} value={r}>{PLATFORM_ROLE_LABEL[r]} ({count(r)})</ToggleButton>
          ))}
        </ToggleButtonGroup>
      </Stack>
      <Card>
        <TableContainer>
          <Table size="small">
            <TableHead><TableRow>
              <TableCell>Name</TableCell><TableCell>Roles</TableCell><TableCell>Contact</TableCell><TableCell>Mails</TableCell>
              <TableCell>Last sign-in</TableCell><TableCell>Status</TableCell><TableCell align="right" />
            </TableRow></TableHead>
            <TableBody>
              {rows.map((u) => (
                <TableRow key={u.id} hover>
                  <TableCell>
                    <Typography fontWeight={600}>{u.fullName}{u.self ? ' (you)' : ''}</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ fontFamily: 'monospace' }}>{u.username}</Typography>
                  </TableCell>
                  <TableCell><RoleChips user={u} /></TableCell>
                  <TableCell>
                    {u.email ? <Typography variant="body2">{u.email}</Typography> : <Typography variant="body2" color="warning.main">No e-mail</Typography>}
                    {u.phone && <Typography variant="body2" color="text.secondary">{u.phone}</Typography>}
                  </TableCell>
                  <TableCell>
                    <Stack direction="row" spacing={0.5}>
                      <Tooltip title={u.receivesBriefing ? 'Receives the weekly executive briefing' : 'No executive briefing'}>
                        <MailIcon fontSize="small" color={u.receivesBriefing && (u.email || u.phone) ? 'primary' : 'disabled'} />
                      </Tooltip>
                      <Tooltip title={u.receivesAlerts ? 'Receives operational alerts (07:20 integration report, SMS balance)' : 'No operational alerts'}>
                        <AlertIcon fontSize="small" color={u.receivesAlerts && u.email ? 'primary' : 'disabled'} />
                      </Tooltip>
                    </Stack>
                  </TableCell>
                  <TableCell>{u.lastLoginAt ? formatDateTime(u.lastLoginAt) : 'Never'}</TableCell>
                  <TableCell>
                    <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                      <Chip size="small" color={u.status === 'ACTIVE' ? 'success' : u.status === 'LOCKED' ? 'warning' : 'default'}
                        label={u.status === 'ACTIVE' ? 'Active' : u.status === 'LOCKED' ? 'Locked' : 'Disabled'} />
                      {u.mustChangePassword && <Chip size="small" variant="outlined" label="Temporary password" />}
                      <Chip size="small" variant="outlined" color={u.mfaEnabled ? 'success' : 'warning'} label={u.mfaEnabled ? 'Authenticator on' : 'No authenticator yet'} />
                    </Stack>
                  </TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    {u.status === 'LOCKED' && <Button size="small" color="warning" onClick={() => run(u, 'unlock')}>Unlock</Button>}
                    <Button size="small" onClick={() => setEditing(u)}>Edit</Button>
                    <IconButton size="small" aria-label={`More for ${u.fullName}`} onClick={(e) => setMenu({ el: e.currentTarget, u })}><MoreIcon fontSize="small" /></IconButton>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
        {q.data && rows.length === 0 && <Box sx={{ p: 2 }}><Typography color="text.secondary">No platform user matches.</Typography></Box>}
      </Card>

      <Menu anchorEl={menu?.el} open={!!menu} onClose={() => setMenu(null)}>
        {menu && <MenuItem onClick={() => { setActivity(menu.u); setMenu(null); }}><ListItemText primary="Activity" secondary="What they did in the console" /></MenuItem>}
        {menu && !menu.u.self && [
          <MenuItem key="r" onClick={() => run(menu.u, 'reset-password')}><ListItemText primary="Reset password" /></MenuItem>,
          menu.u.mfaEnabled && <MenuItem key="m" onClick={() => run(menu.u, 'mfa/reset')}><ListItemText primary="Reset authenticator" secondary="For a lost phone" /></MenuItem>,
          menu.u.status === 'ACTIVE' && <MenuItem key="s" onClick={() => run(menu.u, 'sign-out')}><ListItemText primary="Sign out everywhere" secondary="Ends their sessions now" /></MenuItem>,
          <Divider key="d" />,
          menu.u.status === 'DISABLED'
            ? <MenuItem key="e" onClick={() => run(menu.u, 'enable')}><ListItemText primary="Enable" /></MenuItem>
            : <MenuItem key="x" onClick={() => run(menu.u, 'disable')} sx={{ color: 'error.main' }}><ListItemText primary="Disable" /></MenuItem>,
        ]}
      </Menu>

      {editing && <UserDialog user={editing === 'new' ? null : editing} roles={roles.data ?? []} onClose={() => setEditing(null)}
        onSaved={(r) => { setEditing(null); refresh(); if ('temporaryPassword' in r) setIssued(r); }} />}
      {activity && <ActivityDrawer title={activity.fullName} path={`/api/platform/users/${activity.id}/activity`} onClose={() => setActivity(null)} />}
      {issued && <IssuedPasswordDialog open title="Platform user" username={issued.user.username} password={issued.temporaryPassword} onClose={() => setIssued(null)} />}
      {confirm && (
        <Dialog open onClose={() => setConfirm(null)} maxWidth="xs" fullWidth>
          <DialogTitle>Are you sure?</DialogTitle>
          <DialogContent><Typography>{CONFIRM[confirm.action]?.(confirm.u)}</Typography><ErrorAlert error={act.error} /></DialogContent>
          <DialogActions>
            <Button onClick={() => setConfirm(null)}>Cancel</Button>
            <Button variant="contained" color={confirm.action === 'disable' ? 'error' : 'primary'} disabled={act.isPending}
              onClick={() => act.mutate({ id: confirm.u.id, action: confirm.action })}>Yes</Button>
          </DialogActions>
        </Dialog>
      )}
    </>
  );
}

function Figure({ label, value, sub, warn }: { label: string; value: number; sub: string; warn?: boolean }) {
  return (
    <Card variant="outlined" sx={{ height: '100%' }}>
      <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography variant="h5" fontWeight={700} color={warn ? 'warning.main' : undefined}>{value}</Typography>
        <Typography variant="caption" color="text.secondary">{sub}</Typography>
      </CardContent>
    </Card>
  );
}

/** Add a platform user, or change one: details, roles, mails. */
function UserDialog({ user, roles, onClose, onSaved }: {
  user: PlatformUserView | null; roles: RoleView[]; onClose: () => void; onSaved: (r: PlatformUserView | IssuedPlatform) => void;
}) {
  const [f, setF] = useState({
    username: '', fullName: user?.fullName ?? '', email: user?.email ?? '', phone: user?.phone ?? '',
    roles: (user ? rolesOf(user) : ['VIEWER']) as PlatformRoleCode[], receivesBriefing: user?.receivesBriefing ?? true, receivesAlerts: user?.receivesAlerts ?? true,
  });
  const set = (k: 'username' | 'fullName' | 'email' | 'phone') => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  const m = useMutation({
    mutationFn: () => user
      ? api<PlatformUserView>(`/api/platform/users/${user.id}`, { ...platform, method: 'PUT',
        body: { fullName: f.fullName, email: f.email || null, phone: f.phone || null, roles: f.roles, receivesBriefing: f.receivesBriefing, receivesAlerts: f.receivesAlerts } })
      : api<IssuedPlatform>('/api/platform/users', { ...platform, method: 'POST',
        body: { username: f.username.trim(), fullName: f.fullName, email: f.email || null, phone: f.phone || null, roles: f.roles,
          receivesBriefing: f.receivesBriefing, receivesAlerts: f.receivesAlerts } }),
    onSuccess: onSaved,
  });
  const roleChanged = !!user && rolesOf(user).join() !== f.roles.join();
  const ok = f.fullName.trim() && (user || f.username.trim().length >= 3);
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{user ? `Change ${user.fullName}` : 'Add a platform user'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2} sx={{ mt: 0.5 }}>
          {!user && <TextField label="Username" required value={f.username} onChange={set('username')} helperText="Letters, digits, dot, dash or underscore. It cannot be changed later." />}
          <TextField label="Full name" required value={f.fullName} onChange={set('fullName')} />
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <TextField fullWidth label="E-mail" value={f.email} onChange={set('email')} helperText="Needed for the briefing and alerts" />
            <TextField fullWidth label="Phone" value={f.phone} onChange={set('phone')} />
          </Stack>
          <TextField select label="Roles" value={f.roles} disabled={user?.self}
            slotProps={{ select: { multiple: true, renderValue: (v) => (v as PlatformRoleCode[]).map((r) => PLATFORM_ROLE_LABEL[r]).join(' + ') } }}
            onChange={(e) => { const v = e.target.value as unknown as PlatformRoleCode[] | string; setF({ ...f, roles: tidyRoles(typeof v === 'string' ? v.split(',') as PlatformRoleCode[] : v) }); }}
            helperText={user?.self ? 'Another administrator must change your roles.' : 'Choose one or more. An administrator can do everything, so needs no other role.'}>
            {roles.map((r) => (
              <MenuItem key={r.code} value={r.code}>
                <Checkbox size="small" checked={f.roles.includes(r.code)} sx={{ mr: 1 }} />
                <ListItemText primary={r.label} secondary={r.description} />
              </MenuItem>
            ))}
          </TextField>
          {roleChanged && <Alert severity="info">New roles end {user?.fullName}'s sessions now; they apply when they sign in again.</Alert>}
          <Box>
            <FormControlLabel control={<Switch checked={f.receivesBriefing} onChange={(e) => setF({ ...f, receivesBriefing: e.target.checked })} />}
              label="Weekly executive briefing" />
            <FormControlLabel control={<Switch checked={f.receivesAlerts} onChange={(e) => setF({ ...f, receivesAlerts: e.target.checked })} />}
              label="Operational alerts (07:20 integration report, SMS balance)" />
          </Box>
        </Stack>
        <ErrorAlert error={m.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!ok || m.isPending} onClick={() => m.mutate()}>{user ? 'Save' : 'Add'}</Button>
      </DialogActions>
    </Dialog>
  );
}

/** What a person did in the console, newest first, with a word to look for. */
function ActivityDrawer({ title, path, onClose }: { title: string; path: string; onClose: () => void }) {
  return (
    <Drawer anchor="right" open onClose={onClose} slotProps={{ paper: { sx: { width: { xs: '100%', sm: 560 }, p: 2.5 } } }}>
      <Typography variant="h6" sx={{ mb: 0.5 }}>{title}</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>What they did in the console, newest first. From the platform audit trail.</Typography>
      <ActivityList path={path} />
      <Box sx={{ mt: 2 }}><Button onClick={onClose}>Close</Button></Box>
    </Drawer>
  );
}

function ActivityList({ path }: { path: string }) {
  const [word, setWord] = useState('');
  const [page, setPage] = useState(0);
  const qs = new URLSearchParams({ page: String(page), size: '25' });
  if (word.trim()) qs.set('q', word.trim());
  const q = useQuery({ queryKey: ['platform', 'activity', path, qs.toString()], queryFn: () => api<PageOf<AuditEntry>>(`${path}?${qs}`, platform) });
  return (
    <>
      <TextField size="small" fullWidth placeholder="Look for a word: sign-in, invoice, TEAPC…" value={word} onChange={(e) => { setWord(e.target.value); setPage(0); }} sx={{ mb: 1.5 }}
        slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }} />
      <ErrorAlert error={q.error} />
      <Table size="small">
        <TableBody paged={false}>
          {(q.data?.content ?? []).map((a) => (
            <TableRow key={a.id} sx={{ verticalAlign: 'top' }}>
              <TableCell sx={{ whiteSpace: 'nowrap', width: 150 }}>{formatDateTime(a.occurredAt)}</TableCell>
              <TableCell>
                <Typography variant="body2" fontWeight={600}>{actionLabel(a.action)}{a.tenantCode && <> · <RouterLink to={`/platform/institutions/${a.tenantId}`}>{a.tenantCode}</RouterLink></>}</Typography>
                {a.details && <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>{detailsText(a.details)}</Typography>}
                {a.ipAddress && <Typography variant="caption" color="text.secondary">{a.ipAddress}</Typography>}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
      {q.data && q.data.totalElements === 0 && <Typography color="text.secondary" sx={{ py: 2 }}>Nothing recorded{word.trim() ? ' with that word' : ''}.</Typography>}
      <TablePagination component="div" count={q.data?.totalElements ?? 0} page={page} onPageChange={(_, p) => setPage(p)} rowsPerPage={25} rowsPerPageOptions={[25]} />
    </>
  );
}

/** b430: each person's own details, mails and recent activity. */
export function MyAccountPage() {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['platform', 'profile'], queryFn: () => api<PlatformUserView>('/api/platform/auth/profile', platform) });
  const roles = useRoles();
  const [f, setF] = useState<{ fullName: string; email: string; phone: string; receivesBriefing: boolean; receivesAlerts: boolean } | null>(null);
  const [saved, setSaved] = useState(false);
  const u = q.data;
  const form = f ?? (u ? { fullName: u.fullName, email: u.email ?? '', phone: u.phone ?? '', receivesBriefing: u.receivesBriefing, receivesAlerts: u.receivesAlerts } : null);
  const m = useMutation({
    mutationFn: () => api<PlatformUserView>('/api/platform/auth/profile', { ...platform, method: 'PUT',
      body: { ...form, email: form?.email || null, phone: form?.phone || null } }),
    onSuccess: (r) => { qc.setQueryData(['platform', 'profile'], r); setF(null); setSaved(true); },
  });
  if (q.isLoading || !form || !u) return <><PageTitle title="My account" /><ErrorAlert error={q.error} /><Loading /></>;
  const held = roles.data?.filter((r) => rolesOf(u).includes(r.code)) ?? [];
  const set = (k: 'fullName' | 'email' | 'phone') => (e: React.ChangeEvent<HTMLInputElement>) => { setSaved(false); setF({ ...form, [k]: e.target.value }); };
  return (
    <>
      <PageTitle title="My account" subtitle="Your details, the mails you receive from Msingi, and what you did recently." />
      <Grid container spacing={2}>
        <Grid size={{ xs: 12, md: 6 }}>
          <Card sx={{ height: '100%' }}>
            <CardContent>
              <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
                <Typography variant="h6">{u.username}</Typography><RoleChips user={u} />
              </Stack>
              {held.length > 0 && <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>{held.map((r) => r.description).join('; ')}. A platform administrator changes roles.</Typography>}
              <Stack spacing={2}>
                <TextField label="Full name" required value={form.fullName} onChange={set('fullName')} />
                <TextField label="E-mail" value={form.email} onChange={set('email')} helperText={form.email ? undefined : 'Without an e-mail you receive neither the briefing nor the alerts'} />
                <TextField label="Phone" value={form.phone} onChange={set('phone')} />
                <Box>
                  <FormControlLabel control={<Switch checked={form.receivesBriefing} onChange={(e) => { setSaved(false); setF({ ...form, receivesBriefing: e.target.checked }); }} />}
                    label="Weekly executive briefing" />
                  <FormControlLabel control={<Switch checked={form.receivesAlerts} onChange={(e) => { setSaved(false); setF({ ...form, receivesAlerts: e.target.checked }); }} />}
                    label="Operational alerts (07:20 integration report, SMS balance)" />
                </Box>
              </Stack>
              <ErrorAlert error={m.error} />
              {saved && <Alert severity="success" sx={{ mt: 1 }}>Saved.</Alert>}
              <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
                <Button variant="contained" disabled={!f || !form.fullName.trim() || m.isPending} onClick={() => m.mutate()}>Save</Button>
                <Button component={RouterLink} to="/platform/password">Password and sign-in</Button>
              </Stack>
              <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 2 }}>
                {`Last sign-in ${u.lastLoginAt ? formatDateTime(u.lastLoginAt) : 'never'} · authenticator ${u.mfaEnabled ? 'on' : 'not set up'} · account added ${formatDateTime(u.createdAt)}${u.createdByName ? ` by ${u.createdByName}` : ''}`}
              </Typography>
            </CardContent>
          </Card>
        </Grid>
        <Grid size={{ xs: 12, md: 6 }}>
          <Card sx={{ height: '100%' }}>
            <CardContent>
              <Typography variant="h6" sx={{ mb: 1 }}>My recent activity</Typography>
              <ActivityList path="/api/platform/auth/activity" />
            </CardContent>
          </Card>
        </Grid>
      </Grid>
    </>
  );
}
