package tz.co.msingi.cims.graduation;

/** Published (within the transaction) when every office has cleared a student (b196). */
public record ClearanceCompletedEvent(Long clearanceId, Long studentId) {
}
