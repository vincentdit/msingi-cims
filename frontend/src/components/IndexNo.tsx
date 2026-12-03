import { Box, Typography } from '@mui/material';
import { alpha } from '@mui/material/styles';
import type { ReactNode } from 'react';

/**
 * b158: a Form Four (CSEE) index number with its year, as NECTA writes it: S0131/0077/2002. The year is set apart so it reads at a
 * glance; a number without its year is flagged, since NECTA and NACTVET find results only with the year.
 */
export function IndexNo({ value, year }: { value?: string | null; year?: number | string | null }) {
  if (!value) return <Typography variant="body2" color="text.secondary" component="span">—</Typography>;
  const v = value.trim();
  const m = /^(.*)\/(\d{4})$/.exec(v);
  const parts = v.split('/');
  const [main, y] = m && parts.length >= 3 ? [m[1], m[2]] : [v, year ? String(year) : null];
  return (
    <Box component="span" sx={{ whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums', letterSpacing: 0.2 }}>
      <Typography component="span" variant="body2" fontWeight={600}>{main}</Typography>
      {y
        ? <Typography component="span" variant="body2" color="text.secondary">{`/${y}`}</Typography>
        : <Typography component="span" variant="caption" color="warning.dark" sx={{ ml: 0.5 }}>no year</Typography>}
    </Box>
  );
}

/** b158: one issue or reason in full, wrapped, as a note with a coloured edge; an optional action (Fix) sits at its end. */
export function IssueNote({ text, tone = 'warning', action }: { text: string; tone?: 'warning' | 'error' | 'info'; action?: ReactNode }) {
  const m = /^(Missing for NACTVET|Not eligible|Not at your entry level): (.*)$/s.exec(text);
  return (
    <Box sx={{ borderLeft: 3, borderColor: `${tone}.main`, bgcolor: (t) => alpha(t.palette[tone].main, 0.08), pl: 1, pr: 0.5, py: 0.25, borderRadius: 0.5 }}>
      <Typography variant="body2" sx={{ whiteSpace: 'normal', wordBreak: 'break-word', color: `${tone}.dark` }}>
        {m ? <strong>{m[1]}:</strong> : text}
        {m && (m[1] === 'Not eligible' && m[2].includes('; ')
          ? m[2].split('; ').map((x) => <Box key={x} component="span" sx={{ display: 'block' }}>{`• ${x}`}</Box>)
          : <> {m[2]}</>)}
        {action && <Box component="span" sx={{ ml: 0.5 }}>{action}</Box>}
      </Typography>
    </Box>
  );
}
