package tz.co.msingi.cims.finance.sage.one;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.sage.SageService;
import tz.co.msingi.cims.finance.sage.SageService.DocLine;
import tz.co.msingi.cims.finance.sage.SageService.Document;
import tz.co.msingi.cims.finance.sage.one.SageOneGateway.Login;
import tz.co.msingi.cims.finance.sage.one.SageOneGateway.Named;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.platform.security.mfa.SecretCipher;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sending a college's Sage exports straight to Sage One (b413), the South African edition of Sage Business Cloud Accounting that
 * STIMAT keeps its books in. The college connects with a Sage One user and company; each account code of the Sage mapping is linked to
 * a Sage One account (or, for the ways money comes in, a Sage One bank account); an export is then sent document by document:
 * <ul>
 * <li>an invoice, or a reversed adjustment, as a tax invoice; a credit note, or a waiver, discount, scholarship or write-off, as a credit
 * note (customer return), each line on the linked account;</li>
 * <li>a receipt as a customer receipt into the linked bank account (Sage One leaves it unallocated; its auto-allocate matches it);</li>
 * <li>a reversed receipt or a refund is not something the API takes: it is listed for the bursary to enter by hand.</li>
 * </ul>
 * Each document is recorded as it goes, in its own transaction, so a send that stops part-way carries on where it stopped and nothing
 * is sent twice. A document Sage One refused is sent again next time; one that got no answer waits until the bursary has looked in
 * Sage One and says whether it is there.
 */
@Service
@RequiredArgsConstructor
public class SageOneService {

    private static final Set<String> AS_INVOICE = Set.of("INVOICE", "ADJUSTMENT_REVERSAL");
    private static final Set<String> AS_CREDIT_NOTE = Set.of("CREDIT_NOTE", "ADJUSTMENT");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SageOneGateway sage;
    private final SageService sageService;
    private final SecretCipher cipher;
    private final AuditService audit;

    // ------------------------------------------------------------------ records

    public record Link(String kind, String account, String usedFor, Long sageId, String sageName) {
    }

    public record Connection(boolean simulated, boolean connected, String username, Long companyId, String companyName, Long taxTypeId,
                             String taxTypeName, String updatedByName, OffsetDateTime updatedAt, List<Link> links, List<String> missing) {
    }

    public record ConnectRequest(String username, String password, Long companyId, Long taxTypeId) {
    }

    public record Options(List<Named> companies, List<Named> accounts, List<Named> bankAccounts, List<Named> taxTypes) {
    }

    public record LinkRequest(String kind, String account, Long sageId) {
    }

    public record Post(Long id, int docIndex, String docType, String reference, String customerCode, BigDecimal amount, String sageType,
                       Long sageId, String status, String message, String sentByName, OffsetDateTime sentAt) {
    }

    public record SendResult(String exportNo, int documents, int sent, int failed, int unsure, int manual, int alreadySent, List<Post> posts) {
    }

    // ------------------------------------------------------------------ connection

    @Transactional(readOnly = true)
    public Connection connection() {
        var rows = jdbc.query("select username, company_id, company_name, tax_type_id, tax_type_name, updated_by_name, updated_at from sage_one_settings",
                (rs, i) -> new Object[]{rs.getString(1), (Long) rs.getObject(2), rs.getString(3), (Long) rs.getObject(4), rs.getString(5),
                        rs.getString(6), rs.getObject(7, OffsetDateTime.class)});
        List<Link> links = links();
        List<String> missing = links.stream().filter(l -> l.sageId() == null).map(l -> l.account() + " (" + l.usedFor() + ")").toList();
        if (rows.isEmpty()) return new Connection(sage.isSimulated(), false, null, null, null, null, null, null, null, links, missing);
        Object[] r = rows.get(0);
        return new Connection(sage.isSimulated(), r[1] != null, (String) r[0], (Long) r[1], (String) r[2], (Long) r[3], (String) r[4],
                (String) r[5], (OffsetDateTime) r[6], links, missing);
    }

