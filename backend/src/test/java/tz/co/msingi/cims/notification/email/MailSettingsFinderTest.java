package tz.co.msingi.cims.notification.email;

import org.junit.jupiter.api.Test;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** b288: the outgoing server is found from the domain's mail servers, and only reachable ones are advised. */
class MailSettingsFinderTest {

    @Test
    void theProviderIsKnownFromItsMailServers() {
        assertThat(MailSettingsFinder.domainOf("No-Reply@TaboraPolytechnic.ac.tz")).isEqualTo("taborapolytechnic.ac.tz");
        assertThatThrownBy(() -> MailSettingsFinder.domainOf("registry")).isInstanceOf(BusinessRuleException.class);
        assertThat(MailSettingsFinder.provider(List.of("mx1.hostinger.com", "mx2.hostinger.com")).smtpHost()).isEqualTo("smtp.hostinger.com");
        assertThat(MailSettingsFinder.provider(List.of("college-ac-tz.mail.protection.outlook.com")).smtpHost()).isEqualTo("smtp.office365.com");
        assertThat(MailSettingsFinder.provider(List.of("aspmx.l.google.com")).smtpHost()).isEqualTo("smtp.gmail.com");
        assertThat(MailSettingsFinder.provider(List.of("mail.cims.ac.tz"))).isNull();
        // cPanel-style hosting: the usual names on the domain, then the MX host itself
        assertThat(MailSettingsFinder.candidates("college.ac.tz", List.of("mail.college.ac.tz", "kilongwe.duhosting.tz"), null))
                .containsExactly("mail.college.ac.tz", "smtp.college.ac.tz", "kilongwe.duhosting.tz");
    }

    @Test
    void theAdviceNamesTheFirstServerThatAnswers() {
        MailSettingsFinder f = new MailSettingsFinder() {
            @Override
            List<String> mx(String domain) {
                return List.of("mx1.hostinger.com");
            }

            @Override
            boolean reachable(String host, int port) {
                return port == 587;
            }
        };
        var found = f.find("no-reply@taborapolytechnic.ac.tz");
        assertThat(found.provider()).isEqualTo("Hostinger");
        assertThat(found.candidates()).hasSize(2);
        assertThat(found.advice()).contains("smtp.hostinger.com").contains("STARTTLS on port 587");
    }
}
