import { Box } from '@mui/material';
import { PageTitle } from '../../components/common';
import { MANAGEMENT_CATEGORIES, SuggestionsBox } from '../../components/SuggestionsBox';

/** b155: any staff member suggests an improvement to the college's management and follows the answer. */
export default function SuggestionsPage() {
  return (
    <Box sx={{ maxWidth: 860 }}>
      <PageTitle title="Suggestions" subtitle="Suggest how the college could do better. Management reads every suggestion and answers here." />
      <SuggestionsBox realm="staff" sendPath="/api/suggestions" listPath="/api/suggestions/mine" categories={MANAGEMENT_CATEGORIES} allowAnonymous
        to="the college's management"
        intro="Your suggestion goes to the Principal and management. Tick the box if you prefer your name not to be shown to them." />
    </Box>
  );
}
