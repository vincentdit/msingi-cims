package tz.co.msingi.cims.admission.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tz.co.msingi.cims.admission.domain.Application;
import tz.co.msingi.cims.admission.selection.SelectionRepositories.SelectionRoundRepository;

import java.time.OffsetDateTime;

/**
 * When an applicant may still change their application: while it is a draft, and after submitting while the application window is
 * still open and they have not been selected (b325/b327: a round that picks them locks it, a proposed round included; an applicant a
 * round did not select can still correct their details and choices while the window is open). Once the window closes it is locked.
 * The submitted application stays submitted; the changes count straight away.
 */
@Component
@RequiredArgsConstructor
public class ApplicationEditGuard {

    private final SelectionRoundRepository rounds;
    private final tz.co.msingi.cims.admission.selection.SelectionRepositories.SelectionRepository selections;

    /** Submitted, the window still open, and not selected (in an approved round, or one proposed and waiting for approval). */
    public boolean amendable(Application app) {
        return app.getStatus() == Application.Status.SUBMITTED
                && app.getWindow().isOpen(OffsetDateTime.now())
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
