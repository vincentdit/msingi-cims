import { useState } from 'react';

/**
 * The checks of a form (b123): a field's message shows once the field has been left or the form sent; nothing is sent while any
 * check fails.
 */
export function useChecks(errors: Record<string, string | null>) {
  const [left, setLeft] = useState<Record<string, boolean>>({});
  const [tried, setTried] = useState(false);
  const ok = Object.values(errors).every((e) => !e);
  const show = (k: string) => (left[k] || tried) && !!errors[k];
  return {
    ok,
    props: (k: string, hint?: string) => ({ error: show(k), helperText: show(k) ? errors[k] : hint, onBlur: () => setLeft((l) => ({ ...l, [k]: true })) }),
    submit: (send: () => void) => (e?: { preventDefault: () => void }) => { e?.preventDefault(); setTried(true); if (ok) send(); },
    reset: () => { setLeft({}); setTried(false); },
  };
}
