package tz.co.msingi.cims.console.billing;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.console.billing.BillingModels.Channel;
import tz.co.msingi.cims.console.billing.BillingModels.Contract;
import tz.co.msingi.cims.console.billing.BillingModels.InvoiceRow;
import tz.co.msingi.cims.console.billing.BillingModels.InvoiceView;
import tz.co.msingi.cims.console.billing.BillingModels.Line;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SMS bundles bought by an institution from Msingi: the offer and price, buying a bundle (an invoice issued at once), Msingi's
 * standard and per-contract SMS prices, and lapsing unpaid bundle invoices. Taken out of {@link MsingiBillingService} in b410
 * (review R-10); invoices, payments and contracts stay there.
 */
@Service
@RequiredArgsConstructor
public class MsingiSmsBundleService {

    private final JdbcTemplate jdbc;
    private final PlatformAuditService platformAudit;
    private final MsingiBillingService billing;

    /** The price an institution pays per SMS (its contract's, or Msingi's standard price), the smallest bundle and the VAT. */
    public record SmsOffer(BigDecimal pricePerSms, int minUnits, BigDecimal vatPercent, List<Channel> payTo, boolean phonePrompt, boolean phoneNetwork,
                           String phoneProvider, List<InvoiceRow> waiting, boolean canSimulate) {
    }

    @Transactional(readOnly = true)
    public SmsOffer smsOffer(boolean phonePrompt, boolean phoneNetwork, String phoneProvider) {
        Long tenantId = TenantContext.requireTenantId();
        Map<String, Object> st = jdbc.queryForMap("select sms_price, sms_min_units, sms_vat_percent from platform_billing_settings where id = 1");
        Contract c = billing.active(tenantId);
        BigDecimal contractPrice = c == null ? null : jdbc.queryForObject("select sms_price from billing_contracts where id = ?", BigDecimal.class, c.id());
        List<InvoiceRow> waiting = jdbc.query(MsingiBillingService.INVOICE + " where i.tenant_id = ? and i.kind = 'SMS' and i.status in ('ISSUED', 'PARTLY_PAID') order by i.id desc",
                MsingiBillingService.INVOICE_ROW, tenantId);
        return new SmsOffer(contractPrice != null ? contractPrice : (BigDecimal) st.get("sms_price"), ((Number) st.get("sms_min_units")).intValue(),
                (BigDecimal) st.get("sms_vat_percent"), billing.channelsFor("SMS"), phonePrompt && billing.allows("SMS", "MOBILE"), phoneNetwork, phoneProvider, waiting, billing.simulationAllowed());
    }

    /**
     * The institution buys a bundle: a Msingi invoice for it is issued at once (due in 7 days) with its payment reference, and the
     * bundle is credited as soon as the invoice is paid.
     */
    @Transactional
    public InvoiceView buySms(int units, String by) {
        Long tenantId = TenantContext.requireTenantId();
        SmsOffer o = smsOffer(false, false, null);
        if (units < o.minUnits()) {
            throw new BusinessRuleException("BUNDLE_TOO_SMALL", String.format(Locale.ENGLISH, "The smallest bundle is %,d SMS.", o.minUnits()));
        }
        if (units > 2_000_000) throw new BusinessRuleException("BUNDLE_TOO_LARGE", "Buy at most 2,000,000 SMS at a time.");
        Integer open = jdbc.queryForObject("select count(*) from billing_invoices where tenant_id = ? and kind = 'SMS' and status = 'ISSUED'", Integer.class, tenantId);
        if (open != null && open >= 3) {
            throw new BusinessRuleException("BUNDLES_WAITING", "Three SMS invoices are already waiting for payment: pay or wait for one of them first.");
        }
        Contract c = billing.active(tenantId);
        Long id = billing.newInvoice(tenantId, c, "SMS", null, null, o.vatPercent(), false);
        billing.writeLines(id, tenantId, List.of(new Line("SMS_BUNDLE", String.format(Locale.ENGLISH, "SMS bundle: %,d SMS at TZS %s each", units, MsingiBillingService.tzs(o.pricePerSms())),
                BigDecimal.valueOf(units), MsingiBillingService.money(o.pricePerSms()), MsingiBillingService.whole(BigDecimal.valueOf(units).multiply(o.pricePerSms())))));
        jdbc.update("update billing_invoices set sms_units = ?, created_by_name = ?, notes = ? where id = ?", units, by,
                "The bundle is added to your SMS balance in CIMS as soon as this invoice is paid.", id);
        billing.doIssue(id, by);
        return billing.view(id, false);
    }

