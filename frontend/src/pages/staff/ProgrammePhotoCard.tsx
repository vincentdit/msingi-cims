import UploadIcon from '@mui/icons-material/AddPhotoAlternateOutlined';
import { Box, Button, Stack, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useRef } from 'react';
import { api, uploadForm } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { ProgrammeArt, artKind } from '../../components/ProgrammeArt';
import { usePublicImage } from '../../components/usePublicImage';

const staff = { realm: 'staff' as const };

/**
 * b310: the picture on a programme's public page and shared link: the college's own photo (its farm, lab, workshop) once uploaded,
 * otherwise the built-in illustration chosen from the programme's name.
 */
export default function ProgrammePhotoCard({ programmeId, name, department }: { programmeId: number; name: string; department?: string }) {
  const qc = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const key = ['staff', 'programme-photo', programmeId];
  const photo = useQuery({ queryKey: key, queryFn: async () => (await api<{ url: string } | undefined>(`/api/academic/programmes/${programmeId}/photo`, staff)) ?? null });
  const src = usePublicImage(photo.data?.url);
  const changed = () => { qc.invalidateQueries({ queryKey: key }); qc.invalidateQueries({ queryKey: ['public-programme'] }); };
  const send = useMutation({
    mutationFn: (f: File) => { const form = new FormData(); form.append('file', f); return uploadForm<{ url: string }>(`/api/academic/programmes/${programmeId}/photo`, 'staff', form); },
    onSuccess: changed,
  });
  const remove = useMutation({ mutationFn: () => api<void>(`/api/academic/programmes/${programmeId}/photo`, { ...staff, method: 'DELETE' }), onSuccess: changed });
  return (
    <Box sx={{ border: '1px solid', borderColor: 'divider', borderRadius: 2, p: 1.5 }}>
      <Typography variant="subtitle2">Picture on the programme's page</Typography>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }} sx={{ mt: 1 }}>
        <Box sx={{ width: { xs: '100%', sm: 176 }, aspectRatio: '8 / 5', borderRadius: 1.5, overflow: 'hidden', flexShrink: 0, bgcolor: 'action.hover' }}>
          {src ? <Box component="img" src={src} alt={name} sx={{ width: '100%', height: '100%', objectFit: 'cover', display: 'block' }} />
            : <ProgrammeArt kind={artKind(name, department)} />}
        </Box>
        <Box sx={{ minWidth: 0 }}>
          <Typography variant="body2" color="text.secondary">
            {src ? 'The college\'s own photo is shown on the programme\'s page and shared link.'
              : 'Now showing the built-in picture. Upload a photo of the college\'s own farm, lab or workshop (JPEG, PNG or WebP, at least 800 pixels wide, up to 5 MB): landscape works best.'}
          </Typography>
          <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
            <Button size="small" variant="outlined" startIcon={<UploadIcon />} disabled={send.isPending} onClick={() => input.current?.click()}>
              {src ? 'Replace photo' : 'Upload photo'}
            </Button>
            {src && <Button size="small" color="error" disabled={remove.isPending} onClick={() => remove.mutate()}>Use the built-in picture</Button>}
          </Stack>
          <input ref={input} type="file" hidden accept="image/jpeg,image/png,image/webp"
            onChange={(e) => { const f = e.target.files?.[0]; if (f) send.mutate(f); e.target.value = ''; }} />
        </Box>
      </Stack>
      <ErrorAlert error={send.error ?? remove.error} />
    </Box>
  );
}
