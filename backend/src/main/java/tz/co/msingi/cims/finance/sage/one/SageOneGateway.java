package tz.co.msingi.cims.finance.sage.one;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Sage One, the South African edition of Sage Business Cloud Accounting (b413), through its API 2.0.0: the calls CIMS needs to send
 * a college's fees, receipts and adjustments as documents. Each call signs in as the college's Sage One user; Msingi's API key goes
 * on every call. A call Sage One refuses throws {@link Refused}; one that gets no answer throws {@link Unreachable}.
 */
public interface SageOneGateway {

    /** The Sage One user the college connects with, and (once chosen) its company. */
    record Login(String username, String password, Long companyId) {
    }

    record Named(long id, String name) {
    }

    record Line(long accountId, String description, BigDecimal amount, Long taxTypeId) {
    }

    /** An invoice or a credit note: lines posted to general-ledger accounts, amounts positive. */
    record Document(long customerId, LocalDate date, String reference, String description, List<Line> lines) {
    }

    record Receipt(long customerId, long bankAccountId, LocalDate date, String reference, String description, BigDecimal total) {
    }

    boolean isSimulated();

    List<Named> companies(Login login);

    List<Named> accounts(Login login);

    List<Named> bankAccounts(Login login);

    List<Named> taxTypes(Login login);

    /** Every customer of the company, by name, for finding those already there. */
    List<Named> customers(Login login);

    long saveCustomer(Login login, String name, String mobile, String email);

    long saveInvoice(Login login, Document d);

    /** A credit note (Sage One calls it a customer return). */
    long saveCreditNote(Login login, Document d);

    long saveReceipt(Login login, Receipt r);

    /** Sage One answered and refused: nothing was saved, so sending again is safe once the cause is fixed. */
    class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }

    /** No answer came: Sage One may or may not have saved it. */
    class Unreachable extends RuntimeException {
        public Unreachable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
