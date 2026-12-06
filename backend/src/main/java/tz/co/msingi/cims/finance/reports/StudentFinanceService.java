package tz.co.msingi.cims.finance.reports;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * b219: students' fees and payments for the Bursar's office - the payment history of each student (searched, or listed by
 * programme and level) and the programme / level finance report with every student's own statement. Applicant invoices paid before
 * the student was registered (application fee, first instalment) count as the student's.
 */
@Service
@RequiredArgsConstructor
public class StudentFinanceService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    /** Which students: any filter may be left out. ntaLevel is the level the student is at now (entry level + years of study). */
    public record Filter(String q, Long programmeId, Integer ntaLevel, Integer yearOfStudy, Long academicYearId, String status,
                         LocalDate from, LocalDate to) {
        /** b221: without dates (as before). */
        public Filter(String q, Long programmeId, Integer ntaLevel, Integer yearOfStudy, Long academicYearId, String status) {
            this(q, programmeId, ntaLevel, yearOfStudy, academicYearId, status, null, null);
        }

        public Filter {
            if (from != null && to != null && from.isAfter(to)) {
                throw new tz.co.msingi.cims.common.exception.BusinessRuleException("INVALID_PERIOD", "The start of the period is after its end");
            }
        }

        boolean any() {
            return (q != null && !q.isBlank()) || programmeId != null || ntaLevel != null || yearOfStudy != null;
        }
    }

    public record StudentRow(Long studentId, String registrationNo, String name, String sex, String phone, Long programmeId,
                             String programmeCode, String programmeName, Integer ntaLevel, int yearOfStudy, String status,
                             BigDecimal billed, BigDecimal paid, BigDecimal balance, BigDecimal credit, long payments,
                             OffsetDateTime lastPaidAt) {
        public String levelLabel() {
            return (ntaLevel == null ? "" : "NTA " + ntaLevel + " · ") + "Year " + yearOfStudy;
        }
    }

    public record Totals(long students, BigDecimal billed, BigDecimal paid, BigDecimal balance, BigDecimal credit, long payments,
                         long fullyPaid, long owing) {
    }

    public record Report(Filter filter, String scope, String academicYear, Totals totals, List<StudentRow> rows) {
    }

    public record PaymentLine(String receiptNo, OffsetDateTime paidAt, BigDecimal amount, BigDecimal credit, String method,
                              String reference, String invoiceNo, String invoiceDescription, String academicYear, String status,
                              String recordedBy) {
    }

    public record InvoiceLine(String invoiceNo, String description, String academicYear, OffsetDateTime issuedAt, BigDecimal total,
                              BigDecimal paid, BigDecimal balance, String status) {
    }

    public record StudentStatement(StudentRow student, String academicYear, List<InvoiceLine> invoices, List<PaymentLine> payments,
                                   String period) {
    }

    private static final String LIVE = "i.status not in ('CANCELLED', 'CREDITED')";

    // ------------------------------------------------------------------ lists

    @Transactional(readOnly = true)
    public Report report(Filter f) {
        List<Object> args = new ArrayList<>();
        String yearCond = "";
        if (f.academicYearId() != null) {
            yearCond = " and i.academic_year_id = ?";
        }
        // b221: invoices issued in the period; payments received in the period
        String invDates = dates("i.created_at", f), payDates = dates("p.paid_at", f);
        StringBuilder where = new StringBuilder(" where 1 = 1");
        if (f.programmeId() != null) {
            where.append(" and s.programme_id = ?");
        }
        if (f.yearOfStudy() != null) where.append(" and s.year_of_study = ?");
        String status = f.status() == null || f.status().isBlank() ? "CURRENT" : f.status();
        switch (status) {
            case "ALL" -> { }
            case "CURRENT" -> where.append(" and s.status in ('ADMITTED', 'ACTIVE', 'POSTPONED', 'SUSPENDED')");
            default -> where.append(" and s.status = ?");
        }
        if (f.q() != null && !f.q().isBlank()) {
            where.append(" and (s.registration_no ilike ? or concat_ws(' ', s.first_name, s.middle_name, s.surname) ilike ?"
                    + " or concat_ws(' ', s.first_name, s.surname) ilike ? or s.phone like ?)");
        }
        String sql = """
                with inv as (
                  select s.id student_id, i.id, i.total_amount, i.paid_amount, i.status
                  from students s join invoices i on ((i.payer_type = 'STUDENT' and i.payer_id = s.id)
                                                      or (i.payer_type = 'APPLICANT' and s.applicant_id is not null and i.payer_id = s.applicant_id))
                  where true%s%s
                ), pay as (
                  select s.id student_id, count(*) n, max(p.paid_at) last_paid, coalesce(sum(p.unallocated_amount), 0) credit
                  from students s join invoices i on ((i.payer_type = 'STUDENT' and i.payer_id = s.id)
                                                      or (i.payer_type = 'APPLICANT' and s.applicant_id is not null and i.payer_id = s.applicant_id))
                  join payments p on p.invoice_id = i.id
                  where p.status <> 'REVERSED'%s%s group by s.id
                )
                select s.id, s.registration_no, concat_ws(' ', s.first_name, s.middle_name, s.surname), s.sex, s.phone, s.programme_id,
                       pr.code, pr.name, pr.award_family, pr.award_level, pr.duration_semesters, pr.entry_level, s.year_of_study, s.status,
                       coalesce((select sum(total_amount) from inv where inv.student_id = s.id and inv.status not in ('CANCELLED', 'CREDITED')), 0),
                       coalesce((select sum(paid_amount) from inv where inv.student_id = s.id and inv.status not in ('CANCELLED', 'CREDITED')), 0),
                       coalesce(pay.credit, 0), coalesce(pay.n, 0), pay.last_paid
                from students s join programmes pr on pr.id = s.programme_id left join pay on pay.student_id = s.id
                %s order by pr.code, s.year_of_study, s.registration_no limit 5000""".formatted(yearCond, invDates, yearCond, payDates, where);
        if (f.academicYearId() != null) args.add(f.academicYearId());
        dateArgs(f, args);
        if (f.academicYearId() != null) args.add(f.academicYearId());
        dateArgs(f, args);
        if (f.programmeId() != null) args.add(f.programmeId());
        if (f.yearOfStudy() != null) args.add(f.yearOfStudy());
        if (!status.equals("ALL") && !status.equals("CURRENT")) args.add(status);
        if (f.q() != null && !f.q().isBlank()) {
            String like = "%" + f.q().trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
            args.add("%" + f.q().replaceAll("\\D", "") + (f.q().replaceAll("\\D", "").isEmpty() ? "_none_" : "") + "%");
        }
        List<StudentRow> rows = jdbc.query(sql, (rs, i) -> {
            Integer level = ntaLevel(rs.getString(9), rs.getInt(10), rs.getInt(11), (Integer) rs.getObject(12), rs.getInt(13));
            BigDecimal billed = rs.getBigDecimal(15), paid = rs.getBigDecimal(16);
            return new StudentRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6),
                    rs.getString(7), rs.getString(8), level, rs.getInt(13), rs.getString(14), billed, paid, billed.subtract(paid),
                    rs.getBigDecimal(17), rs.getLong(18), rs.getObject(19, OffsetDateTime.class));
        }, args.toArray());
        if (f.ntaLevel() != null) rows = rows.stream().filter(r -> f.ntaLevel().equals(r.ntaLevel())).toList();
        return new Report(f, scope(f), yearCode(f.academicYearId()), totals(rows), rows);
    }

    static Totals totals(List<StudentRow> rows) {
        BigDecimal billed = BigDecimal.ZERO, paid = BigDecimal.ZERO, credit = BigDecimal.ZERO;
        long payments = 0, full = 0, owing = 0;
        for (StudentRow r : rows) {
            billed = billed.add(r.billed());
            paid = paid.add(r.paid());
            credit = credit.add(r.credit());
            payments += r.payments();
            if (r.balance().signum() > 0) owing++;
            else if (r.billed().signum() > 0) full++;
        }
        return new Totals(rows.size(), billed, paid, billed.subtract(paid), credit, payments, full, owing);
    }

    /** The NTA level the student is at: the programme's entry level and the years after it, never above the award. */
    static Integer ntaLevel(String family, int awardLevel, int semesters, Integer entrySet, int yearOfStudy) {
        if (!"NTA".equals(family)) return null;
        int entry = entrySet != null ? entrySet : awardLevel >= 7 ? 7 : Math.min(awardLevel, Math.max(4, awardLevel - semesters / 2 + 1));
        return Math.min(awardLevel, entry + Math.max(0, yearOfStudy - 1));
    }

    // ------------------------------------------------------------------ one student

    @Transactional(readOnly = true)
    public StudentStatement statement(Long studentId, Long academicYearId) {
        Report r = report(new Filter(null, null, null, null, academicYearId, "ALL"));
        StudentRow row = r.rows().stream().filter(x -> x.studentId().equals(studentId)).findFirst()
                .orElseThrow(() -> new NotFoundException("Student", studentId));
        return statement(row, academicYearId);
    }

    /** b221: one student's invoices issued and payments received between two days (either may be left out). */
    @Transactional(readOnly = true)
    public StudentStatement statement(Long studentId, Long academicYearId, LocalDate from, LocalDate to) {
        Report r = report(new Filter(null, null, null, null, academicYearId, "ALL", from, to));
        StudentRow row = r.rows().stream().filter(x -> x.studentId().equals(studentId)).findFirst()
                .orElseThrow(() -> new NotFoundException("Student", studentId));
        return statement(row, academicYearId, from, to);
    }

    StudentStatement statement(StudentRow row, Long academicYearId) {
        return statement(row, academicYearId, null, null);
    }

    StudentStatement statement(StudentRow row, Long academicYearId, LocalDate from, LocalDate to) {
        Long applicantId = jdbc.queryForObject("select applicant_id from students where id = ?", Long.class, row.studentId());
        String payer = """
                ((i.payer_type = 'STUDENT' and i.payer_id = ?) or (i.payer_type = 'APPLICANT' and i.payer_id = ?))""";
        String year = academicYearId == null ? "" : " and i.academic_year_id = " + academicYearId.longValue();
        List<InvoiceLine> invoices = jdbc.query("""
                select i.invoice_no, i.description, y.code, i.created_at, i.total_amount, i.paid_amount, i.status
                from invoices i left join academic_years y on y.id = i.academic_year_id
                where %s%s%s order by i.created_at""".formatted(payer, year, literal("i.created_at", from, to)),
                (rs, i) -> new InvoiceLine(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, OffsetDateTime.class),
                        rs.getBigDecimal(5), rs.getBigDecimal(6), live(rs.getString(7)) ? rs.getBigDecimal(5).subtract(rs.getBigDecimal(6)) : BigDecimal.ZERO,
                        rs.getString(7)), row.studentId(), applicantId == null ? -1L : applicantId);
        List<PaymentLine> payments = jdbc.query("""
                select p.receipt_no, p.paid_at, p.amount, p.unallocated_amount, p.source, p.psp_name, p.channel, p.psp_receipt_no,
                       p.gepg_receipt_no, i.invoice_no, i.description, y.code, p.status, p.recorded_by_name
                from payments p join invoices i on i.id = p.invoice_id left join academic_years y on y.id = i.academic_year_id
                where %s%s%s order by p.paid_at""".formatted(payer, year, literal("p.paid_at", from, to)),
                (rs, i) -> new PaymentLine(rs.getString(1), rs.getObject(2, OffsetDateTime.class), rs.getBigDecimal(3), rs.getBigDecimal(4),
                        method(rs.getString(5), rs.getString(6), rs.getString(7)), reference(rs.getString(8), rs.getString(9)),
                        rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14)),
                row.studentId(), applicantId == null ? -1L : applicantId);
        return new StudentStatement(row, yearCode(academicYearId), invoices, payments, period(from, to));
    }

    /** Every student of the report with their own statement (one page each in the PDF, one sheet each in Excel). */
    @Transactional(readOnly = true)
    public List<StudentStatement> statements(Filter f) {
        Report r = report(f);
        List<StudentStatement> out = new ArrayList<>();
        for (StudentRow row : r.rows()) out.add(statement(row, f.academicYearId(), f.from(), f.to()));
        return out;
    }

    void exported(String what, Filter f, int students) {
        Map<String, Object> d = new HashMap<>();
        d.put("scope", scope(f));
        d.put("students", students);
        audit.record("FINANCE_" + what + "_EXPORTED", "Report", null, d);
    }

    private static boolean live(String status) {
        return !"CANCELLED".equals(status) && !"CREDITED".equals(status);
    }

    /** How the money came: the mobile money network or bank as the payment service reported it, else the route. */
    static String method(String source, String psp, String channel) {
        String c = channel == null ? "" : channel.trim();
        String p = psp == null ? "" : psp.trim();
        if (!p.isEmpty() && !c.isEmpty() && !p.equalsIgnoreCase(c)) return p + " (" + pretty(c) + ")";
        if (!p.isEmpty()) return p;
        if (!c.isEmpty()) return pretty(c);
        return switch (source == null ? "" : source) {
            case "GEPG" -> "GePG";
            case "BANK" -> "Bank";
            case "COLLECTION" -> "Mobile money";
            case "INTERNAL" -> "Transfer / opening balance";
            default -> "—";
        };
    }

    private static String pretty(String s) {
        if (s.equals(s.toUpperCase(Locale.ROOT)) && s.length() > 4) {
            String t = s.replace('_', ' ').toLowerCase(Locale.ROOT);
            return Character.toUpperCase(t.charAt(0)) + t.substring(1);
        }
        return s;
    }

    private static String reference(String psp, String gepg) {
        if (psp != null && !psp.isBlank()) return psp;
        return gepg == null || gepg.isBlank() ? "—" : gepg;
    }

    String scope(Filter f) {
        List<String> parts = new ArrayList<>();
        if (f.programmeId() != null) {
            parts.add(jdbc.queryForList("select code || ' ' || name from programmes where id = ?", String.class, f.programmeId()).stream()
                    .findFirst().orElse("Programme " + f.programmeId()));
        } else parts.add("All programmes");
        if (f.ntaLevel() != null) parts.add("NTA Level " + f.ntaLevel());
        if (f.yearOfStudy() != null) parts.add("Year " + f.yearOfStudy());
        String y = yearCode(f.academicYearId());
        parts.add(y == null ? "all years" : y);
        String st = f.status() == null || f.status().isBlank() ? "CURRENT" : f.status();
        parts.add(switch (st) {
            case "ALL" -> "all students";
            case "CURRENT" -> "current students";
            default -> st.toLowerCase(Locale.ROOT) + " students";
        });
        if (f.q() != null && !f.q().isBlank()) parts.add("search \"" + f.q().trim() + "\"");
        String period = period(f.from(), f.to());
        if (period != null) parts.add(period);
        return String.join(" · ", parts);
    }

    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    /** b221: the period in words, or null when there is none. */
    static String period(LocalDate from, LocalDate to) {
        if (from != null && to != null) return DAY.format(from) + " – " + DAY.format(to);
        if (from != null) return "from " + DAY.format(from);
        if (to != null) return "up to " + DAY.format(to);
        return null;
    }

    private static String dates(String column, Filter f) {
        return (f.from() == null ? "" : " and " + column + " >= ?") + (f.to() == null ? "" : " and " + column + " < ?");
    }

    private static void dateArgs(Filter f, List<Object> args) {
        if (f.from() != null) args.add(f.from().atStartOfDay(ZONE).toOffsetDateTime());
        if (f.to() != null) args.add(f.to().plusDays(1).atStartOfDay(ZONE).toOffsetDateTime());
    }

    /** Dates are LocalDate values (never text from the request), so they are safe as SQL literals. */
    private static String literal(String column, LocalDate from, LocalDate to) {
        return (from == null ? "" : " and " + column + " >= timestamptz '" + from.atStartOfDay(ZONE).toOffsetDateTime() + "'")
                + (to == null ? "" : " and " + column + " < timestamptz '" + to.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime() + "'");
    }

    private String yearCode(Long id) {
        return id == null ? null : jdbc.queryForList("select code from academic_years where id = ?", String.class, id).stream().findFirst().orElse(null);
    }
}
