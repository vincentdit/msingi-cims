package tz.co.msingi.cims.finance.service;

import tz.co.msingi.cims.finance.domain.Invoice;

/** Published (within the transaction) when an invoice is raised; after it commits, the payer's credit is used on it (b196). */
public record InvoiceCreatedEvent(Long tenantId, Invoice.PayerType payerType, Long payerId, Long invoiceId) {
}
