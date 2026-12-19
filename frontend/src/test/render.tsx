/**
 * Review R-11 (b410): renders a screen the way the app does - React Query, the router, the theme, the real English wording
 * and, where a screen needs it, the institution - so component tests read what a user reads. Calls to the server are mocked
 * in each test with vi.mock('../api/client').
 */
import { createTheme, ThemeProvider } from '@mui/material';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach } from 'vitest';
import type { Institution } from '../api/types';
import { InstitutionTestProvider } from '../components/InstitutionContext';
import '../i18n';

// vitest runs without globals, so Testing Library cannot clear the screen between tests by itself
afterEach(() => cleanup());

export const INSTITUTION: Institution = { code: 'TEST', name: 'Test College', branding: {}, payment: { mode: 'GEPG', channels: [] } };

export function renderScreen(ui: ReactElement, opts: { institution?: Institution; route?: string } = {}) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  const out = render(
    <QueryClientProvider client={qc}>
      <ThemeProvider theme={createTheme()}>
        <InstitutionTestProvider value={opts.institution ?? INSTITUTION}>
          <MemoryRouter initialEntries={[opts.route ?? '/']}>{ui}</MemoryRouter>
        </InstitutionTestProvider>
      </ThemeProvider>
    </QueryClientProvider>,
  );
  return { ...out, qc };
}
