package tz.co.msingi.cims.notification;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.notification.MessagingDtos.CountRow;
import tz.co.msingi.cims.notification.MessagingDtos.MessageView;
import tz.co.msingi.cims.notification.MessagingDtos.Overview;
import tz.co.msingi.cims.notification.MessagingDtos.SettingsRequest;
import tz.co.msingi.cims.notification.MessagingDtos.TemplateRequest;
import tz.co.msingi.cims.notification.MessagingDtos.TemplateView;
import tz.co.msingi.cims.notification.MessagingDtos.TopupRequest;
import tz.co.msingi.cims.notification.MessagingDtos.TopupView;
import tz.co.msingi.cims.notification.MessagingRepositories.MessageRepository;
import tz.co.msingi.cims.notification.MessagingRepositories.MessageTemplateRepository;
import tz.co.msingi.cims.notification.MessagingRepositories.MessagingSettingsRepository;
import tz.co.msingi.cims.notification.MessagingRepositories.SmsTopupRepository;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.notification.sms.SenderNameService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/** Messaging settings, the SMS bundle, event message templates and the message log. */
@Service
@RequiredArgsConstructor
public class MessagingAdminService {

    private static final ZoneId ZONE = ZoneId.of("Africa/Dar_es_Salaam");

    private final MessagingSettingsRepository settingsRepo;
    private final MessageTemplateRepository templates;
    private final tz.co.msingi.cims.platform.tenancy.TenantRepository tenantRepo;
    private final MessageRepository messages;
    private final SmsTopupRepository topups;
    private final SenderNameService senderNames;
    private final tz.co.msingi.cims.notification.sms.SmsProviderService providers;
    private final AuditService audit;
    private final tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService ownAccounts;
    @Value("${cims.sms.mode:simulated}")
    private String gatewayMode;
    /** Whether messages the simulated gateway "sends" use the bundle (true in tests; on a server they cost nothing). */
    @Value("${cims.sms.credit-limit:500}")
    private long creditLimit;
    @Value("${cims.sms.charge-simulated:false}")
    private boolean chargeSimulated;

    // ------------------------------------------------------------------ settings and bundle

    /** SMS parts left in the bundle. */
    @Transactional(readOnly = true)
    public long balance() {
        return topups.totalUnits() - used();
    }

    private long used() {
        return chargeSimulated ? messages.usedParts() : messages.usedPartsLive();
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        MessagingSettings s = settingsRepo.findFirstBy().orElseGet(MessagingSettings::new);
        LocalDate first = LocalDate.now(ZONE).withDayOfMonth(1);
        OffsetDateTime from = first.atStartOfDay(ZONE).toOffsetDateTime(), to = first.plusMonths(1).atStartOfDay(ZONE).toOffsetDateTime();
        List<CountRow> byStatus = messages.statusSummary(from, to).stream()
                .map(r -> new CountRow(((Message.Status) r[0]).name(), (Long) r[1], ((Number) r[2]).longValue())).toList();
        List<CountRow> byKind = messages.kindSummary(from, to).stream()
                .map(r -> new CountRow(((Message.Kind) r[0]).name(), (Long) r[1], ((Number) r[2]).longValue())).toList();
        long parts = byKind.stream().mapToLong(CountRow::parts).sum();
        long delivered = byStatus.stream().filter(r -> r.key().equals("DELIVERED")).mapToLong(CountRow::messages).sum();
        long reported = byStatus.stream().filter(r -> r.key().equals("DELIVERED") || r.key().equals("FAILED")).mapToLong(CountRow::messages).sum();
        long purchased = topups.totalUnits(), used = used();
        var sender = senderNames.current(s.getSenderId());
        var own = ownAccounts.active();
        return new Overview(s.getDefaultLanguage(), s.getSenderId(), s.getPricePerSms(), s.getLowBalanceWarning(), purchased, used,
                purchased - used, purchased - used < s.getLowBalanceWarning(), byStatus, byKind,
                s.getPricePerSms().multiply(BigDecimal.valueOf(parts)),
                reported == 0 ? null : BigDecimal.valueOf(100.0 * delivered / reported).setScale(1, RoundingMode.HALF_UP).doubleValue(),
                topups.findAllByOrderByRecordedAtDesc().stream().map(MessagingAdminService::topupView).toList(), gatewayMode,
                sender.map(SenderNameService.SenderName::status).orElse(null), sender.map(SenderNameService.SenderName::note).orElse(null),
                own.map(tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.Own::senderId)
                        .orElseGet(() -> senderNames.effective(s.getSenderId(), providers.defaultSender())), creditLimit, messages.waitingForBundle(),
                s.isEventSmsEnabled(), messages.unsentCount(), own.isPresent() ? "OWN" : "MSINGI",
                own.map(x -> x.account().provider().label()).orElse(null), own.map(tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.Own::senderId).orElse(null));
    }

