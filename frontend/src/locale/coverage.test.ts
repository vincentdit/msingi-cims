// Review R-12 (b411): every piece of screen text has a Kiswahili entry, or is on the known list of text still waiting for one.
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import i18n from '../i18n';
import { extract, isUiText, type Found } from './coverage';
import { compileDictionary, exact, patterns } from './dictionary';
import sw from './staff-sw.json';
import waiting from './sw-missing.json';

// Node's own types are not part of the web app's build, so the little used here is declared, and fs is loaded only when needed
declare const process: { env: Record<string, string | undefined> };
interface Fs { writeFileSync(p: URL, s: string): void; appendFileSync(p: string, s: string): void }
const fs = (): Promise<Fs> => import(/* @vite-ignore */ ['node', 'fs'].join(':')) as Promise<Fs>;

/** Every screen source, as text, by its path under src/ (tests and the locale runtime left out). */
const SOURCES = import.meta.glob(['../**/*.tsx', '!../**/*.test.tsx', '!../test/**', '!../locale/**'], { query: '?raw', import: 'default', eager: true }) as Record<string, string>;
/** Msingi's own console has no Kiswahili switch: its screens stay in English. */
const ENGLISH_ONLY = [/^pages\/platform\//, /^apps\/PlatformApp\.tsx$/];

/**
 * Has Kiswahili all through: an exact entry, or the pattern the screens would use with every value it leaves in place being Kiswahili
 * too (or a number, a code or a name). b413: a broad pattern such as "Test {0}" no longer counts as covering "Test mode: …" when the
 * rest stays in English. A template needs its own pattern, or reads through with numbers in it.
 */
function covered(text: string): boolean {
  const dict = sw as Record<string, string>;
  if (dict[text] !== undefined) return true;
  return through(text.replace(/\{\d\}/g, '7').replace(/\s+/g, ' ').trim(), 0);
}

function through(core: string, depth: number): boolean {
  if (exact.has(core)) return true;
  if (depth > 4) return false;
  for (const p of patterns) {
    if (p.hint && !core.includes(p.hint)) continue;
    const m = p.re.exec(core);
    if (m && p.numeric && !m.slice(1).every((v) => /^[\d\s.,:/%–-]+$/.test(v))) continue;
    if (m) return m.slice(1).every((g) => !isUiText(g) || through(g.trim(), depth + 1));
  }
  const counted = /^(.+): ([\d,.]+)$/.exec(core);
  return !!counted && exact.has(counted[1]);
}

describe('Kiswahili coverage of the screens (R-12)', () => {
  let found: Found[] = [];
  beforeAll(async () => {
    compileDictionary(sw as Record<string, string>);
    await i18n.changeLanguage('sw');
    found = Object.entries(SOURCES).map(([path, text]) => [path.replace(/^\.\.\//, ''), text])
      .filter(([rel]) => !ENGLISH_ONLY.some((re) => re.test(rel)))
      .flatMap(([rel, text]) => extract(rel, text));
  });
  afterAll(async () => { await i18n.changeLanguage('en'); });

  it('finds the screen text', () => {
    expect(found.length).toBeGreaterThan(5000);
  });

  it('has no new screen text without Kiswahili', async () => {
    const missing = new Map<string, Found[]>();
    for (const f of found) if (!covered(f.text)) missing.set(f.text, [...(missing.get(f.text) ?? []), f]);
    const known = new Set(waiting as string[]);
    if (process.env.SW_BASELINE === 'write') {
      (await fs()).writeFileSync(new URL('./sw-missing.json', import.meta.url), JSON.stringify([...missing.keys()].sort(), null, 1) + '\n');
      return;
    }
    const distinct = new Set(found.map((f) => f.text)).size;
    const done = [...known].filter((t) => !missing.has(t));
    const line = `Kiswahili: ${distinct - missing.size} of ${distinct} screen texts translated; ${missing.size} still in English`
      + (done.length ? `; ${done.length} on the waiting list are translated or gone now (refresh the list)` : '');
    console.info(line);
    const summary = process.env.GITHUB_STEP_SUMMARY;
    if (summary) (await fs()).appendFileSync(summary, `### ${line}\n`);
    const fresh = [...missing.entries()].filter(([t]) => !known.has(t));
    if (process.env.SW_DUMP) (await fs()).writeFileSync(new URL('file://' + process.env.SW_DUMP), JSON.stringify([...missing.entries()].map(([t, at]) => ({ t, at: at.map((a) => a.file) })), null, 1));
    const report = fresh.map(([t, at]) => `  "${t}"  (${at.slice(0, 3).map((a) => `${a.file}:${a.line}`).join(', ')})`).join('\n');
    expect(fresh.length, `${fresh.length} new screen text(s) have no Kiswahili. Add each to src/locale/staff-sw.json:\n${report}\n`).toBe(0);
  });
});
