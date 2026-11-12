package tz.co.msingi.cims.registry.portal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.admission.service.AdmissionDtos;
import tz.co.msingi.cims.common.exception.TooManyRequestsException;
import tz.co.msingi.cims.common.web.RateLimiter;
import tz.co.msingi.cims.platform.security.NotBreached;

import java.util.List;

/** Students' sign-in to the student portal: Registry sends personal links by SMS; the student sets a password from the link. */
@Tag(name = "Registry")
@RestController
@RequiredArgsConstructor
public class PortalAccessController {

    private static final String REGISTRY = "hasAnyRole('INSTITUTION_ADMIN', 'REGISTRAR')";

    private final PortalAccessService service;
    private final RateLimiter limiter = new RateLimiter(30, 60_000, java.time.Clock.systemUTC());

    public record StartRequest(Long programmeId, Integer yearOfStudy, boolean again) {
    }

    public record PasswordRequest(@NotBlank @Pattern(regexp = AdmissionDtos.PASSWORD_RULE, message = AdmissionDtos.PASSWORD_MESSAGE) @NotBreached String password) {
    }

    @Operation(summary = "Active students in scope: signed in to the portal, not yet, without a phone, sent a link; and the latest sending")
    @GetMapping("/api/registry/portal-access")
    @PreAuthorize(REGISTRY)
    public PortalAccessService.Overview overview(@RequestParam(required = false) Long programmeId, @RequestParam(required = false) Integer yearOfStudy,
                                                 @RequestParam(defaultValue = "false") boolean again) {
        PortalAccessService.Overview o = service.overview(new PortalAccessService.Scope(programmeId, yearOfStudy, again));
        return new PortalAccessService.Overview(o.active(), o.signedIn(), o.notSignedIn(), o.withoutPhone(), o.linkSent(), o.toSend(), service.latest());
    }

    @Operation(summary = "Send students who have never signed in a personal link by SMS to set their password (in the background)")
    @PostMapping("/api/registry/portal-access/sends")
    @PreAuthorize(REGISTRY)
    public PortalAccessService.Send start(@RequestBody StartRequest req) {
        return service.start(new PortalAccessService.Scope(req.programmeId(), req.yearOfStudy(), req.again()));
    }

    @GetMapping("/api/registry/portal-access/sends/{id}")
    @PreAuthorize(REGISTRY)
    public PortalAccessService.Send send(@PathVariable Long id) {
        return service.send(id);
    }

    @Operation(summary = "The students a sending could not reach, and why")
    @GetMapping("/api/registry/portal-access/sends/{id}/lines")
    @PreAuthorize(REGISTRY)
    public List<PortalAccessService.Line> lines(@PathVariable Long id) {
        return service.lines(id);
    }

    @PostMapping("/api/registry/portal-access/sends/{id}/stop")
    @PreAuthorize(REGISTRY)
    public PortalAccessService.Send stop(@PathVariable Long id) {
        return service.stop(id);
    }

    @Operation(summary = "Active students without a phone, as a CSV to fill in and bring back through Data import (Student details)")
    @GetMapping("/api/registry/portal-access/without-phone.csv")
    @PreAuthorize(REGISTRY)
    public ResponseEntity<byte[]> withoutPhone(@RequestParam(required = false) Long programmeId, @RequestParam(required = false) Integer yearOfStudy) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"students-without-phone.csv\"")
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .body(service.withoutPhoneCsv(new PortalAccessService.Scope(programmeId, yearOfStudy, false)));
    }

    @Operation(summary = "One student's sign-in to the portal: account, last sign-in, the latest link")
    @GetMapping("/api/registry/students/{id}/portal-link")
    @PreAuthorize(REGISTRY)
    public PortalAccessService.StudentAccess access(@PathVariable Long id) {
        return service.access(id);
    }

    @Operation(summary = "Send one student a personal link to the portal now")
    @PostMapping("/api/registry/students/{id}/portal-link")
    @PreAuthorize(REGISTRY)
    public PortalAccessService.OneSent sendOne(@PathVariable Long id) {
        return service.sendOne(id);
    }

    @Operation(summary = "The student's personal portal link: who it is for, and whether it can still be used")
    @GetMapping("/api/public/portal-link/{token}")
    public PortalAccessService.LinkView open(@PathVariable String token, HttpServletRequest http) {
        limit(http);
        return service.open(token);
    }

    @Operation(summary = "Set the student's portal password from the personal link (once)")
    @PostMapping("/api/public/portal-link/{token}")
    public PortalAccessService.LinkView setPassword(@PathVariable String token, @Valid @RequestBody PasswordRequest req, HttpServletRequest http) {
        limit(http);
        return service.setPassword(token, req.password());
    }

    private void limit(HttpServletRequest http) {
        if (!limiter.tryAcquire(http.getRemoteAddr())) throw new TooManyRequestsException("Too many requests. Try again in a minute.");
    }
}
