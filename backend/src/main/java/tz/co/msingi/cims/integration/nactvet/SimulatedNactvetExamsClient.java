package tz.co.msingi.cims.integration.nactvet;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Development NACTVET for the exams service: an upload is accepted unless a registration number is empty or a mark is missing
 * or out of 0–100. It gives no candidates list. Nothing is kept.
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "cims.nactvet.exams", name = "mode", havingValue = "simulated", matchIfMissing = true)
public class SimulatedNactvetExamsClient implements NactvetExamsClient {

    @Override
    public Answer upload(Upload kind, Heading heading, List<Student> students) {
        if (heading.programmeId() == null || heading.programmeId().isBlank()) return new Answer(false, 469, "Invalid Parameters: programme_id");
        for (Student s : students) {
            if (s.regNumber() == null || s.regNumber().isBlank()) return new Answer(false, 469, "Invalid Parameters: reg_number");
            for (Mark m : s.results()) {
                if (bad(m.se()) || (kind.withCa && bad(m.ca()))) {
                    return new Answer(false, 469, "Invalid Parameters: marks of " + s.regNumber() + " in " + m.moduleCode());
                }
            }
        }
        log.info("Simulated NACTVET {}: {} students of {}", kind.path, students.size(), heading.programmeId());
        return new Answer(true, 200, students.size() + " student(s) uploaded");
    }

    @Override
    public Optional<Set<String>> candidates(String programmeId, int academicYear, String semester, String level, String intake) {
        return Optional.empty();
    }

    static boolean bad(BigDecimal v) {
        return v == null || v.signum() < 0 || v.compareTo(BigDecimal.valueOf(100)) > 0;
    }
}
