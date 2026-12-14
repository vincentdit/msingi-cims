import { Box, CircularProgress, LinearProgress, Stack, Typography } from '@mui/material';
import { useIsFetching, useIsMutating } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { UploadTick } from '../api/client';

/** A thin bar across the top of every page while anything is being fetched or saved (after a short moment, so quick calls do not flicker). */
export function GlobalProgress() {
  const [other, setOther] = useState(0);
  useEffect(() => {
    const on = (e: Event) => setOther((n) => Math.max(0, n + (e as CustomEvent<number>).detail));
    window.addEventListener('cims-busy', on);
    return () => window.removeEventListener('cims-busy', on);
  }, []);
  const busy = useIsFetching() + useIsMutating() + other > 0;
  const [show, setShow] = useState(false);
  useEffect(() => {
    if (!busy) { setShow(false); return; }
    const t = setTimeout(() => setShow(true), 250);
    return () => clearTimeout(t);
  }, [busy]);
  if (!show) return null;
  return (
    <Box role="progressbar" aria-label="Working" sx={{ position: 'fixed', top: 0, left: 0, right: 0, zIndex: (t) => t.zIndex.modal + 10 }}>
      <LinearProgress sx={{ height: 3 }} />
    </Box>
  );
}

/** Seconds since `active` became true (0 while not active). */
function useElapsed(active: boolean) {
  const [s, setS] = useState(0);
  useEffect(() => {
    if (!active) { setS(0); return; }
    const start = Date.now();
    const t = setInterval(() => setS(Math.floor((Date.now() - start) / 1000)), 1000);
    return () => clearInterval(t);
  }, [active]);
  return s;
}

/** A button's label while it works: a small spinner and the word given. */
export function Busy({ label }: { label: string }) {
  return (
    <Stack direction="row" spacing={1} alignItems="center" component="span">
      <CircularProgress size={16} color="inherit" thickness={5} />
      <span>{label}</span>
    </Stack>
  );
}

/**
 * Under a form while an outside system (NECTA, NACTVET, an aggregator…) is asked: a moving bar, what is happening, and after a few
 * seconds how long it has taken so far, so the person knows CIMS is still at work.
 */
export function Waiting({ active, message, slowAfter = 6, expected = 15 }: { active: boolean; message: string; slowAfter?: number; expected?: number }) {
  const { t } = useTranslation();
  const s = useElapsed(active);
  const [ms, setMs] = useState(0);
  useEffect(() => {
    if (!active) { setMs(0); return; }
    const start = Date.now();
    const timer = setInterval(() => setMs(Date.now() - start), 200);
    return () => clearInterval(timer);
  }, [active]);
  if (!active) return null;
  // b367: one question to another system cannot be counted, so the bar goes by the time it usually takes: it rises quickly, then slows,
  // and stays below 100% until the answer is in
  const pct = Math.min(95, Math.round(95 * (1 - Math.exp(-(ms / 1000) / (expected / 2.5)))));
  return (
    <Box aria-live="polite" sx={{ py: 0.5 }}>
      <Stack direction="row" justifyContent="space-between" alignItems="baseline" spacing={2}>
        <Typography variant="body2" color="text.secondary">{message}</Typography>
        <Typography variant="subtitle2" component="span" sx={{ fontVariantNumeric: 'tabular-nums' }}>{pct}%</Typography>
      </Stack>
      <LinearProgress variant="determinate" value={pct} sx={{ borderRadius: 1, my: 0.75, height: 6 }} aria-label={`${message} ${pct}%`} />
      <Typography variant="caption" color="text.secondary">{s >= slowAfter ? t('common.stillWorking', { s }) : t('common.waitUpTo', { s: expected })}</Typography>
    </Box>
  );
}

/**
 * b367: files being sent, as one bar with its percentage in the corner of every page (all uploads in CIMS go through uploadForm), shown
 * after a moment so small files do not flicker.
 */
export function UploadProgress() {
  const { t } = useTranslation();
  const [ticks, setTicks] = useState<Record<string, UploadTick & { at: number }>>({});
  const [, setNow] = useState(0);
  useEffect(() => {
    const on = (e: Event) => {
      const d = (e as CustomEvent<UploadTick>).detail;
      setTicks((m) => {
        const next = { ...m };
        if (d.done) delete next[d.id];
        else next[d.id] = { ...d, at: m[d.id]?.at ?? Date.now() };
        return next;
      });
    };
    window.addEventListener('cims-upload', on);
    const timer = setInterval(() => setNow((n) => n + 1), 300);
    return () => { window.removeEventListener('cims-upload', on); clearInterval(timer); };
  }, []);
  const list = Object.values(ticks).filter((x) => Date.now() - x.at > 400);
  if (!list.length) return null;
  const loaded = list.reduce((a, x) => a + x.loaded, 0), total = list.reduce((a, x) => a + x.total, 0);
  const pct = total ? Math.min(100, Math.round((loaded * 100) / total)) : 0;
  return (
    <Box role="status" aria-live="polite" sx={{ position: 'fixed', left: 16, bottom: 16, zIndex: (th) => th.zIndex.snackbar, width: { xs: 'calc(100% - 32px)', sm: 320 },
      p: 1.5, borderRadius: 3, bgcolor: 'background.paper', boxShadow: 6 }}>
      <Stack direction="row" justifyContent="space-between" alignItems="baseline" sx={{ mb: 0.75 }}>
        <Typography variant="subtitle2">{pct >= 100 ? t('common.uploadSaving') : t('common.uploading', { count: list.length })}</Typography>
        <Typography variant="subtitle1" component="span" fontWeight={700} sx={{ fontVariantNumeric: 'tabular-nums' }}>{pct}%</Typography>
      </Stack>
      <LinearProgress variant="determinate" value={pct} sx={{ height: 6, borderRadius: 3 }} aria-label={`${pct}%`} />
      <Typography variant="caption" color="text.secondary">{`${mb(loaded)} of ${mb(total)}`}</Typography>
    </Box>
  );
}

function mb(n: number) {
  return n >= 1048576 ? `${(n / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(n / 1024))} KB`;
}
