package tz.co.msingi.cims.platform.imports;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Dates, districts and NTA levels as people type them in import files (b117). */
class ImportValuesTest {

    @Test
    void datesInTheFormsPeopleUse() {
        LocalDate d = LocalDate.of(2005, 3, 14);
        for (String v : List.of("2005-03-14", "2005-3-14", "2005/3/14", "14/03/2005", "14/3/2005", "14-03-2005", "14.03.2005", "14/03/05",
                "14 Mar 2005", "14-Mar-2005", "14 March 2005", "14th March, 2005", "March 14, 2005", "03/14/2005", "14/03/2005 00:00:00",
                "2005-03-14T00:00", "38425")) {
            assertThat(ImportValidator.parseDate(v)).as(v).isEqualTo(d);
        }
        assertThat(ImportValidator.parseDate("12/05/98")).isEqualTo(LocalDate.of(1998, 5, 12));
        assertThat(ImportValidator.parseDate("05/12/2004")).isEqualTo(LocalDate.of(2004, 12, 5));    // day first when both can be the month
        assertThat(ImportValidator.parseDate("31/02/2005")).isNull();
        assertThat(ImportValidator.parseDate("unknown")).isNull();
    }

    @Test
    void datesAreKeptTheWayPeopleReadThem() {
        java.util.Map<String, String> row = new java.util.LinkedHashMap<>();
        row.put("dateofbirth", "35105.0");
        row.put("ntaawardyear", "35105");
        row.put("nextofkindate", "2005-3-14");
        row.put("dateofadmission", "not a date");
        ImportValidator.readableDates(List.of(row));
        assertThat(row).containsEntry("dateofbirth", "10/02/1996").containsEntry("ntaawardyear", "35105")
                .containsEntry("nextofkindate", "14/03/2005").containsEntry("dateofadmission", "not a date");
    }

    @Test
    void districtsNamedAfterTheirCouncils() {
        List<String> tabora = List.of("Igunga", "Kaliua", "Nzega", "Sikonge", "Tabora CBD", "Urambo", "Uyui");
        for (String v : List.of("Tabora CBD", "tabora", "Tabora Municipal", "Tabora Muncipal", "Tabora Municipality", "Tabora MC", "Tabora Urban",
                "Tabora Mjini", "Manispaa ya Tabora")) {
            assertThat(ImportValidator.districtOf(tabora, v)).as(v).isEqualTo("Tabora CBD");
        }
        assertThat(ImportValidator.districtOf(tabora, "Uyui DC")).isEqualTo("Uyui");
        // Tabora DC is the district council around the town: Uyui, never Tabora CBD (b118)
        for (String v : List.of("Tabora DC", "Tabora Dc", "tabora  dc", "Tabora Rural", "Tabora District Council"))
            assertThat(ImportValidator.districtOf(tabora, v)).as(v).isEqualTo("Uyui");
        assertThat(ImportValidator.districtOf(List.of("Kigoma", "Kigoma CBD", "Uvinza"), "Kigoma DC")).isEqualTo("Kigoma");
        assertThat(ImportValidator.districtOf(List.of("Kigoma", "Kigoma CBD", "Uvinza"), "Kigoma Municipal")).isEqualTo("Kigoma CBD");
        assertThat(ImportValidator.districtOf(List.of("Musoma CBD", "Butiama"), "Musoma DC")).isNull();
        assertThat(ImportValidator.districtOf(tabora, "Nzega District Council")).isEqualTo("Nzega");
        assertThat(ImportValidator.districtOf(tabora, "Kahama")).isNull();
        // two of the same place: the town council or the district council
        List<String> two = List.of("Kibaha", "Kibaha Urban", "Mkuranga");
        assertThat(ImportValidator.districtOf(two, "Kibaha TC")).isEqualTo("Kibaha Urban");
        assertThat(ImportValidator.districtOf(two, "Kibaha DC")).isEqualTo("Kibaha");
    }

    @Test
    void ntaLevelFromTheAwardName() {
        assertThat(ImportValidator.levelFromName("Ordinary Diploma in Nursing (NTA Level 6)")).isEqualTo("6");
        assertThat(ImportValidator.levelFromName("Technician Certificate in Educational Management")).isEqualTo("5");
        assertThat(ImportValidator.levelFromName("Basic Technician Certificate")).isEqualTo("4");
        assertThat(ImportValidator.levelFromName("Certificate")).isNull();
    }
}
