package tz.co.msingi.cims.academic.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import tz.co.msingi.cims.common.BaseEntity;

@Getter
@Setter
@Entity
@Table(name = "intakes")
public class Intake extends BaseEntity {

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private short startMonth;

    @Column(nullable = false)
    private boolean active = true;

    /**
     * An intake comes back every year (September, March): its year is the academic year, never part of its name (b326).
     * "September 2026", "2026/2027 September Intake" and "September (2026)" all become "September ..." without the year.
     */
    public static String cleanName(String name) {
        if (name == null) return "";
        String s = name.replaceAll("\\(?\\b(19|20)\\d{2}(\\s*[/-]\\s*\\d{2,4})?\\b\\)?", " ")
                .replaceAll("\\s+", " ").replaceAll("^[\\s,\\-·/]+|[\\s,\\-·/]+$", "").trim();
        return s.isEmpty() ? name.trim() : s;
    }
}
