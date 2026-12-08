package tz.co.msingi.cims.finance.statements;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.platform.imports.ImportService;

import java.io.IOException;
import java.util.List;

/** b248: bank statements matched to students and sent to Data import as payments. */
@RestController
@RequestMapping("/api/finance/statement-match")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT')")
public class StatementMatchController {

    private final StatementMatchService service;

    public record SendRequest(@Size(max = 200) String fileName, @Size(max = 30) String bank, @NotEmpty List<StatementMatchService.SendLine> lines) {
    }

    @PostMapping
    public StatementMatchService.Matched match(@RequestPart("file") MultipartFile file) throws IOException {
        return service.match(file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/students")
    public List<StatementMatchService.Student> students(@RequestParam String q) {
        return service.search(q);
    }

    @PostMapping("/send")
    public ImportService.BatchView send(@Valid @RequestBody SendRequest req) {
        return service.send(req.fileName(), req.bank(), req.lines());
    }
}
