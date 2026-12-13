package tz.co.msingi.cims.exams.layout;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** b321: the column layouts of the files sent to NACTVET (the results file, the NVA award list). */
@RestController
@RequiredArgsConstructor
public class ExportLayoutController {

    private static final String EXAMS_OFFICE = "hasAnyRole('INSTITUTION_ADMIN','EXAMINATIONS_OFFICER')";

    private final ExportLayoutService service;

    @GetMapping("/api/exams/export-layouts/{kind}")
    @PreAuthorize(EXAMS_OFFICE)
    public ExportLayoutService.Layout get(@PathVariable String kind) {
        return service.get(kind);
    }

    @PutMapping("/api/exams/export-layouts/{kind}")
    @PreAuthorize(EXAMS_OFFICE)
    public ExportLayoutService.Layout save(@PathVariable String kind, @RequestBody ExportLayoutService.LayoutRequest req) {
        return service.save(kind, req);
    }

    @DeleteMapping("/api/exams/export-layouts/{kind}")
    @PreAuthorize(EXAMS_OFFICE)
    public ExportLayoutService.Layout reset(@PathVariable String kind) {
        return service.reset(kind);
    }
}
