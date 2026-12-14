import { Alert, Box, IconButton, LinearProgress, Paper, Stack, Typography } from '@mui/material';
import CloseIcon from '@mui/icons-material/Close';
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
      const j = await api<JobView<T>>(path + (path.includes('?') ? '&' : '?') + 'background=true', { ...options, method: options.method ?? 'POST', realm });
      setId(j.id);
    } catch (e) {
      setStartError(e);
    } finally {
      setStarting(false);
    }
  };
  const running = starting || job?.state === 'RUNNING';
  // b367: work still running when its page is left goes on in the background; the tray in the corner keeps its bar
  const latest = useRef<JobView<T> | null>(null);
  latest.current = job;
  useEffect(() => () => {
    const j = latest.current;
    if (j && j.state === 'RUNNING') leaveRunning({ id: j.id, title: j.title, realm });
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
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

/**
 * b367: an action that runs in the background with its progress bar, used like a mutation: `mutate()` starts it (POST with
 * ?background=true), `isPending` while it runs, `data` what the endpoint answered once it is done, and `bar` the progress bar with its
 * percentage (and, when it is done, at 100%) to place under the button.
 */
export function useJobAction<T, V = void>(path: (vars: V) => string, options: { body?: (vars: V) => unknown; method?: string; onDone?: (result: T) => void; realm?: Realm; note?: string } = {}) {
  const [data, setData] = useState<T | undefined>(undefined);
  const j = useJob<T>((r) => { setData(r); options.onDone?.(r); }, options.realm);
  const failed = j.job?.state === 'FAILED';
  return {
    mutate: (vars: V) => {
      setData(undefined);
      j.reset();
      void j.start(path(vars), { method: options.method ?? 'POST', body: options.body?.(vars) });
    },
    isPending: j.running,
    data,
    // a failed job is shown by its bar; the error here is the one of starting it
    error: failed ? null : j.error,
    job: j.job,
    reset: () => { setData(undefined); j.reset(); },
    bar: <JobProgress job={j.job} note={options.note} />,
  };
}

/* b367: work left running when its page was left, followed in a tray in the corner of every page until it is done. */
interface LeftJob { id: string; title: string; realm: Realm }
let left: LeftJob[] = [];
const listeners = new Set<() => void>();
function leaveRunning(j: LeftJob) {
  if (left.some((x) => x.id === j.id)) return;
  left = [...left, j];
  listeners.forEach((l) => l());
}
function dismiss(id: string) {
  left = left.filter((x) => x.id !== id);
  listeners.forEach((l) => l());
}

/** The tray: one bar with its percentage for each piece of work still running after its page was left. */
export function BackgroundJobs() {
  const [, setTick] = useState(0);
  useEffect(() => {
    const l = () => setTick((n) => n + 1);
    listeners.add(l);
    return () => { listeners.delete(l); };
  }, []);
  if (!left.length) return null;
  return (
    <Stack spacing={1} sx={{ position: 'fixed', right: 16, bottom: 16, zIndex: (t) => t.zIndex.snackbar, width: { xs: 'calc(100% - 32px)', sm: 380 } }}>
      {left.map((j) => <TrayJob key={j.id} j={j} />)}
    </Stack>
  );
}

function TrayJob({ j }: { j: LeftJob }) {
  const q = useQuery({
    queryKey: ['job', j.id], retry: 2,
    queryFn: () => api<JobView>(`${j.realm === 'platform' ? '/api/platform/jobs/' : '/api/jobs/'}${j.id}`, { realm: j.realm }),
    refetchInterval: (x) => (x.state.data?.state === 'RUNNING' || !x.state.data ? 1000 : false),
  });
  const job = q.data;
  const finished = !!job && job.state !== 'RUNNING';
  useEffect(() => {
    if (!finished || job?.state === 'FAILED') return;
    const t = setTimeout(() => dismiss(j.id), 8000);
    return () => clearTimeout(t);
  }, [finished]); // eslint-disable-line react-hooks/exhaustive-deps
  if (q.error) return null;
  return (
    <Paper elevation={6} sx={{ p: 1, pt: 0.5, borderRadius: 3 }}>
      <Stack direction="row" justifyContent="flex-end">
        <IconButton size="small" aria-label="Hide" onClick={() => dismiss(j.id)}><CloseIcon fontSize="small" /></IconButton>
      </Stack>
      <Box sx={{ mt: -2 }}>
        {job ? <JobProgress job={job} /> : <PercentBar percent={0} title={j.title} />}
      </Box>
    </Paper>
  );
}
