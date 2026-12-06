package tz.co.msingi.cims.registry;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.numbering.NumberSequenceService;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.util.List;
import java.util.Map;

/**
 * b222: the college's own registration number in the CIMS format (Registry › Numbering), for students who come into CIMS by a Data import
 * (from NACTVET or a file) as well as by hand-over from admissions. The NACTVET registration number is kept apart, in the student's
 * NACTVET number. Uses the same running numbers as the hand-over, so a number is never given twice.
 */
@Component
@RequiredArgsConstructor
public class RegistrationNumbers {

    private final JdbcTemplate jdbc;
    private final NumberSequenceService sequences;

    /** The next free number for a student of the programme who entered in the academic year and intake. */
    public String next(Long programmeId, Long academicYearId, Long intakeId) {
        Map<String, Object> t = jdbc.queryForMap("select code, registration_no_pattern from tenants where id = ?", TenantContext.requireTenantId());
        String p = (String) t.get("registration_no_pattern");
        RegistrationNumberPattern pattern = RegistrationNumberPattern.parse(p == null || p.isBlank() ? RegistrationNumberPattern.DEFAULT : p);
        List<Map<String, Object>> prog = jdbc.queryForList("select code, award_family, award_level from programmes where id = ?", programmeId);
        if (prog.isEmpty()) throw new BusinessRuleException("NO_PROGRAMME", "The student's programme is not in CIMS");
        Integer year = jdbc.queryForList("select extract(year from start_date)::int from academic_years where id = ?", Integer.class, academicYearId)
                .stream().findFirst().orElse(null);
        if (year == null) throw new BusinessRuleException("NO_ACADEMIC_YEAR", "The student's entry year is not in CIMS");
        String intake = intakeId == null ? "SEPTEMBER"
                : jdbc.queryForList("select code from intakes where id = ?", String.class, intakeId).stream().findFirst().orElse("SEPTEMBER");
        RegistrationNumberPattern.Values v = new RegistrationNumberPattern.Values((String) t.get("code"), (String) prog.get(0).get("code"),
                String.valueOf(prog.get(0).get("award_family")), ((Number) prog.get(0).get("award_level")).intValue(), year, intake);
        String sequenceName = "REGNO:" + pattern.prefix(v);
        for (int attempt = 0; attempt < 1000; attempt++) {
            String candidate = pattern.render(v, sequences.next(sequenceName));
            if (jdbc.queryForObject("select count(*) from students where upper(registration_no) = upper(?)", Integer.class, candidate) == 0) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not find a free registration number for " + sequenceName);
    }
}
