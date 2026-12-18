package tz.co.msingi.cims.notification;

import tz.co.msingi.cims.platform.jobs.JobLock;
import java.time.Duration;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.notification.MessagingRepositories.MessageRepository;
import tz.co.msingi.cims.notification.MessagingRepositories.MessagingSettingsRepository;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hands queued messages to the SMS gateway once the transaction that queued them has committed (transactional outbox),
 * retries what the gateway refused (up to three attempts, then FAILED) and applies delivery reports.
 * <p>b142: when Msingi's account with the SMS provider is out of credit, nothing is the message's fault: the message keeps waiting,
 * queued, without using up an attempt, and sending pauses for {@link #CREDIT_PAUSE} before it is tried again, so the messages go
 * out once the account is topped up instead of failing (162 of one college's messages failed that way in November 2026).
 * <p>b143: automatic messages go out without a bundle only up to the credit limit ({@code cims.sms.credit-limit}, 500 SMS): past
 * it they wait, queued, until the institution's next bundle is credited. Verification codes always go out; bulk messages already
 * need a bundle.
 */
@Slf4j
@Component
public class MessageDispatcher {

    private final JobLock jobLock;

    static final int MAX_ATTEMPTS = 3;
    static final java.time.Duration CREDIT_PAUSE = java.time.Duration.ofMinutes(10);
    private volatile java.time.Instant pausedUntil = java.time.Instant.EPOCH;
    private static final Object KEY = new Object();

    private final MessageRepository messages;
    private final MessagingRepositories.SmsTopupRepository topups;
    @Value("${cims.sms.credit-limit:500}")
    private long creditLimit;
    @Value("${cims.sms.charge-simulated:false}")
    private boolean chargeSimulated;
    static final String WAITING_FOR_BUNDLE = "Waiting for an SMS bundle: the institution has used its %d SMS of credit";
    private final MessagingSettingsRepository settings;
    private final TenantRepository tenants;
    private final SmsGateway gateway;
    private final tz.co.msingi.cims.notification.sms.SenderNameService senderNames;
    private final tz.co.msingi.cims.notification.sms.SmsProviderService providers;
    private final tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService ownAccounts;
    /** b174: institutions whose own SMS account ran out of credit, and until when their sending pauses (Msingi's account is not affected). */
    private final java.util.Map<Long, java.time.Instant> ownPausedUntil = new java.util.concurrent.ConcurrentHashMap<>();
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final TransactionTemplate newTx;
    private final boolean async;
    private final ExecutorService executor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "sms-dispatch");
        t.setDaemon(true);
        return t;
    });

    public MessageDispatcher(MessageRepository messages, MessagingSettingsRepository settings, TenantRepository tenants, SmsGateway gateway,
                             PlatformTransactionManager txManager, @Value("${cims.sms.async:true}") boolean async, JobLock jobLock,
                             tz.co.msingi.cims.notification.sms.SenderNameService senderNames,
                             tz.co.msingi.cims.notification.sms.SmsProviderService providers,
                             MessagingRepositories.SmsTopupRepository topups,
                             tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService ownAccounts,
                             org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.topups = topups;
        this.ownAccounts = ownAccounts;
        this.senderNames = senderNames;
        this.providers = providers;
        this.jobLock = jobLock;
        this.messages = messages;
        this.settings = settings;
        this.tenants = tenants;
        this.gateway = gateway;
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.async = async;
    }

    /** Sends the message once the current transaction commits (immediately if there is none). */
    @SuppressWarnings("unchecked")
    void afterCommit(TenantContext.TenantInfo tenant, Long messageId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            dispatch(tenant, List.of(messageId));
            return;
        }
        List<Long> pending = (List<Long>) TransactionSynchronizationManager.getResource(KEY);
        if (pending == null) {
            List<Long> ids = new ArrayList<>();
            TransactionSynchronizationManager.bindResource(KEY, ids);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(KEY);
                    if (status == STATUS_COMMITTED) dispatch(tenant, List.copyOf(ids));
                }
            });
            pending = ids;
        }
        pending.add(messageId);
    }

    private void dispatch(TenantContext.TenantInfo tenant, List<Long> ids) {
        Runnable work = () -> TenantContext.runAs(tenant, () -> ids.forEach(this::deliverSafely));
        if (async) executor.submit(work);
        else work.run();
    }

    private void deliverSafely(Long id) {
        try {
            newTx.executeWithoutResult(s -> deliver(id));
        } catch (RuntimeException e) {
            log.error("Could not dispatch message {}", id, e);
        }
    }

    /** Hands one queued message to the gateway (in the current tenant and transaction). */
    void deliver(Long id) {
        Message m = messages.findById(id).orElse(null);
        if (m == null || m.getStatus() != Message.Status.QUEUED) return;
        boolean own = ownAccounts.active().isPresent();
        if (own ? ownPaused() : paused()) return;   // the account in use is out of credit: the message waits
        // b174: through the institution's own account no bundle or credit from Msingi is used
        if (!own && m.getKind() == Message.Kind.EVENT && overCreditLimit(m.getParts())) {
            String why = String.format(java.util.Locale.ENGLISH, WAITING_FOR_BUNDLE, creditLimit);
            if (!why.equals(m.getError())) m.setError(why);   // it waits, queued, without using an attempt
            return;
        }
        m.setAttempts((short) (m.getAttempts() + 1));
        apply(m, send(m, m.getBody()));
    }

    /** For verification codes: sent at once with the real text, which is not stored. */
    void sendNow(Message m, String realBody) {
        m.setAttempts((short) 1);
        SmsGateway.Result r = send(m, realBody);
        apply(m, r);
        if (m.getStatus() == Message.Status.QUEUED) { // the code cannot be resent later: it is not stored
            m.setStatus(Message.Status.FAILED);
        }
    }

    private SmsGateway.Result send(Message m, String body) {
        var own = ownAccounts.active();
        m.setOwnAccount(own.isPresent());
        if (own.isPresent()) return sendOwn(m, body, own.get());
        // the institution's own name once TCRA and the networks have approved it, Msingi's until then
        String sender = senderNames.effective(settings.findFirstBy().map(MessagingSettings::getSenderId).orElse(null), providers.defaultSender());
        try {
            return gateway.send(m.getPhone(), body, sender, m.getTenantId() + "-" + m.getId());
        } catch (RuntimeException e) {
            log.warn("SMS gateway error for message {}: {}", m.getId(), e.getMessage());
            return new SmsGateway.Result(false, null, "Gateway error: " + e.getMessage(), null);
        }
    }

    /** b174: through the institution's own account, under the sender name registered on it. */
    private SmsGateway.Result sendOwn(Message m, String body, tz.co.msingi.cims.notification.sms.InstitutionSmsAccountService.Own own) {
        var a = own.account();
        try {
            var s = providers.client(a.provider()).send(a, m.getPhone(), body, own.senderId(), m.getTenantId() + "-" + m.getId(), m.getId());
            if (!s.accepted()) return new SmsGateway.Result(false, null, "Refused by your " + a.provider().label() + " account: " + s.error(), null);
            if (s.providerRef() != null) {
                jdbc.update("insert into sms_provider_refs (provider, provider_ref, tenant_id, message_id) values (?, ?, ?, ?) on conflict do nothing",
                        a.provider().name(), s.providerRef(), m.getTenantId(), m.getId());
            }
            return new SmsGateway.Result(true, s.providerRef(), null, null);
        } catch (RuntimeException e) {
            log.warn("SMS error on institution {}'s own account for message {}: {}", m.getTenantId(), m.getId(), e.getMessage());
            return new SmsGateway.Result(false, null, "Your " + a.provider().label() + " account: " + e.getMessage(), null);
        }
    }

    private boolean ownPaused() {
        Long t = TenantContext.currentTenantIdOrNull();
        java.time.Instant until = t == null ? null : ownPausedUntil.get(t);
        return until != null && java.time.Instant.now().isBefore(until);
    }

    private void apply(Message m, SmsGateway.Result r) {
        if (r.accepted()) {
            m.setStatus(Message.Status.SENT);
            if (!m.isOwnAccount()) m.setChargedParts(m.getChargedParts() + m.getParts());   // the institution's own account: nothing from Msingi
            m.setProviderRef(r.providerRef());
            m.setSentAt(OffsetDateTime.now());
            m.setError(null);
            if (r.simulatedReport() != null) applyReport(m, r.simulatedReport());
        } else {
            m.setError(r.error() == null ? null : r.error().length() > 300 ? r.error().substring(0, 300) : r.error());
            if (outOfCredit(r.error())) {
                // not the message's fault: it keeps its attempts and waits until the account is topped up
                m.setAttempts((short) Math.max(0, m.getAttempts() - 1));
                if (m.isOwnAccount()) {   // the institution's own account: only its own messages wait
                    ownPausedUntil.put(m.getTenantId(), java.time.Instant.now().plus(CREDIT_PAUSE));
                    return;
                }
                if (!paused()) log.warn("The SMS provider's account is out of credit: sending pauses for {} minutes and queued messages wait. Top up the account.",
                        CREDIT_PAUSE.toMinutes());
                pausedUntil = java.time.Instant.now().plus(CREDIT_PAUSE);
            } else if (m.getAttempts() >= MAX_ATTEMPTS) {
                m.setStatus(Message.Status.FAILED);
            }
        }
    }

    /** Whether sending these parts would take the institution (current tenant) past its credit limit. */
    boolean overCreditLimit(int parts) {
        long sent = chargeSimulated ? messages.chargedParts() : messages.chargedPartsLive();
        return topups.totalUnits() - sent - parts < -creditLimit;
    }

    public long creditLimit() {
        return creditLimit;
    }

    public void creditLimit(long limit) {   // for tests
        this.creditLimit = limit;
    }

    /** Whether sending is paused because the provider's account ran out of credit. */
    public boolean paused() {
        return java.time.Instant.now().isBefore(pausedUntil);
    }

    /** Sending again at once (a top-up was recorded, or a test). */
    public void resume() {
        pausedUntil = java.time.Instant.EPOCH;
    }

    /** The provider refused because Msingi's account has no credit left (NextSMS: "Not enough credits"; Beem: "Insufficient balance"). */
    static boolean outOfCredit(String error) {
        if (error == null) return false;
        String e = error.toLowerCase(java.util.Locale.ROOT);
        return e.contains("not enough credit") || e.contains("insufficient balance") || e.contains("insufficient credit") || e.contains("low balance")
                || e.contains("out of credit");
    }

    /** A delivery report from the aggregator (current tenant), in its own transaction. */
    public boolean applyReportInNewTx(SmsGateway.DeliveryReport report) {
        return Boolean.TRUE.equals(newTx.execute(s -> applyReport(report)));
    }

    /** A delivery report from the aggregator (current tenant). Returns false when the message is unknown. */
    boolean applyReport(SmsGateway.DeliveryReport report) {
        Message m = null;
        if (report.reference() != null && report.reference().contains("-")) {
            try {
                m = messages.findById(Long.parseLong(report.reference().substring(report.reference().indexOf('-') + 1))).orElse(null);
            } catch (NumberFormatException ignored) {
                // fall back to the aggregator's id
            }
        }
        if (m == null && report.providerRef() != null) m = messages.findByProviderRef(report.providerRef()).orElse(null);
        if (m == null) return false;
        applyReport(m, report);
        return true;
    }

    private void applyReport(Message m, SmsGateway.DeliveryReport report) {
        if (m.getStatus() == Message.Status.QUEUED) return; // a report before the send was recorded: ignore
        switch (report.status() == null ? "" : report.status().toUpperCase()) {
            case "DELIVERED", "DELIVRD" -> {
                m.setStatus(Message.Status.DELIVERED);
                m.setDeliveredAt(OffsetDateTime.now());
                m.setError(null);
            }
            case "FAILED", "UNDELIV", "UNDELIVERED", "EXPIRED", "REJECTED" -> {
                m.setStatus(Message.Status.FAILED);
                m.setError(report.error() == null ? "Not delivered" : report.error());
            }
            default -> {
                // intermediate states (e.g. ACCEPTED, BUFFERED): keep SENT
            }
        }
    }

    /** Retries messages still queued (gateway refused or the application stopped before sending). */
    @Scheduled(cron = "${cims.sms.retry-cron:30 * * * * *}")
    public void retryQueued() {
        jobLock.runOnce("sms-retry", Duration.ofSeconds(50), Duration.ofSeconds(20), this::retryQueuedNow);
    }

    /** One run of the job; the schedule above runs it through the job lock, so only one instance runs it at a time. */
    public void retryQueuedNow() {
        for (Tenant t : tenants.findAll()) {
            if (!"ACTIVE".equals(t.getStatus())) continue;
            try {
                TenantContext.runAs(t.toInfo(), () -> retryQueuedHere(java.time.Duration.ofSeconds(20)));
            } catch (RuntimeException e) {
                log.error("SMS retry failed for institution {}", t.getCode(), e);
            }
        }
    }

    /** Retries this institution's messages that have been queued for at least {@code minAge}. */
    public void retryQueuedHere(java.time.Duration minAge) {
        List<Long> ids = newTx.execute(s -> messages.findTop200ByStatusAndQueuedAtBeforeOrderByIdAsc(Message.Status.QUEUED,
                OffsetDateTime.now().minus(minAge).plusNanos(1000)).stream().map(Message::getId).toList());
        if (ids != null) ids.forEach(this::deliverSafely);
    }

    /** Asks the provider about messages sent but not reported on (a report it posted may have been missed). */
    @Scheduled(cron = "${cims.sms.report-poll-cron:0 */5 * * * *}")
    public void pollReports() {
        if (!gateway.live()) return;
        jobLock.runOnce("sms-report-poll", Duration.ofMinutes(4), Duration.ofSeconds(20), () -> {
            for (Tenant t : tenants.findAll()) {
                if (!"ACTIVE".equals(t.getStatus())) continue;
                try {
                    TenantContext.runAs(t.toInfo(), this::pollReportsHere);
                } catch (RuntimeException e) {
                    log.error("SMS report check failed for institution {}", t.getCode(), e);
                }
            }
        });
    }

    /** This institution's messages sent between two days and three minutes ago with no report yet: asks the provider. */
    public void pollReportsHere() {
        OffsetDateTime now = OffsetDateTime.now();
        List<Message> sent = newTx.execute(s -> messages.findTop100ByStatusAndSentAtBetweenOrderBySentAtAsc(Message.Status.SENT,
                now.minusDays(2), now.minusMinutes(3)));
        if (sent == null) return;
        for (Message m : sent) {
            if (m.getProviderRef() == null) continue;
            java.util.Optional<SmsGateway.DeliveryReport> report;
            if (m.isOwnAccount()) {
                var a = ownAccounts.any();
                if (a.isEmpty()) continue;
                try {
                    report = providers.client(a.get().provider()).status(a.get(), m.getProviderRef(), m.getPhone())
                            .map(x -> new SmsGateway.DeliveryReport(null, m.getProviderRef(), x.status(), x.error()));
                } catch (RuntimeException e) {
                    log.warn("Delivery report from a college's own SMS account not read, asked again later: {}", e.toString());   // b408 (R-13)
                    continue;
                }
            } else {
                report = gateway.status(m.getProviderRef(), m.getPhone());
            }
            report.ifPresent(r -> newTx.executeWithoutResult(s ->
                    messages.findById(m.getId()).ifPresent(fresh -> applyReport(fresh, r))));
        }
    }

    @PreDestroy
    void stop() {
        executor.shutdown();
    }
}
