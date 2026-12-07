import {
  Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Stack, Switch, Table, TableCell, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { TableBody } from '../../components/PagedTableBody';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { platform } from './shared';

export interface MenuPlan {
  id: number; code: string; name: string; description?: string; allPages: boolean; pages: string[]; active: boolean; sortOrder: number;
  institutions: number; updatedByName?: string; updatedAt: string;
}
interface PageRef { key: string; group: string; label: string; alwaysOn: boolean }
export interface MenuPlans { plans: MenuPlan[]; pages: PageRef[] }

export const useMenuPlans = () => useQuery({ queryKey: ['platform', 'menu-plans'], queryFn: () => api<MenuPlans>('/api/platform/menu-plans', platform) });

/**
 * Menu plans (b83): the groups of CIMS parts Msingi sells. A plan chosen on an institution's contract turns the parts outside it off for
 * the institution (as not subscribed); changing a plan applies at once to every institution on it.
 */
export default function MenuPlansTab() {
  const q = useMenuPlans();
  const [editing, setEditing] = useState<MenuPlan | 'new' | null>(null);
  if (q.isLoading) return <Loading />;
  const pageLabel = new Map((q.data?.pages ?? []).map((p) => [p.key, p.label]));
  const optional = (q.data?.pages ?? []).filter((p) => !p.alwaysOn).length;
  return (
    <Card><CardContent>
      <Stack direction="row" justifyContent="space-between" alignItems="baseline" sx={{ mb: 1 }}>
        <Typography variant="h6">Menu plans</Typography>
        <Button variant="contained" onClick={() => setEditing('new')}>New plan</Button>
      </Stack>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        Choose a plan on an institution's contract: the parts of CIMS outside it are turned off for the college as not part of its subscription,
        and come back on when the plan changes. Parts you turn off by hand on the institution's Menus card stay off whatever the plan.
      </Typography>
      <ErrorAlert error={q.error} />
      <Box sx={{ overflowX: 'auto' }}>
        <Table size="small" sx={{ minWidth: 640 }}>
          <TableHead><TableRow><TableCell>Plan</TableCell><TableCell>Parts of CIMS</TableCell><TableCell align="right">Institutions</TableCell><TableCell /></TableRow></TableHead>
          <TableBody>
            {(q.data?.plans ?? []).map((p) => (
              <TableRow key={p.id} sx={{ verticalAlign: 'top' }}>
                <TableCell>
                  <Typography sx={{ fontWeight: 600 }}>{p.name} {!p.active && <Chip size="small" label="Not offered" sx={{ ml: 0.5 }} />}</Typography>
                  <Typography variant="caption" color="text.secondary" component="div">{p.code}{p.description ? ` · ${p.description}` : ''}</Typography>
                </TableCell>
                <TableCell sx={{ maxWidth: 420 }}>
                  {p.allPages ? 'Every part, also parts added later'
                    : <>{p.pages.length} of {optional}<Typography variant="caption" color="text.secondary" component="div">
                      Leaves out: {(q.data?.pages ?? []).filter((x) => !x.alwaysOn && !p.pages.includes(x.key)).map((x) => pageLabel.get(x.key)).join(', ') || 'nothing'}
                    </Typography></>}
                </TableCell>
                <TableCell align="right">{p.institutions}</TableCell>
                <TableCell>
                  <Button size="small" onClick={() => setEditing(p)}>Change</Button>
                  {p.updatedByName && <Typography variant="caption" color="text.secondary" component="div">{p.updatedByName} · {formatDateTime(p.updatedAt)}</Typography>}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Box>
      {editing && q.data && <PlanDialog plan={editing === 'new' ? null : editing} pages={q.data.pages} onClose={() => setEditing(null)} />}
    </CardContent></Card>
  );
}

function PlanDialog({ plan, pages, onClose }: { plan: MenuPlan | null; pages: PageRef[]; onClose: () => void }) {
  const qc = useQueryClient();
  const [f, setF] = useState({
    code: plan?.code ?? '', name: plan?.name ?? '', description: plan?.description ?? '', allPages: plan?.allPages ?? false,
    pages: new Set(plan?.pages ?? []), active: plan?.active ?? true, sortOrder: String(plan?.sortOrder ?? 0),
  });
  const save = useMutation({
    mutationFn: () => api<MenuPlan>(plan ? `/api/platform/menu-plans/${plan.id}` : '/api/platform/menu-plans', { ...platform, method: plan ? 'PUT' : 'POST',
      body: { code: f.code, name: f.name, description: f.description, allPages: f.allPages, pages: [...f.pages], active: f.active, sortOrder: Number(f.sortOrder) || 0 } }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['platform', 'menu-plans'] }); qc.invalidateQueries({ queryKey: ['platform', 'institution-pages'] }); onClose(); },
  });
  const groups: [string, PageRef[]][] = [];
  for (const p of pages.filter((x) => !x.alwaysOn)) {
    const g = p.group || 'Home';
    const last = groups[groups.length - 1];
    if (last && last[0] === g) last[1].push(p); else groups.push([g, [p]]);
  }
  const toggle = (k: string, on: boolean) => { const s = new Set(f.pages); if (on) s.add(k); else s.delete(k); setF({ ...f, pages: s }); };
  return (
    <Dialog open onClose={onClose} maxWidth="md" fullWidth>
      <DialogTitle>{plan ? `Plan ${plan.name}` : 'New menu plan'}</DialogTitle>
      <DialogContent dividers>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} sx={{ mb: 2 }}>
          <TextField fullWidth={false} label="Code" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} inputProps={{ maxLength: 30 }} sx={{ minWidth: 140 }} />
          <TextField label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} inputProps={{ maxLength: 80 }} fullWidth />
          <TextField fullWidth={false} label="Order" type="number" value={f.sortOrder} onChange={(e) => setF({ ...f, sortOrder: e.target.value })} sx={{ width: 100 }} />
        </Stack>
        <TextField label="Description (optional)" value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} fullWidth multiline
          inputProps={{ maxLength: 500 }} sx={{ mb: 1 }} />
        <Stack direction="row" spacing={2} sx={{ mb: 1 }} useFlexGap flexWrap="wrap">
          <FormControlLabel control={<Switch checked={f.allPages} onChange={(e) => setF({ ...f, allPages: e.target.checked })} />} label="Every part of CIMS (also parts added later)" />
          <FormControlLabel control={<Switch checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} />} label="Offered for new contracts" />
        </Stack>
        {!f.allPages && (
          <>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
              {f.pages.size} parts chosen. Dashboard, Users &amp; roles, Security, Institution, Msingi subscription and Ask for help are in every plan.
            </Typography>
            <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr', md: '1fr 1fr 1fr' }, gap: 1.5 }}>
              {groups.map(([g, list]) => (
                <Box key={g}>
                  <Typography variant="overline" color="text.secondary">{g}</Typography>
                  {list.map((p) => (
                    <FormControlLabel key={p.key} sx={{ display: 'flex', my: -0.5 }}
                      control={<Checkbox size="small" checked={f.pages.has(p.key)} onChange={(e) => toggle(p.key, e.target.checked)} />}
                      label={<Typography variant="body2">{p.label}</Typography>} />
                  ))}
                </Box>
              ))}
            </Box>
          </>
        )}
        {plan && plan.institutions > 0 && (
          <Typography variant="body2" color="warning.main" sx={{ mt: 2 }}>
            Saving changes the menus of the {plan.institutions} institution{plan.institutions === 1 ? '' : 's'} on this plan at once.
          </Typography>
        )}
        <ErrorAlert error={save.error} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={!f.code || !f.name || (!f.allPages && f.pages.size === 0) || save.isPending} onClick={() => save.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
