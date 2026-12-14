import { Box, type SxProps, type Theme } from '@mui/material';
import type { ReactNode } from 'react';

/**
 * b364: a row of search and filter fields that wraps onto a second (or third) row when they do not fit, each field as wide as what it
 * shows (a chosen value is never cut to "Approved, not yet r..."), the fields of a row stretched to fill it. The search field takes the
 * most room: give it the class "filter-search" (a row of its own: "filter-search-row", for a long hint). Children are fields as they are (TextField, YearSelect...): their
 * fullWidth is overridden here.
 */
export default function FilterBar({ children, sx }: { children: ReactNode; sx?: SxProps<Theme> }) {
  return (
    <Box sx={{
      display: 'flex', flexWrap: 'wrap', gap: 1.25, alignItems: 'flex-start',
      // (MUI's own field styles set min-width: 0 and a full width: these win over them)
      '& > *': { flex: '1 1 auto', width: 'auto !important', minWidth: '150px !important', maxWidth: '100%' },
      '& > .MuiButton-root, & > .MuiChip-root, & > .MuiFormControlLabel-root': { flex: '0 0 auto', minWidth: 'auto !important', alignSelf: 'center' },
      // a select is as wide as the value it shows, never cut short
      '& .MuiSelect-select': { textOverflow: 'clip', whiteSpace: 'nowrap' },
      '& > .filter-search': { flex: '3 1 320px', minWidth: { xs: '100% !important', sm: '300px !important' } },
      '& > .filter-search-row': { flex: '1 1 100%' },
      '& > .filter-wide': { flex: '2 1 260px' },
      ...sx,
    }}>
      {children}
    </Box>
  );
}
