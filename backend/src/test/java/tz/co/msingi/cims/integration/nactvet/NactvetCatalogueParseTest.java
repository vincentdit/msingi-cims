package tz.co.msingi.cims.integration.nactvet;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** NACTVET's institutionprogrammeall rows as NACTVET sends them (b95): its own spellings and its empty values. */
class NactvetCatalogueParseTest {

    private static final String PAGE = """
            {"params":[
              {"institution":"A3 Institute of Professional Studies","ownership":"Private","registration_number":"REG/HAS/191",
               "institution_id":"5e771c4e4907c61b78c675145024b1e582354789","institution_code":"","mobile_number":"0754786741",
               "programme":"Technician Certificate In Diagnostic Radiography","programme_level":"NTA5",
               "programe_id":"f6bdac40bc8d2782f7361aa1ba95e2a8a0c3742c","programe_code":"DRT",
               "board_name":"Health and Allied Sciences (HAS)","board_code":"HAS","programme_fee":1600000,
               "male_capacity":50,"female_capacity":50,"total_capacity":100,"duration":1,
               "category_name":"DIAGNOSTIC RADIOGRAPHY","category_code":"TC0064",
               "entry_requirement":"Holders of Basic Technician Certificate (NTA Level 4) in  Diagnostic Radiography",
               "specefic_necta_requirement":[{"subject_name":"HAS PCB","subject_code":"1176","minimum_points":4,"exam_type":1}],
               "specefic_nta_requirement":[{"programme_dip_name":"DIAGNOSTIC RADIOGRAPHY","programme_dip_code":"BT0064","minimum_GPA":"2.0","priority":1,"exam_type":7}],
               "region":"Pwani","district":"Kibaha District Counci"},
              {"institution":"Abdulrahman Al- Sumait  University","ownership":"Private","registration_number":"U/TLF/11",
               "institution_id":"9d566ce8c8ee9c2d9449e82c7760af6f9fbd5960","institution_code":"","mobile_number":"0714541186",
               "programme":"Basic Technician Certificate In Office Administration","programme_level":"NTA4",
               "programe_id":"06b715408bef417c50a8e92c8dfafad9f1713424","programe_code":" -",
               "board_name":"Business, Tourism and Planning (BTP)","board_code":"BTP","programme_fee":650000,
               "male_capacity":0,"female_capacity":0,"total_capacity":100,"duration":1,
               "category_name":"SECRETARIAL","category_code":"BT0026","entry_requirement":"CSEE with four passes",
               "specefic_necta_requirement":[],"specefic_nta_requirement":[],"region":"Zanzibar Urban/West","district":"Magharibi District"}],
             "code":200,"message":"OK","pagination":{"page_number":1,"page_size":20,"total_records":7320,"total_pages":366,"records_on_page":20}}""";

    @Test
    void rowsAreReadWithNactvetsSpellingsAndKeptWhole() {
        List<NactvetCatalogueClient.Offering> rows = LiveNactvetCatalogueClient.parse(JsonMapper.builder().build().readTree(PAGE));
        assertThat(rows).hasSize(2);
        var tc = rows.get(0);
        assertThat(tc.programmeId()).isEqualTo("f6bdac40bc8d2782f7361aa1ba95e2a8a0c3742c");
        assertThat(tc.courseCode()).isEqualTo("DRT");
        assertThat(tc.categoryName()).isEqualTo("DIAGNOSTIC RADIOGRAPHY");
        assertThat(tc.categoryCode()).isEqualTo("TC0064");
        assertThat(tc.programmeFee()).isEqualTo("1600000");
        assertThat(tc.institutionCode()).isNull();
        assertThat(tc.ntaEntryMinGpa()).isEqualTo("2.0");
        assertThat(tc.ntaEntryExamType()).isEqualTo("7");
        assertThat(tc.specificNectaRequirement()).isEqualTo("HAS PCB:4");
        assertThat(tc.raw()).contains("specefic_nta_requirement", "BT0064", "priority");
        var bt = rows.get(1);
        assertThat(bt.courseCode()).isNull();     // " -" is NACTVET's empty value
        assertThat(bt.categoryCode()).isEqualTo("BT0026");
    }
}
