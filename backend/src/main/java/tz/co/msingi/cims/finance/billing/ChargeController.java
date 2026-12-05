package tz.co.msingi.cims.finance.billing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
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

/** One-off charges and the external customers they can be raised for (b196). */
@RestController
@RequestMapping("/api/finance")
@RequiredArgsConstructor
public class ChargeController {

    private static final String READ = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT','MANAGEMENT_VIEWER','AUDITOR')";
    private static final String EDIT = "hasAnyRole('INSTITUTION_ADMIN','BURSAR','ACCOUNTANT')";

    private final ChargeService charges;

    public record CancelRequest(@Size(max = 300) String reason) {
    }

    @GetMapping("/customers")
    @PreAuthorize(READ)
    public List<ChargeService.CustomerView> customers() {
        return charges.customers();
    }

    @PostMapping("/customers")
    @PreAuthorize(EDIT)
    public ChargeService.CustomerView addCustomer(@Valid @RequestBody ChargeService.CustomerRequest req) {
        return charges.saveCustomer(null, req);
    }

    @PutMapping("/customers/{id}")
    @PreAuthorize(EDIT)
    public ChargeService.CustomerView updateCustomer(@PathVariable Long id, @Valid @RequestBody ChargeService.CustomerRequest req) {
        return charges.saveCustomer(id, req);
    }

    @GetMapping("/charges")
    @PreAuthorize(READ)
    public List<ChargeService.ChargeView> charges() {
        return charges.recent();
    }

    @PostMapping("/charges")
    @PreAuthorize(EDIT)
    public ChargeService.ChargeView charge(@Valid @RequestBody ChargeService.ChargeRequest req) {
        return charges.charge(req);
    }

    @PostMapping("/charges/{invoiceId}/cancel")
    @PreAuthorize(EDIT)
    public ChargeService.ChargeView cancel(@PathVariable Long invoiceId, @Valid @RequestBody CancelRequest req) {
        return charges.cancel(invoiceId, req.reason());
    }
}
