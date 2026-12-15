package tz.co.msingi.cims.finance.sage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.web.UploadedFile;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** Sage accounting (b386): the bursary's account mapping, and the exports of fees, receipts and adjustments in Sage's import layouts. */
@Tag(name = "Sage accounting")
@RestController
@RequiredArgsConstructor
public class SageController {

    private static final String BURSARY = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT')";
    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT','AUDITOR')";
    private static final Set<String> PRODUCTS = Set.of("PASTEL", "SAGE300", "SBCA");

    private final SageService sage;

    @Operation(summary = "Sage settings and the account each fee item, way of payment and adjustment goes to")
    @GetMapping("/api/sage/setup")
    @PreAuthorize(READ)
    public SageService.Setup setup() {
        return sage.setup();
    }

    @PutMapping("/api/sage/setup")
    @PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','BURSAR')")
    public SageService.Setup save(@RequestBody SageService.SaveRequest req) {
        return sage.save(req);
    }

    @Operation(summary = "What an export up to a day would send: the journal for each day, the documents and any problems")
    @GetMapping("/api/sage/preview")
    @PreAuthorize(BURSARY)
    public SageService.Preview preview(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate upTo) {
        return sage.preview(upTo);
    }

    @PostMapping("/api/sage/exports")
    @PreAuthorize(BURSARY)
    public SageService.ExportRow export(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate upTo) {
        return sage.export(upTo);
    }

    @GetMapping("/api/sage/exports")
    @PreAuthorize(READ)
    public List<SageService.ExportRow> exports() {
        return sage.list();
    }

    @Operation(summary = "A file of an export: journal, customer-batch (Pastel), ar-invoices and ar-receipts (Sage 300), customers or register")
    @GetMapping("/api/sage/exports/{id}/files/{what}")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> file(@PathVariable Long id, @PathVariable String what, @RequestParam(required = false) String product) {
        if (product != null && !PRODUCTS.contains(product)) throw new BusinessRuleException("INVALID", "Unknown Sage product");
        SageFiles.File f = SageFiles.file(sage.stored(id), what, product, List.of());
        return UploadedFile.download(f.name(), f.contentType(), f.body());
    }

    @Operation(summary = "Every payer CIMS has given a Sage customer code")
    @GetMapping("/api/sage/customers/file")
    @PreAuthorize(READ)
    public ResponseEntity<byte[]> customers(@RequestParam(required = false) String product) {
        if (product != null && !PRODUCTS.contains(product)) throw new BusinessRuleException("INVALID", "Unknown Sage product");
        SageService.Settings s = sage.settings();
        if (s == null) throw new BusinessRuleException("SAGE_NOT_SET_UP", "Set up the Sage accounts first");
        var stored = new SageService.Stored("sage", s.product(), null, s, List.of(), List.of(), sage.bankCodes());
        SageFiles.File f = SageFiles.file(stored, "all-customers", product, sage.allCustomers());
        return UploadedFile.download(f.name(), f.contentType(), f.body());
    }
}
