package tz.co.msingi.cims.console.books;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.common.web.UploadedFile;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * b485: Msingi's own books (Console › Billing › Cash book). Double entry: every entry's debits equal its credits. An entry is never
 * changed or deleted; a mistake is reversed by an opposite entry. Each bank, cash or mobile money account has a cash book with a running
 * balance, and its month is reconciled with the statement; a month reconciled with no difference takes no more entries on that account.
 * Institutions' payments recorded in Billing are posted here with one click, once each.
 */
@Service
@RequiredArgsConstructor
public class MsingiCashBookService {

    static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");
    static final Set<String> KINDS = Set.of("ASSET", "LIABILITY", "EQUITY", "INCOME", "EXPENSE");
    static final Set<String> ENTRY_KINDS = Set.of("CAPITAL", "EXPENSE", "DRAWINGS", "RECEIPT", "TRANSFER", "GENERAL");
    static final int MAX_FILE = 5 * 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final PlatformAuditService audit;

    public record Account(Long id, String code, String name, String kind, boolean cash, boolean active, String note, BigDecimal balance) {
    }

    public record AccountRequest(String code, String name, String kind, Boolean cash, Boolean active, String note) {
    }

    public record LineInput(Long accountId, BigDecimal debit, BigDecimal credit, String memo) {
    }

    public record EntryRequest(LocalDate date, String description, String reference, String kind, List<LineInput> lines) {
    }

    public record Line(Long accountId, String accountCode, String accountName, BigDecimal debit, BigDecimal credit, String memo) {
    }

    public record Entry(Long id, String entryNo, LocalDate date, String description, String reference, String kind, BigDecimal amount,
                        List<Line> lines, String attachmentName, Long billingPaymentId, String reverses, String reversedBy,
                        String reversedReason, String postedBy, OffsetDateTime postedAt) {
    }

    public record CashRow(Long entryId, String entryNo, LocalDate date, String description, String reference, BigDecimal moneyIn,
                          BigDecimal moneyOut, BigDecimal balance) {
    }

    public record CashBook(Account account, LocalDate from, LocalDate to, BigDecimal opening, List<CashRow> rows, BigDecimal moneyIn,
                           BigDecimal moneyOut, BigDecimal closing, List<Reconciliation> reconciliations) {
    }

    public record TrialRow(String code, String name, String kind, BigDecimal debit, BigDecimal credit) {
    }

    public record TrialBalance(LocalDate asOf, List<TrialRow> rows, BigDecimal debit, BigDecimal credit, BigDecimal income,
                               BigDecimal expenses, BigDecimal profit) {
    }

    public record Reconciliation(Long id, LocalDate month, BigDecimal statementBalance, BigDecimal bookBalance, BigDecimal difference,
                                 String note, String doneBy, OffsetDateTime doneAt) {
    }

    public record ReconcileRequest(Long accountId, LocalDate month, BigDecimal statementBalance, String note) {
    }

    public record BillingReceipt(Long paymentId, String receiptNo, String institution, LocalDate paidOn, BigDecimal amount, String method,
                                 String reference, String kinds, String postedAs, boolean reversed) {
    }

    public record PostBillingRequest(List<Long> paymentIds, Long cashAccountId) {
    }

    public record PostBillingResult(int posted, List<String> entries) {
    }

