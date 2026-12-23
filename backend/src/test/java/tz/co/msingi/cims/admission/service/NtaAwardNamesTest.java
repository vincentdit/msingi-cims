package tz.co.msingi.cims.admission.service;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.admission.domain.Applicant;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.integration.nactvet.NactvetAwardClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** b465: an NTA award is the applicant's when the first name and one more name agree, an initial matching the full name. */
class NtaAwardNamesTest {

    private static Applicant necta(String first, String middle, String surname) {
        Applicant a = new Applicant();
        a.setFirstName(first);
        a.setMiddleName(middle);
        a.setSurname(surname);
        return a;
    }

    private static NactvetAwardClient.NtaAward award(String first, String middle, String surname) {
        return new NactvetAwardClient.NtaAward("NS1728/0126/2013", 2015, first, middle, surname, "M", null, null, 5, null, null, null, null, List.of());
    }

    @Test
    void anInitialOrAMissingMiddleNameIsStillTheSamePerson() {
        Applicant a = necta("SHADHIRU", "J.", "MANDWANJE");
        assertThatCode(() -> ApplicantProfileService.requireSameNames(a, award("SHADHIRU", "JUMA", "MANDWANJE"))).doesNotThrowAnyException();
        assertThatCode(() -> ApplicantProfileService.requireSameNames(a, award("Shadhiru", null, "Mandwanje"))).doesNotThrowAnyException();
        assertThatCode(() -> ApplicantProfileService.requireSameNames(a, award("SHADHIRU", "J", "MANDWANJE"))).doesNotThrowAnyException();
    }

    @Test
    void someoneElsesAwardIsRefused() {
        Applicant a = necta("SHADHIRU", "J.", "MANDWANJE");
        assertThatThrownBy(() -> ApplicantProfileService.requireSameNames(a, award("REBECA", "N", "MANDWANJE"))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> ApplicantProfileService.requireSameNames(a, award("SHADHIRU", "ALLY", "KIBWANA"))).isInstanceOf(BusinessRuleException.class);
    }
}
