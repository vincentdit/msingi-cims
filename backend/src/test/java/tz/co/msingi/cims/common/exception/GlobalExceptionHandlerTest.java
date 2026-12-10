package tz.co.msingi.cims.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/** b285: refused values come back as the caller's error (400), saying which value and why. */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler h = new GlobalExceptionHandler();

    private static DataIntegrityViolationException db(String message) {
        return new DataIntegrityViolationException("could not execute statement", new SQLException(message));
    }

    @Test
    void fieldNamesAreReadable() {
        assertThat(GlobalExceptionHandler.humanise("nextOfKinPhone")).isEqualTo("Next of kin phone");
        assertThat(GlobalExceptionHandler.humanise("dates[0].dueDate")).isEqualTo("Dates 1 due date");
        assertThat(GlobalExceptionHandler.humanise("contact_email")).isEqualTo("Contact email");
        assertThat(GlobalExceptionHandler.withField("email", "must be a well-formed email address")).isEqualTo("Email: must be a well-formed email address");
        assertThat(GlobalExceptionHandler.withField("phone", "Enter a Tanzanian mobile number")).isEqualTo("Enter a Tanzanian mobile number");
    }

    @Test
    void databaseRefusalsAreTheCallersToCorrect() {
        var tooLong = h.integrity(db("ERROR: value too long for type character varying(120)"));
        assertThat(tooLong.getStatus()).isEqualTo(400);
        assertThat(tooLong.getDetail()).contains("at most 120 characters");
        var missing = h.integrity(db("ERROR: null value in column \"programme_id\" of relation \"students\" violates not-null constraint"));
        assertThat(missing.getStatus()).isEqualTo(400);
        assertThat(missing.getDetail()).isEqualTo("Programme is required.");
        assertThat(h.integrity(db("ERROR: new row for relation \"x\" violates check constraint \"ck_x\"")).getStatus()).isEqualTo(400);
        var dup = h.integrity(db("ERROR: duplicate key value violates unique constraint \"uq_user_accounts_email\""));
        assertThat(dup.getStatus()).isEqualTo(409);
        assertThat(dup.getDetail()).contains("e-mail already belongs");
    }
}
