package tz.co.msingi.cims.notification;

import tools.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.finance.web.GepgCallbackController;
import tz.co.msingi.cims.notification.MessagingDtos.CampaignDetail;
import tz.co.msingi.cims.notification.MessagingDtos.CampaignPreview;
import tz.co.msingi.cims.notification.MessagingDtos.CampaignRequest;
import tz.co.msingi.cims.notification.MessagingDtos.CampaignView;
import tz.co.msingi.cims.notification.MessagingDtos.MessageView;
import tz.co.msingi.cims.notification.MessagingDtos.Overview;
import tz.co.msingi.cims.notification.MessagingDtos.SettingsRequest;
import tz.co.msingi.cims.notification.MessagingDtos.TemplateRequest;
import tz.co.msingi.cims.notification.MessagingDtos.TemplateView;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

/** Messaging (FR-COM-01 to 03): settings and SMS bundle, event templates, bulk messages, the message log and delivery reports. */
@Slf4j
@Tag(name = "Messaging")
@RestController
@RequiredArgsConstructor
public class MessagingController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','ADMISSIONS_OFFICER','BURSAR','DEPUTY_PRINCIPAL_ACADEMIC','AUDITOR','MANAGEMENT_VIEWER')";
    private static final String SEND = "hasAnyRole('INSTITUTION_ADMIN','REGISTRAR','ADMISSIONS_OFFICER','BURSAR','DEPUTY_PRINCIPAL_ACADEMIC')";
    private static final String ADMIN = "hasRole('INSTITUTION_ADMIN')";

    private final MessagingAdminService admin;
    private final CampaignService campaigns;
    private final MessageDispatcher dispatcher;
    private final tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService ownAccounts;
    private final tz.co.msingi.cims.notification.email.InstitutionMailAccountService ownMail;
    private final tz.co.msingi.cims.notification.email.MailSettingsFinder mailFinder;   // b288
    private final TenantRepository tenants;
    private final ObjectMapper mapper;
    @Value("${cims.sms.callback-secret:change-me}")
    private String callbackSecret;

    @GetMapping("/api/messaging/overview")
    @PreAuthorize(READ)
    public Overview overview() {
        return admin.overview();
    }

    @PutMapping("/api/messaging/settings")
    @PreAuthorize(ADMIN)
    public Overview settings(@Valid @RequestBody SettingsRequest req) {
        return admin.updateSettings(req);
    }


    @GetMapping("/api/messaging/templates")
    @PreAuthorize(READ)
    public List<TemplateView> templates() {
        return admin.templates();
    }

    @PutMapping("/api/messaging/templates/{code}")
    @PreAuthorize(ADMIN)
    public TemplateView saveTemplate(@PathVariable String code, @Valid @RequestBody TemplateRequest req) {
        return admin.saveTemplate(code, req);
    }

    @DeleteMapping("/api/messaging/templates/{code}")
    @PreAuthorize(ADMIN)
    public TemplateView resetTemplate(@PathVariable String code) {
        return admin.resetTemplate(code);
    }

    @Operation(summary = "Recipients, sample messages, SMS parts and cost of a bulk message before it is sent")
    @PostMapping("/api/messaging/campaigns/preview")
    @PreAuthorize(SEND)
    public CampaignPreview preview(@Valid @RequestBody CampaignRequest req) {
        return campaigns.preview(req);
    }

    @PostMapping("/api/messaging/campaigns")
    @PreAuthorize(SEND)
    public CampaignView send(@Valid @RequestBody CampaignRequest req) {
        return campaigns.send(req);
    }

    @GetMapping("/api/messaging/campaigns")
    @PreAuthorize(READ)
    public List<CampaignView> campaigns() {
        return campaigns.list();
    }

    @GetMapping("/api/messaging/campaigns/{id}")
    @PreAuthorize(READ)
    public CampaignDetail campaign(@PathVariable Long id) {
        return campaigns.get(id);
    }

    @PostMapping("/api/messaging/campaigns/{id}/resend-failed")
    @PreAuthorize(SEND)
    public CampaignDetail resendFailed(@PathVariable Long id) {
        return campaigns.resendFailed(id);
    }

    @GetMapping("/api/messaging/messages")
    @PreAuthorize(READ)
    public tz.co.msingi.cims.common.web.PageResponse<MessageView> log(@RequestParam(required = false) String status, @RequestParam(required = false) String kind,
                                 @RequestParam(required = false) String phone, @RequestParam(required = false) Long campaignId,
                                 @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return tz.co.msingi.cims.common.web.PageResponse.of(admin.log(status, kind, phone, campaignId, page, size), m -> m);
    }

    // ------------------------------------------------------------------ b272: the institution's own mail server

    @GetMapping("/api/messaging/mail-account")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.email.InstitutionMailAccountService.View mailAccount() {
        return ownMail.view();
    }

    @Operation(summary = "b272: the institution's own mail server (SMTP); it stays off until a test e-mail goes through")
    @PutMapping("/api/messaging/mail-account")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.email.InstitutionMailAccountService.View saveMailAccount(
            @Valid @RequestBody tz.co.msingi.cims.notification.email.InstitutionMailAccountService.SaveRequest req) {
        return ownMail.save(req);
    }

    @Operation(summary = "b272: send a test e-mail through the institution's mail server; once it goes through, its e-mails use it")
    @PostMapping("/api/messaging/mail-account/test")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.email.InstitutionMailAccountService.View testMailAccount(
            @Valid @RequestBody tz.co.msingi.cims.notification.email.InstitutionMailAccountService.TestRequest req) {
        return ownMail.test(req);
    }

    @Operation(summary = "b288: the outgoing mail settings for an address, from its domain's mail servers, each tried from the CIMS server")
    @GetMapping("/api/messaging/mail-account/find")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.email.MailSettingsFinder.Found findMailSettings(@RequestParam String email) {
        return mailFinder.find(email);
    }

    @Operation(summary = "b272: back to Msingi's mail server (the institution's settings are kept, switched off)")
    @PostMapping("/api/messaging/mail-account/use-msingi")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.email.InstitutionMailAccountService.View mailUseMsingi() {
        return ownMail.useMsingi();
    }

    // ------------------------------------------------------------------ b174: the institution's own SMS account

    @GetMapping("/api/messaging/sms-account")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.View smsAccount() {
        return ownAccounts.view();
    }

    @Operation(summary = "Sets up the institution's own SMS provider account (switched on: its messages go through it, not Msingi's)")
    @PutMapping("/api/messaging/sms-account")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.View saveSmsAccount(
            @Valid @RequestBody tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.SaveRequest req) {
        return ownAccounts.save(req);
    }

    @Operation(summary = "Back to Msingi's SMS account (the institution's own is switched off, its details kept)")
    @PostMapping("/api/messaging/sms-account/use-msingi")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.View useMsingi() {
        return ownAccounts.useMsingi();
    }

    @PostMapping("/api/messaging/sms-account/test")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.View testSmsAccount() {
        return ownAccounts.test();
    }

    @PostMapping("/api/messaging/sms-account/test-sms")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.View testSms(
            @Valid @RequestBody tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.TestSms req) {
        return ownAccounts.sendTest(req);
    }

    @PostMapping("/api/messaging/sms-account/notify-address")
    @PreAuthorize(ADMIN)
    public tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.View newNotifyAddress() {
        return ownAccounts.newNotifyAddress();
    }

    @Operation(summary = "Discards messages not sent yet (all of them, or the ids given); they are never sent and release their SMS")
    @PostMapping("/api/messaging/messages/discard")
    @PreAuthorize(ADMIN)
    public MessagingDtos.DiscardResult discard(@Valid @RequestBody MessagingDtos.DiscardRequest req) {
        return admin.discard(req.ids());
    }

    /**
     * Delivery reports from the SMS aggregator. {@code reference} is the "tenantId-messageId" CIMS gave with the message.
     * Signed with HMAC-SHA256 over the raw body (header X-Sms-Signature).
     */
    @Operation(summary = "SMS delivery report callback")
    @PostMapping("/api/integrations/sms/delivery-reports")
    public ResponseEntity<Map<String, String>> deliveryReport(@RequestBody String body,
                                                              @RequestHeader(name = "X-Sms-Signature", required = false) String signature) throws Exception {
        if (signature == null || !MessageDigest.isEqual(GepgCallbackController.sign(body, callbackSecret).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("status", "REJECTED", "reason", "invalid signature"));
        }
        SmsGateway.DeliveryReport r = mapper.readValue(body, SmsGateway.DeliveryReport.class);
        Long tenantId = null;
        try {
            tenantId = r.reference() == null ? null : Long.parseLong(r.reference().substring(0, r.reference().indexOf('-')));
        } catch (RuntimeException ignored) {
            // malformed reference
        }
        var tenant = tenantId == null ? java.util.Optional.<tz.co.msingi.cims.platform.tenancy.Tenant>empty() : tenants.findById(tenantId);
        if (tenant.isEmpty()) return ResponseEntity.badRequest().body(Map.of("status", "REJECTED", "reason", "unknown reference"));
        boolean known = TenantContext.callAs(tenant.get().toInfo(), () -> dispatcher.applyReportInNewTx(r));
        return known ? ResponseEntity.ok(Map.of("status", "ACCEPTED"))
                : ResponseEntity.badRequest().body(Map.of("status", "REJECTED", "reason", "unknown message"));
    }
}
