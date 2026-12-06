import DownloadIcon from '@mui/icons-material/Download';
import { PercentBar } from '../../components/JobProgress';
import { Alert, Box, Button, Stack, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, download } from '../../api/client';
import { ErrorAlert } from '../../components/common';

const staff = { realm: 'staff' as const };

interface LettersProgress {
  state: 'NONE' | 'RUNNING' | 'DONE' | 'FAILED'; total?: number; done?: number; issued?: number; failed?: number; problems?: string[];
  message?: string; startedBy?: string; waiting: number;
}

/**
 * Admission letters of a window in one go (b131): issued in the background with the progress shown, and every valid letter as one PDF
 * to print. {@code external} limits it to applicants selected by other bodies. Letters go only to applicants who accepted their offer.
 */
export function LettersBatch({ windowId, external = false, ready = true, quiet = false, onDone }: {
  windowId: number | string; external?: boolean; ready?: boolean; quiet?: boolean; onDone?: () => void;
}) {
  const qc = useQueryClient();
  const q = `external=${external}`;
  const [watching, setWatching] = useState(false);
  const progress = useQuery({
    queryKey: ['staff', 'letters-batch', String(windowId), external],
    queryFn: () => api<LettersProgress>(`/api/admission/windows/${windowId}/admission-letters/batch?${q}`, staff),
    refetchInterval: (x) => (x.state.data?.state === 'RUNNING' || watching ? 1500 : false),
  });
  const p = progress.data;
  const start = useMutation({
    mutationFn: () => api<LettersProgress>(`/api/admission/windows/${windowId}/admission-letters/batch?${q}`, { ...staff, method: 'POST' }),
    onSuccess: (r) => { setWatching(true); qc.setQueryData(['staff', 'letters-batch', String(windowId), external], r); },
  });
  useEffect(() => {
    if (watching && p && p.state !== 'RUNNING') {
      setWatching(false);
      onDone?.();
    }
  }, [watching, p, onDone]);
  const [dlError, setDlError] = useState<unknown>(null);
  const [printing, setPrinting] = useState(false);
  const print = () => {
    setPrinting(true); setDlError(null);
    download(`/api/admission/windows/${windowId}/admission-letters.pdf?${q}`, 'staff', `admission-letters${external ? '-external' : ''}.pdf`)
      .catch(setDlError).finally(() => setPrinting(false));
  };
  if (!p || (quiet && p.state === 'NONE' && p.waiting === 0)) return null;
  const running = p.state === 'RUNNING';
  const pct = p.total ? Math.round(((p.done ?? 0) * 100) / p.total) : 0;
  return (
    <Box>
      <Alert severity={running ? 'info' : p.waiting > 0 ? 'warning' : 'success'}
        action={(
          <Stack direction="row" spacing={1}>
            {p.waiting > 0 && ready && (
              <Button color="inherit" size="small" disabled={running || start.isPending} onClick={() => start.mutate()}>Issue {p.waiting} letter(s)</Button>
            )}
            <Button color="inherit" size="small" startIcon={<DownloadIcon />} disabled={printing || running} onClick={print}>Print all (PDF)</Button>
          </Stack>
        )}>
        {running
          ? `Issuing admission letters: ${p.done ?? 0} of ${p.total} (${pct}%). Each applicant is told by SMS, and by email with the letter where they have an address.`
          : p.waiting > 0
            ? `${p.waiting} accepted applicant(s)${external ? ' selected by other bodies' : ''} without an admission letter yet.${ready ? '' : ' Set the joining instructions for this window first.'}`
            : external ? 'Every accepted applicant selected by other bodies has an admission letter.' : 'Every accepted applicant has an admission letter.'}
        {running && <PercentBar percent={pct} title="Issuing admission letters" done={p.done ?? 0} total={p.total} />}
        {p.state === 'DONE' && !!p.total && (
          <Typography variant="body2" sx={{ mt: 0.5 }}>{p.failed ? `Last run: ${p.issued} issued, ${p.failed} not issued.` : `Last run: ${p.issued} issued.`}</Typography>
        )}
        {p.state === 'FAILED' && <Typography variant="body2" sx={{ mt: 0.5 }}>{`Stopped: ${p.message ?? ''}`}</Typography>}
        {!!p.problems?.length && (
          <Box component="ul" sx={{ m: 0, mt: 0.5, pl: 2, maxHeight: 140, overflow: 'auto' }}>
            {p.problems.map((x) => <li key={x}><Typography variant="body2">{x}</Typography></li>)}
          </Box>
        )}
      </Alert>
      <ErrorAlert error={progress.error ?? start.error ?? dlError} />
    </Box>
  );
}
