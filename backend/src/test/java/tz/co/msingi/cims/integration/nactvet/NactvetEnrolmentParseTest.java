package tz.co.msingi.cims.integration.nactvet;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** NACTVET's enrolledall answer, in the shape NOAS reads ({code, page_number, page_size, total_records, total_pages, params[]}). */
class NactvetEnrolmentParseTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void aPageOfEnrolledStudents() throws Exception {
        NactvetEnrolmentClient.Page p = LiveNactvetEnrolmentClient.parse(JSON.readTree("""
                {"code":200,"page_number":2,"page_size":200,"total_records":401,"total_pages":3,"params":[
                 {"registration_number":"ns0387/0024/2021","index_number":"S0101/0023/2020","first_name":"ABDALLAH","second_name":"RASHAD",
                  "last_name":"KAMULAMBA","gender":"M","date_of_birth":"2003-04-12","programme_id":"1b6c88deba258d0f16439fc782e76a5d62a9d6c0",
                  "programme_name":"Technician Certificate in Clinical Medicine","level":"NTA5","institution_id":"KCHA","enrollment_status":"Enrolled"},
                 {"reg_no":"NS0387/0025/2021","username":"S0101-0024-2020","firstname":"ASHA","surname":"JUMA","dob":"12/04/2003"},
                 {"first_name":"NO NUMBER"}]}"""), 2);
        assertThat(p.pageNumber()).isEqualTo(2);
        assertThat(p.totalPages()).isEqualTo(3);
        assertThat(p.totalRecords()).isEqualTo(401);
        assertThat(p.students()).hasSize(2);
        NactvetEnrolmentClient.Enrolled a = p.students().get(0);
        assertThat(a.registrationNumber()).isEqualTo("NS0387/0024/2021");
        assertThat(a.indexNumber()).isEqualTo("S0101/0023/2020");
        assertThat(a.middleName()).isEqualTo("RASHAD");
        assertThat(a.dateOfBirth()).isEqualTo(LocalDate.of(2003, 4, 12));
        assertThat(a.level()).isEqualTo("NTA5");
        assertThat(p.students().get(1).indexNumber()).isEqualTo("S0101-0024-2020");
        assertThat(p.students().get(1).dateOfBirth()).isEqualTo(LocalDate.of(2003, 4, 12));
    }

    @Test
    void nothingOrRefused() throws Exception {
        NactvetEnrolmentClient.Page p = LiveNactvetEnrolmentClient.parse(JSON.readTree("{\"code\":404,\"message\":\"No records found\"}"), 1);
        assertThat(p.students()).isEmpty();
        assertThat(p.message()).isEqualTo("No records found");
        assertThatThrownBy(() -> LiveNactvetEnrolmentClient.parse(JSON.readTree("{\"code\":403,\"message\":\"Forbidden\"}"), 1))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("NACTE_AUTHORIZATION");
    }
}
