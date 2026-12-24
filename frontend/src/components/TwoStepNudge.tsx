import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Alert, Button } from '@mui/material';
import { Link as RouterLink } from 'react-router-dom';
import { api } from '../api/client';

// b473 (security assessment M-1): key staff without an authenticator app are asked, at every sign-in, to set one up, until the
// college makes it compulsory. The roles are those the PRIVILEGED policy covers (MfaPolicy.PRIVILEGED on the server).
const KEY_ROLES = ['INSTITUTION_ADMIN', 'PRINCIPAL', 'GROUP_EXECUTIVE', 'MANAGEMENT_VIEWER', 'DEPUTY_PRINCIPAL_ACADEMIC', 'ADMISSIONS_OFFICER',
  'REGISTRAR', 'EXAMINATIONS_OFFICER', 'BURSAR', 'ACCOUNTANT', 'AUDITOR'];
const LATER = 'cims.twoStepLater';

export default function TwoStepNudge({ roles }: { roles: string[] }) {
  const key = roles.some((r) => KEY_ROLES.includes(r));
  const [later, setLater] = useState(() => sessionStorage.getItem(LATER) === '1');
  const status = useQuery({ queryKey: ['mfa'], enabled: key && !later, staleTime: 300_000,
    queryFn: () => api<{ enabled: boolean }>('/api/auth/mfa', { realm: 'staff' }) });
  if (!key || later || !status.data || status.data.enabled) return null;
  return (
    <Alert severity="warning" sx={{ mb: 2 }}
      action={<>
        <Button color="inherit" size="small" component={RouterLink} to="/staff/password">Set it up</Button>
        <Button color="inherit" size="small" onClick={() => { sessionStorage.setItem(LATER, '1'); setLater(true); }}>Later</Button>
      </>}>
      Protect your account with two-step sign-in: with an authenticator app on your phone, a stolen password alone cannot open CIMS. It takes about two minutes.
    </Alert>
  );
}
