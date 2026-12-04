package tz.co.msingi.cims.admission.offer;

/** b178: an applicant accepted the place while NACTVET verifies; the first-year invoice is raised after commit. */
public record ProvisionalAcceptanceEvent(Long tenantId, Long applicationId) {
}
