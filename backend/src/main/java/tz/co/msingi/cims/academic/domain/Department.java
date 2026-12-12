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
@Table(name = "departments")
public class Department extends BaseEntity {

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private boolean active = true;

    /** Optional faculty or school the department belongs to (FR-ACA-01). */
    private Long facultyId;

    /** b295: made by CIMS from a NACTVET board (or "Not yet in a department"), not one of the college's own departments. */
    @Column(nullable = false)
    private boolean placeholder;
}
