package tz.co.msingi.cims.admission.advert;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.academic.domain.Programme;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** b313: NTA 4 to 6 shown as one Ordinary Diploma. */
class DiplomaPathsTest {

    private static Programme p(String name, int level) {
        Programme p = new Programme();
        p.setName(name);
        p.setAwardFamily(Programme.AwardFamily.NTA);
        p.setAwardLevel((short) level);
        return p;
    }

    @Test
    void theLevelsOfAFieldAreOneDiploma() {
        Programme bt = p("Basic Technician Certificate In Agriculture Production", 4);
        Programme tc = p("Technician Certificate in Agriculture Production", 5);
        Programme od = p("Ordinary Diploma in Agriculture Production (NTA Level 6)", 6);
        Programme it = p("Basic Technician Certificate in Computing and Information Technology", 4);
        Programme nva = p("Electrical Installation", 3);
        nva.setAwardFamily(Programme.AwardFamily.NVA);
        assertThat(DiplomaPaths.displayName(bt)).isEqualTo("Ordinary Diploma in Agriculture Production");
        assertThat(DiplomaPaths.displayName(od)).isEqualTo("Ordinary Diploma in Agriculture Production");
        assertThat(DiplomaPaths.displayName(nva)).isEqualTo("Electrical Installation");
        assertThat(DiplomaPaths.years(4)).isEqualTo(3);
        assertThat(DiplomaPaths.years(5)).isEqualTo(2);
        assertThat(DiplomaPaths.years(6)).isEqualTo(1);
        List<List<Programme>> groups = DiplomaPaths.group(List.of(tc, it, nva, bt, od), x -> x);
        assertThat(groups).hasSize(3);
        assertThat(groups.get(0)).containsExactly(bt, tc, od);
        assertThat(groups.get(1)).containsExactly(it);
        assertThat(groups.get(2)).containsExactly(nva);
    }
}
