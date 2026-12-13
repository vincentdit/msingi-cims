import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import i18n from '../i18n';
import { localise } from './jsx-runtime';
import { loadUiDictionary, uiDictionarySize } from './dictionary';
import { translateUi } from './ui';
import sw from './staff-sw.json';

describe('back-office Kiswahili (BR-40)', () => {
  beforeAll(async () => { await loadUiDictionary(); await i18n.changeLanguage('sw'); });
  afterAll(async () => { await i18n.changeLanguage('en'); });

  it('has a dictionary', () => {
    expect(uiDictionarySize()).toBeGreaterThan(3000);
  });

  it('translates exact strings and keeps the surrounding spaces', () => {
    expect(translateUi('Sign in')).toBe('Ingia');
    expect(translateUi('  Sign in ')).toBe('  Ingia ');
  });

  it('fills patterns, translating the values that are UI text themselves', () => {
    expect(translateUi('3 result amendment(s) wait for the administrator.')).toBe('Marekebisho 3 ya matokeo yanamsubiri msimamizi.');
    expect(translateUi('Head of Department: Information and Communication Technology'))
      .toBe('Mkuu wa Idara: Information and Communication Technology');
  });

  it('has the qualification checks and teacher qualifications in Kiswahili (b124)', () => {
    expect(translateUi('Between 1988 and 2026')).toBe('Kati ya 1988 na 2026');
    expect(translateUi('Use the format S0101/0001: a letter, four digits, a slash and four digits'))
      .toBe('Tumia muundo S0101/0001: herufi moja, tarakimu nne, mkwaju na tarakimu nne');
    expect(translateUi('Not before 2015, the year of the registration number')).toBe('Si kabla ya 2015, mwaka wa namba ya usajili');
    expect(translateUi('Grade IIIA teacher certificate (GATCE)')).toBe('Cheti cha ualimu Daraja IIIA (GATCE)');
    expect(translateUi('3.8 points')).toBe('alama 3.8');
    expect(translateUi('4 file(s) discarded or replaced by a later upload are hidden. They stay in the audit trail.'))
      .toBe('Faili 4 zilizotupwa au kubadilishwa na faili la baadaye zimefichwa. Zinabaki kwenye kumbukumbu za ukaguzi.');
  });

  it('applies "{0} of {1}" to numbers only', () => {
    expect(translateUi('3 of 10')).toBe('3 kati ya 10');
    expect(translateUi('Head of Department')).toBe('Mkuu wa Idara');
    expect(translateUi('Bank of Tanzania branch')).toBe('Bank of Tanzania branch');
  });

  it('translates the label of "Label: 6" and keeps the count', () => {
    expect(translateUi('Department approved: 6')).toBe('Imeidhinishwa na idara: 6');
  });

  it('leaves unknown text, values and codes alone', () => {
    expect(translateUi('Ordinary Diploma in Information Technology')).toBe('Ordinary Diploma in Information Technology');
    expect(translateUi('DEMO/NTA6/27/0001')).toBe('DEMO/NTA6/27/0001');
    expect(translateUi('42')).toBe('42');
  });

  it('localises children and label props, not values or raw text elements', () => {
    const p = localise('div', { children: ['Sign in', 7], title: 'Sign in', value: 'Sign in', id: 'Sign in' });
    expect(p.children).toEqual(['Ingia', 7]);
    expect(p.title).toBe('Ingia');
    expect(p.value).toBe('Sign in');
    expect(p.id).toBe('Sign in');
    expect(localise('code', { children: 'Sign in' }).children).toBe('Sign in');
  });

  it('words a status on a chip differently from a button', () => {
    expect(localise('button', { children: 'Open' }).children).toBe('Fungua');
    expect(localise('Chip', { label: 'Open' }).label).toBe('Wazi');
  });

  it('translates a word and its plural "s" together', () => {
    const p = localise('span', { children: [4, ' student', 's'] });
    expect(p.children).toEqual([4, ' wanafunzi', '']);
  });

  it('changes nothing in English', async () => {
    await i18n.changeLanguage('en');
    const props = { children: 'Sign in' };
    expect(localise('div', props)).toBe(props);
    expect(translateUi('Sign in')).toBe('Sign in');
    await i18n.changeLanguage('sw');
  });
  it('b319: uses one word for each term', () => {
    expect(translateUi('Bursar')).toBe('Mhazini');
    expect(translateUi('Intake')).toBe('Mkupuo');
    expect(translateUi('All intakes')).toBe('Mikupuo yote');
    expect(translateUi('Cancel invoice')).toBe('Ghairi ankara');
    expect(translateUi('Elective')).toBe('Ya hiari');
    expect(translateUi('Hostel Warden')).toBe('Mlezi wa Bweni');
    const entries = Object.entries(sw as Record<string, string>);
    const wrong = (en: RegExp, word: RegExp, unless?: RegExp) => entries.filter(([k, v]) => en.test(k) && word.test(v) && !(unless && unless.test(k))).map(([k]) => k);
    // a module is "moduli" (somo is a school subject); an intake is "mkupuo" (muhula is a semester); the Bursar is "Mhazini"
    // (Mhasibu is the Accountant); a hostel is "bweni"; to cancel is "ghairi" (futa is to delete)
    expect(wrong(/\bmodules?\b/i, /\b(somo|masomo)\b/i, /subject|studies/i)).toEqual([]);
    expect(wrong(/\bintakes?\b/i, /muhula wa (kuanza|kujiunga)|mihula ya kujiunga|mkondo|mikondo/i)).toEqual([]);
    expect(wrong(/\bbursar\b/i, /Mhasibu Mkuu/)).toEqual([]);
    expect(wrong(/\bhostels?\b/i, /hosteli/i)).toEqual([]);
    expect(wrong(/^cancel/i, /^futa/i)).toEqual([]);
  });
});
