package tz.co.msingi.cims.quality.standards;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tz.co.msingi.cims.common.exception.NotFoundException;

import java.time.LocalDate;
import java.util.List;

/**
 * b139, Std 4 Part II: the documents a college publishes for trainees (prospectus, handbook, by-laws, examination regulations, fees
 * guide, policies), on its public site and in the student portal. Only published documents with their file are shown.
 */
@Tag(name = "Public site")
@RestController
@RequestMapping("/api/public/trainee-documents")
@RequiredArgsConstructor
public class PublicTraineeDocumentsController {

    private final JdbcTemplate jdbc;

    public record Doc(Long id, String kind, String title, LocalDate issuedOn, String fileName) {
    }

    @Operation(summary = "The published documents for trainees")
    @GetMapping
    @Transactional(readOnly = true)
    public List<Doc> list() {
        return jdbc.query("""
                select id, kind, title, issued_on, file_name from trainee_documents where published and data is not null
                order by case kind when 'PROSPECTUS' then 0 when 'HANDBOOK' then 1 when 'BYLAWS' then 2 when 'EXAM_REGULATIONS' then 3
                  when 'FEES_GUIDE' then 4 when 'POLICY' then 5 else 6 end, issued_on desc nulls last, title""",
                (rs, i) -> new Doc(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5)));
    }

    @Operation(summary = "A published document's file")
    @GetMapping("/{id}/file")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> file(@PathVariable Long id) {
        return jdbc.query("select file_name, content_type, data from trainee_documents where id = ? and published and data is not null", (rs, i) -> {
            String name = rs.getString(1) == null ? "document" : rs.getString(1).replace("\"", "");
            String type = rs.getString(2) == null ? "application/octet-stream" : rs.getString(2);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + name + "\"").body(rs.getBytes(3));
        }, id).stream().findFirst().orElseThrow(() -> new NotFoundException("Document", id));
    }
}
