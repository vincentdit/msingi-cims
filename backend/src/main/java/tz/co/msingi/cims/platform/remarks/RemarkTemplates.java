package tz.co.msingi.cims.platform.remarks;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * b186: the suggestions CIMS knows before anyone has typed a remark: worked out from the record (the context the page sends) and a
 * few common ones per field. Learned remarks (RemarkService) come on top of these.
 */
final class RemarkTemplates {

    private static final ZoneId TZ = ZoneId.of("Africa/Dar_es_Salaam");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy");

    private RemarkTemplates() {
    }

    static final Map<String, List<String>> COMMON = Map.ofEntries(
            // b370: common values of a few text boxes (FieldPredictor), before the college has saved its own
            Map.entry("auto.ask-for-a-document.name", List.of(
                    "Birth certificate", "Form Four (CSEE) certificate or result slip", "Form Six (ACSEE) certificate", "NTA Level 4 certificate and transcript",
                    "Passport-size photograph", "National ID (NIDA) card", "Medical examination form", "Sponsorship letter", "Recommendation letter")),
            Map.entry("auto.ask-for-a-document.guidance-for-applicants-optional", List.of(
                    "Upload a clear scan or photo of the original, showing all four corners.",
                    "Upload both sides on one page, as a PDF.",
                    "A recent colour photo with a plain white or light-blue background, face straight to the camera.",
                    "The form must be filled in, signed and stamped by a registered medical officer.")),
            Map.entry("registry.first-registration", List.of(
                    "All original documents seen and verified.",
                    "Originals seen; copies kept in the student's file.")),
            Map.entry("registry.status-change", List.of(
                    "At the student's own request.",
                    "Financial difficulties: fees not paid.",
                    "Medical grounds; supporting letter from a registered medical officer attached.",
                    "Family or social problems; letter from the parent or guardian attached.",
                    "Did not report for the semester without permission.")),
            Map.entry("registry.photo-reject", List.of(
                    "Not a passport-style photo: face the camera straight, head and shoulders only.",
                    "Background not plain: use a white or light-blue background.",
                    "Wearing a cap, hat or sunglasses.",
                    "Too dark or blurred; take it again in good light.",
                    "The photo is not of the student.")),
            Map.entry("registry.photo-unlock", List.of(
                    "Verified for the wrong student by mistake.",
                    "The student's appearance has changed a lot; a new photo is needed.")),
            Map.entry("registry.card", List.of(
                    "Card lost; loss report attached.",
                    "Card damaged.",
                    "Change of name or photo.")),
            Map.entry("registry.transfer", List.of(
                    "At the student's request, with the guardian's consent.",
                    "Change of campus for the student's place of residence.",
                    "Moved to the programme the student qualifies for.")),
            Map.entry("registry.change-request-reject", List.of(
                    "The supporting document was not attached.",
                    "The new details do not match the certificate or NIDA record.",
                    "Please come to the Registrar's office with the original document.")),
            Map.entry("admission.document-reject", List.of(
                    "The scan is not readable; upload a clear scan.",
                    "The wrong document was uploaded.",
                    "Pages are missing; upload the whole document.",
                    "The name on the document does not match the application.")),
            Map.entry("admission.query-resolve", List.of(
                    "Corrected the applicant's name to match the CSEE certificate.",
                    "Corrected the CSEE index number and year.",
                    "Corrected the date of birth.",
                    "Updated the next of kin's details.")),
            Map.entry("admission.letter", List.of(
                    "Correction of the applicant's name.",
                    "Correction of the programme.",
                    "Change of the reporting date.",
                    "Admission cancelled: information given was found to be false.")),
            Map.entry("admission.window-extend", List.of(
                    "Extended to give more applicants time to apply and pay the application fee.",
                    "Extended on the instruction of NACTVET.",
                    "Reopened for programmes with places still available.")),
            Map.entry("admission.window-close", List.of(
                    "Closed early: the places on offer are filled.",
                    "Closed on the instruction of NACTVET.",
                    "Closed as approved by the Admissions Committee.")),
            Map.entry("admission.selection-exclude", List.of(
                    "Does not meet the minimum entry requirements.",
                    "Certificate could not be verified.",
                    "Withdrew the application.")),
            Map.entry("admission.selection-approve", List.of(
                    "Approved by the Admissions Committee.",
                    "Approved as presented.")),
            Map.entry("admission.qualification", List.of(
                    "Results could not be verified with NECTA.",
                    "Does not meet the entry requirement for the programme.",
                    "Certificate under review by the Admissions Office.")),
            Map.entry("admission.withdraw", List.of(
                    "Submitted by mistake.",
                    "Records need correction before resubmitting.")),
            Map.entry("results.change", List.of(
                    "Marking error corrected after re-checking the script.",
                    "Coursework mark entered wrongly; corrected from the mark sheet.",
                    "Approved by the Board of Examiners.")),
            Map.entry("results.upload", List.of("Uploaded on the NACTVET results portal.")),
            Map.entry("exams.marking", List.of(
                    "Marking consistent with the marking scheme.",
                    "Some answers over-marked; moderated down.",
                    "Some answers under-marked; moderated up.")),
            Map.entry("exams.record-correction", List.of(
                    "Error in the confirmed result corrected after verification.",
                    "Approved by the Board of Examiners.")),
            Map.entry("finance.reconciliation", List.of(
                    "Agrees with the bank statement.",
                    "Difference explained by payments in transit.")),
            Map.entry("finance.reason", List.of(
                    "Approved by the Bursar.",
                    "Error in the original entry corrected.")),
            Map.entry("hr.leave", List.of(
                    "Annual leave.",
                    "Sick leave; medical certificate attached.",
                    "Compassionate leave.",
                    "Maternity leave.",
                    "Study leave.")),
            Map.entry("hr.balance", List.of(
                    "Carried forward from last year.",
                    "Correction of the opening balance.")),
            Map.entry("hostel", List.of(
                    "At the student's request.",
                    "Room under repair.",
                    "Fees for accommodation not paid.")),
            Map.entry("procurement.decline", List.of(
                    "Budget not available.",
                    "Not in the approved procurement plan.",
                    "Specifications not clear; please revise and resubmit.")),
            Map.entry("procurement.receipt", List.of(
                    "All items received in good condition.",
                    "Short delivery: ",
                    "Damaged items: ")),
            Map.entry("ipt.decline", List.of(
                    "No placement available at this organisation.",
                    "The organisation is not related to the programme.")),
            Map.entry("graduation", List.of("Submitted to NACTVET on time."))
    );

