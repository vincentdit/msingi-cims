package tz.co.msingi.cims.academic.curriculum;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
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

    @Operation(summary = "The curriculum workbook to fill when NACTVET cannot be reached (b190): the chosen programmes, all yours when none")
    @GetMapping(value = "/curriculum-workbook", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    @PreAuthorize(PREPARE)
    public org.springframework.http.ResponseEntity<byte[]> workbook(@org.springframework.web.bind.annotation.RequestParam(required = false) List<Long> programmeIds) {
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"curriculum-workbook.xlsx\"")
                .contentType(org.springframework.http.MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(importer.workbook(programmeIds));
    }

    @Operation(summary = "Load the filled curriculum workbook: each programme in it gets its draft curriculum, as from NACTVET")
    @PostMapping(value = "/curriculum-workbook", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(PREPARE)
    public List<NactvetCurriculumImporter.ImportResult> loadWorkbook(@org.springframework.web.bind.annotation.RequestPart("file") org.springframework.web.multipart.MultipartFile file,
                                                                     @org.springframework.web.bind.annotation.RequestParam Long effectiveYearId,
                                                                     @org.springframework.web.bind.annotation.RequestParam(defaultValue = "SEPT") String intake) throws java.io.IOException {
        return importer.importWorkbook(file.getBytes(), effectiveYearId, intake);
    }

    @Operation(summary = "Get the programme's curriculum from NACTVET into its draft curriculum for the year (intake SEPT or MARCH)")
    @PostMapping("/programmes/{id}/nactvet-curriculum")
    @PreAuthorize(PREPARE)
    public NactvetCurriculumImporter.ImportResult importCurriculum(@PathVariable Long id, @RequestBody ImportRequest r) {
        return importer.importProgramme(id, r.effectiveYearId(), r.intake());
    }
}
