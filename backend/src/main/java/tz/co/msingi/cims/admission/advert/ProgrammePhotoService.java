package tz.co.msingi.cims.admission.advert;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.common.exception.NotFoundException;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.branding.InstitutionPhotoService;
import tz.co.msingi.cims.platform.security.CurrentUser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * b310: a photo for each programme (the college's own farm, lab or workshop), shown on the programme's public page and its shared
 * link in place of the built-in illustration. JPEG, PNG or WebP, up to 5 MB, at least 800 pixels wide.
 */
@Service
@RequiredArgsConstructor
public class ProgrammePhotoService {

    public static final int MIN_WIDTH = 800;

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public record Photo(String contentType, byte[] data, long version) {
    }

    /** The public address of each programme's photo, by programme, for those that have one. */
    @Transactional(readOnly = true)
    public Map<Long, String> urls() {
        Map<Long, String> out = new HashMap<>();
        jdbc.query("select programme_id, version from programme_photos", rs -> {
            out.put(rs.getLong(1), url(rs.getLong(1), rs.getLong(2)));
        });
        return out;
    }

    @Transactional(readOnly = true)
    public String url(Long programmeId) {
        List<Long> v = jdbc.queryForList("select version from programme_photos where programme_id = ?", Long.class, programmeId);
        return v.isEmpty() ? null : url(programmeId, v.get(0));
    }

    static String url(long programmeId, long version) {
        return "/api/public/programme-photos/" + programmeId + "?v=" + version;
    }

    @Transactional(readOnly = true)
    public Photo image(Long programmeId) {
        return jdbc.query("select content_type, data, version from programme_photos where programme_id = ?",
                        (rs, i) -> new Photo(rs.getString(1), rs.getBytes(2), rs.getLong(3)), programmeId)
                .stream().findFirst().orElseThrow(() -> new NotFoundException("This programme has no photo"));
    }

    @Transactional
    public String upload(Long programmeId, byte[] bytes, String caption) {
        String name = jdbc.queryForList("select name from programmes where id = ?", String.class, programmeId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Programme", programmeId));
        if (bytes == null || bytes.length == 0) throw new BusinessRuleException("PHOTO_EMPTY", "Choose a photo to upload.");
        if (bytes.length > InstitutionPhotoService.MAX_BYTES) {
            throw new BusinessRuleException("PHOTO_TOO_LARGE", "The photo is larger than 5 MB. Save it smaller and try again.");
        }
        String type = InstitutionPhotoService.sniff(bytes);
        if (type == null) throw new BusinessRuleException("PHOTO_TYPE", "Upload a JPEG, PNG or WebP photo.");
        Integer width = null, height = null;
        if (!type.equals("image/webp")) {
            BufferedImage img;
            try {
                img = ImageIO.read(new ByteArrayInputStream(bytes));
            } catch (IOException e) {
                img = null;
            }
            if (img == null) throw new BusinessRuleException("PHOTO_UNREADABLE", "The photo could not be read. Try saving it again as JPEG.");
            width = img.getWidth();
            height = img.getHeight();
            if (width < MIN_WIDTH) {
                throw new BusinessRuleException("PHOTO_TOO_SMALL",
                        "The photo is " + width + " pixels wide; use one at least " + MIN_WIDTH + " pixels wide so it stays sharp.");
            }
        }
        String cap = caption == null || caption.isBlank() ? null : caption.strip();
        if (cap != null && cap.length() > 150) throw new BusinessRuleException("CAPTION_TOO_LONG", "Keep the caption to 150 characters.");
        jdbc.update("""
                insert into programme_photos (tenant_id, programme_id, content_type, data, size_bytes, width, height, caption, uploaded_by_name)
                values (cims_current_tenant(), ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (tenant_id, programme_id) do update set content_type = excluded.content_type, data = excluded.data,
                    size_bytes = excluded.size_bytes, width = excluded.width, height = excluded.height, caption = excluded.caption,
                    uploaded_by_name = excluded.uploaded_by_name, updated_at = now(), version = programme_photos.version + 1""",
                programmeId, type, bytes, bytes.length, width, height, cap, CurrentUser.name());
        audit.record("UPLOAD", "ProgrammePhoto", programmeId, Map.of("programme", name, "bytes", bytes.length));
        return url(programmeId);
    }

    @Transactional
    public void remove(Long programmeId) {
        if (jdbc.update("delete from programme_photos where programme_id = ?", programmeId) > 0) {
            audit.record("DELETE", "ProgrammePhoto", programmeId, Map.of());
        }
    }
}
