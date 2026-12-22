package tz.co.msingi.cims.finance.sage;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Sage accounting (b386): the college's fees, receipts, adjustments and refunds as Sage sees them. The bursary maps fee items, the ways
 * money comes in and the kinds of adjustment to accounts in its Sage chart of accounts; an export then takes everything new or changed
 * since the last export, up to a day that has ended, and keeps what it sent, so nothing is sent twice and a later change (an invoice
 * cancelled or reduced, a payment moved to another payer) goes as a correction. Opening balances brought into CIMS are left out: Sage
 * already has them. A sponsor's payment is credited to the students it pays for.
 */
@Service
@RequiredArgsConstructor
public class SageService {

    static final ZoneId EAT = ZoneId.of("Africa/Dar_es_Salaam");
    static final List<String> BANKS = List.of("GEPG", "COLLECTION", "BANK", "REFUND");
    static final List<String> RECEIVED = List.of("GEPG", "COLLECTION", "BANK");
    static final List<String> ADJUSTMENTS = List.of("WAIVER", "DISCOUNT", "SCHOLARSHIP", "WRITE_OFF");
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("GEPG", "GePG collections"), Map.entry("COLLECTION", "Mobile money and bank collections"),
            Map.entry("BANK", "Payments recorded from bank statements"), Map.entry("REFUND", "Refunds paid out (from)"),
            Map.entry("WAIVER", "Waivers"), Map.entry("DISCOUNT", "Discounts"), Map.entry("SCHOLARSHIP", "Scholarships"),
            Map.entry("WRITE_OFF", "Bad debts written off"));
    private static final Pattern ACCOUNT = Pattern.compile("[A-Za-z0-9./\\-]{1,30}");

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final ObjectMapper mapper;

    // ------------------------------------------------------------------ records

    public record Settings(String product, LocalDate startDate, int fyStartMonth, String debtorsAccount, String revenueAccount, String codeMode,
                           int codeDigits, String customerGroup) {
    }

    public record Mapping(String kind, String item, String label, String account) {
    }

    public record Setup(Settings settings, String updatedByName, OffsetDateTime updatedAt, List<Mapping> fees, List<Mapping> banks,
                        List<Mapping> adjustments, LocalDate lastUpTo, int customers, List<Mapping> bankCodes) {
    }

    public record SaveRequest(Settings settings, List<Mapping> accounts) {
    }

    /** One line of a document: a GL account and the amount on it, positive for a debit. The customer takes the opposite. */
    public record DocLine(String account, String item, BigDecimal amount) {
    }

    public record Document(String type, String kind, long sourceId, LocalDate date, LocalDate originalDate, String reference, String payerType,
                           long payerId, String customerCode, String customerName, String description, List<DocLine> lines) {
        /** What the customer's account moves by, positive for a debit (an invoice, a refund). */
        public BigDecimal customerAmount() {
            return lines.stream().map(DocLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add).negate();
        }
    }

    public record JournalLine(String account, String label, BigDecimal debit, BigDecimal credit) {
    }

    public record JournalDay(LocalDate date, String reference, List<JournalLine> lines) {
    }

    public record Customer(String code, String name, String payerType, long payerId, String registrationNo, String phone, String email, boolean isNew) {
    }

    public record Preview(LocalDate upTo, LocalDate previousUpTo, String product, List<JournalDay> days, Map<String, Integer> counts, BigDecimal billed,
                          BigDecimal received, int newCustomers, List<Document> documents, List<String> problems, List<String> warnings,
                          List<String> notes) {
    }

    public record ExportRow(Long id, String exportNo, String product, LocalDate upTo, int documents, int newCustomers, BigDecimal billed,
                            BigDecimal received, String exportedByName, OffsetDateTime exportedAt) {
    }

    /** A built export: what it holds, the customers it names and the rows that record it as sent. */
    record Built(Preview preview, List<Document> documents, List<Customer> customers, List<Sent> sent) {
    }

    record Sent(String kind, long sourceId, String payerType, long payerId, String account, BigDecimal amount) {
    }

    private record Fact(String kind, long sourceId, String payerType, long payerId, String account, String item, BigDecimal amount, LocalDate date,
                        String reference, String description) {
    }

    private record Key(String kind, long sourceId, String payerType, long payerId, String account) {
    }

    // ------------------------------------------------------------------ set-up

    @Transactional(readOnly = true)
    public Setup setup() {
        Settings s = settings();
        Map<String, String> map = accounts();
        List<Mapping> fees = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        jdbc.query("select upper(code), name from fee_items order by active desc, name", rs -> {
            if (seen.add(rs.getString(1))) fees.add(new Mapping("FEE", rs.getString(1), rs.getString(2), map.get("FEE:" + rs.getString(1))));
        });
        // codes billed without a fee item of their own (OTHER, APPLICATION, …)
        jdbc.query("select distinct upper(fee_item_code) from invoice_lines where fee_item_code <> 'OPENING_BALANCE' order by 1", rs -> {
            if (seen.add(rs.getString(1))) fees.add(new Mapping("FEE", rs.getString(1), rs.getString(1), map.get("FEE:" + rs.getString(1))));
        });
        // b448: a private institution collects no GePG payments, so it maps no GePG account (one already set stays shown)
        boolean gepg = "PUBLIC".equals(jdbc.query("select ownership from tenants where id = ?", rs -> rs.next() ? rs.getString(1) : null,
                tz.co.msingi.cims.platform.tenancy.TenantContext.requireTenantId()));
        java.util.function.Predicate<String> shown = k -> gepg || !"GEPG".equals(k);
        List<Mapping> banks = BANKS.stream().filter(k -> shown.test(k) || map.get("BANK:" + k) != null)
                .map(k -> new Mapping("BANK", k, LABELS.get(k), map.get("BANK:" + k))).toList();
        List<Mapping> adj = ADJUSTMENTS.stream().map(k -> new Mapping("ADJUSTMENT", k, LABELS.get(k), map.get("ADJUSTMENT:" + k))).toList();
        // b392: Sage 300's bank code for each way money comes in, for its A/R receipt batches
        List<Mapping> codes = RECEIVED.stream().filter(k -> shown.test(k) || map.get("BANKCODE:" + k) != null)
                .map(k -> new Mapping("BANKCODE", k, LABELS.get(k), map.get("BANKCODE:" + k))).toList();
        var who = jdbc.query("select updated_by_name, updated_at from sage_settings", (rs, i) -> new Object[]{rs.getString(1), rs.getObject(2, OffsetDateTime.class)});
        Integer customers = jdbc.queryForObject("select count(*) from sage_customers", Integer.class);
        return new Setup(s, who.isEmpty() ? null : (String) who.get(0)[0], who.isEmpty() ? null : (OffsetDateTime) who.get(0)[1], fees, banks, adj,
                lastUpTo(), customers == null ? 0 : customers, codes);
    }

    @Transactional
    public Setup save(SaveRequest req) {
        Settings s = req.settings();
        if (s == null) throw new BusinessRuleException("INVALID", "Enter the settings");
        if (!Set.of("PASTEL", "SAGE300", "SBCA").contains(s.product())) throw new BusinessRuleException("INVALID", "Choose the Sage product");
        if (s.startDate() == null) throw new BusinessRuleException("INVALID", "Enter the day CIMS starts sending to Sage");
        if (s.fyStartMonth() < 1 || s.fyStartMonth() > 12) throw new BusinessRuleException("INVALID", "Choose the month the financial year starts");
        if (!Set.of("GENERATED", "REG_NO").contains(s.codeMode())) throw new BusinessRuleException("INVALID", "Choose how customer codes are made");
        if (s.codeDigits() < 3 || s.codeDigits() > 8) throw new BusinessRuleException("INVALID", "Customer code numbers have 3 to 8 digits");
        String debtors = account(s.debtorsAccount(), "the debtors account");
        if (debtors == null) throw new BusinessRuleException("INVALID", "Enter the debtors (student fees receivable) account");
        String revenue = account(s.revenueAccount(), "the default revenue account");
        LocalDate last = lastUpTo();
        Settings old = settings();
        if (last != null && old != null && !old.startDate().equals(s.startDate())) {
            throw new BusinessRuleException("STARTED", "Exports have been made from " + old.startDate() + "; the start day can no longer change");
        }
        jdbc.update("""
                insert into sage_settings (tenant_id, product, start_date, fy_start_month, debtors_account, revenue_account, code_mode, code_digits,
                                           customer_group, updated_by_name, updated_at)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                on conflict (tenant_id) do update set product = excluded.product, start_date = excluded.start_date, fy_start_month = excluded.fy_start_month,
                    debtors_account = excluded.debtors_account, revenue_account = excluded.revenue_account, code_mode = excluded.code_mode,
                    code_digits = excluded.code_digits, customer_group = excluded.customer_group, updated_by_name = excluded.updated_by_name, updated_at = now()""",
                s.product(), s.startDate(), s.fyStartMonth(), debtors, revenue, s.codeMode(), s.codeDigits(), blank(s.customerGroup()),
                CurrentUser.name());
        jdbc.update("delete from sage_accounts");
        Set<String> done = new HashSet<>();
        for (Mapping m : req.accounts() == null ? List.<Mapping>of() : req.accounts()) {
            if (m.kind() == null || m.item() == null) continue;
            String kind = m.kind().trim().toUpperCase();
            String item = m.item().trim().toUpperCase();
            if (!Set.of("FEE", "BANK", "ADJUSTMENT", "BANKCODE").contains(kind)) continue;
            if ("BANK".equals(kind) && !BANKS.contains(item) || "ADJUSTMENT".equals(kind) && !ADJUSTMENTS.contains(item)
                    || "BANKCODE".equals(kind) && !RECEIVED.contains(item)) continue;
            String acc = account(m.account(), "the account for " + item);
            if (acc == null || !done.add(kind + ":" + item)) continue;
            jdbc.update("insert into sage_accounts (tenant_id, kind, item, account) values (cims_current_tenant(), ?, ?, ?)", kind, item, acc);
        }
        audit.record("SAGE_SETTINGS_SAVED", "SageSettings", null, Map.of("product", s.product(), "accounts", done.size()));
        return setup();
    }

    // ------------------------------------------------------------------ preview and export

    @Transactional(readOnly = true)
    public Preview preview(LocalDate upTo) {
        Built b = build(upTo);
        Preview p = b.preview();
        List<Document> shown = p.documents().size() > 300 ? p.documents().subList(0, 300) : p.documents();
        return new Preview(p.upTo(), p.previousUpTo(), p.product(), p.days(), p.counts(), p.billed(), p.received(), p.newCustomers(), shown,
                p.problems(), p.warnings(), p.notes());
    }

    @Transactional
    public ExportRow export(LocalDate upTo) {
        jdbc.execute("select pg_advisory_xact_lock(hashtext('sage-export'), cims_current_tenant()::int)");
        Built b = build(upTo);
        Preview p = b.preview();
        if (!p.problems().isEmpty()) throw new BusinessRuleException("CANNOT_EXPORT", String.join(" ", p.problems()));
        Integer n = jdbc.queryForObject("select count(*) from sage_exports", Integer.class);
        String no = "SAGE-" + upTo.getYear() + "-" + String.format("%04d", (n == null ? 0 : n) + 1);
        Long id = jdbc.queryForObject("""
                insert into sage_exports (tenant_id, export_no, product, up_to, documents, document_count, new_customers, billed, received, exported_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?) returning id""", Long.class,
                no, p.product(), upTo, json(b.documents()), b.documents().size(), p.newCustomers(), p.billed(), p.received(), CurrentUser.name());
        for (Customer c : b.customers()) {
            if (!c.isNew()) continue;
            jdbc.update("""
                    insert into sage_customers (tenant_id, payer_type, payer_id, code, name, export_id)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?)""", c.payerType(), c.payerId(), c.code(), cut(c.name(), 200), id);
        }
        jdbc.batchUpdate("""
                insert into sage_sent (tenant_id, export_id, kind, source_id, payer_type, payer_id, account, amount)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?)""", b.sent().stream()
                .map(x -> new Object[]{id, x.kind(), x.sourceId(), x.payerType(), x.payerId(), x.account(), x.amount()}).toList());
        audit.record("SAGE_EXPORTED", "SageExport", id, Map.of("no", no, "upTo", upTo.toString(), "documents", b.documents().size(),
                "billed", p.billed(), "received", p.received()));
        return list().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<ExportRow> list() {
        return jdbc.query("""
                select id, export_no, product, up_to, document_count, new_customers, billed, received, exported_by_name, exported_at
                from sage_exports order by id desc limit 200""", (rs, i) -> new ExportRow(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getObject(4, LocalDate.class), rs.getInt(5), rs.getInt(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getString(9),
                rs.getObject(10, OffsetDateTime.class)));
    }

    /** A past export as it was made, for its files. */
    @Transactional(readOnly = true)
    public Stored stored(Long id) {
        var rows = jdbc.query("select export_no, product, up_to, documents::text from sage_exports where id = ?", (rs, i) -> new Object[]{
                rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4)}, id);
        if (rows.isEmpty()) throw new BusinessRuleException("NOT_FOUND", "No such export");
        List<Document> docs;
        try {
            docs = mapper.readValue((String) rows.get(0)[3], new TypeReference<>() {
            });
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
        Settings s = settings();
        List<Customer> customers = customerRows("where c.export_id = ?", true, id);
        return new Stored((String) rows.get(0)[0], (String) rows.get(0)[1], (LocalDate) rows.get(0)[2], s, docs, customers, bankCodes());
    }

    /** Every customer CIMS has given a code, for a first load of Sage's customer list. */
    @Transactional(readOnly = true)
    public List<Customer> allCustomers() {
        return customerRows("", false);
    }

    public record Stored(String exportNo, String product, LocalDate upTo, Settings settings, List<Document> documents, List<Customer> customers,
                         Map<String, String> bankCodes) {
        public List<JournalDay> days() {
            return journal(documents, settings.debtorsAccount());
        }
    }

    // ------------------------------------------------------------------ building

    Built build(LocalDate upTo) {
        Settings s = settings();
        if (s == null) throw new BusinessRuleException("SAGE_NOT_SET_UP", "Set up the Sage accounts first");
        if (upTo == null) throw new BusinessRuleException("INVALID", "Choose the last day to export");
        if (!upTo.isBefore(LocalDate.now(EAT))) throw new BusinessRuleException("PERIOD_OPEN", "Export only days that have ended (up to yesterday)");
        LocalDate prev = lastUpTo();
        if (prev != null && upTo.isBefore(prev)) {
            throw new BusinessRuleException("BEFORE_LAST", "The last export went up to " + prev + "; export up to that day or later");
        }
        if (upTo.isBefore(s.startDate())) throw new BusinessRuleException("BEFORE_START", "CIMS sends to Sage from " + s.startDate());
        Map<String, String> map = accounts();
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        OffsetDateTime from = s.startDate().atStartOfDay(EAT).toOffsetDateTime();
        OffsetDateTime to = upTo.plusDays(1).atStartOfDay(EAT).toOffsetDateTime();
        List<Fact> facts = new ArrayList<>();
        Set<String> unmapped = new LinkedHashSet<>();

        // invoices: each line's amount under its fee item's account; a cancelled invoice is worth nothing
        jdbc.query("""
                select i.id, i.invoice_no, i.payer_type, i.payer_id, (i.created_at at time zone 'Africa/Dar_es_Salaam')::date, upper(l.fee_item_code),
                       coalesce(fi.name, l.description, l.fee_item_code), case when i.status in ('CANCELLED', 'CREDITED') then 0 else l.amount end,
                       i.description
                from invoices i join invoice_lines l on l.invoice_id = i.id
                left join fee_items fi on upper(fi.code) = upper(l.fee_item_code)
                where i.created_at >= ? and i.created_at < ? and coalesce(i.purpose, '') <> 'OPENING_BALANCE' and l.beneficiary_invoice_id is null
                order by i.id, l.id""", rs -> {
            String code = rs.getString(6);
            String acc = map.getOrDefault("FEE:" + code, s.revenueAccount());
            if (acc == null) {
                unmapped.add(rs.getString(7) + " (" + code + ")");
                acc = "?";
            }
            facts.add(new Fact("INVOICE", rs.getLong(1), rs.getString(3), rs.getLong(4), acc, rs.getString(7), rs.getBigDecimal(8),
                    rs.getObject(5, LocalDate.class), rs.getString(2), "Invoice " + rs.getString(2) + (rs.getString(9) == null ? "" : ": " + rs.getString(9))));
        }, from, to);
        if (!unmapped.isEmpty()) problems.add("No revenue account for: " + String.join(", ", unmapped) + ". Map them, or enter a default revenue account.");

        // money received: a sponsor's payment goes to the students it pays for; the rest stays with the payer
        Map<Long, Map<Long, BigDecimal>> sponsored = new HashMap<>();
        jdbc.query("""
                select a.payment_id, l.beneficiary_student_id, sum(a.amount)
                from payment_allocations a join invoice_lines l on l.id = a.invoice_line_id join payments p on p.id = a.payment_id
                where l.beneficiary_student_id is not null and p.source <> 'INTERNAL' and p.paid_at >= ? and p.paid_at < ? group by 1, 2""",
                rs -> {
                    sponsored.computeIfAbsent(rs.getLong(1), k -> new HashMap<>()).put(rs.getLong(2), rs.getBigDecimal(3));
                }, from, to);
        Set<String> noBank = new LinkedHashSet<>();
        jdbc.query("""
                select p.id, coalesce(p.receipt_no, p.gepg_receipt_no, p.psp_receipt_no, 'Payment ' || p.id), p.source,
                       (p.paid_at at time zone 'Africa/Dar_es_Salaam')::date, p.amount, i.payer_type, i.payer_id, i.invoice_no, p.psp_name
                from payments p join invoices i on i.id = p.invoice_id
                where p.source <> 'INTERNAL' and p.status <> 'REVERSED' and p.paid_at >= ? and p.paid_at < ?
                  and coalesce(i.purpose, '') <> 'OPENING_BALANCE' order by p.id""", rs -> {
            String source = rs.getString(3);
            String acc = map.get("BANK:" + source);
            if (acc == null) {
                noBank.add(LABELS.get(source));
                acc = "?";
            }
            long pid = rs.getLong(1);
            BigDecimal left = rs.getBigDecimal(5);
            String desc = "Paid on " + rs.getString(8) + (rs.getString(9) == null ? "" : " via " + rs.getString(9));
            LocalDate d = rs.getObject(4, LocalDate.class);
            for (var e : sponsored.getOrDefault(pid, Map.of()).entrySet()) {
                facts.add(new Fact("RECEIPT", pid, "STUDENT", e.getKey(), acc, source, e.getValue(), d, rs.getString(2), "Sponsor payment on " + rs.getString(8)));
                left = left.subtract(e.getValue());
            }
            if (left.signum() != 0) facts.add(new Fact("RECEIPT", pid, rs.getString(6), rs.getLong(7), acc, source, left, d, rs.getString(2), desc));
        }, from, to);

        // waivers, discounts, scholarships and write-offs: approved adjustments, posted as internal payments on the invoice
        jdbc.query("""
                select p.id, coalesce(p.receipt_no, 'Adjustment ' || p.id), p.channel, (p.paid_at at time zone 'Africa/Dar_es_Salaam')::date, p.amount,
                       i.payer_type, i.payer_id, i.invoice_no
                from payments p join invoices i on i.id = p.invoice_id
                where p.source = 'INTERNAL' and p.channel in ('WAIVER', 'DISCOUNT', 'SCHOLARSHIP', 'WRITE_OFF') and p.status <> 'REVERSED'
                  and p.paid_at >= ? and p.paid_at < ? and coalesce(i.purpose, '') <> 'OPENING_BALANCE' order by p.id""", rs -> {
            String kind = rs.getString(3);
            String acc = map.get("ADJUSTMENT:" + kind);
            if (acc == null) {
                noBank.add(LABELS.get(kind));
                acc = "?";
            }
            facts.add(new Fact("ADJUSTMENT", rs.getLong(1), rs.getString(6), rs.getLong(7), acc, kind, rs.getBigDecimal(5),
                    rs.getObject(4, LocalDate.class), rs.getString(2), LABELS.get(kind) + " on " + rs.getString(8)));
        }, from, to);

        // refunds paid out of the bank
        jdbc.query("""
                select id, coalesce(document_no, adjustment_no), student_id, (paid_at at time zone 'Africa/Dar_es_Salaam')::date, amount, paid_reference
                from finance_adjustments where kind = 'REFUND' and status = 'PAID' and paid_at >= ? and paid_at < ? order by id""", rs -> {
            String acc = map.getOrDefault("BANK:REFUND", map.get("BANK:BANK"));
            if (acc == null) {
                noBank.add(LABELS.get("REFUND"));
                acc = "?";
            }
            facts.add(new Fact("REFUND", rs.getLong(1), "STUDENT", rs.getLong(3), acc, "REFUND", rs.getBigDecimal(5), rs.getObject(4, LocalDate.class),
                    rs.getString(2), "Refund paid" + (rs.getString(6) == null ? "" : " (" + rs.getString(6) + ")")));
        }, from, to);
        if (!noBank.isEmpty()) problems.add("No account for: " + String.join(", ", noBank) + ". Map them under Accounts.");

        // the difference from what was sent before
        Map<Key, BigDecimal> current = new LinkedHashMap<>();
        Map<String, Fact> meta = new HashMap<>();
        for (Fact f : facts) {
            current.merge(new Key(f.kind(), f.sourceId(), f.payerType(), f.payerId(), f.account()), f.amount(), BigDecimal::add);
            meta.putIfAbsent(f.kind() + ":" + f.sourceId(), f);
        }
        Map<Key, BigDecimal> sentBefore = new HashMap<>();
        Set<String> everSent = new HashSet<>();
        Map<String, String> itemOf = new HashMap<>();
        jdbc.query("select kind, source_id, payer_type, payer_id, account, sum(amount) from sage_sent group by 1, 2, 3, 4, 5", rs -> {
            Key k = new Key(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getLong(4), rs.getString(5));
            sentBefore.put(k, rs.getBigDecimal(6));
            everSent.add(k.kind() + ":" + k.sourceId());
        });
        for (Fact f : facts) itemOf.putIfAbsent(f.kind() + ":" + f.sourceId() + ":" + f.account(), f.item());
        Map<Key, BigDecimal> delta = new LinkedHashMap<>();
        Set<Key> keys = new LinkedHashSet<>(current.keySet());
        keys.addAll(sentBefore.keySet());
        for (Key k : keys) {
            BigDecimal d = current.getOrDefault(k, BigDecimal.ZERO).subtract(sentBefore.getOrDefault(k, BigDecimal.ZERO));
            if (d.signum() != 0) delta.put(k, d);
        }

        // documents: one per source document, payer and direction
        Map<String, List<Map.Entry<Key, BigDecimal>>> grouped = new LinkedHashMap<>();
        for (var e : delta.entrySet()) {
            Key k = e.getKey();
            grouped.computeIfAbsent(k.kind() + "|" + k.sourceId() + "|" + k.payerType() + "|" + k.payerId() + "|" + e.getValue().signum(),
                    x -> new ArrayList<>()).add(e);
        }
        Map<String, Customer> customers = customers(s, grouped.values().stream().map(l -> l.get(0).getKey()).toList());
        List<Document> docs = new ArrayList<>();
        List<Sent> sent = new ArrayList<>();
        for (var entries : grouped.values()) {
            Key k0 = entries.get(0).getKey();
            boolean up = entries.get(0).getValue().signum() > 0;
            Fact f = meta.get(k0.kind() + ":" + k0.sourceId());
            String type = switch (k0.kind()) {
                case "INVOICE" -> up ? "INVOICE" : "CREDIT_NOTE";
                case "RECEIPT" -> up ? "RECEIPT" : "RECEIPT_REVERSAL";
                case "ADJUSTMENT" -> up ? "ADJUSTMENT" : "ADJUSTMENT_REVERSAL";
                default -> up ? "REFUND" : "REFUND_REVERSAL";
            };
            int glSign = "INVOICE".equals(k0.kind()) || "REFUND".equals(k0.kind()) ? -1 : 1;
            LocalDate original = f == null ? upTo : f.date();
            boolean fresh = !everSent.contains(k0.kind() + ":" + k0.sourceId());
            LocalDate date = fresh && (prev == null || original.isAfter(prev)) ? original : upTo;
            String desc = f == null ? type : f.description();
            if (!fresh) desc = "Correction: " + desc;
            else if (!date.equals(original)) desc = desc + " (dated " + original + ")";
            List<DocLine> lines = new ArrayList<>();
            for (var e : entries) {
                Key k = e.getKey();
                lines.add(new DocLine(k.account(), itemOf.getOrDefault(k.kind() + ":" + k.sourceId() + ":" + k.account(), k0.kind()),
                        e.getValue().multiply(BigDecimal.valueOf(glSign))));
                sent.add(new Sent(k.kind(), k.sourceId(), k.payerType(), k.payerId(), k.account(), e.getValue()));
            }
            Customer c = customers.get(k0.payerType() + ":" + k0.payerId());
            docs.add(new Document(type, k0.kind(), k0.sourceId(), date, original, f == null ? k0.kind() + " " + k0.sourceId() : f.reference(),
                    k0.payerType(), k0.payerId(), c.code(), c.name(), cut(desc, 200), lines));
        }
        docs.sort(Comparator.comparing(Document::date).thenComparing(d -> order(d.type())).thenComparing(Document::reference));

        Map<String, Integer> counts = new TreeMap<>();
        BigDecimal billed = BigDecimal.ZERO;
        BigDecimal received = BigDecimal.ZERO;
        for (Document d : docs) {
            counts.merge(d.type(), 1, Integer::sum);
            if ("INVOICE".equals(d.kind())) billed = billed.add(d.customerAmount());
            if ("RECEIPT".equals(d.kind())) received = received.add(d.customerAmount().negate());
        }
        List<Customer> custs = new ArrayList<>(customers.values());
        int newCustomers = (int) custs.stream().filter(Customer::isNew).count();
        if (docs.isEmpty()) problems.add("Nothing new or changed up to " + upTo + ".");

        // what Sage will refuse or truncate
        if ("PASTEL".equals(s.product())) {
            Set<String> accs = new LinkedHashSet<>();
            accs.add(s.debtorsAccount());
            docs.forEach(d -> d.lines().forEach(l -> accs.add(l.account())));
            List<String> bad = accs.stream().filter(a -> !"?".equals(a) && pastelAccount(a).length() != 7).toList();
            if (!bad.isEmpty()) warnings.add("Pastel account numbers have 7 digits (e.g. 1000000 or 1000/000); check: " + String.join(", ", bad));
            List<String> longCodes = custs.stream().filter(c -> c.isNew() && c.code().length() > 7).map(Customer::code).limit(5).toList();
            if (!longCodes.isEmpty()) warnings.add("Pastel customer codes are short; these may be too long: " + String.join(", ", longCodes));
        }
        if ("SAGE300".equals(s.product())) {
            Set<String> need = new java.util.TreeSet<>();
            docs.stream().filter(d -> "RECEIPT".equals(d.type())).forEach(d -> d.lines().forEach(l -> {
                if (!map.containsKey("BANKCODE:" + l.item())) need.add(LABELS.get(l.item()));
            }));
            if (!need.isEmpty()) warnings.add("Sage 300's A/R receipt batch needs the bank code for: " + String.join(", ", need)
                    + ". Enter it under Money received; the journal does not need it.");
        }
        if ("SAGE300".equals(s.product()) && s.customerGroup() == null && newCustomers > 0) {
            warnings.add("Sage 300 needs a customer group for new customers; enter one under Settings.");
        }
        if ("SBCA".equals(s.product())) {
            notes.add("Sage Business Cloud Accounting does not take journals on its Debtors Control account: use a separate balance-sheet account "
                    + "(e.g. Student fees receivable) as the debtors account, or wait for the direct connection, which posts invoices and receipts per customer.");
        }
        Integer ob = jdbc.queryForObject("select count(*) from invoices where purpose = 'OPENING_BALANCE' and created_at >= ? and created_at < ?",
                Integer.class, from, to);
        if (ob != null && ob > 0) notes.add(ob + " opening balance(s) brought into CIMS are left out: Sage already has them.");

        List<JournalDay> days = journal(docs, s.debtorsAccount());
        Preview p = new Preview(upTo, prev, s.product(), days, counts, billed, received, newCustomers, docs, problems, warnings, notes);
        return new Built(p, docs, custs, sent);
    }

    /** The day-by-day journal: each document's GL lines, with the debtors account taking the customers' side, summed by account. */
    static List<JournalDay> journal(List<Document> docs, String debtors) {
        Map<LocalDate, Map<String, BigDecimal>> byDay = new TreeMap<>();
        for (Document d : docs) {
            String label = label(d.type());
            Map<String, BigDecimal> day = byDay.computeIfAbsent(d.date(), x -> new LinkedHashMap<>());
            for (DocLine l : d.lines()) day.merge(l.account() + "\u0000" + label + suffix(d, l), l.amount(), BigDecimal::add);
            day.merge(debtors + "\u0000" + label, d.customerAmount(), BigDecimal::add);
        }
        List<JournalDay> out = new ArrayList<>();
        for (var e : byDay.entrySet()) {
            List<JournalLine> lines = new ArrayList<>();
            for (var x : e.getValue().entrySet()) {
                if (x.getValue().signum() == 0) continue;
                String[] p = x.getKey().split("\u0000", 2);
                lines.add(new JournalLine(p[0], p[1], x.getValue().signum() > 0 ? x.getValue() : BigDecimal.ZERO,
                        x.getValue().signum() < 0 ? x.getValue().negate() : BigDecimal.ZERO));
            }
            lines.sort(Comparator.comparing((JournalLine l) -> l.credit().signum()).thenComparing(JournalLine::account));
            out.add(new JournalDay(e.getKey(), reference(e.getKey()), lines));
        }
        return out;
    }

    static String reference(LocalDate d) {
        return "CS" + String.format("%02d%02d%02d", d.getYear() % 100, d.getMonthValue(), d.getDayOfMonth());
    }

    private static String suffix(Document d, DocLine l) {
        return "INVOICE".equals(d.kind()) ? ": " + l.item() : "";
    }

    static String label(String type) {
        return switch (type) {
            case "INVOICE" -> "Fees billed";
            case "CREDIT_NOTE" -> "Fees reduced or cancelled";
            case "RECEIPT" -> "Fees received";
            case "RECEIPT_REVERSAL" -> "Receipts moved or reversed";
            case "ADJUSTMENT" -> "Waivers, discounts and write-offs";
            case "ADJUSTMENT_REVERSAL" -> "Adjustments reversed";
            case "REFUND" -> "Refunds paid";
            default -> "Refunds reversed";
        };
    }

    private static int order(String type) {
        return List.of("INVOICE", "CREDIT_NOTE", "RECEIPT", "RECEIPT_REVERSAL", "ADJUSTMENT", "ADJUSTMENT_REVERSAL", "REFUND", "REFUND_REVERSAL").indexOf(type);
    }

    static String pastelAccount(String a) {
        return a.replace("/", "").replace("-", "").replace(".", "");
    }

    // ------------------------------------------------------------------ customers

    /** Each payer's Sage customer: the code given before, or a new one (the registration number, or a prefix and a number). */
    private Map<String, Customer> customers(Settings s, List<Key> keys) {
        Map<String, Customer> out = new LinkedHashMap<>();
        Set<String> wanted = new LinkedHashSet<>();
        keys.forEach(k -> wanted.add(k.payerType() + ":" + k.payerId()));
        if (wanted.isEmpty()) return out;
        Map<String, String[]> known = new HashMap<>();
        jdbc.query("select payer_type, payer_id, code, name from sage_customers", rs -> {
            known.put(rs.getString(1) + ":" + rs.getLong(2), new String[]{rs.getString(3), rs.getString(4)});
        });
        Set<String> taken = new HashSet<>();
        known.values().forEach(v -> taken.add(v[0].toUpperCase()));
        Map<String, Integer> next = new HashMap<>();
        for (String w : wanted) {
            String type = w.substring(0, w.indexOf(':'));
            long id = Long.parseLong(w.substring(w.indexOf(':') + 1));
            String[] k = known.get(w);
            if (k != null) {
                out.put(w, new Customer(k[0], k[1], type, id, null, null, null, false));
                continue;
            }
            String[] who = who(type, id);
            String code = null;
            if ("REG_NO".equals(s.codeMode()) && "STUDENT".equals(type) && who[1] != null) {
                String reg = who[1].trim().toUpperCase();
                if (reg.length() <= 30 && !taken.contains(reg)) code = reg;
            }
            if (code == null) {
                String prefix = switch (type) {
                    case "STUDENT" -> "ST";
                    case "APPLICANT" -> "AP";
                    case "SPONSOR" -> "SP";
                    default -> "CU";
                };
                int n = next.computeIfAbsent(prefix, this::lastNumber);
                do {
                    n++;
                    code = prefix + String.format("%0" + s.codeDigits() + "d", n);
                } while (taken.contains(code));
                next.put(prefix, n);
            }
            taken.add(code);
            out.put(w, new Customer(code, who[0] == null || who[0].isBlank() ? type + " " + id : who[0].trim(), type, id, who[1], who[2], who[3], true));
        }
        return out;
    }

    private int lastNumber(String prefix) {
        Integer n = jdbc.queryForObject("""
                select coalesce(max(substring(code from ?)::int), 0) from sage_customers where code ~ ?""", Integer.class,
                "^" + prefix + "([0-9]+)$", "^" + prefix + "[0-9]+$");
        return n == null ? 0 : n;
    }

    /** name, registration number, phone and email of a payer */
    private String[] who(String type, long id) {
        if ("STUDENT".equals(type)) {
            var r = jdbc.query("""
                    select concat_ws(' ', first_name, middle_name, surname), registration_no, phone, email from students where id = ?""",
                    (rs, i) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)}, id);
            if (!r.isEmpty()) return r.get(0);
        }
        var r = jdbc.query("""
                select payer_name, null, payer_phone, payer_email from invoices where payer_type = ? and payer_id = ? order by id desc limit 1""",
                (rs, i) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)}, type, id);
        return r.isEmpty() ? new String[4] : r.get(0);
    }

    private List<Customer> customerRows(String where, boolean isNew, Object... args) {
        return jdbc.query("""
                select c.code, c.name, c.payer_type, c.payer_id, s.registration_no, coalesce(s.phone, i.payer_phone), coalesce(s.email, i.payer_email)
                from sage_customers c left join students s on c.payer_type = 'STUDENT' and s.id = c.payer_id
                left join lateral (select payer_phone, payer_email from invoices x where x.payer_type = c.payer_type and x.payer_id = c.payer_id
                                   order by x.id desc limit 1) i on true
                %s order by c.code""".formatted(where), (rs, n) -> new Customer(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                rs.getString(5), rs.getString(6), rs.getString(7), isNew), args);
    }

    // ------------------------------------------------------------------ helpers

    @Transactional(readOnly = true)
    public Settings settings() {
        var r = jdbc.query("""
                select product, start_date, fy_start_month, debtors_account, revenue_account, code_mode, code_digits, customer_group from sage_settings""",
                (rs, i) -> new Settings(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getInt(7), rs.getString(8)));
        return r.isEmpty() ? null : r.get(0);
    }

    private Map<String, String> accounts() {
        Map<String, String> m = new HashMap<>();
        jdbc.query("select kind, item, account from sage_accounts", rs -> {
            m.put(rs.getString(1) + ":" + rs.getString(2), rs.getString(3));
        });
        return m;
    }

    /** b392: Sage 300's bank code for each way money comes in (GEPG, COLLECTION, BANK). */
    @Transactional(readOnly = true)
    public Map<String, String> bankCodes() {
        Map<String, String> m = new HashMap<>();
        accounts().forEach((k, v) -> {
            if (k.startsWith("BANKCODE:")) m.put(k.substring(9), v);
        });
        return m;
    }

    private LocalDate lastUpTo() {
        return jdbc.queryForObject("select max(up_to) from sage_exports", LocalDate.class);
    }

    private static String account(String a, String what) {
        String v = blank(a);
        if (v == null) return null;
        if (!ACCOUNT.matcher(v).matches()) throw new BusinessRuleException("INVALID_ACCOUNT", "Check " + what + ": use the account number as in Sage");
        return v;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
