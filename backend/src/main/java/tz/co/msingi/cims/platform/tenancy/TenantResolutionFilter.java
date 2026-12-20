package tz.co.msingi.cims.platform.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Resolves the institution for every request, before Spring Security runs.
 * Order of precedence:
 *   1. X-Tenant header (institution code) — used by SPAs in development and by API clients;
 *   2. the request host name, looked up in tenant_domains (production: apply.college.ac.tz).
 */
public class TenantResolutionFilter extends OncePerRequestFilter {

    public static final String TENANT_HEADER = "X-Tenant";
    /** The Msingi platform console. */
    public static final String PLATFORM_PREFIX = "/api/platform/";

    /** Paths that do not belong to a single institution. */
    private static final List<String> TENANTLESS_PREFIXES = List.of(
            "/actuator", "/v3/api-docs", "/swagger-ui", "/api/integrations/gepg", "/api/integrations/collections", "/api/integrations/msingi-billing", "/api/integrations/msingi-collections", "/api/integrations/sms", "/iclock/", "/error");

    private final TenantLookupService lookup;
    /** The only hosts the Msingi platform console answers on (e.g. app.cims.ac.tz); empty: any host (tests, development). */
    private final java.util.Set<String> consoleHosts;

    public TenantResolutionFilter(TenantLookupService lookup) {
        this(lookup, List.of());
    }

    public TenantResolutionFilter(TenantLookupService lookup, java.util.Collection<String> consoleHosts) {
        this.lookup = lookup;
        this.consoleHosts = consoleHosts.stream().map(h -> h.trim().toLowerCase(java.util.Locale.ROOT)).filter(h -> !h.isEmpty())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** Whether the console may answer on this host: a college's own address never serves it. */
    boolean consoleHost(HttpServletRequest request) {
        String host = request.getServerName();
        return consoleHosts.isEmpty() || (host != null && consoleHosts.contains(host.toLowerCase(java.util.Locale.ROOT)));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        try {
            if (path.startsWith(PLATFORM_PREFIX)) {
                // the Msingi platform console belongs to no institution, and answers only on its own address (app.cims.ac.tz)
                if (!consoleHost(request)) {
                    writeNotHere(response);
                    return;
                }
                chain.doFilter(request, response);
                return;
            }
            // b431: health probes and the API description belong to no college; looking one up for them only filled the cache
            if (path.startsWith("/actuator")) {
                chain.doFilter(request, response);
                return;
            }
            Optional<TenantLookupService.Resolution> tenant = resolve(request);
            if (tenant.isPresent() && tenant.get().suspended() && !isTenantless(path)) {
                writeSuspended(response, tenant.get().name());
                return;
            }
            if (tenant.isPresent() && !tenant.get().suspended()) {
                TenantContext.set(tenant.get().info());
            } else if (isTenantless(path) || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
                // allowed without a tenant
            } else {
                writeUnknownTenant(response);
                return;
            }
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private Optional<TenantLookupService.Resolution> resolve(HttpServletRequest request) {
        String code = request.getHeader(TENANT_HEADER);
        if (StringUtils.hasText(code)) {
            return lookup.resolveCode(code.trim());
        }
        String host = request.getServerName();
        return StringUtils.hasText(host) ? lookup.resolveHost(host) : Optional.empty();
    }

    private static boolean isTenantless(String path) {
        return TENANTLESS_PREFIXES.stream().anyMatch(path::startsWith);
    }

    private static void writeSuspended(HttpServletResponse response, String name) throws IOException {
        response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        String safe = name == null ? "This institution" : name.replace("\\", "").replace("\"", "").replaceAll("\\p{Cntrl}", "");
        response.getWriter().write("{\"title\":\"Service unavailable\",\"status\":503,\"code\":\"INSTITUTION_SUSPENDED\","
                + "\"detail\":\"The CIMS service for " + safe + " is temporarily unavailable. Please contact the institution.\"}");
    }

    private static void writeNotHere(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("""
                {"title":"Not Found","status":404,"code":"NOT_FOUND","detail":"Not found."}""");
    }

    private static void writeUnknownTenant(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.NOT_FOUND.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("""
                {"title":"Not Found","status":404,"code":"UNKNOWN_INSTITUTION",\
                "detail":"This address is not registered to an institution on CIMS."}""");
    }
}
