import CheckCircleIcon from '@mui/icons-material/CheckCircleOutline';
import ErrorIcon from '@mui/icons-material/ErrorOutline';
import WarningIcon from '@mui/icons-material/WarningAmber';
import { Alert, Box, Button, Card, CardContent, Chip, LinearProgress, Stack, Typography } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { api, formatDateTime } from '../../api/client';
import { ErrorAlert } from '../../components/common';
import { platform } from './shared';

type Status = 'OK' | 'WARNING' | 'MISSING';
interface Check { area: string; key: string; label: string; status: Status; detail: string; fix?: string }
export interface Report {
  tenantId: number; code: string; name: string; verdict: 'READY' | 'READY_WITH_WARNINGS' | 'NOT_READY'; missing: number; warnings: number; ok: number;
  checks: Check[]; checkedAt: string;
}
export interface Summary { tenantId: number; code: string; name: string; tenantStatus: string; verdict: Report['verdict']; missing: number; warnings: number }

export const VERDICT: Record<Report['verdict'], { label: string; color: 'success' | 'warning' | 'error' }> = {
  READY: { label: 'Ready', color: 'success' },
  READY_WITH_WARNINGS: { label: 'Ready, with warnings', color: 'warning' },
  NOT_READY: { label: 'Not ready', color: 'error' },
};
const ICON: Record<Status, JSX.Element> = {
  OK: <CheckCircleIcon fontSize="small" color="success" />,
  WARNING: <WarningIcon fontSize="small" color="warning" />,
  MISSING: <ErrorIcon fontSize="small" color="error" />,
};

/** The college's go-live check (b85): what is in place, what is missing, and where each is put right; HTTPS checked from the server. */
export default function ReadinessCard({ id }: { id: number }) {
  const q = useQuery({ queryKey: ['platform', 'readiness', id], queryFn: () => api<Report>(`/api/platform/institutions/${id}/readiness`, platform), staleTime: 60_000 });
  const r = q.data;
  const areas: [string, Check[]][] = [];
  for (const c of r?.checks ?? []) {
    const last = areas[areas.length - 1];
    if (last && last[0] === c.area) last[1].push(c); else areas.push([c.area, [c]]);
  }
  return (
    <Card sx={{ mt: 2.5 }}>
      <CardContent>
        <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 0.5 }} useFlexGap flexWrap="wrap" gap={1}>
          <Typography variant="h6">Go-live check</Typography>
          <Stack direction="row" spacing={1} alignItems="center">
            {r && <Chip color={VERDICT[r.verdict].color} label={VERDICT[r.verdict].label} />}
            <Button size="small" disabled={q.isFetching} onClick={() => q.refetch()}>Check again</Button>
          </Stack>
        </Stack>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          What must be in place before the college's staff, applicants and students use CIMS for real. Missing items stop go-live; warnings
          work but leave something out. Each says where it is put right.
          {r && ` Checked ${formatDateTime(r.checkedAt)}: ${r.ok} in place, ${r.warnings} warning${r.warnings === 1 ? '' : 's'}, ${r.missing} missing.`}
        </Typography>
        {q.isFetching && <LinearProgress sx={{ mb: 2 }} />}
        <ErrorAlert error={q.error} />
        {r && r.verdict === 'READY' && <Alert severity="success" sx={{ mb: 2 }}>Everything is in place.</Alert>}
        <Box sx={{ display: 'grid', gridTemplateColumns: { xs: '1fr', md: '1fr 1fr' }, gap: 2 }}>
          {areas.map(([area, checks]) => (
            <Box key={area}>
              <Typography variant="overline" color="text.secondary">{area}</Typography>
              {checks.map((c) => (
                <Stack key={c.key} direction="row" spacing={1} sx={{ py: 0.75, borderTop: 1, borderColor: 'divider' }}>
                  <Box sx={{ pt: 0.25 }}>{ICON[c.status]}</Box>
                  <Box sx={{ minWidth: 0 }}>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{c.label}</Typography>
                    <Typography variant="body2" color="text.secondary" sx={{ overflowWrap: 'anywhere' }}>{c.detail}</Typography>
                    {c.fix && <Typography variant="caption" color={c.status === 'MISSING' ? 'error.main' : 'warning.main'} component="div">{c.fix}</Typography>}
                  </Box>
                </Stack>
              ))}
            </Box>
          ))}
        </Box>
      </CardContent>
    </Card>
  );
}
