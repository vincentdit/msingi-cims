package tz.co.msingi.cims.integration.nactvet;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** NACTVET's ca-components and se-results answers, as NACTVET sends them. */
class NactvetMarksParseTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void caComponents() throws Exception {
        NactvetMarksClient.Answer a = LiveNactvetMarksClient.parseCa(JSON.readTree("""
                {"code":200,"message":"Success","programme_id":"1b6c88deba258d0f16439fc782e76a5d62a9d6c0","academic_year":"2023/2024","level":"NTA5",
                 "semester":"ONE","intake":"SEPT","reg_number":"NS0387/0024/2021","exam_number":"CMT5SE1/KCHA/2023/1","total_records":2,
                 "params":[
                  {"module_code":"CMT05101","module_name":"Clinical Pharmacology","WRI":8.55,"WRII":10.2,"AssgmI":4.25,"AssgmII":3.5,"OSPE_OSCE":0,"PR":0,
                   "Oral":0,"Clinical":0,"CSP":0,"PPB":0,"PRA":0,"RP":0,"RPP":0,"FR":0,"DB":0,"FWP":0,"PF":0,"CA":26.5,"CWA":100,"SEE":4,"status":"PENDING"},
                  {"module_code":"CMT05105","module_name":"Health Promotion","WRI":5.62,"WRII":5.85,"AssgmI":1.62,"AssgmII":1.75,"OSPE_OSCE":0,"PR":0,
                   "Oral":0,"Clinical":0,"CSP":0,"PPB":0,"PRA":0,"RP":0,"RPP":0,"FR":18.8,"DB":0,"FWP":0,"PF":0,"CA":33.65,"CWA":95,"SEE":4,"status":"PENDING"}]}"""));
        assertThat(a.registrationNumber()).isEqualTo("NS0387/0024/2021");
        assertThat(a.examNumber()).isEqualTo("CMT5SE1/KCHA/2023/1");
        assertThat(a.rows()).hasSize(2);
        NactvetMarksClient.Row r = a.rows().get(0);
        assertThat(r.moduleCode()).isEqualTo("CMT05101");
        assertThat(r.ca()).isEqualByComparingTo("26.5");
        assertThat(r.attendance()).isEqualByComparingTo("100");
        assertThat(r.caItems()).containsOnlyKeys("WRI", "WRII", "AssgmI", "AssgmII");
        assertThat(r.status()).isEqualTo("PENDING");
        assertThat(a.rows().get(1).caItems()).containsKey("FR");
    }

    @Test
    void seResults() throws Exception {
        NactvetMarksClient.Answer a = LiveNactvetMarksClient.parseSe(JSON.readTree("""
                {"code":200,"message":"Success","reg_number":"NS0387/0024/2021","params":[
                  {"module_code":"CMT05101","module_name":"Clinical Pharmacology","CA":26.5,"WR":"","PR":"","SE":40.2,"status":"CONFIRMED"},
                  {"module_code":"CMT05102","module_name":"Internal Medicine I","CA":22.98,"WR":67,"PR":61,"SE":37.8,"status":"CONFIRMED"}]}"""));
        assertThat(a.rows()).hasSize(2);
        assertThat(a.rows().get(0).written()).isNull();
        assertThat(a.rows().get(0).se()).isEqualByComparingTo("40.2");
        assertThat(a.rows().get(1).written()).isEqualByComparingTo("67");
        assertThat(a.rows().get(1).practical()).isEqualByComparingTo("61");
        assertThat(a.rows().get(1).status()).isEqualTo("CONFIRMED");
    }

    @Test
    void nothingOrRefused() throws Exception {
        NactvetMarksClient.Answer a = LiveNactvetMarksClient.parseCa(JSON.readTree("{\"code\":404,\"message\":\"No records found\"}"));
        assertThat(a.rows()).isEmpty();
        assertThat(a.message()).isEqualTo("No records found");
        assertThatThrownBy(() -> LiveNactvetMarksClient.parseSe(JSON.readTree("{\"code\":401,\"message\":\"Unauthorized\"}")))
                .isInstanceOf(NactvetUnavailableException.class).hasMessageContaining("NACTE_AUTHORIZATION");
    }
}
