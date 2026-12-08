package tz.co.msingi.cims.finance.statements;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.TabularFile;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.imports.ImportService;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b248: a bank statement (CSV or Excel, as the bank gives it) turned into student payments. Each credit line is matched to a student
 * by what its narration or reference carries: the registration number, a control number or invoice number, the phone number, or the
 * student's names. The bursary checks the matches, changes or adds the student where needed, and sends the lines it keeps as a
 * payments file to Data import, where the Bursar and then the Internal Auditor approve it before anything is posted.
 */
@Service
@RequiredArgsConstructor
public class StatementMatchService {

    private final JdbcTemplate jdbc;
    private final ImportService imports;
    private final AuditService audit;

    public record Student(Long id, String registrationNo, String name, String programme, String status) {
    }

    public record Suggestion(Long studentId, String registrationNo, String name, String programme, String how) {
    }

    /** One credit of the statement; {@code recorded}: its reference is already a payment in CIMS. */
    public record Line(int row, String date, BigDecimal amount, String reference, String narration, boolean recorded,
                       Suggestion match, List<Suggestion> others) {
    }

    public record Matched(String fileName, int credits, int matched, int unclear, int recorded, BigDecimal total, List<Line> lines,
                          List<String> columns) {
    }

    public record SendLine(String registrationNo, BigDecimal amount, String paidDate, String reference, String narration) {
    }

    // ------------------------------------------------------------------ reading the statement

    private static final List<String> DATE = List.of("valuedate", "transactiondate", "trandate", "postingdate", "postdate", "date", "txndate", "bookingdate");
    private static final List<String> CREDIT = List.of("credit", "credits", "creditamount", "cr", "deposit", "deposits", "moneyin", "amountcr", "paidin", "receipts");
    private static final List<String> DEBIT = List.of("debit", "debits", "debitamount", "dr", "withdrawal", "withdrawals", "moneyout", "amountdr", "paidout");
    private static final List<String> AMOUNT = List.of("amount", "transactionamount", "amounttzs", "tzs");
    private static final List<String> REF = List.of("reference", "referenceno", "referencenumber", "ref", "refno", "transactionreference", "transactionref",
            "transactionid", "tranid", "transid", "transref", "receiptno", "receipt", "chequeno", "documentno", "bankreference");
    private static final List<String> TEXT = List.of("narration", "narrative", "description", "details", "particulars", "remarks", "transactiondetails",
            "transactiondescription", "memo", "depositor", "depositorname", "payername", "name");

    private static int find(List<String> header, List<String> wanted) {
        for (String w : wanted) {
            int i = header.indexOf(w);
            if (i >= 0) return i;
        }
        for (String w : wanted) {
            if (w.length() < 4) continue;
            for (int i = 0; i < header.size(); i++) if (header.get(i).contains(w)) return i;
        }
        return -1;
    }

