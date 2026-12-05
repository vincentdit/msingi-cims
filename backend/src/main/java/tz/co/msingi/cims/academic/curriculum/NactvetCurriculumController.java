package tz.co.msingi.cims.academic.curriculum;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Curricula from NACTVET's curriculum-details service (FR-ACA-06). */
@Tag(name = "Academic calendar and curricula")
@RestController
@RequestMapping("/api/academic")
@RequiredArgsConstructor
public class NactvetCurriculumController {

    private static final String PREPARE = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','HEAD_OF_DEPARTMENT','PROGRAMME_COORDINATOR')";

    private final NactvetCurriculumImporter importer;
    private final CurriculumEntryService entry;

    public record ImportRequest(Long effectiveYearId, String intake) {
    }

    public record NactvetIdRequest(String nactvetProgrammeId) {
    }

    @Operation(summary = "Programmes with their NACTVET programme ID, the NTA levels asked for and the last import")
    @GetMapping("/nactvet-curricula")
    @PreAuthorize(PREPARE)
    public List<NactvetCurriculumImporter.ProgrammeRow> programmes() {
        return importer.programmes();
    }

    @PutMapping("/programmes/{id}/nactvet-programme-id")
    @PreAuthorize(PREPARE)
    public NactvetCurriculumImporter.ProgrammeRow setNactvetId(@PathVariable Long id, @RequestBody NactvetIdRequest r) {
        return importer.setNactvetId(id, r.nactvetProgrammeId());
    }

    // b191: the curriculum entered by hand, module by module, when NACTVET has not published it

    @Operation(summary = "The programme's draft curriculum as entered by hand: modules by year and semester, with totals")
    @GetMapping("/programmes/{id}/curriculum-entry")
    @PreAuthorize(PREPARE)
    public CurriculumEntryService.Entry entry(@PathVariable Long id) {
        return entry.entry(id);
    }

    @Operation(summary = "Add a module to the programme's draft curriculum (a draft is started when there is none)")
    @PostMapping("/programmes/{id}/curriculum-entry/modules")
    @PreAuthorize(PREPARE)
    public CurriculumEntryService.Entry addModule(@PathVariable Long id, @RequestBody CurriculumEntryService.ModuleInput in) {
        return entry.add(id, in);
    }

    @PutMapping("/programmes/{id}/curriculum-entry/modules/{rowId}")
    @PreAuthorize(PREPARE)
    public CurriculumEntryService.Entry editModule(@PathVariable Long id, @PathVariable Long rowId, @RequestBody CurriculumEntryService.ModuleInput in) {
        return entry.edit(id, rowId, in);
    }

    @DeleteMapping("/programmes/{id}/curriculum-entry/modules/{rowId}")
    @PreAuthorize(PREPARE)
    public CurriculumEntryService.Entry deleteModule(@PathVariable Long id, @PathVariable Long rowId) {
        return entry.delete(id, rowId);
    }

    @PostMapping("/programmes/{id}/curriculum-entry/modules/{rowId}/{action:disable|enable}")
    @PreAuthorize(PREPARE)
    public CurriculumEntryService.Entry setActive(@PathVariable Long id, @PathVariable Long rowId, @PathVariable String action) {
        return entry.setActive(id, rowId, "enable".equals(action));
    }

    @Operation(summary = "Get the programme's curriculum from NACTVET into its draft curriculum for the year (intake SEPT or MARCH)")
    @PostMapping("/programmes/{id}/nactvet-curriculum")
    @PreAuthorize(PREPARE)
    public NactvetCurriculumImporter.ImportResult importCurriculum(@PathVariable Long id, @RequestBody ImportRequest r) {
        return importer.importProgramme(id, r.effectiveYearId(), r.intake());
    }
}
