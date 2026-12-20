import { NO_ACCESS, useCanOpen } from './StaffLink';
import { Alert, Box, Button, CircularProgress, Stack, TableRow, Typography } from '@mui/material';
import { useState, type CSSProperties, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { ApiError } from '../api/client';
import { useTopNotice } from './TopNotices';

export function Loading({ label }: { label?: string }) {
  const { t } = useTranslation();
  return (
    <Stack alignItems="center" spacing={2} sx={{ py: 8 }}>
      {/* b431: a progressbar needs a name (WCAG 4.1.2, axe aria-progressbar-name) */}
      <CircularProgress aria-label={label ?? t('common.loading')} />
      <Typography color="text.secondary">{label ?? t('common.loading')}</Typography>
    </Stack>
  );
}

export function ErrorAlert({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  const { t } = useTranslation();
  const problem = error instanceof ApiError ? error.problem : undefined;
  const text = !error ? null : (problem?.detail ?? (error instanceof Error ? error.message : t('common.error')));
  const details = problem?.errors ? Object.values(problem.errors) : [];
  // b230: shown at the top of the screen too, so it is seen wherever the form is scrolled to
  useTopNotice('error', text ? <>{text}{details.length > 0 && <Box component="ul">{details.map((m, i) => <li key={i}>{m}</li>)}</Box>}</> : null,
    text ? `error:${text}:${details.join('|')}` : null);
  if (!error) return null;
  return (
    <Alert
      severity="error"
      sx={{ my: 2 }}
      action={onRetry ? <Button color="inherit" size="small" onClick={onRetry}>{t('common.retry')}</Button> : undefined}
    >
      {problem?.detail ?? (error instanceof Error ? error.message : t('common.error'))}
      {problem?.errors && (
        <Box component="ul" sx={{ m: 0, pl: 2 }}>
          {Object.entries(problem.errors).map(([f, m]) => <li key={f}>{m}</li>)}
        </Box>
      )}
    </Alert>
  );
}

export function PageTitle({ title, subtitle, action }: { title: string; subtitle?: ReactNode; action?: ReactNode }) {
  return (
    <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" alignItems={{ sm: 'flex-end' }} spacing={2} sx={{ mb: 2 }}>
      <Box>
        <Typography variant="h5" component="h1">{title}</Typography>
        {subtitle && <Typography variant="body2" color="text.secondary" sx={{ mt: 0.25 }}>{subtitle}</Typography>}
      </Box>
      {/* b304: on a narrow screen the page's buttons wrap onto a second line rather than run off the edge */}
      {action && <Box sx={{ maxWidth: '100%', '& > .MuiStack-root': { flexWrap: 'wrap', rowGap: 1 },
        // b318: on a phone the buttons line up from the left under the title, not ragged on the right
        '@media (max-width: 599.95px)': { '& > .MuiStack-root': { justifyContent: 'flex-start' } } }}>{action}</Box>}
    </Stack>
  );
}

const STATUS_COLOURS: Record<string, 'default' | 'primary' | 'secondary' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'default', PAYMENT_PENDING: 'warning', SUBMITTED: 'success', UNDER_REVIEW: 'info', SELECTED: 'success',
  NOT_SELECTED: 'error', WITHDRAWN: 'default', PUBLISHED: 'success', CLOSED: 'default',
  PENDING_VERIFICATION: 'info', QUERIED: 'warning', NACTVET_REJECTED: 'error', OFFERED: 'primary', ACCEPTED: 'success',
  DECLINED: 'default', OFFER_LAPSED: 'default',
  ADMITTED: 'info', ACTIVE: 'success', POSTPONED: 'warning', SUSPENDED: 'warning', DISCONTINUED: 'error', DECEASED: 'default',
  COMPLETED: 'primary', GRADUATED: 'primary', PENDING: 'warning', APPROVED: 'success',
  ISSUED: 'warning', PARTIALLY_PAID: 'info', PAID: 'success', CANCELLED: 'default', CREDITED: 'default',
};

/** Labels where the plain status name would read badly. */
const STATUS_LABELS: Record<string, string> = {
  PENDING_VERIFICATION: 'At NACTVET', NACTVET_REJECTED: 'Not verified by NACTVET', OFFERED: 'Offer issued',
  OFFER_LAPSED: 'Offer lapsed', QUERIED: 'Queried by NACTVET', ADMITTED: 'Admitted', ACTIVE: 'Registered',
};

export function statusColour(status: string) {
  return STATUS_COLOURS[status] ?? 'default';
}

export function humanise(status: string) {
  if (STATUS_LABELS[status]) return STATUS_LABELS[status];
  return status.charAt(0) + status.slice(1).toLowerCase().replace(/_/g, ' ');
}

/**
 * A table row that opens a page, by click or by Enter. A row cannot be a link (<a> is not allowed inside <tbody>), so it
 * navigates itself and is announced as a link.
 */
export function LinkRow({ to, children, disabledReason }: { to: string; children: ReactNode; disabledReason?: string }) {
  const navigate = useNavigate();
  const allowed = useCanOpen()(to);
  const reason = disabledReason ?? (allowed ? undefined : NO_ACCESS);
  if (reason) return <TableRow title={reason} aria-disabled="true" sx={{ opacity: 0.55, cursor: 'not-allowed' }}>{children}</TableRow>;
  return (
    <TableRow hover role="link" tabIndex={0} onClick={() => navigate(to)}
      onKeyDown={(e) => { if (e.key === 'Enter') navigate(to); }} sx={{ cursor: 'pointer' }}>
      {children}
    </TableRow>
  );
}

/**
 * b181: long text (entry requirements, descriptions, reasons) shown in a few lines so tables stay short; a click shows all of it,
 * and the full text is in the tooltip.
 */
export function Clamp({ text, lines = 2, variant = 'body2' }: { text?: string | null; lines?: number; variant?: 'body1' | 'body2' | 'caption' }) {
  const [open, setOpen] = useState(false);
  if (!text) return null;
  const long = text.length > lines * 70;
  return (
    <Typography variant={variant} component="div" title={long && !open ? text : undefined} onClick={long ? () => setOpen(!open) : undefined}
      sx={{ cursor: long ? 'pointer' : undefined, whiteSpace: 'pre-line', ...(open ? {} : { display: '-webkit-box', WebkitLineClamp: lines, WebkitBoxOrient: 'vertical', overflow: 'hidden' }) }}>
      {text}
    </Typography>
  );
}

/** b233: the S/N of a paged list's first row is the number of rows on the earlier pages (the theme numbers list rows). */
export const snStart = (n: number): CSSProperties => ({ ['--sn-start' as string]: n } as CSSProperties);