    // ---- accounts -----------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Account> accounts() {
        return jdbc.query("""
                select a.id, a.code, a.name, a.kind, a.is_cash, a.active, a.note,
                       coalesce(sum(l.debit - l.credit), 0) as dr
                from msingi_ledger_accounts a left join msingi_journal_lines l on l.account_id = a.id
                group by a.id order by a.code""", (rs, i) -> new Account(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getBoolean(5), rs.getBoolean(6), rs.getString(7), natural(rs.getString(4), rs.getBigDecimal(8))));
    }

    /** A balance in its natural direction: assets and expenses as debits, the others as credits. */
    static BigDecimal natural(String kind, BigDecimal debitMinusCredit) {
        return "ASSET".equals(kind) || "EXPENSE".equals(kind) ? debitMinusCredit : debitMinusCredit.negate();
    }

    @Transactional
    public Account saveAccount(Long id, AccountRequest req) {
        String name = trim(req.name(), 120);
        if (name == null) throw new BusinessRuleException("NAME_NEEDED", "Give the account a name.");
        if (id == null) {
            String code = trim(req.code(), 10);
            if (code == null || !code.matches("[0-9A-Za-z-]{2,10}")) throw new BusinessRuleException("CODE", "Give a code of 2 to 10 letters or digits, for example 5700.");
            String kind = req.kind() == null ? "" : req.kind().trim().toUpperCase();
            if (!KINDS.contains(kind)) throw new BusinessRuleException("KIND", "Choose asset, liability, capital, income or expense.");
            boolean cash = Boolean.TRUE.equals(req.cash());
            if (cash && !"ASSET".equals(kind)) throw new BusinessRuleException("CASH_IS_ASSET", "A bank, cash or mobile money account is an asset.");
            if (count("select count(*) from msingi_ledger_accounts where lower(code) = lower(?)", code) > 0) {
                throw new BusinessRuleException("CODE_TAKEN", "Another account already has the code " + code + ".");
            }
            id = jdbc.queryForObject("insert into msingi_ledger_accounts (code, name, kind, is_cash, note) values (?, ?, ?, ?, ?) returning id",
                    Long.class, code, name, kind, cash, trim(req.note(), 300));
            audit.record("MSINGI_ACCOUNT_ADDED", null, "MsingiLedgerAccount", id, Map.of("code", code, "name", name, "kind", kind));
        } else {
            requireAccount(id);
            jdbc.update("update msingi_ledger_accounts set name = ?, note = ?, active = ? where id = ?", name, trim(req.note(), 300),
                    req.active() == null || req.active(), id);
            audit.record("MSINGI_ACCOUNT_CHANGED", null, "MsingiLedgerAccount", id, Map.of("name", name, "active", req.active() == null || req.active()));
        }
        Long found = id;
        return accounts().stream().filter(a -> a.id().equals(found)).findFirst().orElseThrow();
    }

    private Map<String, Object> requireAccount(Long id) {
        List<Map<String, Object>> a = jdbc.queryForList("select * from msingi_ledger_accounts where id = ?", id);
        if (a.isEmpty()) throw new NotFoundException("Account", id);
        return a.get(0);
    }

    // ---- entries ------------------------------------------------------------------------------------------------------------------

    /** Posts a balanced entry: at least two lines, debits equal credits, each line a debit or a credit. */
    @Transactional
    public Entry post(EntryRequest req) {
        String kind = req.kind() == null || req.kind().isBlank() ? "GENERAL" : req.kind().trim().toUpperCase();
        if (!ENTRY_KINDS.contains(kind)) throw new BusinessRuleException("ENTRY_KIND", "Unknown kind of entry.");
        return insert(req.date(), req.description(), req.reference(), kind, req.lines(), null, null);
    }

    private Entry insert(LocalDate date, String description, String reference, String kind, List<LineInput> lines, Long billingPaymentId,
                         Long reverses) {
        if (date == null) throw new BusinessRuleException("DATE_NEEDED", "Give the date of the entry.");
        if (date.isAfter(LocalDate.now(TZ))) throw new BusinessRuleException("FUTURE_DATE", "An entry cannot be dated in the future.");
        String desc = trim(description, 300);
        if (desc == null) throw new BusinessRuleException("DESCRIPTION_NEEDED", "Say what the entry is for.");
        if (lines == null || lines.size() < 2) throw new BusinessRuleException("TWO_LINES", "An entry needs at least two lines: what is debited and what is credited.");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
        List<Long> cashAccounts = new ArrayList<>();
        for (LineInput l : lines) {
            BigDecimal d = l.debit() == null ? BigDecimal.ZERO : l.debit(), c = l.credit() == null ? BigDecimal.ZERO : l.credit();
            if (d.signum() < 0 || c.signum() < 0) throw new BusinessRuleException("NEGATIVE", "Amounts are entered as positive numbers, as a debit or a credit.");
            if ((d.signum() > 0) == (c.signum() > 0)) throw new BusinessRuleException("DEBIT_OR_CREDIT", "Each line is either a debit or a credit, not both or neither.");
            if (d.scale() > 2 || c.scale() > 2) throw new BusinessRuleException("CENTS", "Amounts have at most two decimal places.");
            if (l.accountId() == null) throw new BusinessRuleException("ACCOUNT_NEEDED", "Choose an account on every line.");
            Map<String, Object> a = requireAccount(l.accountId());
            if (!Boolean.TRUE.equals(a.get("active"))) throw new BusinessRuleException("ACCOUNT_CLOSED", a.get("name") + " is no longer used.");
            if (Boolean.TRUE.equals(a.get("is_cash"))) cashAccounts.add(l.accountId());
            dr = dr.add(d);
            cr = cr.add(c);
        }
        if (dr.compareTo(cr) != 0) {
            throw new BusinessRuleException("NOT_BALANCED", "Debits (" + dr.toPlainString() + ") and credits (" + cr.toPlainString() + ") must be equal.");
        }
        for (Long acc : cashAccounts) {
            if (closed(acc, date)) {
                throw new BusinessRuleException("MONTH_CLOSED", requireAccount(acc).get("name") + " is reconciled for " + date.withDayOfMonth(1)
                        + " with no difference, so that month takes no more entries. Date the entry in an open month.");
            }
        }
        jdbc.queryForObject("select pg_advisory_xact_lock(4851)", Object.class);   // one entry number at a time
        String prefix = "JV-" + date.getYear() + "-";
        Integer last = jdbc.queryForObject("select coalesce(max(substring(entry_no from 9)::int), 0) from msingi_journal_entries where entry_no like ?",
                Integer.class, prefix + "%");
        String no = prefix + String.format("%04d", (last == null ? 0 : last) + 1);
        Long id = jdbc.queryForObject("""
                insert into msingi_journal_entries (entry_no, entry_date, description, reference, kind, billing_payment_id, reverses_id, posted_by_name)
                values (?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class, no, date, desc, trim(reference, 80), kind, billingPaymentId, reverses,
                CurrentUser.platformName());
        for (LineInput l : lines) {
            jdbc.update("insert into msingi_journal_lines (entry_id, account_id, debit, credit, memo) values (?, ?, ?, ?, ?)", id, l.accountId(),
                    l.debit() == null ? BigDecimal.ZERO : l.debit(), l.credit() == null ? BigDecimal.ZERO : l.credit(), trim(l.memo(), 200));
        }
        audit.record("MSINGI_ENTRY_POSTED", null, "MsingiJournalEntry", id, Map.of("entryNo", no, "kind", kind, "amount", dr.toPlainString(),
                "description", desc));
        return entry(id);
    }

    private boolean closed(Long accountId, LocalDate date) {
        return count("select count(*) from msingi_reconciliations where account_id = ? and month = ? and difference = 0", accountId,
                date.withDayOfMonth(1)) > 0;
    }

    @Transactional(readOnly = true)
    public Entry entry(Long id) {
        List<Entry> e = entries("e.id = ?", List.of(id), 1);
        if (e.isEmpty()) throw new NotFoundException("Entry", id);
        return e.get(0);
    }

    /** The entries of a period, newest first; with {@code q}, those whose number, description or reference contains it. */
    @Transactional(readOnly = true)
    public List<Entry> entries(LocalDate from, LocalDate to, String q) {
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder("true");
        if (from != null) { where.append(" and e.entry_date >= ?"); args.add(from); }
        if (to != null) { where.append(" and e.entry_date <= ?"); args.add(to); }
        if (q != null && !q.isBlank()) {
            where.append(" and (e.entry_no ilike ? or e.description ilike ? or coalesce(e.reference, '') ilike ?)");
            String like = "%" + q.trim() + "%";
            args.add(like); args.add(like); args.add(like);
        }
        return entries(where.toString(), args, 500);
    }

    private List<Entry> entries(String where, List<Object> args, int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select e.id, e.entry_no, e.entry_date, e.description, e.reference, e.kind, e.attachment_name, e.billing_payment_id,
                       r.entry_no as reverses, rb.entry_no as reversed_by, e.reversed_reason, e.posted_by_name, e.created_at
                from msingi_journal_entries e left join msingi_journal_entries r on r.id = e.reverses_id
                left join msingi_journal_entries rb on rb.id = e.reversed_by_id
                where """ + " " + where + " order by e.entry_date desc, e.id desc limit " + limit, args.toArray());
        if (rows.isEmpty()) return List.of();
        List<Long> ids = rows.stream().map(r -> ((Number) r.get("id")).longValue()).toList();
        Map<Long, List<Line>> lines = new HashMap<>();
        jdbc.query("""
                select l.entry_id, a.id, a.code, a.name, l.debit, l.credit, l.memo from msingi_journal_lines l
                join msingi_ledger_accounts a on a.id = l.account_id where l.entry_id = any(?) order by l.entry_id, l.debit desc, l.id""",
                rs -> {
                    lines.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new Line(rs.getLong(2), rs.getString(3), rs.getString(4),
                            rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getString(7)));
                }, (Object) ids.toArray(new Long[0]));
        return rows.stream().map(r -> {
            Long id = ((Number) r.get("id")).longValue();
            List<Line> ls = lines.getOrDefault(id, List.of());
            BigDecimal amount = ls.stream().map(Line::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new Entry(id, (String) r.get("entry_no"), ((java.sql.Date) r.get("entry_date")).toLocalDate(), (String) r.get("description"),
                    (String) r.get("reference"), (String) r.get("kind"), amount, ls, (String) r.get("attachment_name"),
                    r.get("billing_payment_id") == null ? null : ((Number) r.get("billing_payment_id")).longValue(), (String) r.get("reverses"),
                    (String) r.get("reversed_by"), (String) r.get("reversed_reason"), (String) r.get("posted_by_name"),
                    ((java.sql.Timestamp) r.get("created_at")).toInstant().atZone(TZ).toOffsetDateTime());
        }).toList();
    }

    /** Reverses an entry with an opposite one dated {@code date} (today when not given); the entry itself stays as it was. */
    @Transactional
    public Entry reverse(Long id, LocalDate date, String reason) {
        Entry e = entry(id);
        String why = trim(reason, 300);
        if (why == null) throw new BusinessRuleException("REASON_NEEDED", "Say why the entry is reversed.");
        if (e.reversedBy() != null) throw new BusinessRuleException("ALREADY_REVERSED", e.entryNo() + " is already reversed by " + e.reversedBy() + ".");
        if (e.reverses() != null) throw new BusinessRuleException("IS_A_REVERSAL", e.entryNo() + " is itself a reversal; post the right entry instead.");
        List<LineInput> opposite = e.lines().stream().map(l -> new LineInput(l.accountId(), l.credit(), l.debit(), l.memo())).toList();
        Entry r = insert(date == null ? LocalDate.now(TZ) : date, "Reversal of " + e.entryNo() + ": " + why, e.reference(), "REVERSAL", opposite,
                null, id);
        jdbc.update("update msingi_journal_entries set reversed_by_id = ?, reversed_reason = ?, billing_payment_id = null where id = ?", r.id(), why, id);
        audit.record("MSINGI_ENTRY_REVERSED", null, "MsingiJournalEntry", id, Map.of("entryNo", e.entryNo(), "by", r.entryNo(), "reason", why));
        return entry(id);
    }

    /** Attaches the receipt, invoice or statement to an entry (PDF, JPEG or PNG, up to 5 MB); a new file replaces the old. */
    @Transactional
    public Entry attach(Long id, org.springframework.web.multipart.MultipartFile file) {
        Entry e = entry(id);
        UploadedFile f = UploadedFile.read(file, MAX_FILE, UploadedFile.Allowed.PDF_OR_IMAGE);
        jdbc.update("update msingi_journal_entries set attachment_name = ?, attachment_type = ?, attachment_data = ? where id = ?",
                f.fileName(), f.contentType(), f.data(), id);
        audit.record("MSINGI_ENTRY_ATTACHED", null, "MsingiJournalEntry", id, Map.of("entryNo", e.entryNo(), "file", f.fileName()));
        return entry(id);
    }

    public record Attachment(String name, String type, byte[] data) {
    }

    @Transactional(readOnly = true)
    public Attachment attachment(Long id) {
        List<Attachment> a = jdbc.query("select attachment_name, attachment_type, attachment_data from msingi_journal_entries where id = ? and attachment_data is not null",
                (rs, i) -> new Attachment(rs.getString(1), rs.getString(2), rs.getBytes(3)), id);
        if (a.isEmpty()) throw new NotFoundException("No file is attached to this entry.");
        return a.get(0);
    }

    // ---- cash book, trial balance, reconciliation --------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public CashBook cashBook(Long accountId, LocalDate from, LocalDate to) {
        Map<String, Object> a = requireAccount(accountId);
        if (!Boolean.TRUE.equals(a.get("is_cash"))) throw new BusinessRuleException("NOT_CASH", a.get("name") + " is not a bank, cash or mobile money account.");
        LocalDate today = LocalDate.now(TZ);
        LocalDate f = from == null ? today.withDayOfMonth(1) : from, t = to == null ? today : to;
        BigDecimal opening = jdbc.queryForObject("""
                select coalesce(sum(l.debit - l.credit), 0) from msingi_journal_lines l join msingi_journal_entries e on e.id = l.entry_id
                where l.account_id = ? and e.entry_date < ?""", BigDecimal.class, accountId, f);
        List<CashRow> rows = new ArrayList<>();
        BigDecimal[] run = {opening};
        jdbc.query("""
                select e.id, e.entry_no, e.entry_date, e.description, e.reference, sum(l.debit), sum(l.credit)
                from msingi_journal_lines l join msingi_journal_entries e on e.id = l.entry_id
                where l.account_id = ? and e.entry_date between ? and ?
                group by e.id order by e.entry_date, e.id""", rs -> {
            BigDecimal in = rs.getBigDecimal(6), out = rs.getBigDecimal(7);
            run[0] = run[0].add(in).subtract(out);
            rows.add(new CashRow(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getString(4), rs.getString(5), in, out, run[0]));
        }, accountId, f, t);
        BigDecimal in = rows.stream().map(CashRow::moneyIn).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal out = rows.stream().map(CashRow::moneyOut).reduce(BigDecimal.ZERO, BigDecimal::add);
        Account acc = accounts().stream().filter(x -> x.id().equals(accountId)).findFirst().orElseThrow();
        return new CashBook(acc, f, t, opening, rows, in, out, run[0], reconciliations(accountId));
    }

    @Transactional(readOnly = true)
    public TrialBalance trialBalance(LocalDate asOf) {
        LocalDate d = asOf == null ? LocalDate.now(TZ) : asOf;
        List<TrialRow> rows = jdbc.query("""
                select a.code, a.name, a.kind, coalesce(sum(l.debit - l.credit), 0)
                from msingi_ledger_accounts a join msingi_journal_lines l on l.account_id = a.id
                join msingi_journal_entries e on e.id = l.entry_id and e.entry_date <= ?
                group by a.id having coalesce(sum(l.debit - l.credit), 0) <> 0 order by a.code""", (rs, i) -> {
            BigDecimal b = rs.getBigDecimal(4);
            return new TrialRow(rs.getString(1), rs.getString(2), rs.getString(3), b.signum() > 0 ? b : BigDecimal.ZERO,
                    b.signum() < 0 ? b.negate() : BigDecimal.ZERO);
        }, d);
        BigDecimal dr = rows.stream().map(TrialRow::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cr = rows.stream().map(TrialRow::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal income = rows.stream().filter(r -> "INCOME".equals(r.kind())).map(r -> r.credit().subtract(r.debit())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal expenses = rows.stream().filter(r -> "EXPENSE".equals(r.kind())).map(r -> r.debit().subtract(r.credit())).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new TrialBalance(d, rows, dr, cr, income, expenses, income.subtract(expenses));
    }

    private List<Reconciliation> reconciliations(Long accountId) {
        return jdbc.query("""
                select id, month, statement_balance, book_balance, difference, note, done_by_name, created_at from msingi_reconciliations
                where account_id = ? order by month desc""", (rs, i) -> new Reconciliation(rs.getLong(1), rs.getDate(2).toLocalDate(),
                rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getString(6), rs.getString(7),
                rs.getObject(8, OffsetDateTime.class)), accountId);
    }

    /**
     * Compares the account's balance at the end of a month with the statement's closing balance. With a difference, the note says what
     * explains it and the month can be done again later; with none, the month is closed to new entries on the account.
     */
    @Transactional
    public CashBook reconcile(ReconcileRequest req) {
        if (req.accountId() == null || req.month() == null || req.statementBalance() == null) {
            throw new BusinessRuleException("RECONCILE_INPUT", "Choose the account and month, and give the statement's closing balance.");
        }
        Map<String, Object> a = requireAccount(req.accountId());
        if (!Boolean.TRUE.equals(a.get("is_cash"))) throw new BusinessRuleException("NOT_CASH", a.get("name") + " is not a bank, cash or mobile money account.");
        LocalDate month = req.month().withDayOfMonth(1), end = month.plusMonths(1).minusDays(1);
        if (end.isAfter(LocalDate.now(TZ))) throw new BusinessRuleException("MONTH_NOT_OVER", "Reconcile a month once it has ended and its statement is out.");
        if (closed(req.accountId(), month)) throw new BusinessRuleException("ALREADY_RECONCILED", "That month is already reconciled with no difference.");
        BigDecimal book = jdbc.queryForObject("""
                select coalesce(sum(l.debit - l.credit), 0) from msingi_journal_lines l join msingi_journal_entries e on e.id = l.entry_id
                where l.account_id = ? and e.entry_date <= ?""", BigDecimal.class, req.accountId(), end);
        BigDecimal diff = req.statementBalance().subtract(book);
        String note = trim(req.note(), 500);
        if (diff.signum() != 0 && note == null) {
            throw new BusinessRuleException("EXPLAIN_DIFFERENCE", "The statement shows " + req.statementBalance().toPlainString() + " and the book "
                    + book.toPlainString() + ": post what is missing (charges, payments not yet recorded) or say in the note what explains the difference.");
        }
        jdbc.update("""
                insert into msingi_reconciliations (account_id, month, statement_balance, book_balance, difference, note, done_by_name)
                values (?, ?, ?, ?, ?, ?, ?)
                on conflict (account_id, month) do update set statement_balance = excluded.statement_balance, book_balance = excluded.book_balance,
                  difference = excluded.difference, note = excluded.note, done_by_name = excluded.done_by_name, created_at = now()""",
                req.accountId(), month, req.statementBalance(), book, diff, note, CurrentUser.platformName());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("account", a.get("code"));
        details.put("month", month.toString());
        details.put("statement", req.statementBalance().toPlainString());
        details.put("book", book.toPlainString());
        details.put("difference", diff.toPlainString());
        audit.record("MSINGI_ACCOUNT_RECONCILED", null, "MsingiLedgerAccount", req.accountId(), details);
        return cashBook(req.accountId(), month, end);
    }

    // ---- institutions' payments from Billing ---------------------------------------------------------------------------------------

    /** Institutions' payments recorded in Billing: those not yet in the books first, then those posted (and any reversed since). */
    @Transactional(readOnly = true)
    public List<BillingReceipt> billingReceipts() {
        return jdbc.query("""
                select p.id, p.receipt_no, t.name, (p.paid_at at time zone 'Africa/Dar_es_Salaam')::date, p.amount, p.method, p.reference,
                       (select string_agg(distinct i.kind, ',') from billing_allocations al join billing_invoices i on i.id = al.invoice_id
                        where al.payment_id = p.id) as kinds,
                       e.entry_no, p.status = 'REVERSED'
                from billing_payments p join tenants t on t.id = p.tenant_id
                left join msingi_journal_entries e on e.billing_payment_id = p.id
                where p.status = 'RECEIVED' or e.id is not null
                order by (e.id is null) desc, p.paid_at desc limit 300""", (rs, i) -> new BillingReceipt(rs.getLong(1), rs.getString(2),
                rs.getString(3), rs.getDate(4).toLocalDate(), rs.getBigDecimal(5), rs.getString(6), rs.getString(7), rs.getString(8),
                rs.getString(9), rs.getBoolean(10)));
    }

    /**
     * Posts institutions' payments: debit the cash account they were paid into, credit income by what they paid for (SMS bundles to
     * SMS bundles sold, services to other services, the rest to licence and set-up fees). Each payment is posted once.
     */
    @Transactional
    public PostBillingResult postBilling(PostBillingRequest req) {
        if (req.paymentIds() == null || req.paymentIds().isEmpty()) throw new BusinessRuleException("NOTHING_CHOSEN", "Choose the payments to post.");
        if (req.cashAccountId() == null) throw new BusinessRuleException("ACCOUNT_NEEDED", "Choose the account the payments were paid into.");
        Map<String, Object> cash = requireAccount(req.cashAccountId());
        if (!Boolean.TRUE.equals(cash.get("is_cash"))) throw new BusinessRuleException("NOT_CASH", cash.get("name") + " is not a bank, cash or mobile money account.");
        Map<String, Long> income = new HashMap<>();
        jdbc.query("select code, id from msingi_ledger_accounts where code in ('4000', '4100', '4200')", rs -> {
            income.put(rs.getString(1), rs.getLong(2));
        });
        List<String> made = new ArrayList<>();
        for (BillingReceipt p : billingReceipts()) {
            if (!req.paymentIds().contains(p.paymentId())) continue;
            if (p.postedAs() != null || p.reversed()) continue;
            String kinds = p.kinds() == null ? "" : p.kinds();
            String code = kinds.equals("SMS") ? "4100" : kinds.equals("SERVICE") ? "4200" : "4000";
            Long incomeId = income.get(code);
            if (incomeId == null) throw new BusinessRuleException("NO_INCOME_ACCOUNT", "The income account " + code + " is missing.");
            Entry e = insert(p.paidOn(), "Payment from " + p.institution() + ", receipt " + p.receiptNo(), p.reference() == null ? p.receiptNo() : p.reference(),
                    "BILLING", List.of(new LineInput(req.cashAccountId(), p.amount(), null, p.receiptNo()),
                            new LineInput(incomeId, null, p.amount(), p.institution())), p.paymentId(), null);
            made.add(e.entryNo());
        }
        return new PostBillingResult(made.size(), made);
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
