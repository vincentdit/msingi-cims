package tz.co.msingi.cims.exams.layout;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tz.co.msingi.cims.academic.domain.Programme;
import tz.co.msingi.cims.registry.Student;

import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** b321: the values about the person (and their programme) that both NACTVET files can carry. */
public final class PersonFields {

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private PersonFields() {
    }

    /** Each student's Form Four index number with its year (S9999/0001/2020), from their application. */
    public static Map<Long, String> indexNumbers(NamedParameterJdbcTemplate jdbc, Collection<Long> studentIds) {
        Map<Long, String> out = new HashMap<>();
        if (studentIds.isEmpty()) return out;
        jdbc.query("""
                select s.id, a.necta_index_number, a.necta_exam_year from students s join applicants a on a.id = s.applicant_id
                where s.id in (:ids) and a.necta_index_number is not null and a.necta_index_number <> ''""", Map.of("ids", studentIds), rs -> {
            String idx = rs.getString(2).trim();
            int year = rs.getInt(3);
            out.put(rs.getLong(1), !rs.wasNull() && year > 0 && !idx.matches(".*/\\d{4}$") ? idx + "/" + year : idx);
        });
        return out;
    }

    /** The value of a person field, or {@code NOT_A_PERSON_FIELD} when the field is about something else. */
    public static Object value(String field, int serial, Student st, String index, Programme p) {
        String first = nz(st == null ? null : st.getFirstName()), middle = nz(st == null ? null : st.getMiddleName()), sur = nz(st == null ? null : st.getSurname());
        return switch (field) {
            case "SN" -> serial;
            case "VERIFICATION_NO" -> st == null ? null : st.getNactvetVerificationNo();
            case "NACTVET_REG_NO" -> st == null ? null : st.nactvetNumber();
            case "COLLEGE_REG_NO" -> st == null ? null : st.getRegistrationNo();
            case "FORM_FOUR_INDEX" -> index;
            case "SURNAME" -> sur;
            case "FIRST_NAME" -> first;
            case "MIDDLE_NAME" -> middle;
            case "OTHER_NAMES" -> (first + " " + middle).trim();
            case "FULL_NAME" -> String.join(" ", first, middle, sur).replaceAll("\\s+", " ").trim();
            case "SEX" -> st == null || st.getSex() == null ? null : st.getSex().substring(0, 1);
            case "SEX_WORD" -> st == null ? null : LayoutSheet.sexWord(st.getSex());
            case "DATE_OF_BIRTH" -> st == null || st.getDateOfBirth() == null ? null : st.getDateOfBirth().format(DMY);
            case "PROGRAMME_CODE" -> p == null ? null : p.getNactvetCode();
            case "PROGRAMME_NAME" -> p == null ? null : p.getName();
            default -> NOT_A_PERSON_FIELD;
        };
    }

    public static final Object NOT_A_PERSON_FIELD = new Object();

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }
}
