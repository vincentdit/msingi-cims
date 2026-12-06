package tz.co.msingi.cims.registry;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** b222: college registration numbers for students who came in from NACTVET with NACTVET's number as theirs. */
@RestController
@RequestMapping("/api/registry/college-numbers")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','REGISTRAR')")
public class CollegeNumbersController {

    private final CollegeNumbersService service;

    @Operation(summary = "How many students have NACTVET's number as their registration number, with examples")
    @GetMapping
    public CollegeNumbersService.Preview preview() {
        return service.preview();
    }

    @Operation(summary = "Give them college registration numbers in the CIMS format; NACTVET's number stays their NACTVET number")
    @PostMapping
    public CollegeNumbersService.Result give() {
        return service.give();
    }
}
