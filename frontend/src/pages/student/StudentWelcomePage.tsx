import { Alert, Button, Stack, Typography } from '@mui/material';
import ArrowForwardIcon from '@mui/icons-material/ArrowForward';
import CampaignOutlinedIcon from '@mui/icons-material/CampaignOutlined';
import ReceiptLongOutlinedIcon from '@mui/icons-material/ReceiptLongOutlined';
import SchoolOutlinedIcon from '@mui/icons-material/SchoolOutlined';
import { InstitutionBrandPanel, InstitutionSignInPage, LanguageToggle, SignInCard, signInButtonSx, signInFieldsSx, type Perk } from '../../components/SignInShell';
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
  const perks: Perk[] = [
    { icon: <ReceiptLongOutlinedIcon fontSize="small" />, text: t('student.perkFees') },
    { icon: <SchoolOutlinedIcon fontSize="small" />, text: t('student.perkStudy') },
    { icon: <CampaignOutlinedIcon fontSize="small" />, text: t('student.perkNotices') },
  ];
  return (
    <InstitutionSignInPage>
      <SignInCard panel={<InstitutionBrandPanel portal={t('student.portal')} perks={perks} />} title={t('welcome.title')} subtitle={inst.name} corner={<LanguageToggle />}>
        {q.isLoading && <Loading />}
        <ErrorAlert error={q.error} />
        {v && set.data && (
          <Stack spacing={2}>
            <Alert severity="success">{t('welcome.done', { regNo: v.registrationNo })}</Alert>
            <Button variant="contained" size="large" component={RouterLink} to="/student/login" endIcon={<ArrowForwardIcon />} sx={signInButtonSx}>{t('auth.signIn')}</Button>
          </Stack>
        )}
        {v && !set.data && !v.valid && (
          <Stack spacing={2}>
            <Alert severity="info">{v.problem}</Alert>
            <Button variant="outlined" size="large" component={RouterLink} to="/student/login" sx={{ borderRadius: 2.5, fontWeight: 700 }}>{t('auth.signIn')}</Button>
          </Stack>
        )}
        {v && !set.data && v.valid && (
          <form onSubmit={(e) => { e.preventDefault(); set.mutate(); }}>
            <Stack spacing={2.25} sx={signInFieldsSx}>
              <Typography fontWeight={600}>{t('welcome.hello', { name: v.firstName })}</Typography>
              <Typography variant="body2" color="text.secondary">{t('welcome.intro', { regNo: v.registrationNo })}</Typography>
              <NewPasswordFields password={password} confirm={confirm} onPassword={setPassword} onConfirm={setConfirm} label={t('auth.newPassword')} />
              <ErrorAlert error={set.error} />
              <Button type="submit" variant="contained" size="large" disabled={!passwordOk(password) || password !== confirm || set.isPending} sx={signInButtonSx}>
                {t('welcome.save')}
              </Button>
            </Stack>
          </form>
        )}
      </SignInCard>
    </InstitutionSignInPage>
  );
}
