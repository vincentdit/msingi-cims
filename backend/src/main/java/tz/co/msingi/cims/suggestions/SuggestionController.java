package tz.co.msingi.cims.suggestions;

import io.swagger.v3.oas.annotations.Operation;
import tz.co.msingi.cims.console.auth.PlatformAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** b155: suggestions for improvement - from staff, students and families to management, and from executives to Msingi. */
@Tag(name = "Suggestions")
@RestController
@RequiredArgsConstructor
public class SuggestionController {

    static final String EXEC_READ = "hasAnyRole('PRINCIPAL','MANAGEMENT_VIEWER','INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC')";
    static final String EXEC_WRITE = "hasAnyRole('PRINCIPAL','INSTITUTION_ADMIN')";

    private final SuggestionService service;

    @Operation(summary = "Send a suggestion to the college's management (staff or student)")
    @PostMapping("/api/suggestions")
    @PreAuthorize("isAuthenticated() and !hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE','PLATFORM_VIEWER') and !hasRole('FAMILY')")
    public SuggestionService.Suggestion send(@RequestBody SuggestionService.NewSuggestion s) {
        return service.toManagement(s);
    }

    @Operation(summary = "My suggestions and their answers")
    @GetMapping("/api/suggestions/mine")
    @PreAuthorize("isAuthenticated() and !hasAnyRole('PLATFORM_ADMIN','PLATFORM_SUPPORT','PLATFORM_FINANCE','PLATFORM_VIEWER') and !hasRole('FAMILY')")
    public List<SuggestionService.Suggestion> mine() {
        return service.mine();
    }

    @Operation(summary = "A parent, guardian or sponsor sends a suggestion to the college's management")
    @PostMapping("/api/family/suggestions")
    @PreAuthorize("hasRole('FAMILY')")
    public SuggestionService.Suggestion familySend(@RequestBody SuggestionService.NewSuggestion s) {
        return service.fromFamily(s);
    }

    @Operation(summary = "The family's suggestions and their answers")
    @GetMapping("/api/family/suggestions")
    @PreAuthorize("hasRole('FAMILY')")
    public List<SuggestionService.Suggestion> familyMine() {
        return service.familyMine();
    }

    @Operation(summary = "Management's inbox of suggestions")
    @GetMapping("/api/executive/suggestions")
    @PreAuthorize(EXEC_READ)
    public SuggestionService.Inbox inbox(@RequestParam(required = false) String status) {
        return service.inbox(status);
    }

    @Operation(summary = "Answer a suggestion, or change its status")
    @PutMapping("/api/executive/suggestions/{id}")
    @PreAuthorize(EXEC_WRITE)
    public SuggestionService.Suggestion answer(@PathVariable Long id, @RequestBody SuggestionService.Answer a) {
        return service.answer(id, a);
    }

    @Operation(summary = "Send a suggestion to Msingi Technologies (the college's executives)")
    @PostMapping("/api/executive/suggestions-to-msingi")
    @PreAuthorize(EXEC_READ)
    public SuggestionService.Suggestion toMsingi(@RequestBody SuggestionService.NewSuggestion s) {
        return service.toMsingi(s);
    }

    @Operation(summary = "The college's suggestions to Msingi and Msingi's answers")
    @GetMapping("/api/executive/suggestions-to-msingi")
    @PreAuthorize(EXEC_READ)
    public List<SuggestionService.Suggestion> sentToMsingi() {
        return service.sentToMsingi();
    }

    @Operation(summary = "Suggestions from the institutions to Msingi")
    @GetMapping("/api/platform/suggestions")
    @PreAuthorize(PlatformAccess.SUPPORT)
    public SuggestionService.Inbox msingiInbox(@RequestParam(required = false) String status) {
        return service.msingiInbox(status);
    }

    @Operation(summary = "Answer a suggestion sent to Msingi")
    @PutMapping("/api/platform/suggestions/{id}")
    @PreAuthorize(PlatformAccess.SUPPORT)
    public SuggestionService.Suggestion msingiAnswer(@PathVariable Long id, @RequestBody SuggestionService.Answer a) {
        return service.msingiAnswer(id, a);
    }
}
