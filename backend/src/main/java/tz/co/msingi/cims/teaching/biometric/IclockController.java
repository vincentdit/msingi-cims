package tz.co.msingi.cims.teaching.biometric;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import tz.co.msingi.cims.platform.tenancy.TenantRepository;
import tz.co.msingi.cims.platform.tenancy.TenantWork;

import java.util.List;

/**
 * Fingerprint and face devices that push over their own protocol (ADMS, "iclock"; b136): the device is pointed at the CIMS server
 * (the college's address, or the server's) and names itself by its serial number, which the college registers under Biometric
 * attendance. The serial number finds the institution; an unregistered or inactive device is refused. Replies are plain text, as
 * the devices expect. b467 (N-1): a registered serial is also tied to the address the device first connects from; an unknown serial,
 * an inactive device and another address all get the same answer, so a caller cannot tell which serials are registered.
 */
@Slf4j
@Tag(name = "Teaching")
@RestController
@RequiredArgsConstructor
public class IclockController {

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;
    private final TenantWork work;
    private final BiometricService biometric;

    @Operation(summary = "ADMS: a device asks for its options (GET) or sends attendance logs and other tables (POST)")
    @RequestMapping(value = "/iclock/cdata", method = {RequestMethod.GET, RequestMethod.POST}, produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> cdata(@RequestParam(name = "SN", required = false) String sn, @RequestParam(required = false) String table,
                                        @RequestBody(required = false) String body, jakarta.servlet.http.HttpServletRequest req) {
        return inside(sn, () -> biometric.adms(sn.trim(), table, body, req.getRemoteAddr()));
    }

    @Operation(summary = "ADMS: a device asks for commands (none: CIMS only receives)")
    @GetMapping(value = "/iclock/getrequest", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> getrequest(@RequestParam(name = "SN", required = false) String sn, jakarta.servlet.http.HttpServletRequest req) {
        return inside(sn, () -> biometric.adms(sn.trim(), "PING", null, req.getRemoteAddr()));
    }

    @Operation(summary = "ADMS: a device reports on commands it ran")
    @PostMapping(value = "/iclock/devicecmd", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> devicecmd(@RequestParam(name = "SN", required = false) String sn, jakarta.servlet.http.HttpServletRequest req) {
        return inside(sn, () -> biometric.adms(sn.trim(), "PING", null, req.getRemoteAddr()));
    }

    private ResponseEntity<String> inside(String sn, java.util.function.Supplier<String> call) {
        if (sn == null || sn.isBlank() || sn.length() > 60) return ResponseEntity.badRequest().body("SN missing");
        List<Long> t = jdbc.queryForList("select tenant_id from biometric_serials where serial_no = upper(?)", Long.class, sn.trim());
        var tenant = t.isEmpty() ? java.util.Optional.<tz.co.msingi.cims.platform.tenancy.Tenant>empty() : tenants.findById(t.get(0));
        if (tenant.isEmpty() || !"ACTIVE".equals(tenant.get().getStatus())) {
            log.info("ADMS request from unregistered device {}", sn);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Unknown device");
        }
        String reply = work.call(tenant.get(), call);
        return reply == null ? ResponseEntity.status(HttpStatus.FORBIDDEN).body("Unknown device") : ResponseEntity.ok(reply);
    }
}
