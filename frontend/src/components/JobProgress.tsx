import { Alert, Box, LinearProgress, Stack, Typography } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { api } from '../api/client';

/**
 * b225: the one progress bar for long work across CIMS: the stage (or title), the percentage in large figures, the bar, what is being
 * done and "n of m". Used by work run in the background (useJob) and by the older progress endpoints (imports, letters, NACTVET).
 */
export function PercentBar({ percent, title, detail, done, total, finished, failed, note }: {
  percent: number; title: string; detail?: string | null; done?: number; total?: number; finished?: boolean; failed?: string | null; note?: string;
}) {
  if (failed) return <Alert severity="error" sx={{ mt: 2 }}>{failed}</Alert>;
  const pct = Math.max(0, Math.min(100, Math.round(percent)));
  return (
    <Box sx={{ mt: 2, p: 2, borderRadius: 2, border: 1, borderColor: finished ? 'success.light' : 'divider', bgcolor: 'action.hover' }} role="status" aria-live="polite">
      <Stack direction="row" justifyContent="space-between" alignItems="baseline" sx={{ mb: 1 }} spacing={2}>
        <Typography variant="subtitle2">{title}</Typography>
        <Typography variant="h6" component="span" sx={{ fontVariantNumeric: 'tabular-nums' }}>{pct}%</Typography>
      </Stack>
      <LinearProgress variant="determinate" value={pct} color={finished ? 'success' : 'primary'} sx={{ height: 8, borderRadius: 4 }}
        aria-label={`${title}: ${pct}%`} />
      <Stack direction="row" justifyContent="space-between" sx={{ mt: 1 }} spacing={2}>
        <Typography variant="caption" color="text.secondary" sx={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{detail ?? ''}</Typography>
        {!finished && !!total && total > 0 && (
          <Typography variant="caption" color="text.secondary" sx={{ fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
            {(done ?? 0).toLocaleString()} of {total.toLocaleString()}
          </Typography>
        )}
      </Stack>
      {!finished && note && <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 0.5 }}>{note}</Typography>}
    </Box>
  );
}

export interface JobView<T = unknown> {
  id: string; title: string; state: 'RUNNING' | 'DONE' | 'FAILED' | 'NONE'; percent: number; stage?: string | null;
  done: number; total: number; detail?: string | null; message?: string | null; result?: T | null;
}

type Realm = 'staff' | 'platform';

/**
 * Starts work in the background (the endpoint with ?background=true answers with a job at once) and follows it until it is done:
 * `job` for the bar, `onDone` with what the endpoint would have answered.
 */
export function useJob<T>(onDone?: (result: T) => void, realm: Realm = 'staff') {
  const [id, setId] = useState<string | null>(null);
  const [startError, setStartError] = useState<unknown>(null);
  const [starting, setStarting] = useState(false);
  const reported = useRef<string | null>(null);
  const q = useQuery({
    queryKey: ['job', id], enabled: !!id, retry: 2,
    queryFn: () => api<JobView<T>>(`${realm === 'platform' ? '/api/platform/jobs/' : '/api/jobs/'}${id}`, { realm }),
    refetchInterval: (x) => (x.state.data?.state === 'RUNNING' || !x.state.data ? 800 : false),
  });
  const job = q.data ?? null;
  useEffect(() => {
    if (job?.state === 'DONE' && reported.current !== job.id) {
      reported.current = job.id;
      onDone?.(job.result as T);
    }
  }, [job]); // eslint-disable-line react-hooks/exhaustive-deps
  const start = async (path: string, options: { method?: string; body?: unknown } = {}) => {
    setStartError(null);
    setStarting(true);
    try {
      const j = await api<JobView<T>>(path + (path.includes('?') ? '&' : '?') + 'background=true', { method: 'POST', ...options, realm });
      setId(j.id);
    } catch (e) {
      setStartError(e);
    } finally {
      setStarting(false);
    }
  };
  const running = starting || job?.state === 'RUNNING';
  return { start, job, running, error: startError ?? q.error, reset: () => { setId(null); reported.current = null; } };
}

/** The bar of a job from useJob (nothing before it starts). */
export function JobProgress({ job, note }: { job: JobView | null; note?: string }) {
  if (!job) return null;
  return (
    <PercentBar percent={job.state === 'DONE' ? 100 : job.percent} title={job.state === 'DONE' ? `${job.title}: done` : (job.stage && job.stage !== 'Starting' ? job.stage : job.title)}
      detail={job.detail} done={job.done} total={job.total} finished={job.state === 'DONE'} failed={job.state === 'FAILED' ? (job.message ?? 'Not done.') : null}
      note={note} />
  );
}
