// @vitest-environment jsdom
/** Review R-11 (b410): how a payer is told to pay - GePG at public colleges, step by step per account at private ones. */
import { screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { Institution } from '../api/types';
import { INSTITUTION, renderScreen } from '../test/render';
import { HowToPay, guessNetwork, local } from './HowToPay';

vi.mock('../api/client', async (orig) => ({ ...(await orig<typeof import('../api/client')>()), api: vi.fn(async () => ({})) }));

const privateCollege: Institution = {
  ...INSTITUTION,
  payment: {
    mode: 'COLLECTION',
    channels: [
      { id: 1, provider: 'MPESA', label: 'M-Pesa', kind: 'MOBILE_MONEY', ussd: '*150*00#', accountName: 'TEST COLLEGE', accountNumber: '555666', active: true, sortOrder: 1 },
      { id: 2, provider: 'CRDB', label: 'CRDB Bank', kind: 'BANK', accountName: 'TEST COLLEGE', accountNumber: '0150123456700', branch: 'Songea', active: true, sortOrder: 2 },
    ],
  },
};

describe('how to pay', () => {
  it('a public college pays through GePG with the control number', () => {
    renderScreen(<HowToPay reference="991234567890" amount={50000} />);
    expect(screen.getByText(/Pay with this control number through your bank or mobile money/)).toBeTruthy();
  });

  it('a private college lists each account with the steps and the payer\'s reference, spaces removed', () => {
    renderScreen(<HowToPay reference="TEST 2026 0001" amount={150000} />, { institution: privateCollege });
    expect(screen.getByText('How to pay')).toBeTruthy();
    expect(screen.getByText('Dial *150*00# (or open the M-Pesa app).')).toBeTruthy();
    expect(screen.getByText('Enter business number 555666.')).toBeTruthy();
    expect(screen.getByText('Enter reference TEST20260001.')).toBeTruthy();
    expect(screen.getByText(/Enter the amount \(TZS\s?150,000\)/)).toBeTruthy();
    expect(screen.getByText('CRDB Bank')).toBeTruthy();
    expect(screen.getByText('0150123456700')).toBeTruthy();
  });

  it('a private college with no accounts listed tells the payer to ask the finance office', () => {
    renderScreen(<HowToPay reference="TEST1" />, { institution: { ...privateCollege, payment: { mode: 'COLLECTION', channels: [] } } });
    expect(screen.getByText(/The college has not listed its payment accounts yet/)).toBeTruthy();
  });

  it('a phone number tells its mobile money network', () => {
    expect(local('+255 754 123 456')).toBe('0754123456');
    expect(guessNetwork('0754123456')).toBe('MPESA');
    expect(guessNetwork('0682000000')).toBe('AIRTEL_MONEY');
    expect(guessNetwork('0712000000')).toBe('MIXX_BY_YAS');
    expect(guessNetwork('0800000000')).toBe('');
  });
});
