import { describe, expect, it } from 'vitest';
import { freeCode, fromName } from './documentPredict';

const empty = { name: '', code: '', description: '', maxKb: 2048 };

describe('documents asked for, from their name', () => {
  it('tells Form Six (ACSEE) from Form Four (CSEE)', () => {
    expect(fromName(empty, 'Form Six (ACSEE) certificate', false).code).toBe('ACSEE_CERT');
    expect(fromName(empty, 'Form Four (CSEE) certificate or result slip', false).code).toBe('CSEE_CERT');
    expect(fromName(empty, 'CSEE certificate', false).code).toBe('CSEE_CERT');
  });
  it('follows the name with guidance it filled in, but keeps guidance typed by hand', () => {
    const four = fromName(empty, 'Form Four (CSEE) certificate', false);
    const six = fromName(four, 'Form Six (ACSEE) certificate', false);
    expect(six.description).toContain('Form Six');
    const typed = { ...four, description: 'Bring the original too' };
    expect(fromName(typed, 'Form Six (ACSEE) certificate', false).description).toBe('Bring the original too');
  });
  it('gives a code the window does not use yet, and keeps a code typed by hand', () => {
    expect(fromName(empty, 'CSEE certificate', false, ['CSEE_CERT', 'BIRTH_CERT']).code).toBe('CSEE_CERT_2');
    expect(fromName({ ...empty, code: 'MINE' }, 'CSEE certificate', true, ['CSEE_CERT']).code).toBe('MINE');
    expect(freeCode('X', ['x', 'X_2'])).toBe('X_3');
  });
});
