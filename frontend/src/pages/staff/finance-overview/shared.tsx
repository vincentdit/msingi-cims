// Shared by the FinanceOverviewPages pages (split from FinanceOverviewPages.tsx in b419, review R-10).
import { formatTzs } from '../../../api/client';

export const staff = { realm: 'staff' as const };

export const BURSAR = ['INSTITUTION_ADMIN', 'BURSAR'];

export const BURSARY = ['INSTITUTION_ADMIN', 'BURSAR', 'ACCOUNTANT'];

export const pct = (n?: number | null) => (n == null ? '—' : `${Number(n).toLocaleString('en-GB', { maximumFractionDigits: 1 })}%`);

export const today = () => new Date(Date.now() + 3 * 3600_000).toISOString().slice(0, 10);

// ============================================================ sponsors (BP-17, FR-FIN-09)

export interface SponsorRow { id: number; code: string; name: string; kind: string; contactName?: string; contactPhone?: string; contactEmail?: string; address?: string; active: boolean;
  students: number; invoiced: number; paid: number; balance: number }

export const KIND_LABEL: Record<string, string> = { GOVERNMENT: 'Government', LOAN_BOARD: 'Loans board', COMPANY: 'Company', NGO: 'NGO', RELIGIOUS: 'Religious body', OTHER: 'Other' };

// ============================================================ waivers and refunds (FR-FIN-08/10)

export interface Adjustment {
  id: number; adjustmentNo: string; kind: AdjKind; schemeName?: string; studentId: number; registrationNo: string; studentName: string; invoiceNo?: string; amount: number;
  reason: string; evidenceRef: string; status: 'PENDING' | 'ENDORSED' | 'FEE_DUE' | 'APPROVED' | 'REJECTED' | 'PAID'; needsSecondLevel: boolean; requestedByName: string; requestedAt: string;
  firstByName?: string; firstAt?: string; secondByName?: string; secondAt?: string; decisionNote?: string; documentNo?: string; paidReference?: string; paidAt?: string;
  waitingFor?: string; canApprove: boolean; canReject: boolean; canMarkPaid: boolean;
  /** Raised by CIMS itself after a status change or a hostel bed change, check-out or cancellation. */
  origin?: 'STATUS_CHANGE' | 'HOSTEL_CHANGE' | 'HOSTEL_CHECKOUT' | 'HOSTEL_CANCEL' | 'CLEARANCE';
  /** A payment transfer: the receipt moved and the invoice it goes to. */
  receiptNo?: string; targetInvoiceNo?: string; targetPayerName?: string;
  /** b245: the request fee invoiced once approved; the request is applied when it is paid. */
  fee?: number; feeInvoiceNo?: string; feeControlNo?: string; feePaid: boolean; applyError?: string; canApplyNow: boolean;
  feePayerType?: 'STUDENT' | 'SPONSOR' | 'CUSTOMER'; feePayerName?: string;
}

export type AdjKind = 'WAIVER' | 'REFUND' | 'DISCOUNT' | 'SCHOLARSHIP' | 'WRITE_OFF' | 'TRANSFER';

export const KIND_NAME: Record<AdjKind, string> = { WAIVER: 'Waiver', REFUND: 'Refund', DISCOUNT: 'Discount', SCHOLARSHIP: 'Scholarship', WRITE_OFF: 'Write-off', TRANSFER: 'Payment transfer' };

export interface Scheme { id: number; code: string; name: string; kind: 'DISCOUNT' | 'SCHOLARSHIP'; basis: 'PERCENT' | 'FIXED'; value: number; feeCategory?: string; description?: string; active: boolean }

export const schemeText = (x: Scheme) => `${x.basis === 'PERCENT' ? `${x.value}%` : formatTzs(x.value)} of ${x.feeCategory ? `${x.feeCategory.toLowerCase()} fees` : 'the invoice'}`;

export type FinanceSettings = { approvalThreshold: number; payerInvoiceRequired?: boolean };