    /**
     * Signs in to Sage One with the user given (or the one kept), and keeps the connection: with a company chosen, also checks the company
     * and the tax type. Returns what Sage One offers, for the choices that follow.
     */
    public Options connect(ConnectRequest req) {
        if (req.username() == null || req.username().isBlank()) throw new BusinessRuleException("INVALID", "Enter the Sage One user name (an email)");
        String user = req.username().trim();
        String password = req.password() == null || req.password().isBlank() ? storedPassword(user) : req.password();
        if (password == null) throw new BusinessRuleException("INVALID", "Enter the Sage One password");
        Login probe = new Login(user, password, null);
        List<Named> companies = call(() -> sage.companies(probe));
        if (companies.isEmpty()) throw new BusinessRuleException("SAGE_ONE_NO_COMPANY", "This Sage One user has no company");
        Named company = req.companyId() == null ? null : companies.stream().filter(c -> c.id() == req.companyId()).findFirst()
                .orElseThrow(() -> new BusinessRuleException("INVALID", "That company is not one this Sage One user can open"));
        Login login = new Login(user, password, company == null ? null : company.id());
        List<Named> accounts = company == null ? List.of() : call(() -> sage.accounts(login));
        List<Named> banks = company == null ? List.of() : call(() -> sage.bankAccounts(login));
        List<Named> taxes = company == null ? List.of() : call(() -> sage.taxTypes(login));
        Named tax = req.taxTypeId() == null ? null : taxes.stream().filter(t -> t.id() == req.taxTypeId()).findFirst()
                .orElseThrow(() -> new BusinessRuleException("INVALID", "That tax type is not in the Sage One company"));
        String enc = cipher.encrypt(password);
        tx.executeWithoutResult(x -> {
            Long before = jdbc.query("select company_id from sage_one_settings", rs -> rs.next() ? (Long) rs.getObject(1) : null);
            jdbc.update("""
                    insert into sage_one_settings (tenant_id, username, password_enc, company_id, company_name, tax_type_id, tax_type_name, updated_by_name)
                    values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?)
                    on conflict (tenant_id) do update set username = excluded.username, password_enc = excluded.password_enc,
                        company_id = excluded.company_id, company_name = excluded.company_name, tax_type_id = excluded.tax_type_id,
                        tax_type_name = excluded.tax_type_name, updated_by_name = excluded.updated_by_name, updated_at = now()""",
                    user, enc, login.companyId(), company == null ? null : company.name(), tax == null ? null : tax.id(),
                    tax == null ? null : tax.name(), CurrentUser.name());
            if (before != null && !before.equals(login.companyId())) {
                // another company: its accounts and customers are different ones
                jdbc.update("delete from sage_one_links");
                jdbc.update("update sage_customers set sage_one_id = null where sage_one_id is not null");
            }
            audit.record("SAGE_ONE_CONNECTED", "SageOne", null, Map.of("user", user, "company", company == null ? "-" : company.name()));
        });
        return new Options(companies, accounts, banks, taxes);
    }

    /** What the connected company offers, for linking accounts. */
    public Options options() {
        Login login = login(true);
        return new Options(call(() -> sage.companies(login)), call(() -> sage.accounts(login)), call(() -> sage.bankAccounts(login)),
                call(() -> sage.taxTypes(login)));
    }

