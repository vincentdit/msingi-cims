package tz.co.msingi.cims.platform.tenancy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** The Msingi platform console answers only on its own address, never on a college's (b92). */
class TenantResolutionFilterTest {

    private final TenantLookupService lookup = mock(TenantLookupService.class);
    private final TenantResolutionFilter filter = new TenantResolutionFilter(lookup, List.of("app.cims.ac.tz"));

    private MockHttpServletResponse call(String host, String path, MockFilterChain chain) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
        req.setServerName(host);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, chain);
        return res;
    }

    @Test
    void theConsoleAnswersOnItsOwnAddressOnly() throws Exception {
        MockFilterChain college = new MockFilterChain();
        MockHttpServletResponse res = call("app.taborapolytechnic.ac.tz", "/api/platform/auth/login", college);
        assertThat(res.getStatus()).isEqualTo(404);
        assertThat(college.getRequest()).isNull();
        MockFilterChain sub = new MockFilterChain();
        assertThat(call("stimat.cims.ac.tz", "/api/platform/institutions", sub).getStatus()).isEqualTo(404);
        assertThat(sub.getRequest()).isNull();
        MockFilterChain ip = new MockFilterChain();
        assertThat(call("178.104.240.146", "/api/platform/auth/login", ip).getStatus()).isEqualTo(404);

        MockFilterChain console = new MockFilterChain();
        assertThat(call("app.cims.ac.tz", "/api/platform/auth/login", console).getStatus()).isEqualTo(200);
        assertThat(console.getRequest()).isNotNull();
        MockFilterChain upper = new MockFilterChain();
        call("APP.CIMS.AC.TZ", "/api/platform/auth/me", upper);
        assertThat(upper.getRequest()).isNotNull();
        verifyNoInteractions(lookup);
    }

    /** b431: a health probe never looks up a college, so it cannot leave "unknown address" in the cache while the app starts. */
    @Test
    void healthProbesLookUpNoCollege() throws Exception {
        MockFilterChain probe = new MockFilterChain();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/actuator/health/readiness");
        req.setServerName("127.0.0.1");
        filter.doFilter(req, new MockHttpServletResponse(), probe);
        assertThat(probe.getRequest()).isNotNull();
        verifyNoInteractions(lookup);
    }

    @Test
    void withoutConsoleHostsAnyHostServesIt() throws Exception {
        TenantResolutionFilter open = new TenantResolutionFilter(lookup, List.of(""));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/platform/auth/me");
        req.setServerName("localhost");
        MockFilterChain chain = new MockFilterChain();
        open.doFilter(req, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();
    }
}
