import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import CloseIcon from '@mui/icons-material/Close';
import { Box, IconButton, Paper, Stack, Typography } from '@mui/material';
import { useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import { codeFrom, forgetMine, initialsOf, keyOf, labelOf, mineFor, predictable, realmHere, suggestionCache } from '../api/fieldMemory';
import { phrasesFor } from './textPhrases';

interface Suggestion { text: string; source: 'RECORD' | 'USED' | 'COMMON' | 'FORM' | 'MINE'; uses: number }

const SOURCE: Record<Suggestion['source'], string> = {
  FORM: 'From this form',
  MINE: 'Used before by you',
  RECORD: 'From this record',
  USED: 'Used before at this college',
  COMMON: 'Common',
};


async function suggestionsFor(key: string): Promise<Suggestion[]> {
  if (realmHere() !== 'staff') return [];   // Msingi's console: this person's own words and the usual wording only
  const hit = suggestionCache.get(key);
  if (hit && Date.now() - hit.at < 5 * 60_000) return hit.list as Suggestion[];
  const list = await api<Suggestion[]>(`/api/remarks/suggestions?field=${encodeURIComponent(key)}`, { realm: 'staff' }).catch(() => [] as Suggestion[]);
  suggestionCache.set(key, { at: Date.now(), list });
  return list;
}

/** b391: before the college's: what this person saved in this box before (in this browser); after: the usual wording for its kind of box. */
function around(el: HTMLElement, key: string, college: Suggestion[]): Suggestion[] {
  const mine: Suggestion[] = mineFor(key).map((m) => ({ text: m.text, source: 'MINE', uses: m.uses }));
  const usual: Suggestion[] = phrasesFor(labelOf(el)).map((t) => ({ text: t, source: 'COMMON', uses: 0 }));
  return [...mine, ...college, ...usual];
}

/** The other boxes of the same form (dialog, or card), by label. */
function siblings(el: HTMLElement): Map<string, string> {
  const scope = el.closest('[role="dialog"], form, .MuiCard-root, .MuiPaper-root') ?? document.body;
  const out = new Map<string, string>();
  scope.querySelectorAll('input, textarea').forEach((x) => {
    if (x === el || !(x instanceof HTMLInputElement || x instanceof HTMLTextAreaElement) || !x.value.trim()) return;
    out.set(labelOf(x).toLowerCase(), x.value.trim());
  });
  return out;
}

/** What follows from the other boxes of the form: a code from the name, a short name from the name. */
function fromForm(el: HTMLElement): Suggestion[] {
  const label = labelOf(el).toLowerCase();
  const others = siblings(el);
  const name = [...others.entries()].find(([l]) => /^(name|title|full name of the (college|institution)|programme name|module name|item name|name \(.*\))$/.test(l) || /\bname$/.test(l))?.[1];
  if (!name) return [];
  if (/\bcode\b/.test(label)) return [{ text: codeFrom(name), source: 'FORM', uses: 0 }];
  if (/short name|abbreviation|acronym/.test(label)) return ([{ text: initialsOf(name), source: 'FORM', uses: 0 }] as Suggestion[]).filter((s) => s.text.length >= 2);
  return [];
}

/** Puts a value in a React-controlled box, as if typed. */
function put(el: HTMLInputElement | HTMLTextAreaElement, text: string) {
  const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  Object.getOwnPropertyDescriptor(proto, 'value')?.set?.call(el, text);
  el.dispatchEvent(new Event('input', { bubbles: true }));
}

/**
 * b370: suggestions under every text box of the back office, worked out inside CIMS: what follows from the rest of the form (a code from
 * the name), what this person saved in the box before (b391, at once, kept in this browser), what staff of this college saved in it
 * (once used twice), and common values, with the usual wording for reasons, notes and corrections (b391). Msingi's console too (b391). A click (or the arrow keys and Enter) puts one
 * in; it can then be edited. Boxes for passwords, codes, phones, e-mails, numbers, amounts, dates, searches and people's names are left
 * alone; so are boxes with suggestions of their own (remarks, pickers).
 */
export function FieldPredictor() {
  const [el, setEl] = useState<HTMLInputElement | HTMLTextAreaElement | null>(null);
  const [list, setList] = useState<Suggestion[]>([]);
  const [value, setValue] = useState('');
  const [active, setActive] = useState(-1);
  const [closed, setClosed] = useState(false);
  const [, setTick] = useState(0);
  const elRef = useRef(el);
  elRef.current = el;

  useEffect(() => {
    const onFocus = (e: FocusEvent) => {
      const t = e.target as Element;
      if (!predictable(t)) return;
      setEl(t);
      setValue(t.value);
      setActive(-1);
      setClosed(false);
      const key = keyOf(t);
      const local = fromForm(t);
      setList([...local, ...around(t, key, [])]);
      void suggestionsFor(key).then((l) => { if (elRef.current === t) setList([...local, ...around(t, key, l)]); });
    };
    const onBlur = (e: FocusEvent) => { if (e.target === elRef.current) setTimeout(() => { if (document.activeElement !== elRef.current) setEl(null); }, 150); };
    const onInput = (e: Event) => { if (e.target === elRef.current) { setValue((e.target as HTMLInputElement).value); setActive(-1); } };
    const onMove = () => setTick((n) => n + 1);
    // b372: a dialog that opens puts the cursor in its first empty text box, so its suggestions show without a click
    const seen = new WeakSet<Element>();
    const onDialogs = () => {
      if (!realmHere()) return;
      document.querySelectorAll('[role="dialog"]').forEach((d) => {
        if (seen.has(d)) return;
        seen.add(d);
        setTimeout(() => {
          if (!d.isConnected || d.contains(document.activeElement) && document.activeElement instanceof HTMLInputElement) return;
          // only a new form: in one being edited the first box is filled, and the cursor stays where the person puts it
          const box = [...d.querySelectorAll('input, textarea')].find((x) => predictable(x));
          if (box && !(box as HTMLInputElement).value) (box as HTMLElement).focus();
        }, 350);
      });
    };
    const watch = new MutationObserver(onDialogs);
    watch.observe(document.body, { childList: true });
    document.addEventListener('focusin', onFocus);
    document.addEventListener('focusout', onBlur);
    document.addEventListener('input', onInput, true);
    window.addEventListener('scroll', onMove, true);
    window.addEventListener('resize', onMove);
    return () => {
      watch.disconnect();
      document.removeEventListener('focusin', onFocus);
      document.removeEventListener('focusout', onBlur);
      document.removeEventListener('input', onInput, true);
      window.removeEventListener('scroll', onMove, true);
      window.removeEventListener('resize', onMove);
    };
  }, []);

  const v = value.trim().toLowerCase();
  // what matches what is typed; the value already there is not offered again
  const shown = el && !closed ? list.filter((s, i, a) => s.text.toLowerCase() !== v && (!v || s.text.toLowerCase().includes(v))
    && a.findIndex((x) => x.text.toLowerCase() === s.text.toLowerCase()) === i).slice(0, 6) : [];

  useEffect(() => {
    if (!el || !shown.length) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'ArrowDown') { e.preventDefault(); setActive((a) => Math.min(shown.length - 1, a + 1)); }
      else if (e.key === 'ArrowUp' && active >= 0) { e.preventDefault(); setActive((a) => a - 1); }
      else if (e.key === 'Enter' && active >= 0) { e.preventDefault(); e.stopPropagation(); choose(shown[active].text); }
      else if (e.key === 'Escape') { e.stopPropagation(); setClosed(true); }
    };
    const box = el as HTMLElement;
    box.addEventListener('keydown', onKey);
    return () => box.removeEventListener('keydown', onKey);
  }); // eslint-disable-line react-hooks/exhaustive-deps

  const forget = (text: string) => {
    if (!el) return;
    forgetMine(keyOf(el), text);
    setList((l) => l.filter((x) => !(x.source === 'MINE' && x.text === text)));
  };

  const choose = (text: string) => {
    if (!el) return;
    put(el, text);
    setValue(text);
    setActive(-1);
    setClosed(true);
  };

  if (!el || !shown.length || !el.isConnected) return null;
  const r = el.getBoundingClientRect();
  const below = window.innerHeight - r.bottom > 220;
  return (
    <Paper elevation={8} role="listbox" aria-label="Suggestions" onMouseDown={(e) => e.preventDefault()}
      sx={{ position: 'fixed', left: r.left, width: Math.max(260, r.width), maxWidth: 'calc(100vw - 16px)', zIndex: 1600, borderRadius: 2, overflow: 'hidden',
        ...(below ? { top: r.bottom + 4 } : { bottom: window.innerHeight - r.top + 4 }) }}>
      <Stack direction="row" alignItems="center" spacing={0.75} sx={{ px: 1.5, pt: 0.75, pb: 0.25 }}>
        <AutoAwesomeIcon sx={{ fontSize: 14 }} color="primary" />
        <Typography variant="caption" color="text.secondary" sx={{ flex: 1 }}>Suggestions · click one, then edit</Typography>
        <IconButton size="small" aria-label="Close suggestions" onClick={() => setClosed(true)}><CloseIcon sx={{ fontSize: 14 }} /></IconButton>
      </Stack>
      {shown.map((s, i) => (
        <Box key={s.text} role="option" aria-selected={i === active} onClick={() => choose(s.text)}
          sx={{ px: 1.5, py: 0.75, cursor: 'pointer', bgcolor: i === active ? 'action.selected' : undefined, '&:hover': { bgcolor: 'action.hover' } }}>
          <Typography variant="body2" sx={{ overflow: 'hidden', textOverflow: 'ellipsis', display: '-webkit-box', WebkitLineClamp: 2, WebkitBoxOrient: 'vertical' }}>{s.text}</Typography>
          <Stack direction="row" alignItems="center" spacing={0.5}>
            <Typography variant="caption" color="text.secondary" sx={{ flex: 1 }}>
              {s.source === 'USED' ? `${SOURCE.USED} · ${s.uses} times` : SOURCE[s.source]}
            </Typography>
            {s.source === 'MINE' && (
              <Typography component="span" variant="caption" role="button" tabIndex={-1} aria-label="Forget this suggestion"
                onClick={(e) => { e.stopPropagation(); forget(s.text); }}
                sx={{ color: 'text.secondary', textDecoration: 'underline', cursor: 'pointer', '&:hover': { color: 'error.main' } }}>Forget</Typography>
            )}
          </Stack>
        </Box>
      ))}
    </Paper>
  );
}