    private static BigDecimal money(String v) {
        if (v == null) return null;
        String s = v.trim().toUpperCase(Locale.ROOT).replace("TZS", "").replace("CR", "").replace(",", "").replace(" ", "");
        boolean negative = s.startsWith("(") && s.endsWith(")") || s.endsWith("DR") || s.startsWith("-");
        s = s.replace("DR", "").replaceAll("[()\\-]", "");
        if (s.isEmpty()) return null;
        try {
            BigDecimal b = new BigDecimal(s);
            return negative ? b.negate() : b;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ matching

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(?:\\+?255|0)([67]\\d{8})(?!\\d)");
    private static final Pattern NUMBER = Pattern.compile("(?<!\\d)(99\\d{10})(?!\\d)");   // GePG control numbers: 12 digits starting 99

    private static String squash(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static Set<String> words(String s) {
        Set<String> out = new LinkedHashSet<>();
        if (s == null) return out;
        for (String w : s.toUpperCase(Locale.ROOT).split("[^A-Z]+")) if (w.length() >= 3) out.add(w);
        return out;
    }

    private final class Index {
        final List<Student> all = new ArrayList<>();
        final Map<String, Student> byRegSquashed = new HashMap<>();
        final Map<String, List<Student>> byPhone = new HashMap<>();
        final Map<String, Set<Student>> byWord = new HashMap<>();
        final Map<Long, Set<String>> wordsOf = new HashMap<>();

        Index() {
            jdbc.query("""
                    select s.id, s.registration_no, concat_ws(' ', s.first_name, s.middle_name, s.surname), p.name, s.status, s.phone
                    from students s left join programmes p on p.id = s.programme_id
                    where s.registration_no is not null""", rs -> {
                Student st = new Student(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5));
                all.add(st);
                byRegSquashed.put(squash(st.registrationNo()), st);
                String ph = rs.getString(6);
                Matcher m = ph == null ? null : PHONE.matcher(ph.replaceAll("\\s", ""));
                if (m != null && m.find()) byPhone.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(st);
                Set<String> w = words(st.name());
                wordsOf.put(st.id(), w);
                for (String x : w) byWord.computeIfAbsent(x, k -> new HashSet<>()).add(st);
            });
        }
    }

    private Suggestion of(Student s, String how) {
        return new Suggestion(s.id(), s.registrationNo(), s.name(), s.programme(), how);
    }

    /** The student a line is for, and others it may be for (names shared by several students). */
    private List<Suggestion> match(Index ix, String text) {
        String sq = squash(text);
        // 1. the registration number, written with or without its slashes
        if (sq.length() >= 6) {
            List<Suggestion> byReg = new ArrayList<>();
            for (Map.Entry<String, Student> e : ix.byRegSquashed.entrySet()) {
                if (e.getKey().length() >= 6 && sq.contains(e.getKey())) byReg.add(of(e.getValue(), "registration number"));
            }
            if (!byReg.isEmpty()) {
                byReg.sort(Comparator.comparingInt((Suggestion x) -> -x.registrationNo().length()));
                return byReg;
            }
        }
        // 2. a control number or invoice number CIMS gave
        Matcher cn = NUMBER.matcher(text.replaceAll("\\s", ""));
        while (cn.find()) {
            List<Suggestion> byCn = jdbc.query("""
                    select distinct s.id from control_numbers c join invoices i on i.id = c.invoice_id
                    join students s on (i.payer_type = 'STUDENT' and s.id = i.payer_id) or (i.payer_type = 'APPLICANT' and s.applicant_id = i.payer_id)
                    where c.control_no = ?""", (rs, i) -> rs.getLong(1), cn.group(1)).stream()
                    .flatMap(id -> ix.all.stream().filter(s -> s.id().equals(id))).map(s -> of(s, "control number")).toList();
            if (!byCn.isEmpty()) return byCn;
        }
        // 3. the student's phone number
        Matcher ph = PHONE.matcher(text.replaceAll("[\\s-]", ""));
        while (ph.find()) {
            List<Student> who = ix.byPhone.get(ph.group(1));
            if (who != null && !who.isEmpty()) return who.stream().map(s -> of(s, "phone number")).toList();
        }
        // 4. the student's names: at least two of them in the narration; the most names wins, ties are left to the bursary
        Set<String> w = words(text);
        Map<Student, Integer> score = new HashMap<>();
        for (String x : w) for (Student s : ix.byWord.getOrDefault(x, Set.of())) score.merge(s, 1, Integer::sum);
        int best = score.values().stream().max(Integer::compare).orElse(0);
        if (best < 2) return List.of();
        return score.entrySet().stream().filter(e -> e.getValue() >= Math.max(2, best - 0))
                .sorted(Comparator.comparing((Map.Entry<Student, Integer> e) -> -e.getValue()).thenComparing(e -> e.getKey().name()))
                .limit(5).map(e -> of(e.getKey(), e.getValue() >= 3 || ix.wordsOf.get(e.getKey().id()).size() == e.getValue() ? "names" : "two names")).toList();
    }

    @Transactional(readOnly = true)
    public Matched match(String fileName, byte[] data) {
        List<List<String>> table = TabularFile.table(data);
        int head = -1, d = -1, cr = -1, dr = -1, amt = -1, ref = -1, txt = -1;
        List<String> header = List.of();
        for (int r = 0; r < Math.min(40, table.size()); r++) {
            List<String> h = table.get(r).stream().map(TabularFile::key).toList();
            int dd = find(h, DATE), cc = find(h, CREDIT), aa = find(h, AMOUNT);
            if (dd >= 0 && (cc >= 0 || aa >= 0)) {
                head = r; header = h; d = dd; cr = cc; amt = aa; dr = find(h, DEBIT); ref = find(h, REF); txt = find(h, TEXT);
                break;
            }
        }
        if (head < 0) {
            throw new BusinessRuleException("STATEMENT_COLUMNS", "No header row with a date and a credit (or amount) column was found in the first 40 rows. "
                    + "Keep the bank's column names, e.g. Date, Narration, Reference, Debit, Credit.");
        }
        Index ix = new Index();
        List<Line> lines = new ArrayList<>();
        for (int r = head + 1; r < table.size(); r++) {
            List<String> row = table.get(r);
            String rawDate = cell(row, d);
            BigDecimal amount = cr >= 0 ? money(cell(row, cr)) : money(cell(row, amt));
            if (cr < 0 && dr >= 0 && money(cell(row, dr)) != null && money(cell(row, dr)).signum() > 0) continue;   // a single amount column with a debit beside it
            if (amount == null || amount.signum() <= 0 || rawDate == null) continue;   // debits, balances, totals
            LocalDate date = ImportService.parseDate(rawDate);
            if (date == null) continue;
            String reference = cell(row, ref), narration = cell(row, txt);
            String all = String.join(" ", narration == null ? "" : narration, reference == null ? "" : reference);
            boolean recorded = reference != null && jdbc.queryForObject("select count(*) from payments where upper(psp_receipt_no) = upper(?) and status <> 'REVERSED'",
                    Integer.class, reference) > 0;
            List<Suggestion> found = match(ix, all);
            Suggestion first = found.isEmpty() ? null : found.get(0);
            boolean clear = found.size() == 1;
            lines.add(new Line(r + 1, date.toString(), amount, reference, narration, recorded, clear ? first : null, clear ? List.of() : found));
        }
        if (lines.isEmpty()) throw new BusinessRuleException("NO_CREDITS", "No money received (credit lines with a date) was found in the statement.");
        List<String> cols = new ArrayList<>();
        cols.add("date: " + table.get(head).get(d));
        cols.add((cr >= 0 ? "credit: " + table.get(head).get(cr) : "amount: " + table.get(head).get(amt)));
        if (ref >= 0) cols.add("reference: " + table.get(head).get(ref));
        if (txt >= 0) cols.add("narration: " + table.get(head).get(txt));
        return new Matched(fileName, lines.size(), (int) lines.stream().filter(l -> l.match() != null).count(),
                (int) lines.stream().filter(l -> l.match() == null && !l.others().isEmpty()).count(), (int) lines.stream().filter(Line::recorded).count(),
                lines.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add), lines, cols);
    }

    private static String cell(List<String> row, int i) {
        if (i < 0 || i >= row.size()) return null;
        String v = row.get(i);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** Students for the bursary to pick from when a line was not matched (registration number or name). */
    @Transactional(readOnly = true)
    public List<Student> search(String q) {
        String s = q == null ? "" : q.trim();
        if (s.length() < 3) return List.of();
        return jdbc.query("""
                select s.id, s.registration_no, concat_ws(' ', s.first_name, s.middle_name, s.surname), p.name, s.status
                from students s left join programmes p on p.id = s.programme_id
                where s.registration_no is not null
                  and (upper(s.registration_no) like upper(?) or upper(concat_ws(' ', s.first_name, s.middle_name, s.surname)) like upper(?))
                order by s.registration_no limit 15""", (rs, i) -> new Student(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)),
                "%" + s + "%", "%" + s.replaceAll("\\s+", "%") + "%");
    }

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/uuuu");

    /** The lines kept, as a payments file in Data import: checked there, then approved by the Bursar and the Internal Auditor. */
    @Transactional
    public ImportService.BatchView send(String fileName, String bank, List<SendLine> lines) {
        if (lines == null || lines.isEmpty()) throw new BusinessRuleException("NOTHING_TO_SEND", "Tick the lines to record as payments");
        String method = bank == null || bank.isBlank() ? "Bank" : bank.trim();
        StringBuilder csv = new StringBuilder("registration_no,amount,paid_date,payment_method,payment_reference,description\n");
        for (SendLine l : lines) {
            LocalDate d = ImportService.parseDate(l.paidDate());
            String reference = l.reference() == null || l.reference().isBlank()
                    ? "STMT-" + (d == null ? "" : d.toString().replace("-", "")) + "-" + l.registrationNo().replaceAll("[^A-Za-z0-9]", "") + "-" + l.amount().stripTrailingZeros().toPlainString()
                    : l.reference().trim();
            String narration = l.narration() == null ? "Bank statement" : l.narration().replaceAll("\\s+", " ").trim();
            csv.append(q(l.registrationNo())).append(',').append(l.amount().toPlainString()).append(',').append(d == null ? q(l.paidDate()) : d.format(DMY))
                    .append(',').append(q(method)).append(',').append(q(reference)).append(',').append(q(narration.length() > 120 ? narration.substring(0, 120) : narration)).append('\n');
        }
        String name = "Statement " + (fileName == null || fileName.isBlank() ? "" : fileName.trim());
        ImportService.BatchView b = imports.upload(ImportService.Kind.PAYMENTS, name.length() > 200 ? name.substring(0, 200) : name,
                csv.toString().getBytes(StandardCharsets.UTF_8), null, null);
        audit.record("STATEMENT_SENT_TO_IMPORT", "ImportBatch", b.id(), Map.of("lines", lines.size(), "file", String.valueOf(fileName)));
        return b;
    }

    private static String q(String v) {
        if (v == null) return "";
        return v.contains(",") || v.contains("\"") || v.contains("\n") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }
}
