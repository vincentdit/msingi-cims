package tz.co.msingi.cims.finance.accounts;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.OffsetDateTime;

/**
 * b323: whether payments can be simulated (the portals' Simulate payment buttons): everywhere while CIMS_ALLOW_PAYMENT_SIMULATION is
 * on (a test system), or for one institution during its testing period, until the date Msingi set for it in the platform console.
 * Never for Msingi's own invoices to institutions (those follow the server switch only).
 */
@Component
@RequiredArgsConstructor
public class PaymentSimulation {

    private final TenantRepository tenants;

    @Value("${cims.payments.allow-simulation:false}")
    private boolean everywhere;

    public boolean allowed() {
        if (everywhere) return true;
        Long id = TenantContext.currentTenantIdOrNull();
        if (id == null) return false;
        OffsetDateTime until = tenants.findById(id).map(t -> t.getPaymentSimulationUntil()).orElse(null);
        return until != null && OffsetDateTime.now().isBefore(until);
    }

    /** Until when this institution's payments can be simulated (null when they cannot, or when the server allows it everywhere). */
    public OffsetDateTime until() {
        Long id = TenantContext.currentTenantIdOrNull();
        if (id == null) return null;
        OffsetDateTime until = tenants.findById(id).map(t -> t.getPaymentSimulationUntil()).orElse(null);
        return until != null && OffsetDateTime.now().isBefore(until) ? until : null;
    }
}
