package tz.co.msingi.cims.admission.advert;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** b350: the admission brochure: for the public (the window open now, or the next), for the office (any window), and its few settings. */
@Tag(name = "Admission brochure")
@RestController
@RequiredArgsConstructor
public class BrochureController {

    private static final String CONFIGURE = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC')";
    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','ADMISSIONS_OFFICER','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','MANAGEMENT_VIEWER','AUDITOR')";

    private final BrochureService brochures;

    @Operation(summary = "The admission brochure of the window open now (or the next to open), in Kiswahili (sw) or English (en)")
    @GetMapping("/api/public/brochure.pdf")
    public ResponseEntity<byte[]> current(@RequestParam(defaultValue = "sw") String lang) {
        return pdf(brochures.current(!"en".equalsIgnoreCase(lang)));
    }

    @Operation(summary = "A window's admission brochure, as the public will see it")
    @GetMapping("/api/admission/windows/{id}/brochure.pdf")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> forWindow(@PathVariable Long id, @RequestParam(defaultValue = "sw") String lang) {
        return pdf(brochures.forWindow(id, !"en".equalsIgnoreCase(lang)));
    }

    @GetMapping("/api/admission/brochure")
    @PreAuthorize(READ)
    public BrochureService.Settings settings() {
        return brochures.settings();
    }

    @PutMapping("/api/admission/brochure")
    @PreAuthorize(CONFIGURE)
    public BrochureService.Settings save(@Valid @RequestBody BrochureService.Settings in) {
        return brochures.save(in);
    }

    private static ResponseEntity<byte[]> pdf(BrochureService.Pdf p) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(p.fileName()).build().toString()).body(p.bytes());
    }
}