    public Connection saveLinks(List<LinkRequest> req) {
        Login login = login(true);
        Map<Long, String> accounts = names(call(() -> sage.accounts(login)));
        Map<Long, String> banks = names(call(() -> sage.bankAccounts(login)));
        Set<String> wanted = new LinkedHashSet<>();
        read(this::links).forEach(l -> wanted.add(l.kind() + ":" + l.account()));
        tx.executeWithoutResult(x -> {
            for (LinkRequest r : req == null ? List.<LinkRequest>of() : req) {
                if (r.kind() == null || r.account() == null || !wanted.contains(r.kind() + ":" + r.account())) continue;
                if (r.sageId() == null) {
                    jdbc.update("delete from sage_one_links where kind = ? and account = ?", r.kind(), r.account());
                    continue;
                }
                String name = ("BANK".equals(r.kind()) ? banks : accounts).get(r.sageId());
                if (name == null) throw new BusinessRuleException("INVALID", "Sage One has no such " + ("BANK".equals(r.kind()) ? "bank account" : "account")
                        + " for " + r.account());
                jdbc.update("""
                        insert into sage_one_links (tenant_id, kind, account, sage_id, sage_name) values (cims_current_tenant(), ?, ?, ?, ?)
                        on conflict (tenant_id, kind, account) do update set sage_id = excluded.sage_id, sage_name = excluded.sage_name""",
                        r.kind(), r.account(), r.sageId(), name);
            }
            audit.record("SAGE_ONE_ACCOUNTS_LINKED", "SageOne", null, Map.of("links", req == null ? 0 : req.size()));
        });
        return read(this::connection);
    }

    /** Every account code the Sage mapping uses, with what it is for and the Sage One account linked to it. */
    private List<Link> links() {
        SageService.Settings s = sageService.settings();
        if (s == null) return List.of();
        SageService.Setup setup = sageService.setup();
        Map<String, List<String>> uses = new LinkedHashMap<>();
        for (var m : setup.fees()) if (m.account() != null) uses.computeIfAbsent("ACCOUNT:" + m.account(), k -> new ArrayList<>()).add(m.label());
        if (s.revenueAccount() != null) uses.computeIfAbsent("ACCOUNT:" + s.revenueAccount(), k -> new ArrayList<>()).add("Fees with no account of their own");
        for (var m : setup.adjustments()) if (m.account() != null) uses.computeIfAbsent("ACCOUNT:" + m.account(), k -> new ArrayList<>()).add(m.label());
        for (var m : setup.banks()) {
            if (m.account() != null && !"REFUND".equals(m.item())) uses.computeIfAbsent("BANK:" + m.account(), k -> new ArrayList<>()).add(m.label());
        }
        // a mapping kept for a fee code nothing has been billed under yet still needs its link
        jdbc.query("select kind, item, account from sage_accounts where kind in ('FEE', 'ADJUSTMENT') order by kind, item", rs -> {
            List<String> used = uses.computeIfAbsent("ACCOUNT:" + rs.getString(3), k -> new ArrayList<>());
            if (used.isEmpty()) used.add(rs.getString(2));
        });
        Map<String, Object[]> linked = new HashMap<>();
        jdbc.query("select kind, account, sage_id, sage_name from sage_one_links", rs -> {
            linked.put(rs.getString(1) + ":" + rs.getString(2), new Object[]{rs.getLong(3), rs.getString(4)});
        });
        List<Link> out = new ArrayList<>();
        uses.forEach((k, labels) -> {
            String[] p = k.split(":", 2);
            Object[] l = linked.get(k);
            out.add(new Link(p[0], p[1], String.join(", ", labels), l == null ? null : (Long) l[0], l == null ? null : (String) l[1]));
        });
        return out;
    }

    // ------------------------------------------------------------------ sending

