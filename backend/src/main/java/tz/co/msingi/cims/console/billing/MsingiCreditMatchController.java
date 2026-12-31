package tz.co.msingi.cims.console.billing;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.console.auth.PlatformAccess;

import java.util.List;

/** b487: matching credits that came without an invoice's reference, from Msingi's NMB account or an imported statement. */
@RestController
@RequestMapping("/api/platform/billing")
@PreAuthorize(PlatformAccess.FINANCE)
@RequiredArgsConstructor
public class MsingiCreditMatchController {

    private final MsingiCreditMatchService match;

    @GetMapping("/open-invoices")
    public List<MsingiCreditMatchService.Suggestion> open() {
        return match.open();
    }

    @GetMapping("/nmb/credits/{id}/suggestions")
    public List<MsingiCreditMatchService.Suggestion> nmbSuggestions(@PathVariable Long id) {
        return match.suggestNmb(id);
    }

    @PostMapping("/nmb/credits/{id}/match")
    public MsingiNmbService.Line nmbMatch(@PathVariable Long id, @RequestBody MsingiCreditMatchService.MatchRequest req) {
        return match.matchNmb(id, req);
    }

    @GetMapping("/statements/{id}/lines/{row}/suggestions")
    public List<MsingiCreditMatchService.Suggestion> statementSuggestions(@PathVariable Long id, @PathVariable int row) {
        return match.suggestStatement(id, row);
    }

    @PostMapping("/statements/{id}/lines/{row}/match")
    public MsingiStatementService.Line statementMatch(@PathVariable Long id, @PathVariable int row, @RequestBody MsingiCreditMatchService.MatchRequest req) {
        return match.matchStatement(id, row, req);
    }
}
