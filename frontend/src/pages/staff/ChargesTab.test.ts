import { describe, expect, it } from 'vitest';
import { chargeTotal, checkCharge, checkCustomer, type ChargeForm } from './ChargesTab';

const ok: ChargeForm = { payer: 'STUDENT', registrationNo: 'D47/NTA4/27/0001', customerId: '', description: 'Replacement of a lost ID card',
  lines: [{ feeItemId: '3', quantity: '1', unitAmount: '10000', note: '' }] };

describe('one-off charge checks (b196)', () => {
  it('accepts a complete charge and totals it', () => {
    expect(checkCharge(ok)).toEqual({});
    expect(chargeTotal({ ...ok, lines: [...ok.lines, { feeItemId: '4', quantity: '2', unitAmount: '5000', note: '' }] })).toBe(20000);
  });
  it('needs the payer, a description and whole-shilling amounts', () => {
    const e = checkCharge({ ...ok, registrationNo: ' ', description: '12', lines: [{ feeItemId: '', quantity: '0', unitAmount: '10.5', note: '' }] });
    expect(Object.keys(e).sort()).toEqual(['amount0', 'description', 'line0', 'payer', 'qty0']);
    expect(checkCharge({ ...ok, payer: 'CUSTOMER' }).payer).toBeTruthy();
  });
  it('refuses the same item twice without a note', () => {
    expect(checkCharge({ ...ok, lines: [ok.lines[0], { ...ok.lines[0] }] }).line1).toBeTruthy();
    expect(checkCharge({ ...ok, lines: [ok.lines[0], { ...ok.lines[0], note: 'Second card' }] })).toEqual({});
  });
  it('checks a customer: a contact, a Tanzanian mobile number, a nine-digit TIN', () => {
    const base = { name: 'Kilimo Bora Ltd', phone: '0754111222', email: '', tin: '123-456-789', address: '', active: true };
    expect(checkCustomer(base)).toEqual({});
    expect(checkCustomer({ ...base, phone: '', email: '' }).phone).toMatch(/phone number or an email/);
    expect(checkCustomer({ ...base, phone: '12345' }).phone).toBeTruthy();
    expect(checkCustomer({ ...base, tin: '1234' }).tin).toBeTruthy();
    expect(checkCustomer({ ...base, email: 'not-an-email' }).email).toBeTruthy();
  });
});
