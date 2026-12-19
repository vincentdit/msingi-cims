// Shared by the BillingPages pages (split from BillingPages.tsx in b419, review R-10).
import { api } from '../../../api/client';
import { tzs, type Contract, type Cycle, type InvoiceView } from '../../../components/billing/billing';
import { tr } from '../../../locale/ui';
import { platform } from '../shared';

export const today = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Africa/Dar_es_Salaam' });

export function feeChips(c: Contract) {
  const out: string[] = [];
  if (c.setupFee > 0) out.push(`Set-up TZS ${tzs(c.setupFee)}`);
  if (c.menuPlanName) out.push(`Menu plan ${c.menuPlanName}`);
  if (c.annualFee > 0) out.push(`Licence TZS ${tzs(c.annualFee)} a year`);
  if (c.studentFee > 0) out.push(`TZS ${tzs(c.studentFee)} per student a year`);
  if (c.applicationFee > 0) out.push(`TZS ${tzs(c.applicationFee)} per paid application`);
  if (c.applicationPercent > 0) out.push(`${c.applicationPercent}% of application fees`);
  out.push(`VAT ${c.vatPercent}%`, `Pay within ${c.paymentTermsDays} days`);
  return out;
}

// ------------------------------------------------------------------ billing set up while onboarding

export interface OnboardBillingValue {
  enabled: boolean; reference: string; startDate: string; setupFee: string; annualFee: string; studentFee: string; applicationFee: string;
  applicationPercent: string; usageCycle: Cycle; vatPercent: string; paymentTermsDays: string; billingContactName: string; billingEmail: string;
  firstInvoice: boolean; issueNow: boolean;
}

export const ONBOARD_BILLING: OnboardBillingValue = {
  enabled: true, reference: '', startDate: today(), setupFee: '0', annualFee: '0', studentFee: '0', applicationFee: '0', applicationPercent: '0',
  usageCycle: 'QUARTERLY', vatPercent: '18', paymentTermsDays: '30', billingContactName: '', billingEmail: '', firstInvoice: true, issueNow: false,
};

/** After onboarding: records the contract, then prepares (and issues) the first invoice. Returns what was done, in words. */
export async function applyOnboardBilling(tenantId: number, f: OnboardBillingValue): Promise<{ text: string; invoiceId?: number }> {
  if (!f.enabled) return { text: '' };
  await api<Contract>(`/api/platform/billing/contracts/${tenantId}`, { ...platform, method: 'PUT', body: {
    reference: f.reference || null, startDate: f.startDate, setupFee: Number(f.setupFee), annualFee: Number(f.annualFee), studentFee: Number(f.studentFee),
    applicationFee: Number(f.applicationFee), applicationPercent: Number(f.applicationPercent), usageCycle: f.usageCycle, vatPercent: Number(f.vatPercent),
    paymentTermsDays: Number(f.paymentTermsDays), billingContactName: f.billingContactName || null, billingEmail: f.billingEmail || null } });
  if (!f.firstInvoice || !(Number(f.setupFee) > 0 || Number(f.annualFee) > 0)) return { text: tr('The contract is recorded. CIMS prepares its invoices as they fall due.') };
  let v = await api<InvoiceView>('/api/platform/billing/invoices', { ...platform, method: 'POST', body: { tenantId, kind: 'LICENCE' } });
  if (f.issueNow) {
    v = await api<InvoiceView>(`/api/platform/billing/invoices/${v.invoice.id}/issue`, { ...platform, method: 'POST' });
    return { text: tr(`Invoice ${v.invoice.invoiceNo} for TZS ${tzs(v.invoice.total)} was issued and emailed to the institution.`), invoiceId: v.invoice.id };
  }
  return { text: tr(`A draft invoice for TZS ${tzs(v.invoice.total)} is ready to check and issue.`), invoiceId: v.invoice.id };
}
