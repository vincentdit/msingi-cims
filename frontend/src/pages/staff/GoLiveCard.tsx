import ErrorIcon from '@mui/icons-material/ErrorOutline';
import WarningIcon from '@mui/icons-material/WarningAmber';
import { Alert, Box, Button, Collapse, Stack, Typography } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { api } from '../../api/client';

const staff = { realm: 'staff' as const };

interface Check { area: string; key: string; label: string; status: 'OK' | 'WARNING' | 'MISSING'; detail: string; fix?: string }
interface Report { verdict: 'READY' | 'READY_WITH_WARNINGS' | 'NOT_READY'; missing: number; warnings: number; ok: number; checks: Check[] }

/**
 * For the institution administrator (b87): what the college still has to put in place before going live, from the same checks Msingi
 * sees, each with where it is put right. Nothing shows once everything is in place.
 */
export default function GoLiveCard() {
  const q = useQuery({ queryKey: ['staff', 'readiness'], queryFn: () => api<Report>('/api/admin/readiness', staff), staleTime: 5 * 60_000 });
  const [open, setOpen] = useState(false);
  const r = q.data;
  if (!r || r.verdict === 'READY') return null;
  const items = r.checks.filter((c) => c.status !== 'OK').sort((a, b) => (a.status === b.status ? 0 : a.status === 'MISSING' ? -1 : 1));
  const summary = [r.missing ? `${r.missing} missing` : '', r.warnings ? `${r.warnings} to look at` : ''].filter(Boolean).join(', ');
  return (
    <Alert severity={r.missing ? 'error' : 'warning'} sx={{ mb: 3, '& .MuiAlert-message': { width: '100%' } }}
      action={<Button color="inherit" size="small" onClick={() => setOpen((o) => !o)}>{open ? 'Hide' : 'Show'}</Button>}>
      <Typography variant="body2" sx={{ fontWeight: 600 }}>
        Getting ready to go live: {summary}; {r.ok} of {r.checks.length} in place
      </Typography>
      <Collapse in={open}>
        <Stack spacing={1} sx={{ mt: 1.5 }}>
          {items.map((c) => (
            <Stack key={c.key} direction="row" spacing={1}>
              <Box sx={{ pt: 0.25 }}>{c.status === 'MISSING' ? <ErrorIcon fontSize="small" color="error" /> : <WarningIcon fontSize="small" color="warning" />}</Box>
              <Box sx={{ minWidth: 0 }}>
                <Typography variant="body2"><b>{c.label}</b>: {c.detail}</Typography>
                {c.fix && <Typography variant="caption" color="text.secondary">{c.fix}</Typography>}
              </Box>
            </Stack>
          ))}
          <Button size="small" sx={{ alignSelf: 'flex-start' }} onClick={() => q.refetch()} disabled={q.isFetching}>Check again</Button>
        </Stack>
      </Collapse>
    </Alert>
  );
}
