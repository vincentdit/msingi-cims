package tz.co.msingi.cims.registry;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public final class RegistryRepositories {

    private RegistryRepositories() {
    }

    public interface StudentRepository extends JpaRepository<Student, Long> {
        boolean existsByRegistrationNo(String registrationNo);

        /** b222: by NACTVET's registration number (it signs in to the student portal too). */
        Optional<Student> findFirstByNactvetRegNoIgnoreCase(String nactvetRegNo);

        @EntityGraph(attributePaths = {"programme"})
        Optional<Student> findByRegistrationNoIgnoreCase(String registrationNo);

        /** b187: by the registration number with only its letters and digits, as a photo's file name carries it (NS9999_0034_2022.jpg). */
        @Query(value = "select * from students where upper(regexp_replace(registration_no, '[^A-Za-z0-9]', '', 'g')) = :key", nativeQuery = true)
        List<Student> findByRegistrationKey(@Param("key") String key);

        Optional<Student> findByApplicationId(Long applicationId);

        List<Student> findByApplicationIdIn(Collection<Long> applicationIds);

        /** b484: these students, with their programme. */
        @EntityGraph(attributePaths = {"programme"})
        List<Student> findByIdInAndStatusIn(Collection<Long> ids, Collection<Student.Status> statuses);

        /** b484: as above, and nothing for no ids. */
        default List<Student> withIdsAndStatus(Collection<Long> ids, Collection<Student.Status> statuses) {
            return ids.isEmpty() ? List.of() : findByIdInAndStatusIn(ids, statuses);
        }

        @EntityGraph(attributePaths = {"programme", "entryAcademicYear", "intake"})
        @Query("""
                select s from Student s
                where (:programmeId is null or s.programme.id = :programmeId)
                  and (:status is null or s.status = :status)
                  and (:yearId is null or s.entryAcademicYear.id = :yearId)
                  and (:intakeId is null or s.intake.id = :intakeId)
                  and (:nactvet is null or (:nactvet = 'HAS' and coalesce(s.nactvetRegNo, s.earlierNactvetRegNo, '') <> '')
                       or (:nactvet = 'NONE' and coalesce(s.nactvetRegNo, s.earlierNactvetRegNo, '') = ''))
                  and (:missing is null
                       or (:missing = 'PHONE' and trim(coalesce(s.phone, '')) = '')
                       or (:missing = 'EMAIL' and trim(coalesce(s.email, '')) = '')
                       or (:missing = 'NEXT_OF_KIN' and (trim(coalesce(s.nextOfKinName, '')) = '' or trim(coalesce(s.nextOfKinPhone, '')) = ''))
                       or (:missing = 'NIN' and s.ninStatus is null))
                  and (:q is null or lower(s.firstName) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.surname) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.registrationNo) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.nactvetRegNo) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.earlierNactvetRegNo) like lower(concat('%', cast(:q as string), '%'))
                       or s.phone like concat('%', cast(:q as string), '%'))""")
        Page<Student> search(Long programmeId, Student.Status status, Long yearId, Long intakeId, String nactvet, String missing, String q, Pageable pageable);

        @EntityGraph(attributePaths = {"programme", "entryAcademicYear", "intake"})
        List<Student> findByProgrammeIdAndStatusInOrderBySurnameAscFirstNameAsc(Long programmeId, Collection<Student.Status> statuses);

        @EntityGraph(attributePaths = {"programme", "entryAcademicYear"})
        List<Student> findByEntryAcademicYearIdAndStatusIn(Long academicYearId, Collection<Student.Status> statuses);

        Optional<Student> findByApplicantId(Long applicantId);

        Optional<Student> findByUserId(Long userId);

        long countByCurriculumId(Long curriculumId);

        @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "programme")
        List<Student> findByStatusIn(Collection<Student.Status> statuses);

        @Query("select s.status, count(s) from Student s group by s.status")
        List<Object[]> countByStatus();

        @Query("select s.status, count(s) from Student s where s.programme.id in :programmeIds group by s.status")
        List<Object[]> countByStatusIn(Collection<Long> programmeIds);

        /** As {@link #search} within a set of programmes (a Head of Department's or Programme Coordinator's). */
        @EntityGraph(attributePaths = {"programme", "entryAcademicYear", "intake"})
        @Query("""
                select s from Student s
                where s.programme.id in :programmeIds
                  and (:status is null or s.status = :status)
                  and (:yearId is null or s.entryAcademicYear.id = :yearId)
                  and (:intakeId is null or s.intake.id = :intakeId)
                  and (:nactvet is null or (:nactvet = 'HAS' and coalesce(s.nactvetRegNo, s.earlierNactvetRegNo, '') <> '')
                       or (:nactvet = 'NONE' and coalesce(s.nactvetRegNo, s.earlierNactvetRegNo, '') = ''))
                  and (:missing is null
                       or (:missing = 'PHONE' and trim(coalesce(s.phone, '')) = '')
                       or (:missing = 'EMAIL' and trim(coalesce(s.email, '')) = '')
                       or (:missing = 'NEXT_OF_KIN' and (trim(coalesce(s.nextOfKinName, '')) = '' or trim(coalesce(s.nextOfKinPhone, '')) = ''))
                       or (:missing = 'NIN' and s.ninStatus is null))
                  and (:q is null or lower(s.firstName) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.surname) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.registrationNo) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.nactvetRegNo) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.earlierNactvetRegNo) like lower(concat('%', cast(:q as string), '%'))
                       or s.phone like concat('%', cast(:q as string), '%'))""")
        Page<Student> searchIn(Collection<Long> programmeIds, Student.Status status, Long yearId, Long intakeId, String nactvet, String missing, String q, Pageable pageable);

        /** As {@link #searchIn} at the given campuses (b109); {@code withMain}: students with no campus are at the main campus. */
        @EntityGraph(attributePaths = {"programme", "entryAcademicYear", "intake"})
        @Query("""
                select s from Student s
                where s.programme.id in :programmeIds
                  and (s.campusId in :campusIds or (:withMain = true and s.campusId is null))
                  and (:status is null or s.status = :status)
                  and (:yearId is null or s.entryAcademicYear.id = :yearId)
                  and (:intakeId is null or s.intake.id = :intakeId)
                  and (:nactvet is null or (:nactvet = 'HAS' and coalesce(s.nactvetRegNo, s.earlierNactvetRegNo, '') <> '')
                       or (:nactvet = 'NONE' and coalesce(s.nactvetRegNo, s.earlierNactvetRegNo, '') = ''))
                  and (:missing is null
                       or (:missing = 'PHONE' and trim(coalesce(s.phone, '')) = '')
                       or (:missing = 'EMAIL' and trim(coalesce(s.email, '')) = '')
                       or (:missing = 'NEXT_OF_KIN' and (trim(coalesce(s.nextOfKinName, '')) = '' or trim(coalesce(s.nextOfKinPhone, '')) = ''))
                       or (:missing = 'NIN' and s.ninStatus is null))
                  and (:q is null or lower(s.firstName) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.surname) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.registrationNo) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.nactvetRegNo) like lower(concat('%', cast(:q as string), '%'))
                       or lower(s.earlierNactvetRegNo) like lower(concat('%', cast(:q as string), '%'))
                       or s.phone like concat('%', cast(:q as string), '%'))""")
        Page<Student> searchInCampus(Collection<Long> programmeIds, Collection<Long> campusIds, boolean withMain, Student.Status status, Long yearId,
                                     Long intakeId, String nactvet, String missing, String q, Pageable pageable);   // b277: nactvet HAS / NONE / null

        @Query("""
                select s.status, count(s) from Student s where s.programme.id in :programmeIds
                  and (s.campusId in :campusIds or (:withMain = true and s.campusId is null)) group by s.status""")
        List<Object[]> countByStatusInCampus(Collection<Long> programmeIds, Collection<Long> campusIds, boolean withMain);
    }

    public interface FirstRegistrationRepository extends JpaRepository<FirstRegistration, Long> {
        Optional<FirstRegistration> findByStudentId(Long studentId);
    }
}
