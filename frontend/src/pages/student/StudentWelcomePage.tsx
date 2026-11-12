import { Alert, Box, Button, Card, CardContent, Container, Stack, Typography } from '@mui/material';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link as RouterLink, useParams } from 'react-router-dom';
import { api } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { NewPasswordFields, passwordOk } from '../../components/PasswordFields';
import { useInstitution } from '../../components/InstitutionContext';

interface LinkView { institution: string; firstName: string; registrationNo: string; valid: boolean; problem?: string }

/** The page a student's personal SMS link opens: they set their own portal password, once, then sign in with their registration number. */
export default function StudentWelcomePage() {
  const { t } = useTranslation();
  const inst = useInstitution();
  const { token } = useParams();
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const q = useQuery({ queryKey: ['portal-link', token], retry: false, queryFn: () => api<LinkView>(`/api/public/portal-link/${token}`) });
  const set = useMutation({ mutationFn: () => api<LinkView>(`/api/public/portal-link/${token}`, { method: 'POST', body: { password } }) });
  const v = set.data ?? q.data;
  return (
    <Box sx={{ minHeight: '100vh', bgcolor: 'background.default', display: 'flex', alignItems: { sm: 'center' } }}>
      <Container maxWidth="xs" sx={{ py: 4 }}>
        <Stack spacing={1} alignItems="center" sx={{ mb: 3, textAlign: 'center' }}>
          <Box sx={{ width: 56, height: 56, borderRadius: '50%', bgcolor: 'primary.main', color: '#fff', display: 'grid', placeItems: 'center',
            fontFamily: 'Sora', fontWeight: 700, fontSize: 14 }}>{(inst.shortName ?? inst.name).slice(0, 4)}</Box>
          <Typography variant="h5" component="h1">{t('welcome.title')}</Typography>
          <Typography variant="body2" color="text.secondary">{inst.name}</Typography>
        </Stack>
        <Card sx={{ borderRadius: 3 }}>
          <CardContent sx={{ p: 3 }}>
            {q.isLoading && <Loading />}
            <ErrorAlert error={q.error} />
            {v && set.data && (
              <Stack spacing={2}>
                <Alert severity="success">{t('welcome.done', { regNo: v.registrationNo })}</Alert>
                <Button variant="contained" size="large" component={RouterLink} to="/student/login">{t('auth.signIn')}</Button>
              </Stack>
            )}
            {v && !set.data && !v.valid && (
              <Stack spacing={2}>
                <Alert severity="info">{v.problem}</Alert>
                <Button variant="outlined" component={RouterLink} to="/student/login">{t('auth.signIn')}</Button>
              </Stack>
            )}
            {v && !set.data && v.valid && (
              <form onSubmit={(e) => { e.preventDefault(); set.mutate(); }}>
                <Stack spacing={2}>
                  <Typography>{t('welcome.hello', { name: v.firstName })}</Typography>
                  <Typography variant="body2" color="text.secondary">{t('welcome.intro', { regNo: v.registrationNo })}</Typography>
                  <NewPasswordFields password={password} confirm={confirm} onPassword={setPassword} onConfirm={setConfirm} label={t('auth.newPassword')} />
                  <ErrorAlert error={set.error} />
                  <Button type="submit" variant="contained" size="large" disabled={!passwordOk(password) || password !== confirm || set.isPending}>
                    {t('welcome.save')}
                  </Button>
                </Stack>
              </form>
            )}
          </CardContent>
        </Card>
      </Container>
    </Box>
  );
}