    @Transactional(readOnly = true)
    public List<Post> posts(Long exportId) {
        return jdbc.query("""
                select id, doc_index, doc_type, reference, customer_code, amount, sage_type, sage_id, status, message, sent_by_name, sent_at
                from sage_one_posts where export_id = ? order by doc_index""", (rs, i) -> new Post(rs.getLong(1), rs.getInt(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getBigDecimal(6), rs.getString(7), (Long) rs.getObject(8), rs.getString(9), rs.getString(10),
                rs.getString(11), rs.getObject(12, OffsetDateTime.class)), exportId);
    }

    /** Exports being sent now (one server): a second send of the same export waits its turn rather than sending twice. */
    private static final Set<Long> SENDING = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Sends every document of the export that is not in Sage One yet. */
    public SendResult send(Long exportId) {
        if (!SENDING.add(exportId)) throw new BusinessRuleException("SAGE_ONE_BUSY", "This export is being sent to Sage One now; wait for it to finish");
        try {
            return sendNow(exportId);
        } finally {
            SENDING.remove(exportId);
        }
    }

    private SendResult sendNow(Long exportId) {
        Login login = login(true);
        SageService.Stored x = sageService.stored(exportId);
        Map<String, Long> accountIds = new HashMap<>();
        Map<Integer, String> done = new HashMap<>();
        Long tax = read(() -> {
            jdbc.query("select kind, account, sage_id from sage_one_links", rs -> {
                accountIds.put(rs.getString(1) + ":" + rs.getString(2), rs.getLong(3));
            });
            jdbc.query("select doc_index, status from sage_one_posts where export_id = ?", rs -> {
                done.put(rs.getInt(1), rs.getString(2));
            }, exportId);
            return jdbc.query("select tax_type_id from sage_one_settings", rs -> rs.next() ? (Long) rs.getObject(1) : null);
        });
        // every account the documents need must be linked before anything goes
        Set<String> missing = new LinkedHashSet<>();
        for (Document d : x.documents()) {
            if (manualReason(d) != null) continue;
            String kind = "RECEIPT".equals(d.type()) ? "BANK" : "ACCOUNT";
            for (DocLine l : d.lines()) if (!accountIds.containsKey(kind + ":" + l.account())) missing.add(l.account());
        }
        if (!missing.isEmpty()) {
            throw new BusinessRuleException("SAGE_ONE_ACCOUNTS_NOT_LINKED", "Link these accounts to Sage One first: " + String.join(", ", missing));
        }
        Map<String, Long> inSage = null;
        int sent = 0, failed = 0, unsure = 0, manual = 0, already = 0;
        for (int i = 0; i < x.documents().size(); i++) {
            Document d = x.documents().get(i);
            String before = done.get(i);
            if ("SENT".equals(before) || "MANUAL".equals(before)) {
                already++;
                continue;
            }
            if ("UNSURE".equals(before)) {
                unsure++;
                continue;
            }
            BigDecimal amount = d.customerAmount().abs();
            String why = manualReason(d);
            if (why != null) {
                record(exportId, i, d, amount, null, null, "MANUAL", why);
                manual++;
                continue;
            }
            String sageType = "RECEIPT".equals(d.type()) ? "CustomerReceipt" : AS_INVOICE.contains(d.type()) ? "TaxInvoice" : "CustomerReturn";
            try {
                if (inSage == null) inSage = byName(call(() -> sage.customers(login)));
                long customer = customer(login, d, inSage);
                long id;
                if ("RECEIPT".equals(d.type())) {
                    long bank = accountIds.get("BANK:" + d.lines().get(0).account());
                    id = sage.saveReceipt(login, new SageOneGateway.Receipt(customer, bank, d.date(), d.reference(), d.description(), amount));
                } else {
                    boolean invoice = AS_INVOICE.contains(d.type());
                    List<SageOneGateway.Line> lines = new ArrayList<>();
                    for (DocLine l : d.lines()) {
                        BigDecimal a = invoice ? l.amount().negate() : l.amount();
                        lines.add(new SageOneGateway.Line(accountIds.get("ACCOUNT:" + l.account()), lineText(d, l), a, tax));
                    }
                    var doc = new SageOneGateway.Document(customer, d.date(), d.reference(), d.description(), lines);
                    id = invoice ? sage.saveInvoice(login, doc) : sage.saveCreditNote(login, doc);
                }
                record(exportId, i, d, amount, sageType, id, "SENT", null);
                sent++;
            } catch (SageOneGateway.Refused e) {
                record(exportId, i, d, amount, sageType, null, "FAILED", e.getMessage());
                failed++;
            } catch (SageOneGateway.Unreachable e) {
                record(exportId, i, d, amount, sageType, null, "UNSURE", "No answer from Sage One: look for " + d.reference()
                        + " in Sage One, then mark it as there or send it again. (" + e.getMessage() + ")");
                unsure++;
                break;   // Sage One is not answering: stop rather than leave many documents unsure
            }
        }
        final int s = sent, f = failed, u = unsure, m = manual;
        tx.executeWithoutResult(t -> audit.record("SAGE_ONE_SENT", "SageExport", exportId, Map.of("export", x.exportNo(), "sent", s, "failed", f,
                "unsure", u, "manual", m)));
        return new SendResult(x.exportNo(), x.documents().size(), sent, failed, unsure, manual, already, read(() -> posts(exportId)));
    }

    /** After the bursary has looked in Sage One: a document that got no answer is there (FOUND) or is to be sent again (RETRY). */
    @Transactional
    public Post resolve(Long postId, String action) {
        String status = jdbc.query("select status from sage_one_posts where id = ?", rs -> rs.next() ? rs.getString(1) : null, postId);
        if (status == null) throw new BusinessRuleException("NOT_FOUND", "No such document");
        if (!"UNSURE".equals(status) && !"FAILED".equals(status)) throw new BusinessRuleException("INVALID", "Only a document that did not go through can be changed");
        if ("FOUND".equals(action)) {
            jdbc.update("update sage_one_posts set status = 'SENT', message = ?, sent_by_name = ?, sent_at = now() where id = ?",
                    "Found in Sage One by " + CurrentUser.name(), CurrentUser.name(), postId);
        } else if ("RETRY".equals(action)) {
            jdbc.update("delete from sage_one_posts where id = ?", postId);
        } else {
            throw new BusinessRuleException("INVALID", "Say FOUND or RETRY");
        }
        audit.record("SAGE_ONE_RESOLVED", "SageOnePost", postId, Map.of("action", action));
        return "RETRY".equals(action) ? null : jdbc.query("""
                select id, doc_index, doc_type, reference, customer_code, amount, sage_type, sage_id, status, message, sent_by_name, sent_at
                from sage_one_posts where id = ?""", (rs, i) -> new Post(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getBigDecimal(6), rs.getString(7), (Long) rs.getObject(8), rs.getString(9), rs.getString(10), rs.getString(11),
                rs.getObject(12, OffsetDateTime.class)), postId).get(0);
    }

    /** Why a document is to be entered by hand, or null when the API takes it. */
    static String manualReason(Document d) {
        if (Set.of("RECEIPT_REVERSAL", "REFUND", "REFUND_REVERSAL").contains(d.type())) {
            return "Sage One's API takes no refunds or reversed receipts: enter this one by hand in Sage One (" + d.description() + ")";
        }
        if (d.lines().isEmpty()) return "No lines";
        if ("RECEIPT".equals(d.type())) {
            if (d.lines().stream().map(DocLine::account).distinct().count() > 1) return "A receipt into more than one bank: enter it by hand in Sage One";
            return d.customerAmount().signum() < 0 ? null : "A receipt that does not reduce what is owed: enter it by hand in Sage One";
        }
        boolean invoice = AS_INVOICE.contains(d.type());
        for (DocLine l : d.lines()) {
            if ((invoice ? l.amount().negate() : l.amount()).signum() <= 0) return "Lines in both directions: enter it by hand in Sage One";
        }
        return null;
    }

    private static String lineText(Document d, DocLine l) {
        return l.item() == null || l.item().isBlank() ? d.description() : l.item();
    }

    private long customer(Login login, Document d, Map<String, Long> inSage) {
        Object[] c = read(() -> jdbc.query("select id, name, sage_one_id from sage_customers where code = ?", rs -> rs.next()
                ? new Object[]{rs.getLong(1), rs.getString(2), rs.getObject(3)} : null, d.customerCode()));
        if (c == null) throw new SageOneGateway.Refused("Customer " + d.customerCode() + " is not in CIMS's Sage customer list");
        if (c[2] != null) return ((Number) c[2]).longValue();
        String name = sageName((String) c[1], d.customerCode());
        Long id = inSage.get(name.toLowerCase());
        if (id == null) {
            id = sage.saveCustomer(login, name, null, null);
            inSage.put(name.toLowerCase(), id);
        }
        long saved = id;
        tx.executeWithoutResult(t -> jdbc.update("update sage_customers set sage_one_id = ? where id = ?", saved, c[0]));
        return id;
    }

    /** The customer's name in Sage One: the name with CIMS's code, so two people of the same name stay apart. */
    static String sageName(String name, String code) {
        String tail = " (" + code + ")";
        String n = name == null ? "" : name.trim();
        return (n.length() + tail.length() > 100 ? n.substring(0, 100 - tail.length()) : n) + tail;
    }

    private void record(Long exportId, int index, Document d, BigDecimal amount, String sageType, Long sageId, String status, String message) {
        tx.executeWithoutResult(t -> jdbc.update("""
                insert into sage_one_posts (tenant_id, export_id, doc_index, doc_type, reference, customer_code, amount, sage_type, sage_id, status,
                                            message, sent_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, export_id, doc_index) do update set sage_type = excluded.sage_type, sage_id = excluded.sage_id,
                    status = excluded.status, message = excluded.message, sent_by_name = excluded.sent_by_name, sent_at = now()""",
                exportId, index, d.type(), cut(d.reference(), 60), d.customerCode(), amount, sageType, sageId, status, cut(message, 500), CurrentUser.name()));
    }

    // ------------------------------------------------------------------ helpers

    private Login login(boolean company) {
        var rows = read(() -> jdbc.query("select username, password_enc, company_id from sage_one_settings", (rs, i) -> new Object[]{rs.getString(1),
                rs.getString(2), rs.getObject(3)}));
        if (rows.isEmpty()) throw new BusinessRuleException("SAGE_ONE_NOT_CONNECTED", "Connect CIMS to Sage One first");
        Object[] r = rows.get(0);
        if (company && r[2] == null) throw new BusinessRuleException("SAGE_ONE_NOT_CONNECTED", "Choose the Sage One company first");
        return new Login((String) r[0], cipher.decrypt((String) r[1]), r[2] == null ? null : ((Number) r[2]).longValue());
    }

    private String storedPassword(String user) {
        var rows = read(() -> jdbc.query("select username, password_enc from sage_one_settings", (rs, i) -> new String[]{rs.getString(1), rs.getString(2)}));
        return rows.isEmpty() || !rows.get(0)[0].equalsIgnoreCase(user) ? null : cipher.decrypt(rows.get(0)[1]);
    }

    /** Reads in a transaction of their own: the college's rows are visible only inside one (row-level security). */
    private <T> T read(java.util.function.Supplier<T> work) {
        return tx.execute(t -> work.get());
    }

    private static Map<Long, String> names(List<Named> list) {
        Map<Long, String> m = new HashMap<>();
        list.forEach(n -> m.put(n.id(), n.name()));
        return m;
    }

    private static Map<String, Long> byName(List<Named> list) {
        Map<String, Long> m = new HashMap<>();
        list.forEach(n -> m.putIfAbsent(n.name().trim().toLowerCase(), n.id()));
        return m;
    }

    /** A Sage One call made while setting up: a refusal or no answer is shown to the user as it is. */
    private static <T> T call(java.util.function.Supplier<T> s) {
        try {
            return s.get();
        } catch (SageOneGateway.Refused e) {
            throw new BusinessRuleException("SAGE_ONE_REFUSED", e.getMessage());
        } catch (SageOneGateway.Unreachable e) {
            throw new BusinessRuleException("SAGE_ONE_UNAVAILABLE", "Sage One did not answer; try again in a few minutes");
        }
    }

    private static String cut(String s, int n) {
        return s == null ? null : s.length() <= n ? s : s.substring(0, n);
    }
}
