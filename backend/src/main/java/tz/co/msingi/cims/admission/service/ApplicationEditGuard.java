package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.selection.SelectionRepositories.SelectionRoundRepository;

import java.time.OffsetDateTime;

/**
 * When an applicant may still change their application: while it is a draft, and (b325) after submitting for as long as they are not
 * selected: while the window is open, and after it closes too, until a selection round picks them (a proposed round included). An
 * applicant a round did not select can still correct their details and choices for the next round. The submitted application stays
 * submitted; the changes count straight away.
 */
@Component
@RequiredArgsConstructor
public class ApplicationEditGuard {

    private final SelectionRoundRepository rounds;
    private final tz.co.msingi.cims.admission.selection.SelectionRepositories.SelectionRepository selections;

    /** Submitted and not selected (in an approved round, or one proposed and waiting for approval). */
    public boolean amendable(Application app) {
        return app.getStatus() == Application.Status.SUBMITTED
                && (app.getId() == null || !selections.existsByApplicationIdAndStatusAndRound_Status(app.getId(),
                tz.co.msingi.cims.admission.selection.Selection.Status.SELECTED, tz.co.msingi.cims.admission.selection.SelectionRound.Status.PROPOSED));
    }

    /** A draft, or a submitted application that can still be amended. */
    public boolean changeable(Application app) {
        return app.isEditable() || app.getStatus() == Application.Status.WITHDRAWN || amendable(app);
    }

    public void markAmended(Application app) {
        if (app.getStatus() == Application.Status.SUBMITTED) app.setAmendedAt(OffsetDateTime.now());
    }
}
