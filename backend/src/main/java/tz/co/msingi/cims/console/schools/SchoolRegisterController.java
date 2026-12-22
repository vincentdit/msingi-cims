package tz.co.msingi.cims.console.schools;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.console.auth.PlatformAccess;

import java.io.IOException;

/** b440: the national schools register in the Msingi console. Support and Finance read it; Support keeps it. */
@RestController
@RequiredArgsConstructor
public class SchoolRegisterController {

    private final SchoolRegisterService schools;
    private final tz.co.msingi.cims.reference.TzPlaceService places;

    /** b453: the register's schools on a map, at their ward's (or district's, or region's) point. */
    @GetMapping("/api/platform/schools/map")
    @PreAuthorize(PlatformAccess.STAFF)
    public tz.co.msingi.cims.reference.TzPlaceService.SchoolsMap map(@RequestParam(required = false) String region, @RequestParam(required = false) String level) {
        return places.map(region, level);
    }

    @GetMapping("/api/platform/schools")
    @PreAuthorize(PlatformAccess.STAFF)
    public SchoolRegisterService.SchoolPage list(@RequestParam(required = false) String q, @RequestParam(required = false) String level,
                                                 @RequestParam(required = false) String region, @RequestParam(required = false) String district,
                                                 @RequestParam(required = false) String ownership, @RequestParam(required = false) Boolean customer,
                                                 @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return schools.page(q, level, region, district, ownership, customer, page, size);
    }

    @GetMapping("/api/platform/schools/summary")
    @PreAuthorize(PlatformAccess.STAFF)
    public SchoolRegisterService.Summary summary() {
        return schools.summary();
    }

    @GetMapping("/api/platform/schools/{id}")
    @PreAuthorize(PlatformAccess.STAFF)
    public SchoolRegisterService.SchoolView get(@PathVariable Long id) {
        return schools.get(id);
    }

    @PostMapping("/api/platform/schools")
    @PreAuthorize(PlatformAccess.SUPPORT)
    public SchoolRegisterService.SchoolView add(@RequestBody SchoolRegisterService.SchoolInput in) {
        return schools.save(null, in);
    }

    @PutMapping("/api/platform/schools/{id}")
    @PreAuthorize(PlatformAccess.SUPPORT)
    public SchoolRegisterService.SchoolView save(@PathVariable Long id, @RequestBody SchoolRegisterService.SchoolInput in) {
        return schools.save(id, in);
    }

    public record LinkRequest(Long tenantId) {
    }

    @PutMapping("/api/platform/schools/{id}/institution")
    @PreAuthorize(PlatformAccess.SUPPORT)
    public SchoolRegisterService.SchoolView link(@PathVariable Long id, @RequestBody LinkRequest req) {
        return schools.link(id, req.tenantId());
    }

    /** A list of schools as CSV (header row; columns found by name). The source names the list, e.g. NECTA PSLE, PO-RALG, BEST. */
    @PostMapping("/api/platform/schools/import")
    @PreAuthorize(PlatformAccess.SUPPORT)
    public SchoolRegisterService.Imported importList(@RequestPart("file") MultipartFile file, @RequestParam String source,
                                                     @RequestParam(required = false) Integer year,
                                                     @RequestParam(required = false) String level) throws IOException {
        if (file.isEmpty()) throw new BusinessRuleException("EMPTY_FILE", "The file is empty.");
        if (file.getSize() > 20L * 1024 * 1024) throw new BusinessRuleException("FILE_TOO_LARGE", "A list of schools up to 20 MB, please.");
        return schools.importCsv(file.getInputStream(), source, year, level);
    }
}
