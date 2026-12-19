package tz.co.msingi.cims.exams;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.exams.ExamRepositories.AssessmentScoreRepository;
import tz.co.msingi.cims.platform.audit.AuditService;
import tz.co.msingi.cims.platform.security.CurrentUser;
import tz.co.msingi.cims.registry.semester.ModuleRegistration;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Marks that come into a module's mark sheet from outside it (b414, review R-10): industrial practical training's marks
 * (FR-IPT-03) and NACTVET's marks (FR-EXM-16). Taken out of {@link OfferingService}, which works the results out again after.
 */
@Service
@RequiredArgsConstructor
public class OutsideMarks {

    private final OfferingService offerings;
    private final ExamRegistrationQueries registrations;
    private final AssessmentScoreRepository scores;
    private final ExamAccess access;
    private final AuditService audit;

    /**
     * Marks produced outside the marks sheet (e.g. industrial practical training, FR-IPT-03), out of 100 per student: every
     * assessment item gets the same share of its maximum, so the module total equals the mark. The caller checks who may do this;
     * results already submitted cannot change. Returns the number of students given marks.
     */
    @Transactional
    public int transferMarks(Long offeringId, Map<Long, BigDecimal> marks, String source) {
        ModuleOffering o = offerings.require(offeringId);
        if (o.getStatus() != ModuleOffering.Status.DRAFT) {
            throw new BusinessRuleException("RESULTS_SUBMITTED", "The results of " + o.getModule().getCode() + " have been submitted and can change only if returned");
        }
        Set<Long> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), OfferingService.APPROVED).stream().map(ModuleRegistration::getId)
                .collect(Collectors.toSet());
        Map<String, AssessmentScore> current = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(sc -> OfferingService.key(sc.getComponent().getId(), sc.getModuleRegistrationId()), Function.identity()));
        Set<Long> touched = new HashSet<>();
        for (Map.Entry<Long, BigDecimal> e : marks.entrySet()) {
            if (!regs.contains(e.getKey())) continue;
            for (AssessmentComponent c : o.getComponents()) {
                AssessmentScore sc = current.get(OfferingService.key(c.getId(), e.getKey()));
                if (sc == null) {
                    sc = new AssessmentScore();
                    sc.setComponent(c);
                    sc.setModuleRegistrationId(e.getKey());
                }
                sc.setScore(e.getValue().multiply(c.getMaxScore()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
                sc.setAbsent(false);
                sc.setEnteredByName(CurrentUser.name() + " (" + source + ")");
                sc.setEnteredAt(OffsetDateTime.now());
                scores.save(sc);
            }
            touched.add(e.getKey());
        }
        scores.flush();
        offerings.recompute(o, touched);
        audit.record("MARKS_TRANSFERRED", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "students", touched.size(), "source", source));
        return touched.size();
    }

    /**
     * One student's marks from NACTVET for a module: {@code ca} out of the module's CA weight, {@code se} out of its SE weight, and the
     * written and practical papers in per cent. An empty {@code ca} or {@code se} is left as it is.
     */
    public record NactvetEntry(Long moduleRegistrationId, BigDecimal ca, BigDecimal se, BigDecimal written, BigDecimal practical) {
    }

    /** {@code students}: students whose marks changed; {@code kept}: marks already in CIMS left as they were. */
    public record NactvetApplied(int students, int marks, int kept) {
    }

    /**
     * Puts NACTVET's marks into a module's mark sheet before it is submitted (FR-EXM-16). Coursework is spread over the CA items in
     * proportion (26.5 of 40 is 66.25% of every item), so the CA total is NACTVET's. The examination goes to the written and practical
     * items by their percentages when the module has both, otherwise in proportion like coursework. Marks already in CIMS are kept unless
     * {@code replace}. Results are then worked out again; moderation and approval follow as usual.
     */
    @Transactional
    public NactvetApplied applyNactvetMarks(Long offeringId, List<NactvetEntry> entries, boolean replace) {
        access.require("put marks from NACTVET into a mark sheet", ExamAccess.EXAMS_OFFICE);
        ModuleOffering o = offerings.require(offeringId);
        if (o.getStatus() != ModuleOffering.Status.DRAFT) {
            throw new BusinessRuleException("RESULTS_SUBMITTED", "The results of " + o.getModule().getCode() + " have been submitted and can change only if returned");
        }
        Grading.Rules rules = Grading.rules(o.getRegulationSet(), o.getModule());
        List<AssessmentComponent> caItems = o.getComponents().stream().filter(c -> c.getCategory() == AssessmentComponent.Category.CA).toList();
        List<AssessmentComponent> seItems = o.getComponents().stream().filter(c -> c.getCategory() == AssessmentComponent.Category.SE).toList();
        // b213: the written and the practical paper by their type (WR / PR), else by name
        AssessmentComponent writtenItem = seItems.size() == 2 ? seItems.stream().filter(c -> c.getKind() != null ? !c.practical()
                : c.getName().toLowerCase(Locale.ROOT).contains("writ")).findFirst().orElse(null) : null;
        AssessmentComponent practicalItem = seItems.size() == 2 ? seItems.stream().filter(c -> c.getKind() != null ? c.practical()
                : c.getName().toLowerCase(Locale.ROOT).contains("pract")).findFirst().orElse(null) : null;
        Set<Long> regs = registrations.students(o.getSemester().getId(), o.getModule().getId(), OfferingService.APPROVED).stream().map(ModuleRegistration::getId)
                .collect(Collectors.toSet());
        Map<String, AssessmentScore> current = scores.findByOffering(o.getId()).stream()
                .collect(Collectors.toMap(sc -> OfferingService.key(sc.getComponent().getId(), sc.getModuleRegistrationId()), Function.identity()));
        Set<Long> touched = new HashSet<>();
        int marks = 0, kept = 0;
        for (NactvetEntry e : entries) {
            if (!regs.contains(e.moduleRegistrationId())) continue;
            Map<AssessmentComponent, BigDecimal> put = new LinkedHashMap<>();
            if (e.ca() != null && rules.caWeight().signum() > 0) {
                BigDecimal share = fraction(e.ca(), rules.caWeight());
                for (AssessmentComponent c : caItems) put.put(c, c.getMaxScore().multiply(share));
            }
            if (e.se() != null && rules.seWeight().signum() > 0) {
                if (writtenItem != null && practicalItem != null && writtenItem != practicalItem && e.written() != null && e.practical() != null) {
                    put.put(writtenItem, writtenItem.getMaxScore().multiply(fraction(e.written(), HUNDRED)));
                    put.put(practicalItem, practicalItem.getMaxScore().multiply(fraction(e.practical(), HUNDRED)));
                } else {
                    BigDecimal share = fraction(e.se(), rules.seWeight());
                    for (AssessmentComponent c : seItems) put.put(c, c.getMaxScore().multiply(share));
                }
            }
            for (Map.Entry<AssessmentComponent, BigDecimal> p : put.entrySet()) {
                AssessmentComponent c = p.getKey();
                AssessmentScore sc = current.get(OfferingService.key(c.getId(), e.moduleRegistrationId()));
                BigDecimal value = p.getValue().setScale(2, RoundingMode.HALF_UP);
                if (sc != null && (sc.getScore() != null || sc.isAbsent())) {
                    if (!sc.isAbsent() && sc.getScore().compareTo(value) == 0) continue;
                    if (!replace) {
                        kept++;
                        continue;
                    }
                }
                if (sc == null) {
                    sc = new AssessmentScore();
                    sc.setComponent(c);
                    sc.setModuleRegistrationId(e.moduleRegistrationId());
                }
                sc.setScore(value);
                sc.setAbsent(false);
                sc.setEnteredByName(CurrentUser.name() + " (NACTVET)");
                sc.setEnteredAt(OffsetDateTime.now());
                scores.save(sc);
                marks++;
                touched.add(e.moduleRegistrationId());
            }
        }
        scores.flush();
        if (!touched.isEmpty()) {
            offerings.recompute(o, touched);
            audit.record("MARKS_FROM_NACTVET", "ModuleOffering", o.getId(), Map.of("module", o.getModule().getCode(), "students", touched.size(),
                    "marks", marks, "kept", kept, "replace", replace));
        }
        return new NactvetApplied(touched.size(), marks, kept);
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** part / whole, between 0 and 1. */
    private static BigDecimal fraction(BigDecimal part, BigDecimal whole) {
        BigDecimal f = part.divide(whole, 8, RoundingMode.HALF_UP);
        return f.max(BigDecimal.ZERO).min(BigDecimal.ONE);
    }
}
