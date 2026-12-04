package tz.co.msingi.cims.registry.idcard;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** b188: the student's own photo (uploaded on the portal, verified by Registry in person) and ID card, printed while valid. */
@Tag(name = "Student portal - ID card")
@RestController
@RequestMapping("/api/student")
@RequiredArgsConstructor
public class StudentIdCardController {

    private final IdCardService service;

    @Operation(summary = "My photo's check by Registry and my ID card")
    @GetMapping("/id-card")
    @PreAuthorize("hasRole('STUDENT')")
    public IdCardDtos.MyIdCard mine() {
        return service.mine();
    }

    @GetMapping("/photo")
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<byte[]> photo() {
        StudentPhoto p = service.myPhoto();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(p.getContentType())).body(p.getData());
    }

    @Operation(summary = "Upload my photo (until Registry verifies it)")
    @PutMapping(value = "/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('STUDENT')")
    public IdCardDtos.MyIdCard upload(@RequestPart("file") MultipartFile file) throws IOException {
        return service.uploadMine(file.getBytes());
    }

    @Operation(summary = "My ID card as a PDF to print, while it is valid")
    @GetMapping(value = "/id-card.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasRole('STUDENT')")
    public ResponseEntity<byte[]> pdf() {
        return IdCardController.pdf(service.myPdf());
    }
}
