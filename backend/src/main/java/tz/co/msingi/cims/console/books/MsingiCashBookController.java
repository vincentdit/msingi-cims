package tz.co.msingi.cims.console.books;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.console.auth.PlatformAccess;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/** b485: Msingi's own books in the console (Billing › Cash book), for Msingi's finance staff and administrators. */
@RestController
@RequestMapping("/api/platform/books")
@PreAuthorize(PlatformAccess.FINANCE)
@RequiredArgsConstructor
public class MsingiCashBookController {

    private final MsingiCashBookService books;

    public record ReverseRequest(LocalDate date, String reason) {
    }

    @GetMapping("/accounts")
    public List<MsingiCashBookService.Account> accounts() {
        return books.accounts();
    }

    @PostMapping("/accounts")
    public MsingiCashBookService.Account addAccount(@RequestBody MsingiCashBookService.AccountRequest req) {
        return books.saveAccount(null, req);
    }

    @PutMapping("/accounts/{id}")
    public MsingiCashBookService.Account changeAccount(@PathVariable Long id, @RequestBody MsingiCashBookService.AccountRequest req) {
        return books.saveAccount(id, req);
    }

    @GetMapping("/entries")
    public List<MsingiCashBookService.Entry> entries(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                     @RequestParam(required = false) String q) {
        return books.entries(from, to, q);
    }

    @PostMapping("/entries")
    public MsingiCashBookService.Entry post(@RequestBody MsingiCashBookService.EntryRequest req) {
        return books.post(req);
    }

    @GetMapping("/entries/{id}")
    public MsingiCashBookService.Entry entry(@PathVariable Long id) {
        return books.entry(id);
    }

    @PostMapping("/entries/{id}/reverse")
    public MsingiCashBookService.Entry reverse(@PathVariable Long id, @RequestBody ReverseRequest req) {
        return books.reverse(id, req.date(), req.reason());
    }

    @PostMapping(value = "/entries/{id}/attachment", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MsingiCashBookService.Entry attach(@PathVariable Long id, @RequestPart("file") MultipartFile file) {
        return books.attach(id, file);
    }

    @GetMapping("/entries/{id}/attachment")
    public ResponseEntity<byte[]> attachment(@PathVariable Long id) {
        MsingiCashBookService.Attachment a = books.attachment(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(a.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(a.type())).body(a.data());
    }

    @GetMapping("/cash/{accountId}")
    public MsingiCashBookService.CashBook cashBook(@PathVariable Long accountId,
                                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return books.cashBook(accountId, from, to);
    }

    @PostMapping("/reconcile")
    public MsingiCashBookService.CashBook reconcile(@RequestBody MsingiCashBookService.ReconcileRequest req) {
        return books.reconcile(req);
    }

    @GetMapping("/trial-balance")
    public MsingiCashBookService.TrialBalance trialBalance(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return books.trialBalance(asOf);
    }

    @GetMapping("/billing-receipts")
    public List<MsingiCashBookService.BillingReceipt> billingReceipts() {
        return books.billingReceipts();
    }

    @PostMapping("/billing-receipts/post")
    public MsingiCashBookService.PostBillingResult postBilling(@RequestBody MsingiCashBookService.PostBillingRequest req) {
        return books.postBilling(req);
    }
}
