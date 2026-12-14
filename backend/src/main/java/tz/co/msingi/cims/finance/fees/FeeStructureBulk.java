package tz.co.msingi.cims.finance.fees;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tz.co.msingi.cims.common.exception.BusinessRuleException;
import tz.co.msingi.cims.finance.fees.FeeDtos.LineRequest;
import tz.co.msingi.cims.finance.fees.FeeDtos.StructureView;
import tz.co.msingi.cims.finance.fees.FeeRepositories.FeeStructureRepository;
import tz.co.msingi.cims.platform.security.CurrentUser;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * b244: fee structures handled together for a year, for a college billed with everything in the first instalment: (1) the
 * structures whose whole fees sit in the first instalment, and their fee items; (2) new draft versions with chosen items split into
 * instalments by shares (e.g. tuition 50/50); (3) every draft approved at once by someone who did not prepare it; (4) every approved
 * structure's instalments applied to the invoices already issued (b243). Each structure goes through FeeService on its own, with the
 * same checks as one at a time; one that cannot be done is listed and the others go on.
 */
@Service
@RequiredArgsConstructor
public class FeeStructureBulk {

    private final FeeStructureRepository structures;
    private final FeeService fees;
    private final InstalmentReplan replan;
    private final PlatformTransactionManager txm;

    /** What the loops need of a structure, read in one transaction (tenant rows are only visible inside one). */
    private record Line(Long itemId, String name, BigDecimal amount, BigDecimal foreign, short instalment) {
    }

    private record Snap(Long id, String label, String lineage, FeeStructure.Status status, Long createdBy, int version, List<Line> lines,
                        List<FeeItem> items) {
        boolean allInFirst() {
            return !lines.isEmpty() && lines.stream().allMatch(l -> l.instalment() == 1);
        }
    }

    public record ItemTotal(Long feeItemId, String code, String name, String category, int structures, BigDecimal total) {
    }

    public record AllFirst(Long academicYearId, int approved, int allInFirst, int withDraft, List<ItemTotal> items) {
    }

    public record SplitRequest(Long academicYearId, List<Long> feeItemIds, List<BigDecimal> shares) {
    }

    public record Done(String structure, String note) {
    }

    public record BulkResult(int done, List<Done> skipped, int invoicesChanged) {
    }

    private List<Snap> year(Long academicYearId) {
        if (academicYearId == null) throw new BusinessRuleException("ACADEMIC_YEAR_REQUIRED", "Choose the academic year");
        TransactionTemplate read = new TransactionTemplate(txm);
        read.setReadOnly(true);
        return read.execute(st -> structures.findByAcademicYearIdOrderByProgrammeCodeAscYearOfStudyAscStructureVersionDesc(academicYearId).stream()
                .map(f -> new Snap(f.getId(), f.getProgramme().getCode() + " year " + f.getYearOfStudy() + " v" + f.getStructureVersion(),
                        f.getProgramme().getId() + "/" + f.getYearOfStudy() + "/" + f.getIntakeId() + "/" + f.getStudentCategoryId(),
                        f.getStatus(), f.getCreatedBy(), f.getStructureVersion(),
                        f.getLines().stream().map(l -> new Line(l.getFeeItem().getId(), l.getFeeItem().getName(), l.getAmount(), l.getForeignAmount(),
                                (short) l.getInstalment())).toList(),
                        f.getLines().stream().map(FeeStructureLine::getFeeItem).toList()))
                .toList());
    }

    public AllFirst allInFirst(Long academicYearId) {
        List<Snap> all = year(academicYearId);
        Set<String> drafts = new java.util.HashSet<>();
        all.stream().filter(f -> f.status() == FeeStructure.Status.DRAFT).forEach(f -> drafts.add(f.lineage()));
        List<Snap> approved = all.stream().filter(f -> f.status() == FeeStructure.Status.APPROVED).toList();
        List<Snap> first = approved.stream().filter(Snap::allInFirst).toList();
        Map<Long, ItemTotal> items = new LinkedHashMap<>();
        for (Snap f : first) {
            for (int k = 0; k < f.lines().size(); k++) {
                FeeItem i = f.items().get(k);
                ItemTotal t = items.get(i.getId());
                items.put(i.getId(), new ItemTotal(i.getId(), i.getCode(), i.getName(), i.getCategory().name(), t == null ? 1 : t.structures() + 1,
                        (t == null ? BigDecimal.ZERO : t.total()).add(f.lines().get(k).amount())));
            }
        }
        List<ItemTotal> sorted = new ArrayList<>(items.values());
        sorted.sort((a, b) -> b.total().compareTo(a.total()));
        return new AllFirst(academicYearId, approved.size(), first.size(), (int) first.stream().filter(f -> drafts.contains(f.lineage())).count(), sorted);
    }

