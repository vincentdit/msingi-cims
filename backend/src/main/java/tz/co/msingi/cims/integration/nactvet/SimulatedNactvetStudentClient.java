package tz.co.msingi.cims.integration.nactvet;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * NACTVET's student services made up for development and tests: every request is taken (code 200) and kept to look at; GPAs are
 * whatever {@link #gpa} put in, otherwise NACTVET "has no results". Integration health says when it is simulated.
 */
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.students", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedNactvetStudentClient implements NactvetStudentClient {

    public final List<Object> received = new CopyOnWriteArrayList<>();
    private final Map<String, Gpa> gpas = new ConcurrentHashMap<>();
    private volatile Answer next;

    /** NACTVET's GPA for a student and academic year. */
    public void gpa(String regNo, String academicYear, String sem1, String sem2, String overall) {
        gpas.put(regNo.toUpperCase() + "|" + academicYear, new Gpa(regNo, "NTA4", sem1, "PASS", sem2, sem2 == null ? null : "PASS", overall,
                overall == null ? null : "PASS", "Confirmed", true, "Success"));
    }

    /** The answer to give to the next request (once). */
    public void answerNext(Answer a) {
        next = a;
    }

    public void clear() {
        crashOn.clear();
        crashOnOriginal = false;
        crashOnIntake.clear();
        received.clear();
        gpas.clear();
        next = null;
    }

    private Answer take(Object request) {
        received.add(request);
        Answer a = next;
        next = null;
        return a != null ? a : new Answer(200, "Success");
    }

    @Override
    public Answer register(String userAccount, List<Registration> students) {
        return take(Map.of("register", students, "user", userAccount));
    }

    @Override
    public Answer updateBiodata(List<BiodataBatch> batches) {
        return take(Map.of("biodata", batches));
    }

    /** b250: the layouts NACTVET crashes on (as it did for TEAPCT), to test the trial; none by default. */
    public final java.util.Set<BiodataFormat> crashOn = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public volatile boolean crashOnOriginal;
    /** b251: intakes (as written in the heading) NACTVET crashes on. */
    public final java.util.Set<String> crashOnIntake = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Override
    public Answer updateBiodata(List<BiodataBatch> batches, BiodataFormat format) {
        if ((format == null ? crashOnOriginal : crashOn.contains(format)) || batches.stream().anyMatch(b -> crashOnIntake.contains(b.intake()))) {
            received.add(Map.of("biodata", batches, "format", String.valueOf(format)));
            throw new NactvetUnavailableException("NACTVET refused the biodata update (HTTP 500: Error (#2) An internal server error occurred.)", null);
        }
        return format == null ? updateBiodata(batches) : take(Map.of("biodata", batches, "format", format.name()));
    }

    @Override
    public Answer changeStatus(String registrationNumber, int status, String userAccount) {
        return take(Map.of("status", status, "registrationNumber", registrationNumber, "user", userAccount));
    }

    @Override
    public Answer nextLevel(String registrationNumber, String userAccount) {
        return take(Map.of("nextLevel", registrationNumber, "user", userAccount));
    }

    @Override
    public Answer changeStatus(String registrationNumber, int status, String userAccount, String institutionId) {
        return take(Map.of("status", status, "registrationNumber", registrationNumber, "user", userAccount, "institution", String.valueOf(institutionId)));
    }

    @Override
    public Answer nextLevel(String registrationNumber, String userAccount, String institutionId) {
        return take(Map.of("nextLevel", registrationNumber, "user", userAccount, "institution", String.valueOf(institutionId)));
    }

    @Override
    public Gpa resultDetails(String registrationNumber, String academicYear) {
        Gpa g = gpas.get(registrationNumber.toUpperCase() + "|" + academicYear);
        return g != null ? g : new Gpa(registrationNumber, null, null, null, null, null, null, null, null, false, "No records found");
    }
}
