package tz.co.msingi.cims.admission.advert;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/** b310: each programme's photo, served publicly to its page and managed by those who run the programmes. */
@Tag(name = "Programme photos")
@RestController
@RequiredArgsConstructor
public class ProgrammePhotoController {

    private static final String MANAGE = "hasAnyRole('INSTITUTION_ADMIN','DEPUTY_PRINCIPAL_ACADEMIC','ADMISSIONS_OFFICER')";

    private final ProgrammePhotoService service;

    @Operation(summary = "A programme's photo, for its public page")
    @GetMapping("/api/public/programme-photos/{programmeId}")
    public ResponseEntity<byte[]> image(@PathVariable Long programmeId) {
        ProgrammePhotoService.Photo p = service.image(programmeId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(p.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic()).eTag("\"" + p.version() + "\"").body(p.data());
    }

    @GetMapping("/api/academic/programmes/{programmeId}/photo")
    @PreAuthorize(MANAGE)
    public ResponseEntity<Map<String, String>> current(@PathVariable Long programmeId) {
        String url = service.url(programmeId);
        return url == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(Map.of("url", url));
    }

    @Operation(summary = "Upload or replace a programme's photo (JPEG, PNG or WebP, up to 5 MB, at least 800 pixels wide)")
    @PutMapping(value = "/api/academic/programmes/{programmeId}/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(MANAGE)
    public Map<String, String> upload(@PathVariable Long programmeId, @RequestPart("file") MultipartFile file,
                                      @RequestParam(value = "caption", required = false) String caption) throws IOException {
        return Map.of("url", service.upload(programmeId, file.getBytes(), caption));
    }

    @DeleteMapping("/api/academic/programmes/{programmeId}/photo")
    @PreAuthorize(MANAGE)
    public ResponseEntity<Void> remove(@PathVariable Long programmeId) {
        service.remove(programmeId);
        return ResponseEntity.noContent().build();
    }
}