    /** New draft versions of the structures with everything in the first instalment, the chosen items split by the shares. */
    public BulkResult split(SplitRequest req) {
        List<BigDecimal> shares = req.shares() == null ? List.of() : req.shares();
        if (shares.size() < 2 || shares.size() > 4 || shares.stream().anyMatch(x -> x == null || x.signum() <= 0)
                || shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(BigDecimal.valueOf(100)) != 0) {
            throw new BusinessRuleException("SHARES_INVALID", "Give 2 to 4 instalments, each more than 0%, adding up to 100%");
        }
        if (req.feeItemIds() == null || req.feeItemIds().isEmpty()) throw new BusinessRuleException("ITEMS_REQUIRED", "Choose the fee items to split");
        List<Snap> all = year(req.academicYearId());
        Set<String> drafts = new java.util.HashSet<>();
        all.stream().filter(f -> f.status() == FeeStructure.Status.DRAFT).forEach(f -> drafts.add(f.lineage()));
        String split = String.join("/", shares.stream().map(x -> x.stripTrailingZeros().toPlainString() + "%").toList());
        TransactionTemplate tx = new TransactionTemplate(txm);
        int done = 0;
        List<Done> skipped = new ArrayList<>();
        for (Snap f : all) {
            if (f.status() != FeeStructure.Status.APPROVED || !f.allInFirst()) continue;
            if (drafts.contains(f.lineage())) {
                skipped.add(new Done(f.label(), "a draft version is already waiting: approve or delete it first"));
                continue;
            }
            List<Line> chosen = f.lines().stream().filter(l -> req.feeItemIds().contains(l.itemId())).toList();
            if (chosen.isEmpty()) {
                skipped.add(new Done(f.label(), "none of the chosen fee items is in it"));
                continue;
            }
            List<LineRequest> lines = new ArrayList<>();
            for (Line l : f.lines()) {
                if (!req.feeItemIds().contains(l.itemId())) {
                    lines.add(new LineRequest(l.itemId(), l.amount(), l.foreign(), (short) 1));
                    continue;
                }
                List<BigDecimal> local = parts(l.amount(), shares), foreign = l.foreign() == null ? null : parts(l.foreign(), shares);
                for (int k = 0; k < shares.size(); k++) {
                    lines.add(new LineRequest(l.itemId(), local.get(k), foreign == null ? null : foreign.get(k), (short) (k + 1)));
                }
            }
            String note = "Revision of version " + f.version() + ": " + String.join(", ", chosen.stream().map(Line::name).distinct().toList()) + " split " + split;
            try {
                tx.executeWithoutResult(st -> {
                    StructureView draft = fees.revise(f.id());
                    fees.updateDraft(draft.id(), note, lines);
                });
                done++;
            } catch (RuntimeException e) {
                skipped.add(new Done(f.label(), e.getMessage()));
            }
        }
        return new BulkResult(done, skipped, 0);
    }

    /** An amount in whole shillings by shares; what rounding leaves goes to the first instalment. */
    static List<BigDecimal> parts(BigDecimal amount, List<BigDecimal> shares) {
        List<BigDecimal> out = new ArrayList<>();
        BigDecimal rest = amount;
        for (int k = 1; k < shares.size(); k++) {
            BigDecimal p = amount.multiply(shares.get(k)).divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN);
            out.add(p);
            rest = rest.subtract(p);
        }
        out.add(0, rest);
        return out;
    }

    /** Every draft of the year approved by the current user, except the ones they prepared. */
    public BulkResult approveDrafts(Long academicYearId) {
        int done = 0;
        List<Done> skipped = new ArrayList<>();
        Long me = CurrentUser.id().orElse(-1L);
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        var progressItems = year(academicYearId);
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (Snap f : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            if (f.status() != FeeStructure.Status.DRAFT) continue;
            if (me.equals(f.createdBy())) {
                skipped.add(new Done(f.label(), "you prepared it: another member of the Bursar's office approves it"));
                continue;
            }
            try {
                fees.approve(f.id());
                done++;
            } catch (RuntimeException e) {
                skipped.add(new Done(f.label(), e.getMessage()));
            }
        }
        return new BulkResult(done, skipped, 0);
    }

    /** Every approved structure's instalments applied to the invoices already issued (b243). */
    public BulkResult applyAll(Long academicYearId, boolean apply) {
        int structuresChanged = 0, invoices = 0;
        List<Done> skipped = new ArrayList<>();
        var progressJob = tz.co.msingi.cims.platform.jobs.Job.current();   // b367: the progress bar with its percentage
        var progressItems = year(academicYearId);
        int progressDone = 0;
        progressJob.at(0, progressItems.size(), null);
        for (Snap f : progressItems) {
            progressJob.at(progressDone++, progressItems.size(), null);
            if (f.status() != FeeStructure.Status.APPROVED) continue;
            InstalmentReplan.Result r;
            try {
                r = replan.apply(f.id(), apply);
            } catch (RuntimeException e) {
                skipped.add(new Done(f.label(), e.getMessage()));
                continue;
            }
            if (r.changed() > 0) structuresChanged++;
            invoices += r.changed();
            r.skipped().forEach(x -> skipped.add(new Done(f.label(), x.invoiceNo() + " · " + x.payer() + ": " + x.reason())));
        }
        return new BulkResult(structuresChanged, skipped.size() > 500 ? skipped.subList(0, 500) : skipped, invoices);
    }
}
