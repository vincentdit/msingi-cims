import MenuBookIcon from '@mui/icons-material/MenuBookOutlined';
import DownloadIcon from '@mui/icons-material/Download';
import { Alert, Box, Button, Card, CardContent, Checkbox, FormControlLabel, Stack, Typography } from '@mui/material';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { download, type Realm } from '../api/client';
import { ErrorAlert } from './common';
import { useSession } from '../auth/session';
import { ROLE_LABEL } from '../auth/access';

type Kind = 'applicant' | 'student' | 'brochure-sw' | 'brochure-en';

const PATHS: Record<Kind, string> = {
  applicant: '/api/public/manuals/applicant.pdf', student: '/api/public/manuals/student.pdf',
  'brochure-sw': '/api/public/brochure.pdf?lang=sw', 'brochure-en': '/api/public/brochure.pdf?lang=en',
};

/**
 * b350: the user manuals (and the admission brochure) to download: the applicant's and the student's on the portals' Help, and the
 * staff member's (the chapters of their roles) in the back office; the administrator can also print the manual of any roles.
 */
export function ManualDownloads({ kinds, realm }: { kinds: Kind[]; realm: Realm }) {
  const { t } = useTranslation();
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState<Kind | null>(null);
  const get = (k: Kind) => {
    setError(null);
    setBusy(k);
    download(PATHS[k], realm, `${k}.pdf`).catch(setError).finally(() => setBusy(null));
  };
  return (
    <Card sx={{ mb: 3, borderRadius: 3 }}>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }}>
          <Box sx={{ width: 48, height: 48, borderRadius: 2, bgcolor: 'primary.main', color: '#fff', display: 'grid', placeItems: 'center', flexShrink: 0 }}>
            <MenuBookIcon />
          </Box>
          <Box sx={{ flex: 1 }}>
            <Typography variant="subtitle1" fontWeight={700}>{t(kinds.length === 1 ? 'manual.titleOne' : 'manual.title')}</Typography>
            <Typography variant="body2" color="text.secondary">{t('manual.intro')}</Typography>
          </Box>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
            {kinds.map((k) => (
              <Button key={k} variant={k === kinds[0] ? 'contained' : 'outlined'} startIcon={<DownloadIcon />} disabled={busy !== null} onClick={() => get(k)}
                sx={{ whiteSpace: 'nowrap' }}>{busy === k ? t('manual.preparing') : t(`manual.${k}`)}</Button>
            ))}
          </Stack>
        </Stack>
        <ErrorAlert error={error} />
      </CardContent>
    </Card>
  );
}

/** b350: the staff member's own manual; the Institution Administrator can choose roles (or all) to print for someone. */
export function StaffManualCard() {
  const { user } = useSession();
  const roles = user('staff')?.roles ?? [];
  const admin = roles.includes('INSTITUTION_ADMIN');
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const [picking, setPicking] = useState(false);
  const [picked, setPicked] = useState<string[]>([]);
  const get = (q = '') => {
    setError(null);
    setBusy(true);
    download(`/api/staff/manual.pdf${q}`, 'staff', 'cims-user-manual.pdf').catch(setError).finally(() => setBusy(false));
  };
  const staffRoles = Object.keys(ROLE_LABEL).filter((r) => !['PLATFORM_ADMIN', 'APPLICANT', 'STUDENT'].includes(r));
  return (
    <Card sx={{ mb: 3 }}>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ sm: 'center' }}>
          <Box sx={{ width: 48, height: 48, borderRadius: 2, bgcolor: 'primary.main', color: '#fff', display: 'grid', placeItems: 'center', flexShrink: 0 }}>
            <MenuBookIcon />
          </Box>
          <Box sx={{ flex: 1 }}>
            <Typography variant="subtitle1" fontWeight={700}>Your user manual</Typography>
            <Typography variant="body2" color="text.secondary">
              How to use CIMS in your roles ({roles.map((r) => ROLE_LABEL[r] ?? r).join(', ')}): getting started, what all staff share, and the chapter of each of your roles, with screenshots. PDF to read or print.
            </Typography>
          </Box>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
            <Button variant="contained" startIcon={<DownloadIcon />} disabled={busy} onClick={() => get()} sx={{ whiteSpace: 'nowrap' }}>
              {busy ? 'Preparing…' : 'Download my manual'}</Button>
            {admin && <Button variant="outlined" disabled={busy} onClick={() => setPicking(!picking)} sx={{ whiteSpace: 'nowrap' }}>For other roles…</Button>}
          </Stack>
        </Stack>
        {admin && picking && (
          <Box sx={{ mt: 2, p: 2, borderRadius: 2, bgcolor: 'action.hover' }}>
            <Typography variant="body2" sx={{ mb: 1 }}>Print the manual of the roles a member of staff holds, or the whole back-office manual.</Typography>
            <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr', md: '1fr 1fr 1fr' } }}>
              {staffRoles.map((r) => (
                <FormControlLabel key={r} label={<Typography variant="body2">{ROLE_LABEL[r]}</Typography>}
                  control={<Checkbox size="small" checked={picked.includes(r)} onChange={(e) => setPicked(e.target.checked ? [...picked, r] : picked.filter((x) => x !== r))} />} />
              ))}
            </Box>
            <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
              <Button variant="contained" size="small" disabled={busy || !picked.length} onClick={() => get(`?roles=${picked.join(',')}`)}>Download for these roles</Button>
              <Button size="small" disabled={busy} onClick={() => get('?all=true')}>The whole back-office manual</Button>
            </Stack>
          </Box>
        )}
        {busy && <Alert severity="info" sx={{ mt: 2 }}>Preparing the PDF: a few seconds.</Alert>}
        <ErrorAlert error={error} />
      </CardContent>
    </Card>
  );
}
