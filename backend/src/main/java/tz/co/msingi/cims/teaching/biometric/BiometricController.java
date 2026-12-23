package tz.co.msingi.cims.teaching.biometric;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tz.co.msingi.cims.common.exception.BusinessRuleException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Tag(name = "Teaching")
@RestController
@RequiredArgsConstructor
public class BiometricController {

    static final String MANAGE = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR')";
    static final String READ = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','REGISTRAR','HEAD_OF_DEPARTMENT','QUALITY_ASSURANCE_OFFICER')";

    private final BiometricService biometric;

    @Operation(summary = "Punches a fingerprint or face device posts, with its key in the X-Device-Key header, to the college's own address")
    @PostMapping("/api/integrations/biometric/punches")
    public BiometricService.IntakeResult push(@RequestHeader(value = "X-Device-Key", required = false) String key,
                                              @RequestBody BiometricService.PushRequest req) {
        return biometric.push(key, req);
    }

    @GetMapping("/api/biometric")
    @PreAuthorize(READ)
    public BiometricService.Summary summary(@RequestParam(required = false) String outcome) {
        return biometric.summary(outcome);
    }

    @GetMapping("/api/biometric/devices")
    @PreAuthorize(READ)
    public List<BiometricService.Device> devices() {
        return biometric.devices();
    }

    @PostMapping("/api/biometric/devices")
    @PreAuthorize(MANAGE)
    public BiometricService.DeviceKey addDevice(@RequestBody BiometricService.DeviceRequest r) {
        return biometric.addDevice(r);
    }

    @PutMapping("/api/biometric/devices/{id}")
    @PreAuthorize(MANAGE)
    public BiometricService.Device updateDevice(@PathVariable Long id, @RequestBody BiometricService.DeviceRequest r) {
        return biometric.updateDevice(id, r);
    }

    @PostMapping("/api/biometric/devices/{id}/key")
    @PreAuthorize(MANAGE)
    public BiometricService.DeviceKey newKey(@PathVariable Long id) {
        return biometric.newDeviceKey(id);
    }

    @Operation(summary = "Which student each number on the devices is: lines of device number, registration number")
    @PostMapping("/api/biometric/devices/{id}/address")   // b467: accept the device's new address, or forget it (accept=false)
    @PreAuthorize(MANAGE)
    public BiometricService.Device deviceAddress(@PathVariable Long id, @RequestParam boolean accept) {
        return biometric.deviceAddress(id, accept);
    }

    @PostMapping("/api/biometric/people")
    @PreAuthorize(MANAGE)
    public BiometricService.PeopleResult people(@RequestBody Map<String, String> body) {
        return biometric.linkPeople(body.get("text"));
    }

    @Operation(summary = "A device's attendance export (attendance log or CSV of person, date and time)")
    @PostMapping(value = "/api/biometric/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(MANAGE)
    public BiometricService.IntakeResult importLog(@RequestParam MultipartFile file, @RequestParam(required = false) Long deviceId) {
        if (file == null || file.isEmpty()) throw new BusinessRuleException("FILE_MISSING", "Choose the device's export");
        if (file.getSize() > 10 * 1024 * 1024) throw new BusinessRuleException("FILE_TOO_LARGE", "An export is at most 10 MB");
        try {
            return biometric.importLog(deviceId, new String(file.getBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new BusinessRuleException("FILE_UNREADABLE", "The file could not be read");
        }
    }

    @Operation(summary = "Punches of the last two weeks that matched no student or session, tried again")
    @PostMapping("/api/biometric/rematch")
    @PreAuthorize(MANAGE)
    public BiometricService.IntakeResult rematch() {
        return biometric.rematch();
    }
}
