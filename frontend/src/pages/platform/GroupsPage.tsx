import {
  Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Stack, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert, Loading, PageTitle } from '../../components/common';
import { platform, type InstitutionRow } from './shared';

interface Group { id: number; name: string; members: { tenantId: number; code: string; name: string }[]; createdByName?: string | null }

/**
 * b156: groups of colleges with one owner. A staff member with the Group executive role in any college of a group sees every
 * college of it side by side (Group of colleges in the back-office).
 */
export default function GroupsPage() {
  const qc = useQueryClient();
  const groups = useQuery({ queryKey: ['platform', 'groups'], queryFn: () => api<Group[]>('/api/platform/groups', platform) });
  const institutions = useQuery({ queryKey: ['platform', 'institutions'], queryFn: () => api<InstitutionRow[]>('/api/platform/institutions', platform) });
  const [editing, setEditing] = useState<{ id?: number; name: string; members: number[] } | null>(null);
  const [error, setError] = useState<unknown>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['platform', 'groups'] });
  const save = useMutation({
    mutationFn: () => api<Group>(editing!.id ? `/api/platform/groups/${editing!.id}` : '/api/platform/groups',
      { ...platform, method: editing!.id ? 'PUT' : 'POST', body: { name: editing!.name, tenantIds: editing!.members } }),
    onSuccess: () => { setEditing(null); refresh(); },
  });
  const remove = (g: Group) => api(`/api/platform/groups/${g.id}`, { ...platform, method: 'DELETE' }).then(refresh).catch(setError);
  const inGroup = new Map<number, string>();
  groups.data?.forEach((g) => g.members.forEach((m) => inGroup.set(m.tenantId, g.name)));
  return (
    <Box>
      <PageTitle title="College groups" subtitle="Colleges with one owner. Give the owner or director the Group executive role in one of the colleges; they then see all the group's colleges side by side."
        action={<Button variant="contained" onClick={() => { save.reset(); setEditing({ name: '', members: [] }); }}>New group</Button>} />
      <ErrorAlert error={groups.error ?? error} />
      {groups.isLoading && <Loading />}
      {groups.data?.length === 0 && <Typography variant="body2" color="text.secondary">No groups yet.</Typography>}
      <Stack spacing={1.5}>
        {groups.data?.map((g) => (
          <Card key={g.id} variant="outlined">
            <CardContent>
              <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
                <Typography fontWeight={700} sx={{ flexGrow: 1 }}>{g.name}</Typography>
                <Button size="small" onClick={() => { save.reset(); setEditing({ id: g.id, name: g.name, members: g.members.map((m) => m.tenantId) }); }}>Change</Button>
                <Button size="small" color="error" onClick={() => remove(g)}>Remove group</Button>
              </Stack>
              <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
                {g.members.map((m) => <Chip key={m.tenantId} label={`${m.name} (${m.code})`} />)}
              </Stack>
            </CardContent>
          </Card>
        ))}
      </Stack>
      <Dialog open={!!editing} onClose={() => setEditing(null)} maxWidth="sm" fullWidth>
        <DialogTitle>{editing?.id ? 'Change the group' : 'New group of colleges'}</DialogTitle>
        <DialogContent>
          <ErrorAlert error={save.error} />
          {editing && (
            <Stack spacing={2} sx={{ mt: 1 }}>
              <TextField size="small" label="Name of the group (e.g. the owner)" value={editing.name} onChange={(e) => setEditing({ ...editing, name: e.target.value })} inputProps={{ maxLength: 150 }} />
              <Typography variant="body2" color="text.secondary">Its colleges (at least two; a college is in one group at most):</Typography>
              <Box sx={{ maxHeight: 320, overflowY: 'auto' }}>
                {institutions.data?.map((i) => {
                  const other = inGroup.get(i.id);
                  const taken = !!other && !(editing.id && groups.data?.find((g) => g.id === editing.id)?.members.some((m) => m.tenantId === i.id));
                  return (
                    <FormControlLabel key={i.id} sx={{ display: 'flex' }} disabled={taken}
                      control={<Checkbox checked={editing.members.includes(i.id)}
                        onChange={(e) => setEditing({ ...editing, members: e.target.checked ? [...editing.members, i.id] : editing.members.filter((x) => x !== i.id) })} />}
                      label={`${i.name} (${i.code})${taken ? ` — in ${other}` : ''}`} />
                  );
                })}
              </Box>
            </Stack>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setEditing(null)}>Cancel</Button>
          <Button variant="contained" disabled={save.isPending || !editing?.name.trim() || (editing?.members.length ?? 0) < 2} onClick={() => save.mutate()}>Save</Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}