    @Transactional
    public Overview updateSettings(SettingsRequest req) {
        MessagingSettings s = settingsRepo.findFirstBy().orElseGet(MessagingSettings::new);
        s.setDefaultLanguage(req.defaultLanguage());
        s.setSenderId(req.senderId() == null || req.senderId().isBlank() ? null : req.senderId().trim());
        senderNames.request(s.getSenderId());   // a new name must be approved by TCRA and the networks before phones show it
        if (req.pricePerSms() != null) s.setPricePerSms(req.pricePerSms());   // otherwise the price of the last bundle bought from Msingi
        s.setLowBalanceWarning(req.lowBalanceWarning());
        if (req.eventSmsEnabled() != null) s.setEventSmsEnabled(req.eventSmsEnabled());
        settingsRepo.save(s);
        audit.record("MESSAGING_SETTINGS_UPDATED", "MessagingSettings", s.getId(), Map.of("language", s.getDefaultLanguage(),
                "senderId", String.valueOf(s.getSenderId()), "price", s.getPricePerSms(), "automaticSms", s.isEventSmsEnabled()));
        return overview();
    }

    static final String DISCARDED = "Discarded by the institution before it was sent";

    /**
     * b173: the Institution Admin discards messages that have not gone out (all of them, or the ones listed): they are never sent and
     * the SMS they held are released. Verification codes and messages already sent are left as they are.
     */
    @Transactional
    public MessagingDtos.DiscardResult discard(List<Long> ids) {
        List<Message> list = ids == null || ids.isEmpty() ? messages.unsent() : messages.findAllById(ids);
        List<Message> todo = list.stream().filter(m -> m.getStatus() == Message.Status.QUEUED && m.getKind() != Message.Kind.SECURITY).toList();
        if (todo.isEmpty()) throw new BusinessRuleException("NOTHING_TO_DISCARD", "There is no unsent message to discard: they have gone out already");
        long parts = 0;
        for (Message m : todo) {
            m.setStatus(Message.Status.DISCARDED);
            m.setError(DISCARDED);
            parts += m.getParts();
        }
        messages.saveAllAndFlush(todo);
        audit.record("SMS_DISCARDED", "Message", todo.get(0).getId(), Map.of("messages", todo.size(), "sms", parts,
                "all", ids == null || ids.isEmpty()));
        return new MessagingDtos.DiscardResult(todo.size(), parts, overview());
    }

    @Transactional
    /** Recorded by Msingi when an institution buys a bundle (console › Institutions › Credit SMS): the SMS go through Msingi's account. */
    public Overview topup(TopupRequest req) {
        SmsTopup t = new SmsTopup();
        t.setUnits(req.units());
        t.setAmountPaid(req.amountPaid());
        t.setReference(req.reference().trim());
        t.setRecordedAt(OffsetDateTime.now());
        t.setRecordedByName(CurrentUser.name());
        topups.save(t);
        audit.record("SMS_BUNDLE_TOPPED_UP", "SmsTopup", t.getId(), Map.of("units", t.getUnits(), "amount", t.getAmountPaid(), "reference", t.getReference()));
        return overview();
    }

    /**
     * A bundle the institution bought and paid for (a Msingi invoice), credited automatically when the payment arrives. The price per
     * SMS used for the institution's cost figures becomes the price paid.
     */
    @Transactional
    public void creditPaid(int units, java.math.BigDecimal amountPaid, java.math.BigDecimal unitPrice, String reference, String byName) {
        SmsTopup t = new SmsTopup();
        t.setUnits(units);
        t.setAmountPaid(amountPaid);
        t.setReference(reference);
        t.setRecordedAt(OffsetDateTime.now());
        t.setRecordedByName(byName);
        topups.save(t);
        if (unitPrice != null && unitPrice.signum() > 0) {
            MessagingSettings s = settingsRepo.findFirstBy().orElseGet(MessagingSettings::new);
            s.setPricePerSms(unitPrice);
            settingsRepo.save(s);
        }
        audit.record("SMS_BUNDLE_PAID_AND_CREDITED", "SmsTopup", t.getId(), Map.of("units", units, "amount", amountPaid, "reference", reference));
    }

