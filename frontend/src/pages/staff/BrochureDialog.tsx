import DownloadIcon from '@mui/icons-material/Download';
import { Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField, Typography } from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download } from '../../api/client';
import type { AdmissionWindow } from '../../api/types';
import { ErrorAlert, Loading } from '../../components/common';

type Settings = { aboutSw?: string; aboutEn?: string; address?: string; hostelSw?: string; hostelEn?: string; noteSw?: string; noteEn?: string };
const staff = { realm: 'staff' as const };

/**
 * b350: the window's admission brochure. CIMS writes it from the window (intake, dates, application fee), its programmes (levels,
 * entry requirements, HESLB), the approved first-year fees, the payment accounts, the joining instructions (reporting date, documents,
 * things to bring) and the hostel fees; only what CIMS does not hold is typed here, once for all windows.
 */
export default function BrochureDialog({ win, canEdit, onClose }: { win: AdmissionWindow; canEdit: boolean; onClose: () => void }) {
  const q = useQuery({ queryKey: ['staff', 'brochure'], queryFn: () => api<Settings>('/api/admission/brochure', staff) });
  const [f, setF] = useState<Settings>({});
  useEffect(() => { if (q.data) setF(q.data); }, [q.data]);
  const save = useMutation({ mutationFn: () => api<Settings>('/api/admission/brochure', { ...staff, method: 'PUT', body: f }), onSuccess: setF });
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const get = (lang: 'sw' | 'en') => {
    setError(null);
    setBusy(lang);
    const run = () => download(`/api/admission/windows/${win.id}/brochure.pdf?lang=${lang}`, 'staff', `brochure-${lang}.pdf`);
    (canEdit && dirty ? save.mutateAsync().then(run) : run()).catch(setError).finally(() => setBusy(null));
  };
  const dirty = JSON.stringify(f) !== JSON.stringify(q.data ?? {});
  const field = (k: keyof Settings, label: string, rows = 3, help?: string) => (
    <TextField fullWidth multiline minRows={rows} size="small" label={label} value={f[k] ?? ''} disabled={!canEdit} helperText={help}
      onChange={(e) => setF({ ...f, [k]: e.target.value })} />
  );
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <DialogTitle>Admission brochure · {win.name}</DialogTitle>
      <DialogContent>
        <Alert severity="info" icon={false} sx={{ mb: 2 }}>
          CIMS writes the brochure from what it already holds: the intake and dates, the programmes and their levels, the entry requirements it
          checks, HESLB loans, the approved first-year fees (programmes paying the same share a column), the payment accounts, the joining
          instructions (reporting date, documents and things to bring), the hostel fees, the contacts and a QR code to apply. Change those where
          they are kept; type here only what CIMS does not hold. The public downloads the brochure of the window open now from the portal&apos;s home page.
        </Alert>
        {q.isLoading ? <Loading /> : (
          <Grid container spacing={2}>
            <Grid size={{ xs: 12, md: 6 }}>{field('aboutSw', 'About the college (Kiswahili)', 4)}</Grid>
            <Grid size={{ xs: 12, md: 6 }}>{field('aboutEn', 'About the college (English)', 4)}</Grid>
            <Grid size={12}>{field('address', 'Address', 2, 'e.g. Cavendish Road, Mwengemshindo · P.O. Box 1036, Songea · Ruvuma, Tanzania (one line each)')}</Grid>
            <Grid size={{ xs: 12, md: 6 }}>{field('hostelSw', 'Hostel notes (Kiswahili)', 2, 'Beside the hostel fees CIMS lists')}</Grid>
            <Grid size={{ xs: 12, md: 6 }}>{field('hostelEn', 'Hostel notes (English)', 2)}</Grid>
            <Grid size={{ xs: 12, md: 6 }}>{field('noteSw', 'Closing note (Kiswahili)', 2)}</Grid>
            <Grid size={{ xs: 12, md: 6 }}>{field('noteEn', 'Closing note (English)', 2)}</Grid>
          </Grid>
        )}
        <ErrorAlert error={q.error ?? save.error ?? error} />
        {save.isSuccess && !dirty && <Typography variant="caption" color="success.main">Saved.</Typography>}
      </DialogContent>
      <DialogActions sx={{ flexWrap: 'wrap', gap: 1 }}>
        <Button onClick={onClose}>Close</Button>
        <Box sx={{ flex: 1 }} />
        {canEdit && <Button disabled={!dirty || save.isPending} onClick={() => save.mutate()}>Save</Button>}
        <Stack direction="row" spacing={1}>
          <Button variant="contained" startIcon={<DownloadIcon />} disabled={busy !== null} onClick={() => get('sw')}>{busy === 'sw' ? 'Preparing…' : 'Kiswahili PDF'}</Button>
          <Button variant="outlined" startIcon={<DownloadIcon />} disabled={busy !== null} onClick={() => get('en')}>{busy === 'en' ? 'Preparing…' : 'English PDF'}</Button>
        </Stack>
      </DialogActions>
    </Dialog>
  );
}
