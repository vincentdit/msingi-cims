package tz.co.msingi.cims.finance.sage.one;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Sage One, South Africa (b413): the connection, the accounts linked, and sending an export's documents. */
@Tag(name = "Sage accounting")
@RestController
@RequiredArgsConstructor
public class SageOneController {

    private static final String SET_UP = "hasAnyRole('INSTITUTION_ADMIN','BURSAR')";
    private static final String BURSARY = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT')";
    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT','AUDITOR')";

    private final SageOneService service;

    @Operation(summary = "The Sage One connection and each account code with the Sage One account it is linked to")
    @GetMapping("/api/sage/one")
    @PreAuthorize(READ)
    public SageOneService.Connection connection() {
        return service.connection();
    }

    @Operation(summary = "Sign in to Sage One and keep the connection; with a company, also its accounts, bank accounts and tax types")
    @PutMapping("/api/sage/one")
    @PreAuthorize(SET_UP)
    public SageOneService.Options connect(@RequestBody SageOneService.ConnectRequest req) {
        return service.connect(req);
    }

    @GetMapping("/api/sage/one/options")
    @PreAuthorize(SET_UP)
    public SageOneService.Options options() {
        return service.options();
    }

    @PutMapping("/api/sage/one/links")
    @PreAuthorize(SET_UP)
    public SageOneService.Connection links(@RequestBody List<SageOneService.LinkRequest> req) {
        return service.saveLinks(req);
    }

    @GetMapping("/api/sage/exports/{id}/sage-one")
    @PreAuthorize(READ)
    public List<SageOneService.Post> posts(@PathVariable Long id) {
        return service.posts(id);
    }

    @Operation(summary = "Send every document of the export that is not in Sage One yet")
    @PostMapping("/api/sage/exports/{id}/sage-one")
    @PreAuthorize(BURSARY)
    public SageOneService.SendResult send(@PathVariable Long id) {
        return service.send(id);
    }

    @Operation(summary = "A document that got no answer: FOUND (it is in Sage One) or RETRY (send it again)")
    @PostMapping("/api/sage/one/posts/{id}")
    @PreAuthorize(BURSARY)
    public SageOneService.Post resolve(@PathVariable Long id, @RequestParam String action) {
        return service.resolve(id, action);
    }
}