    // ------------------------------------------------------------------ templates (FR-COM-03)

    @Transactional(readOnly = true)
    public List<TemplateView> templates() {
        // a public institution issues GePG control numbers, a private or faith-based one its own payment references: only its kind is listed
        boolean gepg = tenantRepo.findById(tz.co.msingi.cims.platform.tenancy.TenantContext.requireTenantId())
                .map(tz.co.msingi.cims.platform.tenancy.Tenant::usesGepg).orElse(true);
        String hidden = gepg ? "PAYMENT_REFERENCE" : "CONTROL_NUMBER";
        return MessageTemplates.ALL.values().stream().filter(d -> !d.code().equals(hidden))
                .map(d -> view(d, templates.findByCode(d.code()).orElse(null))).toList();
    }

    @Transactional
    public TemplateView saveTemplate(String code, TemplateRequest req) {
        MessageTemplates.Definition d = definition(code);
        MessageRender.check("English", req.bodyEn(), d.variables(), d.required());
        MessageRender.check("Kiswahili", req.bodySw(), d.variables(), d.required());
        if ("OTP_CODE".equals(code) && !req.enabled()) {
            throw new BusinessRuleException("CANNOT_DISABLE", "Verification codes cannot be switched off: applicants need them to sign up");
        }
        MessageTemplate t = templates.findByCode(code).orElseGet(() -> {
            MessageTemplate n = new MessageTemplate();
            n.setCode(code);
            return n;
        });
        t.setBodyEn(req.bodyEn().trim());
        t.setBodySw(req.bodySw().trim());
        t.setEnabled(req.enabled());
        t.setUpdatedByName(CurrentUser.name());
        templates.save(t);
        audit.record("MESSAGE_TEMPLATE_UPDATED", "MessageTemplate", t.getId(), Map.of("code", code, "enabled", t.isEnabled()));
        return view(d, t);
    }

    @Transactional
    public TemplateView resetTemplate(String code) {
        MessageTemplates.Definition d = definition(code);
        templates.findByCode(code).ifPresent(t -> {
            templates.delete(t);
            audit.record("MESSAGE_TEMPLATE_RESET", "MessageTemplate", t.getId(), Map.of("code", code));
        });
        return view(d, null);
    }

    private static MessageTemplates.Definition definition(String code) {
        MessageTemplates.Definition d = MessageTemplates.ALL.get(code);
        if (d == null) throw new tz.co.msingi.cims.common.exception.NotFoundException("Message template", code);
        return d;
    }

    private static TemplateView view(MessageTemplates.Definition d, MessageTemplate t) {
        String en = t == null ? d.en() : t.getBodyEn(), sw = t == null ? d.sw() : t.getBodySw();
        String sampleEn = SmsText.plain(MessageRender.render(en, d.sample(), "EN")), sampleSw = SmsText.plain(MessageRender.render(sw, d.sample(), "SW"));
        return new TemplateView(d.code(), d.name(), d.when(), d.group(), d.variables(), List.copyOf(d.required()), en, sw,
                t == null || t.isEnabled(), t != null, d.en(), d.sw(), sampleEn, sampleSw, SmsText.size(sampleEn).parts(),
                SmsText.size(sampleSw).parts(), t == null ? null : t.getUpdatedByName(), t == null ? null : t.getUpdatedAt());
    }

    // ------------------------------------------------------------------ log

    @Transactional(readOnly = true)
    public Page<MessageView> log(String status, String kind, String phone, Long campaignId, int page, int size) {
        Message.Status st = status == null || status.isBlank() ? null : Message.Status.valueOf(status);
        Message.Kind k = kind == null || kind.isBlank() ? null : Message.Kind.valueOf(kind);
        String digits = phone == null ? "" : phone.replaceAll("\\D", "").replaceFirst("^0", "");
        String p = digits.isEmpty() ? "" : "%" + digits + "%";
        return messages.search(st, k, p, campaignId, PageRequest.of(page, Math.min(size, 100))).map(MessageView::of);
    }

    private static TopupView topupView(SmsTopup t) {
        return new TopupView(t.getId(), t.getUnits(), t.getAmountPaid(), t.getReference(), t.getRecordedAt(), t.getRecordedByName());
    }
}
