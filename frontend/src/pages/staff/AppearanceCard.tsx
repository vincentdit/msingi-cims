import {
  Alert, Box, Button, Card, CardContent, FormControlLabel, Radio, RadioGroup, Stack, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { useInstitution } from '../../components/InstitutionContext';
import { usePublicImage } from '../../components/usePublicImage';

const staff = { realm: 'staff' as const };
const PATH = '/api/admin/institution/appearance';

interface Appearance { primaryColor: string; accentColor: string; signInTitle?: string; signInMessage?: string; signInBackground: 'PLAIN' | 'COLOUR' | 'PHOTO' }

/** Colours that keep white writing readable, for a quick choice. */
const PRESETS = ['#1F4E8C', '#0E4D4A', '#12715B', '#2E7D32', '#6A1B9A', '#8E2430', '#B23A00', '#37474F', '#00695C', '#283593'];
const HEX = /^#[0-9A-Fa-f]{6}$/;

function luminance(hex: string) {
  const c = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
  return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
}
const onWhite = (hex: string) => (HEX.test(hex) ? 1.05 / (luminance(hex) + 0.05) : 0);

/**
 * The institution's colours (menus, buttons, letters, receipts, certificates, the installed app) and its sign-in pages for staff and
 * students: a title, a message, and the background (b84).
 */
export default function AppearanceCard() {
  const qc = useQueryClient();
  const inst = useInstitution();
  const photo = usePublicImage(inst.campusPhoto?.url);
  const q = useQuery({ queryKey: ['staff', 'appearance'], queryFn: () => api<Appearance>(PATH, staff) });
  const [f, setF] = useState<Appearance | null>(null);
  useEffect(() => { if (q.data) setF(q.data); }, [q.data]);
  const save = useMutation({
    mutationFn: () => api<Appearance>(PATH, { ...staff, method: 'PUT', body: f }),
    onSuccess: (a) => { qc.setQueryData(['staff', 'appearance'], a); qc.invalidateQueries({ queryKey: ['institution'] }); },
  });
  if (!f) return <Card><CardContent><Typography variant="h6">Colours and sign-in page</Typography><ErrorAlert error={q.error} /></CardContent></Card>;
  const primaryOk = onWhite(f.primaryColor) >= 4.5;
  const accentOk = onWhite(f.accentColor) >= 3;
  const bg = f.signInBackground === 'PHOTO' && photo
    ? `linear-gradient(rgba(10,20,35,.55), rgba(10,20,35,.55)), url(${photo}) center / cover`
    : f.signInBackground === 'COLOUR' && HEX.test(f.primaryColor) ? f.primaryColor : '#0F1B2D';
  const dirty = JSON.stringify(f) !== JSON.stringify(q.data);
  const colour = (k: 'primaryColor' | 'accentColor', label: string, ok: boolean, help: string) => (
    <Box>
      <Typography variant="subtitle2" gutterBottom>{label}</Typography>
      <Stack direction="row" spacing={1} alignItems="center">
        <Box component="input" type="color" value={HEX.test(f[k]) ? f[k] : '#000000'} onChange={(e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value.toUpperCase() })}
          aria-label={label} sx={{ width: 44, height: 40, p: 0, border: 1, borderColor: 'divider', borderRadius: 1, bgcolor: 'transparent', cursor: 'pointer' }} />
        <TextField size="small" value={f[k]} onChange={(e) => setF({ ...f, [k]: e.target.value.toUpperCase() })} inputProps={{ maxLength: 7, style: { fontFamily: 'monospace' } }}
          error={!ok} helperText={ok ? help : 'Too light: white writing on it would be hard to read'} sx={{ width: 200 }} />
      </Stack>
      {k === 'primaryColor' && (
        <Stack direction="row" spacing={0.75} sx={{ mt: 1 }} useFlexGap flexWrap="wrap">
          {PRESETS.map((c) => (
            <Box key={c} component="button" type="button" title={c} aria-label={`Use ${c}`} onClick={() => setF({ ...f, primaryColor: c })}
              sx={{ width: 26, height: 26, borderRadius: '50%', bgcolor: c, cursor: 'pointer', border: 2,
                borderColor: f.primaryColor === c ? 'text.primary' : 'transparent', outline: '1px solid rgba(0,0,0,.15)' }} />
          ))}
        </Stack>
      )}
    </Box>
  );
  return (
    <Card>
      <CardContent>
        <Typography variant="h6">Colours and sign-in page</Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          The main colour is used across CIMS for the college: menus, buttons, the portals, letters, receipts, certificates and the installed
          student app. The sign-in page is what staff and students see first.
        </Typography>
        <Grid container spacing={3}>
          <Grid size={{ xs: 12, md: 7 }}>
            <Stack spacing={2.5}>
              {colour('primaryColor', 'Main colour', primaryOk, 'White writing stays readable on it')}
              {colour('accentColor', 'Accent colour', accentOk, 'Highlights and links')}
              <TextField label="Sign-in title (optional)" value={f.signInTitle ?? ''} onChange={(e) => setF({ ...f, signInTitle: e.target.value })}
                inputProps={{ maxLength: 60 }} placeholder={inst.shortName ?? inst.name} helperText="Instead of the college's name" />
              <TextField label="Message on the sign-in page (optional)" value={f.signInMessage ?? ''} onChange={(e) => setF({ ...f, signInMessage: e.target.value })}
                inputProps={{ maxLength: 300 }} multiline minRows={2} helperText={`${(f.signInMessage ?? '').length}/300 · e.g. Semester registration closes on 15 March.`} />
              <Box>
                <Typography variant="subtitle2">Background</Typography>
                <RadioGroup row value={f.signInBackground} onChange={(e) => setF({ ...f, signInBackground: e.target.value as Appearance['signInBackground'] })}>
                  <FormControlLabel value="PLAIN" control={<Radio />} label="Dark blue" />
                  <FormControlLabel value="COLOUR" control={<Radio />} label="Main colour" />
                  <FormControlLabel value="PHOTO" control={<Radio />} label="Campus photo" disabled={!inst.campusPhoto} />
                </RadioGroup>
                {!inst.campusPhoto && <Typography variant="caption" color="text.secondary">Add a campus photo above to use it.</Typography>}
              </Box>
            </Stack>
          </Grid>
          <Grid size={{ xs: 12, md: 5 }}>
            <Typography variant="caption" color="text.secondary">Preview</Typography>
            <Box sx={{ background: bg, borderRadius: 2, p: 3, display: 'grid', placeItems: 'center', minHeight: 280 }}>
              <Box sx={{ bgcolor: '#fff', borderRadius: 2, p: 2.5, width: '100%', maxWidth: 260, boxShadow: 3 }}>
                <Typography variant="overline" color="text.secondary" sx={{ lineHeight: 1.5 }}>CIMS back-office</Typography>
                <Typography variant="h6" sx={{ lineHeight: 1.25 }}>{f.signInTitle || inst.shortName || inst.name}</Typography>
                {f.signInMessage && <Typography variant="caption" component="div" sx={{ mt: 1, p: 1, borderRadius: 1, bgcolor: '#E8F1FB' }}>{f.signInMessage}</Typography>}
                <Box sx={{ mt: 1.5, height: 30, borderRadius: 1, border: 1, borderColor: 'divider' }} />
                <Box sx={{ mt: 1, height: 30, borderRadius: 1, border: 1, borderColor: 'divider' }} />
                <Box sx={{ mt: 1.5, height: 34, borderRadius: 1, bgcolor: HEX.test(f.primaryColor) ? f.primaryColor : '#999', color: '#fff', display: 'grid', placeItems: 'center',
                  fontSize: 14, fontWeight: 600 }}>Sign in</Box>
                <Typography variant="caption" sx={{ display: 'block', mt: 1, textAlign: 'center', color: HEX.test(f.accentColor) ? f.accentColor : undefined }}>Forgot password?</Typography>
              </Box>
            </Box>
          </Grid>
        </Grid>
        <ErrorAlert error={save.error} />
        {save.isSuccess && !dirty && <Alert severity="success" sx={{ mt: 2 }}>Saved. Everyone sees the new look the next time a page loads.</Alert>}
        <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
          <Button variant="contained" disabled={!dirty || !primaryOk || !accentOk || save.isPending} onClick={() => save.mutate()}>Save</Button>
          <Button disabled={!dirty} onClick={() => q.data && setF(q.data)}>Undo changes</Button>
        </Stack>
      </CardContent>
    </Card>
  );
}
