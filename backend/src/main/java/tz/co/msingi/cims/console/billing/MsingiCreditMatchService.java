package tz.co.msingi.cims.console.billing;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b487: credits that came without an invoice's reference (an M-Pesa Pay Bill or Lipa Namba payment into NMB, a transfer with no
 * reference in its narration) matched by hand to an invoice. CIMS suggests the open invoices most likely paid: the same amount as one
 * owes, an institution's phone number in the narration, or its name or code; one click records the payment against the chosen one,
 * once, keeping the credit's transaction id.
 */
@Service
@RequiredArgsConstructor
public class MsingiCreditMatchService {

    static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern PHONE = Pattern.compile("(?:\\+?255|0)?([67]\\d{8})");

    private final JdbcTemplate jdbc;
    private final MsingiBillingService billing;
    private final PlatformAuditService audit;

    public record Suggestion(Long invoiceId, String invoiceNo, String institutionCode, String institution, String kind, BigDecimal balance,
                             LocalDate dueDate, int score, List<String> reasons) {
    }

    public record MatchRequest(Long invoiceId, String note) {
    }

    /** The open invoices, the likeliest first: an exact amount, an institution's phone in the text, its name or code. */
    @Transactional(readOnly = true)
    public List<Suggestion> suggest(BigDecimal amount, String text) {
        String t = text == null ? "" : text.toLowerCase(Locale.ROOT);
        List<String> phones = new ArrayList<>();
        Matcher m = PHONE.matcher(t.replaceAll("[\\s-]", ""));
        while (m.find()) phones.add(m.group(1));
        List<Suggestion> out = new ArrayList<>();
        jdbc.query("""
                select i.id, i.invoice_no, t.code, t.name, i.kind, i.total - i.paid_amount, i.due_date,
                       concat_ws(' ', t.contact_phone, (select string_agg(concat_ws(' ', c.billing_phone), ' ') from billing_contracts c where c.tenant_id = t.id)) phones
                from billing_invoices i join tenants t on t.id = i.tenant_id
                where i.status in ('ISSUED', 'PARTLY_PAID') and i.total > i.paid_amount
                order by i.due_date nulls last, i.id""", rs -> {
            BigDecimal balance = rs.getBigDecimal(6);
            String code = rs.getString(3), name = rs.getString(4);
            String ph = rs.getString(8) == null ? "" : rs.getString(8).replaceAll("\\D", "");
            int score = 0;
            List<String> why = new ArrayList<>();
            if (amount != null && balance.compareTo(amount) == 0) { score += 50; why.add("same amount as it owes"); }
            else if (amount != null && amount.compareTo(balance) < 0) { score += 5; why.add("part of what it owes"); }
            for (String p : phones) {
                if (!ph.isEmpty() && ph.contains(p)) { score += 40; why.add("its phone " + mask(p) + " is in the narration"); break; }
            }
            if (code != null && code.length() >= 3 && t.matches(".*\\b" + Pattern.quote(code.toLowerCase(Locale.ROOT)) + "\\b.*")) { score += 25; why.add("its code " + code + " is in the narration"); }
            else if (name != null && nameWords(name).stream().filter(w -> t.contains(w)).count() >= 2) { score += 20; why.add("its name is in the narration"); }
            if (score > 0) out.add(new Suggestion(rs.getLong(1), rs.getString(2), code, name, rs.getString(5), balance,
                    rs.getDate(7) == null ? null : rs.getDate(7).toLocalDate(), score, why));
        });
        out.sort(Comparator.comparingInt(Suggestion::score).reversed());
        return out.size() > 10 ? out.subList(0, 10) : out;
    }

    /** The open invoices of every institution, for picking one by hand when no suggestion fits. */
    @Transactional(readOnly = true)
    public List<Suggestion> open() {
        return jdbc.query("""
                select i.id, i.invoice_no, t.code, t.name, i.kind, i.total - i.paid_amount, i.due_date
                from billing_invoices i join tenants t on t.id = i.tenant_id
                where i.status in ('ISSUED', 'PARTLY_PAID') and i.total > i.paid_amount order by t.code, i.due_date nulls last limit 300""",
                (rs, i) -> new Suggestion(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBigDecimal(6),
                        rs.getDate(7) == null ? null : rs.getDate(7).toLocalDate(), 0, List.of()));
    }

