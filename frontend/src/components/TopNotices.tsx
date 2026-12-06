import CloseIcon from '@mui/icons-material/Close';
import { Alert, Box, IconButton, Slide } from '@mui/material';
import { useEffect, useSyncExternalStore, type ReactNode } from 'react';

/**
 * b230: errors and warnings are shown at the top of the screen, above the page and any open window, so they are seen wherever the
 * form that caused them is scrolled to. ErrorAlert puts its message here while it is shown (it still appears in place too); notify()
 * shows one from anywhere. Each closes with its cross or by itself after a while.
 */
type Severity = 'error' | 'warning' | 'success' | 'info';
interface Notice { id: number; severity: Severity; content: ReactNode; key: string }

let notices: Notice[] = [];
let next = 1;
const listeners = new Set<() => void>();
const emit = () => listeners.forEach((l) => l());

export function pushNotice(severity: Severity, content: ReactNode, key: string): number {
  // the same message twice (two lists failing alike) shows once
  const same = notices.find((n) => n.key === key);
  if (same) return same.id;
  const id = next++;
  notices = [...notices.slice(-2), { id, severity, content, key }];
  emit();
  return id;
}

export function removeNotice(id: number) {
  if (!notices.some((n) => n.id === id)) return;
  notices = notices.filter((n) => n.id !== id);
  emit();
}

/** Shows a message at the top for a while, e.g. notify('warning', 'The file has rows with problems'). */
export function notify(severity: Severity, content: ReactNode, ms = 8000) {
  const id = pushNotice(severity, content, `${severity}:${String(content)}:${Date.now()}`);
  window.setTimeout(() => removeNotice(id), ms);
}

const subscribe = (l: () => void) => {
  listeners.add(l);
  return () => listeners.delete(l);
};

/** The message of an ErrorAlert at the top while it is shown (and for at most 15 seconds). */
export function useTopNotice(severity: Severity, content: ReactNode | null, key: string | null) {
  useEffect(() => {
    if (!content || !key) return;
    const id = pushNotice(severity, content, key);
    const timer = window.setTimeout(() => removeNotice(id), 15000);
    return () => {
      window.clearTimeout(timer);
      removeNotice(id);
    };
  }, [key]); // eslint-disable-line react-hooks/exhaustive-deps
}

export default function TopNotices() {
  const list = useSyncExternalStore(subscribe, () => notices);
  if (list.length === 0) return null;
  return (
    <Box role="region" aria-label="Messages" sx={{
      position: 'fixed', top: 12, left: 0, right: 0, zIndex: (t) => t.zIndex.snackbar + 10, pointerEvents: 'none',
      display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 1, px: 2,
    }}>
      {list.map((n) => (
        <Slide key={n.id} direction="down" in mountOnEnter>
          <Alert severity={n.severity} variant="filled" role={n.severity === 'error' ? 'alert' : 'status'}
            sx={{ pointerEvents: 'auto', width: '100%', maxWidth: 760, boxShadow: 6, alignItems: 'flex-start', '& ul': { pl: 2.5, m: 0 } }}
            action={<IconButton size="small" color="inherit" aria-label="Close" onClick={() => removeNotice(n.id)}><CloseIcon fontSize="small" /></IconButton>}>
            {n.content}
          </Alert>
        </Slide>
      ))}
    </Box>
  );
}