    /** Msingi's standard SMS price (an institution's contract can set its own), the smallest bundle and the VAT on bundles. */
    public record SmsPricing(BigDecimal pricePerSms, Integer minUnits, BigDecimal vatPercent) {
    }

    @Transactional(readOnly = true)
    public SmsPricing smsPricing() {
        Map<String, Object> st = jdbc.queryForMap("select sms_price, sms_min_units, sms_vat_percent from platform_billing_settings where id = 1");
        return new SmsPricing((BigDecimal) st.get("sms_price"), ((Number) st.get("sms_min_units")).intValue(), (BigDecimal) st.get("sms_vat_percent"));
    }

    @Transactional
    public SmsPricing saveSmsPricing(SmsPricing p) {
        if (p == null || p.pricePerSms() == null || p.pricePerSms().signum() <= 0 || p.pricePerSms().compareTo(BigDecimal.valueOf(1000)) > 0) {
            throw new BusinessRuleException("SMS_PRICE", "The price per SMS must be between 0 and 1,000 shillings.");
        }
        if (p.minUnits() == null || p.minUnits() < 1 || p.minUnits() > 1_000_000) throw new BusinessRuleException("SMS_MIN_UNITS", "The smallest bundle must be 1 to 1,000,000 SMS.");
        if (p.vatPercent() == null || p.vatPercent().signum() < 0 || p.vatPercent().compareTo(BigDecimal.valueOf(50)) > 0) {
            throw new BusinessRuleException("SMS_VAT", "VAT must be between 0 and 50 per cent.");
        }
        jdbc.update("update platform_billing_settings set sms_price = ?, sms_min_units = ?, sms_vat_percent = ? where id = 1",
                p.pricePerSms().setScale(2, RoundingMode.HALF_UP), p.minUnits(), p.vatPercent());
        platformAudit.record("SMS_PRICING_UPDATED", null, "PlatformBillingSettings", 1L,
                Map.of("price", p.pricePerSms().toPlainString(), "minUnits", p.minUnits(), "vat", p.vatPercent().toPlainString()));
        return smsPricing();
    }

    /** An institution's own price per SMS (null: Msingi's standard price). */
    @Transactional
    public void setContractSmsPrice(Long tenantId, BigDecimal price) {
        Contract c = billing.active(tenantId);
        if (c == null) throw new BusinessRuleException("NO_CONTRACT", "The institution has no contract.");
        if (price != null && (price.signum() <= 0 || price.compareTo(BigDecimal.valueOf(1000)) > 0)) {
            throw new BusinessRuleException("SMS_PRICE", "The price per SMS must be between 0 and 1,000 shillings.");
        }
        jdbc.update("update billing_contracts set sms_price = ? where id = ?", price == null ? null : price.setScale(2, RoundingMode.HALF_UP), c.id());
        platformAudit.record("SMS_CONTRACT_PRICE_SET", tenantId, "BillingContract", c.id(), Map.of("price", price == null ? "standard" : price.toPlainString()));
    }

    @Transactional(readOnly = true)
    public BigDecimal contractSmsPrice(Long tenantId) {
        Contract c = billing.active(tenantId);
        return c == null ? null : jdbc.queryForObject("select sms_price from billing_contracts where id = ?", BigDecimal.class, c.id());
    }

    /** Unpaid SMS invoices are cancelled after two weeks (nothing is owed for a bundle that was never delivered). */
    int cancelStaleSmsInvoices() {
        List<Long> stale = jdbc.queryForList("""
                select id from billing_invoices where kind in ('SMS', 'SERVICE') and status = 'ISSUED' and issue_date < ? """, Long.class, Date.valueOf(MsingiBillingService.today().minusDays(14)));
        for (Long id : stale) {
            jdbc.update("update billing_invoices set status = 'CANCELLED', cancelled_reason = ?, updated_at = now(), version = version + 1 where id = ? and status = 'ISSUED'",
                    "Not paid within 14 days: the bundle or service was not delivered.", id);
            jdbc.update("update billing_service_orders set status = 'CANCELLED' where invoice_id = ? and status = 'REQUESTED'", id);
            Long tenantId = jdbc.queryForObject("select tenant_id from billing_invoices where id = ?", Long.class, id);
            platformAudit.recordAs(null, "CIMS billing", "SMS_INVOICE_LAPSED", tenantId, "BillingInvoice", id, Map.of());
        }
        return stale.size();
    }
}
