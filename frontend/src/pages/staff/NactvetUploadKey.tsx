import KeyIcon from '@mui/icons-material/VpnKeyOutlined';
import { Alert, Box, Button, Card, CardContent, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert } from '../../components/common';

/** b145: the institution's own NACTVET upload key: NACTVET accepts uploads only with it. Kept encrypted; only its last four shown. */
export interface UploadKeyStatus { set: boolean; last4?: string; setByName?: string; setAt?: string }
const staff = { realm: 'staff' as const };
export const UPLOAD_KEY = ['admission', 'nactvet-upload-key'];

export function useUploadKey() {
  return useQuery({ queryKey: UPLOAD_KEY, queryFn: () => api<UploadKeyStatus>('/api/admission/nactvet-upload-key', staff) });
}

export function NactvetUploadKeyCard({ canEdit }: { canEdit: boolean }) {
  const q = useUploadKey();
  const qc = useQueryClient();
  const [editing, setEditing] = useState(false);
  const [key, setKey] = useState('');
  const done = (s: UploadKeyStatus) => { qc.setQueryData(UPLOAD_KEY, s); setEditing(false); setKey(''); };
  const save = useMutation({ mutationFn: () => api<UploadKeyStatus>('/api/admission/nactvet-upload-key', { ...staff, method: 'PUT', body: { key } }), onSuccess: done });
  const remove = useMutation({ mutationFn: () => api<UploadKeyStatus>('/api/admission/nactvet-upload-key', { ...staff, method: 'DELETE' }), onSuccess: done });
  const s = q.data;
  return (
    <Card variant="outlined">
      <CardContent>
        <Stack direction="row" spacing={1.5} alignItems="flex-start">
          <KeyIcon color={s?.set ? 'success' : 'warning'} sx={{ mt: 0.25 }} />
          <Box sx={{ flex: 1 }}>
            <Typography fontWeight={600}>NACTVET upload key</Typography>
            {s?.set ? (
              <Typography variant="body2" color="text.secondary">
                {`Set, ending in ${s.last4}${s.setByName ? `, by ${s.setByName}` : ''}${s.setAt ? ` on ${formatDateTime(s.setAt)}` : ''}. Uploads to NACTVET use it. It is kept encrypted and never shown again.`}
              </Typography>
            ) : (
              <Typography variant="body2" color="text.secondary">
                NACTVET accepts applicants only with the college&apos;s own upload key, which NACTVET issues to the college. Without it NACTVET refuses the upload (&quot;Not authorized or Invalid key&quot;).
              </Typography>
            )}
            {editing && (
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ mt: 1.5 }}>
                <TextField size="small" type="password" label="Upload key from NACTVET" value={key} onChange={(e) => setKey(e.target.value)} sx={{ flex: 1 }}
                  autoComplete="off" inputProps={{ maxLength: 200 }} />
                <Button variant="contained" disabled={save.isPending || key.trim().length < 8} onClick={() => save.mutate()}>Save</Button>
                <Button onClick={() => { setEditing(false); setKey(''); }}>Cancel</Button>
              </Stack>
            )}
            <ErrorAlert error={save.error ?? remove.error ?? q.error} />
          </Box>
          {canEdit && !editing && (
            <Stack direction="row" spacing={1}>
              <Button size="small" onClick={() => setEditing(true)}>{s?.set ? 'Replace' : 'Enter the key'}</Button>
              {s?.set && <Button size="small" color="error" disabled={remove.isPending} onClick={() => remove.mutate()}>Remove</Button>}
            </Stack>
          )}
        </Stack>
        {!canEdit && !s?.set && <Alert severity="info" sx={{ mt: 1.5 }}>The institution&apos;s administrator enters the key.</Alert>}
      </CardContent>
    </Card>
  );
}
