package tz.co.msingi.cims.academic.web;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.academic.service.AcademicDtos.AcademicYearRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.AcademicYearView;
import tz.co.msingi.cims.academic.service.AcademicDtos.DepartmentRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.DepartmentView;
import tz.co.msingi.cims.academic.service.AcademicDtos.IntakeRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.IntakeView;
import tz.co.msingi.cims.academic.service.AcademicDtos.ProgrammeRequest;
import tz.co.msingi.cims.academic.service.AcademicDtos.ProgrammeView;
import tz.co.msingi.cims.academic.service.AcademicService;

import java.util.List;

@Tag(name = "Academic structure")
@RestController
@RequestMapping("/api/academic")
@RequiredArgsConstructor
public class AcademicController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','ADMISSIONS_OFFICER','REGISTRAR','MANAGEMENT_VIEWER','EXAMINATIONS_OFFICER','HEAD_OF_DEPARTMENT','PROGRAMME_COORDINATOR','LECTURER','ASSESSOR','BURSAR','ACCOUNTANT','HOSTEL_WARDEN','IPT_COORDINATOR','AUDITOR','LIBRARIAN','HR_OFFICER','STORES_OFFICER','DEAN_OF_STUDENTS','QUALITY_ASSURANCE_OFFICER','PROCUREMENT_OFFICER')";
    private static final String WRITE = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC')";

    private final AcademicService service;
    private final tz.co.msingi.cims.academic.service.ProgrammeNactvetLink nactvetLink;

    @GetMapping("/years")
    @PreAuthorize(READ)
    public List<AcademicYearView> years() {
        return service.listYears();
    }

    @PostMapping("/years")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(WRITE)
    public AcademicYearView createYear(@Valid @RequestBody AcademicYearRequest req) {
        return service.saveYear(null, req);
    }

    @PutMapping("/years/{id}")
    @PreAuthorize(WRITE)
    public AcademicYearView updateYear(@PathVariable Long id, @Valid @RequestBody AcademicYearRequest req) {
        return service.saveYear(id, req);
    }

    @GetMapping("/intakes")
    @PreAuthorize(READ)
    public List<IntakeView> intakes() {
        return service.listIntakes();
    }

    @PostMapping("/intakes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(WRITE)
    public IntakeView createIntake(@Valid @RequestBody IntakeRequest req) {
        return service.saveIntake(null, req);
    }

    @PutMapping("/intakes/{id}")
    @PreAuthorize(WRITE)
    public IntakeView updateIntake(@PathVariable Long id, @Valid @RequestBody IntakeRequest req) {
        return service.saveIntake(id, req);
    }

    @GetMapping("/departments")
    @PreAuthorize(READ)
    public List<DepartmentView> departments() {
        return service.listDepartments();
    }

    @PostMapping("/departments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(WRITE)
    public DepartmentView createDepartment(@Valid @RequestBody DepartmentRequest req) {
        return service.saveDepartment(null, req);
    }

    @PutMapping("/departments/{id}")
    @PreAuthorize(WRITE)
    public DepartmentView updateDepartment(@PathVariable Long id, @Valid @RequestBody DepartmentRequest req) {
        return service.saveDepartment(id, req);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "b311: whether the programme is on HESLB's loan list, and its priority cluster (1, 2 or null)")
    @PutMapping("/programmes/{id}/heslb")
    @PreAuthorize(WRITE)
    public tz.co.msingi.cims.academic.service.AcademicDtos.ProgrammeView setHeslb(@PathVariable Long id, @RequestBody java.util.Map<String, Short> body) {
        return service.setHeslbCluster(id, body.get("cluster"));
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "b308: delete an inactive department (Institution Administrator; its code typed and a reason given)")
    @PostMapping("/departments/{id}/delete")
    @PreAuthorize("hasRole('INSTITUTION_ADMIN')")
    public org.springframework.http.ResponseEntity<Void> deleteDepartment(@PathVariable Long id, @RequestBody tz.co.msingi.cims.academic.service.AcademicDtos.DeleteDepartmentRequest req) {
        service.deleteDepartment(id, req);
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    @GetMapping("/programmes")
    @PreAuthorize(READ)
    public List<ProgrammeView> programmes() {
        return service.listProgrammes();
    }

    @GetMapping("/programmes/{id}")
    @PreAuthorize(READ)
    public ProgrammeView programme(@PathVariable Long id) {
        return service.getProgramme(id);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "What NACTVET's catalogue says about the programme (204 when it is not in the catalogue)")
    @GetMapping("/programmes/{id}/nactvet")
    @PreAuthorize(READ)
    public org.springframework.http.ResponseEntity<tz.co.msingi.cims.academic.service.ProgrammeNactvetLink.CatalogueEntry> programmeNactvet(@PathVariable Long id) {
        service.getProgramme(id);
        return nactvetLink.entry(id).map(org.springframework.http.ResponseEntity::ok).orElse(org.springframework.http.ResponseEntity.noContent().build());
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "b162: the entry requirements NACTVET publishes for the programme, as routes (204 when NACTVET publishes none CIMS can read)")
    @GetMapping("/programmes/{id}/nactvet-entry-rules")
    @PreAuthorize(READ)
    public org.springframework.http.ResponseEntity<tz.co.msingi.cims.admission.eligibility.EntryRules> nactvetEntryRules(@PathVariable Long id) {
        service.getProgramme(id);
        return nactvetLink.published(id).map(org.springframework.http.ResponseEntity::ok).orElse(org.springframework.http.ResponseEntity.noContent().build());
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "The teacher route into the programme when NACTVET's entry requirements name Grade IIIA or a teacher diploma (204 otherwise)")
    @GetMapping("/programmes/{id}/teacher-route")
    @PreAuthorize(READ)
    public org.springframework.http.ResponseEntity<tz.co.msingi.cims.admission.eligibility.EntryRules.Pathway> teacherRoute(@PathVariable Long id) {
        service.getProgramme(id);
        return nactvetLink.teacherRoute(id).map(org.springframework.http.ResponseEntity::ok).orElse(org.springframework.http.ResponseEntity.noContent().build());
    }

    @PostMapping("/programmes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(WRITE)
    public ProgrammeView createProgramme(@Valid @RequestBody ProgrammeRequest req) {
        return service.saveProgramme(null, req);
    }

    @PutMapping("/programmes/{id}")
    @PreAuthorize(WRITE)
    public ProgrammeView updateProgramme(@PathVariable Long id, @Valid @RequestBody ProgrammeRequest req) {
        return service.saveProgramme(id, req);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "b229: delete a programme entered by mistake, while nothing uses it (otherwise make it inactive)")
    @org.springframework.web.bind.annotation.DeleteMapping("/programmes/{id}")
    @PreAuthorize(WRITE)
    public org.springframework.http.ResponseEntity<Void> deleteProgramme(@PathVariable Long id) {
        service.deleteProgramme(id);
        return org.springframework.http.ResponseEntity.noContent().build();
    }
}
