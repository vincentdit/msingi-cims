package tz.co.msingi.cims.registry.nactvet;

import org.springframework.jdbc.core.JdbcTemplate;
import tz.co.msingi.cims.integration.nactvet.LiveNactvetEnrolmentClient;
import tz.co.msingi.cims.integration.nactvet.NactvetEnrolmentClient;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.Locale;

/**
 * b292: records on the college's students what a page of NACTVET's enrolment list shows for them (year, intake, NTA level, programme),
 * matched by NACTVET registration number. A later year is never replaced by an earlier one. Runs inside the caller's transaction.
 */
public final class NactvetEnrolmentRecorder {

    private NactvetEnrolmentRecorder() {
    }

    /** @param year and @param intake: what CIMS asked NACTVET for, used when a record does not carry its own. */
    public static int record(JdbcTemplate jdbc, List<NactvetEnrolmentClient.Enrolled> page, String year, String intake) {
        List<NactvetEnrolmentClient.Enrolled> rows = page.stream().filter(e -> e.registrationNumber() != null && !e.registrationNumber().isBlank()).toList();
        if (rows.isEmpty()) return 0;
        String asked = LiveNactvetEnrolmentClient.year(year);
        String intakeName = intake == null ? "" : intake.toUpperCase(Locale.ROOT).startsWith("MAR") ? "March" : "September";
        int n = rows.size();
        String[] reg = new String[n], yr = new String[n], lvl = new String[n], prog = new String[n], in = new String[n];
        for (int i = 0; i < n; i++) {
            var e = rows.get(i);
            reg[i] = e.registrationNumber().trim();
            String y = e.academicYear() != null ? e.academicYear() : asked;
            yr[i] = y == null ? "" : y;
            lvl[i] = e.level() == null ? "" : e.level().trim();
            prog[i] = e.programmeName() == null ? "" : e.programmeName().trim().length() > 200 ? e.programmeName().trim().substring(0, 200) : e.programmeName().trim();
            in[i] = intakeName;
        }
        return jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    with u(reg, yr, lvl, prog, intake) as (select * from unnest(?::text[], ?::text[], ?::text[], ?::text[], ?::text[])),
                         e as (select distinct on (upper(reg)) * from u order by upper(reg), yr desc)
                    update students s set nactvet_enrolled_year = e.yr, nactvet_enrolled_intake = nullif(e.intake, ''), nactvet_enrolled_level = nullif(e.lvl, ''),
                      nactvet_enrolled_programme = nullif(e.prog, ''), nactvet_enrolment_seen_at = now()
                    from e
                    where e.yr <> '' and s.nactvet_reg_no is not null and upper(s.nactvet_reg_no) = upper(e.reg)
                      and (s.nactvet_enrolled_year is null or s.nactvet_enrolled_year <= e.yr)""");
            ps.setArray(1, con.createArrayOf("text", reg));
            ps.setArray(2, con.createArrayOf("text", yr));
            ps.setArray(3, con.createArrayOf("text", lvl));
            ps.setArray(4, con.createArrayOf("text", prog));
            ps.setArray(5, con.createArrayOf("text", in));
            return ps;
        });
    }
}
