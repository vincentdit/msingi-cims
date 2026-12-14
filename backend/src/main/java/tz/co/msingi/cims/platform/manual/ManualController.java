package tz.co.msingi.cims.platform.manual;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.platform.security.Role;
import tz.co.msingi.cims.platform.tenancy.TenantContext;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * b350: the user manuals to download: the applicant's and the student's (public, from the portals' Help), and the staff member's,
 * made of the chapters of their own roles; the Institution Administrator may also print a role's manual for someone, or all of it.
 * A manual is made once an hour per college and kept.
 */
@Tag(name = "User manuals")
@RestController
@RequiredArgsConstructor
public class ManualController {

    private final ManualService manuals;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    record Cached(ManualService.Pdf pdf, Instant at) {
    }

    @Operation(summary = "The applicants' user manual (PDF)")
    @GetMapping("/api/public/manuals/applicant.pdf")
    public ResponseEntity<byte[]> applicant() {
        return pdf("applicant", manuals::applicant);
    }

    @Operation(summary = "The students' user manual (PDF)")
    @GetMapping("/api/public/manuals/student.pdf")
    public ResponseEntity<byte[]> student() {
        return pdf("student", manuals::student);
    }

    @Operation(summary = "The staff member's user manual: the chapters of their roles (PDF); the administrator may choose roles, or all")
    @GetMapping("/api/staff/manual.pdf")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> staff(@RequestParam(required = false) String roles, @RequestParam(defaultValue = "false") boolean all) {
        Set<Role> mine = myRoles();
        if (mine.contains(Role.PRINCIPAL) || mine.contains(Role.GROUP_EXECUTIVE)) mine.add(Role.MANAGEMENT_VIEWER);
        boolean admin = mine.contains(Role.INSTITUTION_ADMIN);
        Set<Role> chosen = mine;
        if (all || (roles != null && !roles.isBlank())) {
            if (!admin) throw new BusinessRuleException("NOT_ALLOWED", "Only the Institution Administrator can print the manual of other roles");
            chosen = all ? EnumSet.noneOf(Role.class) : Arrays.stream(roles.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(s -> {
                try {
                    return Role.valueOf(s.toUpperCase());
                } catch (IllegalArgumentException e) {
                    throw new BusinessRuleException("UNKNOWN_ROLE", "No such role: " + s);
                }
            }).collect(Collectors.toCollection(() -> EnumSet.noneOf(Role.class)));
        }
        Set<Role> key = new TreeSet<>(chosen);
        Set<Role> forRender = chosen;
        return pdf("staff:" + all + ":" + key, () -> manuals.staff(forRender, all));
    }

    private ResponseEntity<byte[]> pdf(String what, Supplier<ManualService.Pdf> make) {
        String key = TenantContext.requireTenantId() + ":" + what;
        Cached c = cache.get(key);
        if (c == null || c.at().isBefore(Instant.now().minus(Duration.ofHours(1)))) {
            c = new Cached(make.get(), Instant.now());
            cache.put(key, c);
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.pdf().fileName()).build().toString())
                .body(c.pdf().bytes());
    }

    private static Set<Role> myRoles() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return EnumSet.noneOf(Role.class);
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5))
                .filter(n -> Arrays.stream(Role.values()).anyMatch(r -> r.name().equals(n))).map(Role::valueOf)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Role.class)));
    }
}
