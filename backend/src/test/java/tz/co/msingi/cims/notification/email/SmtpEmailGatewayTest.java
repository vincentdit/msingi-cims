package tz.co.msingi.cims.notification.email;

import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** b284: replies never reach the no-reply address. */
class SmtpEmailGatewayTest {

    private final List<MimeMessage> sent = new ArrayList<>();
    private final JavaMailSenderImpl sender = new JavaMailSenderImpl() {
        @Override
        public void send(MimeMessage... messages) {
            sent.addAll(List.of(messages));
        }
    };

    private EmailGateway.Outgoing mail(String replyTo) {
        return new EmailGateway.Outgoing("no-reply@cims.ac.tz", "Tabora Poly", "student@example.com", "Asha", "Receipt", "Your receipt.",
                null, null, null, "1-1", replyTo);
    }

    @Test
    void repliesGoToTheCollegeOrThePlatformAddressNeverToNoReply() throws Exception {
        var withFallback = new SmtpEmailGateway(sender, new EmailProperties("smtp", "no-reply@cims.ac.tz", true, "support@cims.ac.tz"));
        assertThat(withFallback.send(mail("registry@teapct.ac.tz")).accepted()).isTrue();
        MimeMessage m = sent.getLast();
        assertThat(m.getReplyTo()[0].toString()).isEqualTo("registry@teapct.ac.tz");
        assertThat(m.getHeader("Auto-Submitted")[0]).isEqualTo("auto-generated");
        assertThat(m.getHeader("X-Auto-Response-Suppress")[0]).isEqualTo("All");
        assertThat(m.getContent().toString()).contains("Your receipt.").contains("does not receive replies")
                .contains("write to registry@teapct.ac.tz");

        withFallback.send(mail(null));
        assertThat(sent.getLast().getReplyTo()[0].toString()).isEqualTo("support@cims.ac.tz");

        var none = new SmtpEmailGateway(sender, new EmailProperties("smtp", "no-reply@cims.ac.tz", true, " "));
        none.send(mail(null));
        MimeMessage n = sent.getLast();
        // without a Reply-To header mail clients answer the From address; the text then asks not to reply
        assertThat(n.getHeader("Reply-To")).isNull();
        assertThat(n.getContent().toString()).contains("Please do not reply");
    }
}