    // ---- credits read from Msingi's NMB account ------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Suggestion> suggestNmb(Long creditId) {
        Map<String, Object> c = nmbCredit(creditId);
        return suggest((BigDecimal) c.get("amount"), c.get("description") + " " + c.get("counterparty"));
    }

    @Transactional
    public MsingiNmbService.Line matchNmb(Long creditId, MatchRequest req) {
        Map<String, Object> c = nmbCredit(creditId);
        String st = (String) c.get("status");
        if (!"NO_REFERENCE".equals(st) && !"UNKNOWN_REFERENCE".equals(st)) throw new BusinessRuleException("NOT_WAITING", "That credit is not waiting to be matched.");
        if (req.invoiceId() == null) throw new BusinessRuleException("INVOICE_NEEDED", "Choose the invoice it paid.");
        String text = c.get("description") + " " + c.get("counterparty");
        OffsetDateTime at = c.get("posted_at") == null ? OffsetDateTime.now(TZ)
                : ((java.sql.Timestamp) c.get("posted_at")).toInstant().atZone(TZ).toOffsetDateTime();
        BillingModels.PaymentRow p = billing.recordMatched(req.invoiceId(), (BigDecimal) c.get("amount"), at, method(text), "NMB",
                (String) c.get("transaction_id"), note(req.note(), "NMB credit " + c.get("transaction_id")));
        jdbc.update("update msingi_nmb_transactions set status = 'RECORDED', receipt_no = ?, note = ? where id = ?", p.receiptNo(),
                cut("Matched by hand to " + invoiceNo(req.invoiceId()), 300), creditId);
        audit.record("MSINGI_CREDIT_MATCHED", p.tenantId(), "MsingiNmbTransaction", creditId,
                Map.of("invoice", invoiceNo(req.invoiceId()), "receiptNo", p.receiptNo(), "amount", p.amount().toPlainString()));
        return new MsingiNmbService.Line(creditId, (String) c.get("transaction_id"), at, p.amount(), (String) c.get("description"),
                (String) c.get("counterparty"), (String) c.get("reference"), "RECORDED", p.receiptNo(), "Matched by hand to " + invoiceNo(req.invoiceId()));
    }

    private Map<String, Object> nmbCredit(Long id) {
        List<Map<String, Object>> r = jdbc.queryForList("select * from msingi_nmb_transactions where id = ?", id);
        if (r.isEmpty()) throw new NotFoundException("Credit", id);
        return r.get(0);
    }

    // ---- lines of an imported bank statement ---------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Suggestion> suggestStatement(Long importId, int row) {
        MsingiStatementService.Line l = statementLine(importId, row).line();
        return suggest(l.amount(), l.text());
    }

    @Transactional
    public MsingiStatementService.Line matchStatement(Long importId, int row, MatchRequest req) {
        Found f = statementLine(importId, row);
        MsingiStatementService.Line l = f.line();
        if (!"UNMATCHED".equals(l.outcome()) && !"UNKNOWN_REFERENCE".equals(l.outcome())) {
            throw new BusinessRuleException("NOT_WAITING", "That line is not waiting to be matched.");
        }
        if (req.invoiceId() == null) throw new BusinessRuleException("INVOICE_NEEDED", "Choose the invoice it paid.");
        String provider = f.provider();
        String tx = l.transactionId() == null || l.transactionId().isBlank() ? "import" + importId + "-row" + row : l.transactionId();
        LocalDate d = parse(l.date());
        OffsetDateTime at = (d == null ? LocalDate.now(TZ) : d).atTime(12, 0).atZone(TZ).toOffsetDateTime();
        BillingModels.PaymentRow p = billing.recordMatched(req.invoiceId(), l.amount(), at, method(l.text()), provider, tx,
                note(req.note(), "Statement " + f.fileName() + ", line " + row));
        MsingiStatementService.Line done = new MsingiStatementService.Line(l.row(), l.date(), l.amount(), l.text(), l.transactionId(), "MATCHED",
                l.reference(), p.receiptNo(), p.invoices());
        List<MsingiStatementService.Line> lines = new ArrayList<>(f.lines());
        lines.set(f.index(), done);
        try {
            jdbc.update("update billing_statement_imports set result = ?, recorded = recorded + 1, unmatched = greatest(unmatched - 1, 0) where id = ?",
                    JSON.writeValueAsString(lines), importId);
        } catch (tools.jackson.core.JacksonException e) {
            throw new IllegalStateException(e);
        }
        audit.record("MSINGI_CREDIT_MATCHED", p.tenantId(), "BillingStatementImport", importId,
                Map.of("row", row, "invoice", invoiceNo(req.invoiceId()), "receiptNo", p.receiptNo(), "amount", p.amount().toPlainString()));
        return done;
    }

    private record Found(MsingiStatementService.Line line, int index, List<MsingiStatementService.Line> lines, String provider, String fileName) {
    }

    private Found statementLine(Long importId, int row) {
        List<Map<String, Object>> r = jdbc.queryForList("select provider, file_name, result from billing_statement_imports where id = ?", importId);
        if (r.isEmpty()) throw new NotFoundException("Statement import", importId);
        List<MsingiStatementService.Line> lines;
        try {
            lines = JSON.readValue((String) r.get(0).get("result"), new TypeReference<List<MsingiStatementService.Line>>() { });
        } catch (Exception e) {
            throw new BusinessRuleException("UNREADABLE", "That import's lines cannot be read.");
        }
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).row() == row) return new Found(lines.get(i), i, lines, (String) r.get(0).get("provider"), (String) r.get(0).get("file_name"));
        }
        throw new NotFoundException("Line " + row + " is not in that statement.");
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** Mobile money when the narration names a wallet, TIPS or Lipa Namba; otherwise a bank payment. */
    static String method(String text) {
        String t = text == null ? "" : text.toLowerCase(Locale.ROOT);
        return t.matches(".*(m-?pesa|tigo|mixx|airtel|halo ?pesa|t-?pesa|tips|lipa|mobile|wallet).*") ? "MOBILE_MONEY" : "BANK";
    }

    private String invoiceNo(Long id) {
        List<String> n = jdbc.queryForList("select invoice_no from billing_invoices where id = ?", String.class, id);
        return n.isEmpty() ? String.valueOf(id) : n.get(0);
    }

    private static List<String> nameWords(String name) {
        List<String> out = new ArrayList<>();
        for (String w : name.toLowerCase(Locale.ROOT).split("[^a-z]+")) {
            if (w.length() >= 4 && !List.of("college", "institute", "school", "health", "sciences", "technology", "management", "allied").contains(w)) out.add(w);
        }
        return out;
    }

    private static String mask(String p) {
        return "0" + p.substring(0, 2) + "*****" + p.substring(p.length() - 2);
    }

    private static String note(String given, String source) {
        String g = given == null || given.isBlank() ? "" : given.trim() + " · ";
        return cut(g + "Matched by hand: " + source, 500);
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static LocalDate parse(String d) {
        if (d == null) return null;
        try {
            return LocalDate.parse(d.trim());
        } catch (Exception e) {
            return null;
        }
    }

}
