package tz.co.msingi.cims.finance.accounts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tz.co.msingi.cims.platform.tenancy.Tenant;
import tz.co.msingi.cims.platform.tenancy.TenantContext;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;

import java.time.OffsetDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** b323: payments are simulated only during an institution's testing period (or on a test system). */
class PaymentSimulationTest {

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void onlyDuringTheInstitutionsTestingPeriod() {
        TenantRepository repo = mock(TenantRepository.class);
        Tenant stimat = new Tenant(), teapc = new Tenant();
        stimat.setPaymentSimulationUntil(OffsetDateTime.now().plusDays(3));
        teapc.setPaymentSimulationUntil(OffsetDateTime.now().minusMinutes(1));   // ended
        when(repo.findById(1L)).thenReturn(Optional.of(stimat));
        when(repo.findById(2L)).thenReturn(Optional.of(teapc));
        PaymentSimulation sim = new PaymentSimulation(repo);
        ReflectionTestUtils.setField(sim, "everywhere", false);

        assertThat(sim.allowed()).isFalse();                                         // no institution
        TenantContext.set(new TenantContext.TenantInfo(1L, "STIMAT"));
        assertThat(sim.allowed()).isTrue();
        assertThat(sim.until()).isNotNull();
        TenantContext.set(new TenantContext.TenantInfo(2L, "TEAPC"));
        assertThat(sim.allowed()).isFalse();
        assertThat(sim.until()).isNull();

        ReflectionTestUtils.setField(sim, "everywhere", true);                       // a test system
        assertThat(sim.allowed()).isTrue();
    }
}
