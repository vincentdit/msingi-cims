// Review R-12 (b411): every piece of screen text has a Kiswahili entry, or is on the known list of text still waiting for one.
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import i18n from '../i18n';
import { extract, type Found } from './coverage';
import { compileDictionary } from './dictionary';
import { translateUi } from './ui';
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

/** Has Kiswahili: an exact entry or pattern, the same lookup the screens use. A template needs its pattern, or works with numbers in it. */
function covered(text: string): boolean {
  const dict = sw as Record<string, string>;
  if (/\{\d\}/.test(text)) return !!dict[text] || translateUi(text.replace(/\{\d\}/g, '7')) !== text.replace(/\{\d\}/g, '7');
  return translateUi(text) !== text;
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
    const report = fresh.map(([t, at]) => `  "${t}"  (${at.slice(0, 3).map((a) => `${a.file}:${a.line}`).join(', ')})`).join('\n');
    expect(fresh.length, `${fresh.length} new screen text(s) have no Kiswahili. Add each to src/locale/staff-sw.json:\n${report}\n`).toBe(0);
  });
});
