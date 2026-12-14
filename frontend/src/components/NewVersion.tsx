import { Alert, Button, Snackbar } from '@mui/material';
import { useEffect, useRef, useState } from 'react';

async function releaseVersion(): Promise<string | null> {
  try {
    const res = await fetch('/sw-assets.json', { cache: 'no-store' });
    if (!res.ok) return null;
    return ((await res.json()) as { version?: string }).version ?? null;
  } catch {
    return null;
  }
}

/**
 * b372: a page open since before an update keeps running the old release until it is reloaded. It looks for a new release every few
 * minutes and when the tab is shown again, and offers to reload so the new features (and fixes) reach the person.
 */
export default function NewVersion() {
  const first = useRef<string | null>(null);
  const [fresh, setFresh] = useState(false);
  useEffect(() => {
    if (!import.meta.env.PROD) return;
    let stop = false;
    const look = async () => {
      const v = await releaseVersion();
      if (stop || !v) return;
      if (first.current === null) first.current = v;
      else if (v !== first.current) setFresh(true);
    };
    void look();
    const t = setInterval(look, 5 * 60_000);
    const onShow = () => { if (document.visibilityState === 'visible') void look(); };
    document.addEventListener('visibilitychange', onShow);
    return () => { stop = true; clearInterval(t); document.removeEventListener('visibilitychange', onShow); };
  }, []);
  return (
    <Snackbar open={fresh} anchorOrigin={{ vertical: 'bottom', horizontal: 'center' }}>
      <Alert severity="info" variant="filled" sx={{ alignItems: 'center' }}
        action={<Button color="inherit" size="small" variant="outlined" onClick={() => window.location.reload()}>Reload</Button>}>
        A new version of CIMS is ready. Reload to use it (save what you are typing first).
      </Alert>
    </Snackbar>
  );
}
