package tz.co.msingi.cims.platform.pages;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

/** Refuses the API of a part of CIMS Msingi has turned off for the institution (FR-ADM-S10). */
@Configuration
@RequiredArgsConstructor
public class PageSwitchInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    private final PageSwitches switches;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        InstitutionPages.Page page = InstitutionPages.owning(request.getRequestURI().substring(request.getContextPath().length()));
        if (page == null) return true;
        var tenant = TenantContext.current();
        if (tenant.isEmpty()) return true;
        PageSwitches.Off off = switches.offNow(tenant.get().id()).get(page.key());
        if (off == null) return true;
        throw new PageTurnedOffException(off);
    }
}