    /** Suggestions that follow from the record the page shows (the context it sends). */
    static List<String> fromContext(String field, Map<String, String> ctx) {
        List<String> out = new ArrayList<>();
        String today = LocalDate.now(TZ).format(DAY);
        if ("registry.first-registration".equals(field)) {
            List<String> missing = list(ctx.get("missing"));
            List<String> seen = list(ctx.get("seen"));
            if (missing.isEmpty() && !seen.isEmpty()) out.add("Reported on " + today + ". All original documents seen and verified.");
            if (!missing.isEmpty()) {
                out.add("Reported on " + today + ". Not presented: " + String.join(", ", missing).toLowerCase()
                        + ". To bring before registration is approved.");
                if (!seen.isEmpty()) out.add("Seen and verified: " + String.join(", ", seen).toLowerCase() + ".");
            }
        }
        if ("registry.status-change".equals(field) && ctx.get("change") != null) {
            String c = ctx.get("change").toLowerCase().replace('_', ' ');
            out.add("Request for " + c + " at the student's own request.");
        }
        return out;
    }

    /** The common suggestions for a field: its own, else those of its area (the part before the last dot). */
    static List<String> common(String field) {
        List<String> l = COMMON.get(field);
        if (l == null && field.contains(".")) l = COMMON.get(field.substring(0, field.indexOf('.')));
        return l == null ? List.of() : l;
    }

    private static List<String> list(String s) {
        return s == null || s.isBlank() ? List.of() : Arrays.stream(s.split("\\|")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }
}
