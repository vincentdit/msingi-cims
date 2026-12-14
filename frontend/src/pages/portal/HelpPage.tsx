import { Container } from '@mui/material';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useSession } from '../../auth/session';
import HelpCentre from '../../components/helpdesk/HelpCentre';
import HelpHero from '../../components/helpdesk/HelpHero';
import { ManualDownloads } from '../../components/ManualDownloads';

/** The portal's help page: an applicant who is signed in sees their own requests; anyone else asks with a name and mobile number. */
export default function HelpPage() {
  const { t } = useTranslation();
  const { user } = useSession();
  const applicant = !!user('applicant');
  const [query, setQuery] = useState('');
  return (
    <Container maxWidth="lg" sx={{ py: { xs: 3, md: 5 } }}>
      <HelpHero query={query} onQuery={setQuery} subtitle={applicant ? t('helpPage.subApplicant') : t('helpPage.subPublic')} />
      <ManualDownloads kinds={['applicant']} realm="applicant" />
      <HelpCentre mode={applicant ? 'applicant' : 'public'} query={query} />
    </Container>
  );
}
