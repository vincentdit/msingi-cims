package tz.co.msingi.cims.console.institutions;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tz.co.msingi.cims.console.audit.PlatformAuditService;
import tz.co.msingi.cims.integration.log.IntegrationLogQuery.SystemHealth;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

public final class InstitutionDtos {

    private InstitutionDtos() {
    }

    static final String CODE_RULE = "^[A-Za-z][A-Za-z0-9]{1,19}$";
    static final String USERNAME_RULE = "^[A-Za-z0-9._-]+$";
    static final String COLOUR_RULE = "^#[0-9a-fA-F]{6}$";

    public record AdminRequest(@NotBlank @Size(min = 3, max = 60) @Pattern(regexp = USERNAME_RULE,
            message = "Use letters, digits, dot, dash or underscore") String username,
                               @NotBlank @Size(max = 150) String fullName,
                               @Email @Size(max = 120) String email,
                               @Size(max = 20) String phone) {
    }

    public record OnboardRequest(@NotBlank @Pattern(regexp = CODE_RULE, message = "2 to 20 letters and digits, starting with a letter") String code,
                                 @NotBlank @Size(max = 200) String name,
                                 @Size(max = 60) String shortName,
                                 @Size(max = 40) String nactvetRegNo,
                                 @NotBlank @Pattern(regexp = tz.co.msingi.cims.platform.tenancy.Ownership.RULE) String ownership,
                                 @Email @Size(max = 120) String contactEmail,
                                 @Size(max = 30) String contactPhone,
                                 @Pattern(regexp = COLOUR_RULE, message = "A colour like #1F4E8C") String primaryColor,
                                 @NotEmpty @Size(max = 10) List<@NotBlank @Size(max = 190) String> domains,
                                 @NotNull @Valid AdminRequest admin,
                                 @Size(max = 1000) String notes,
                                 Long nactvetInstitutionId,
                                 @Size(max = 500) List<Long> importProgrammeIds,
                                 @Size(max = 20) List<@Valid CampusSeed> campuses,
                                 /* b440: COLLEGE (default) or SCHOOL, and the school in the register it is */
                                 @Pattern(regexp = "COLLEGE|SCHOOL") String kind,
                                 Long schoolId) {
        public OnboardRequest(String code, String name, String shortName, String nactvetRegNo, String ownership, String contactEmail,
                              String contactPhone, String primaryColor, List<String> domains, AdminRequest admin, String notes,
                              Long nactvetInstitutionId, List<Long> importProgrammeIds) {
            this(code, name, shortName, nactvetRegNo, ownership, contactEmail, contactPhone, primaryColor, domains, admin, notes,
                    nactvetInstitutionId, importProgrammeIds, null, null, null);
        }
    }

    /** A campus created at onboarding; the first one is the main campus (FR-ADM-S01). */
    public record CampusSeed(@NotBlank @Size(max = 150) String name, @Size(max = 60) String region, @Size(max = 80) String district) {
    }

    public record UpdateRequest(@NotBlank @Size(max = 200) String name,
                                @Size(max = 60) String shortName,
                                @Size(max = 40) String nactvetRegNo,
                                @NotBlank @Pattern(regexp = tz.co.msingi.cims.platform.tenancy.Ownership.RULE) String ownership,
                                @Email @Size(max = 120) String contactEmail,
                                @Size(max = 30) String contactPhone,
                                @Pattern(regexp = COLOUR_RULE, message = "A colour like #1F4E8C") String primaryColor,
                                @Size(max = 1000) String notes) {
    }

    public record DomainRequest(@NotBlank @Size(max = 190) String host, @Pattern(regexp = "ALL|ADMISSION|STUDENT|STAFF") String purpose) {
    }

    public record StatusRequest(@Size(max = 300) String reason) {
    }

    public record SmsCreditRequest(@Positive @Max(10_000_000) int units, @NotNull @DecimalMin("0") BigDecimal amountPaid,
                                   @NotBlank @Size(max = 80) String reference) {
    }

    /**
     * https: the address's HTTPS state (b100): COVERED, REQUESTED (the server picks it up within 5 minutes), DNS_ELSEWHERE (the
     * address does not point at the server yet), FAILED (Let's Encrypt refused; detail says why). dns: where the address points now,
     * and whether that is this server.
     */
    public record DomainView(Long id, String host, String purpose, OffsetDateTime createdAt, String https, String httpsDetail,
                             OffsetDateTime httpsCheckedAt, String pointsTo, Boolean pointsHere, String serverIp) {
        public DomainView(Long id, String host, String purpose, OffsetDateTime createdAt) {
            this(id, host, purpose, createdAt, null, null, null, null, null, null);
        }
    }

    public record AdminView(Long id, String username, String fullName, String email, String phone, String status,
                            boolean mustChangePassword, OffsetDateTime lastLoginAt) {
    }

    /** What the institution uses: people, records and SMS. */
    public record Usage(long studentsActive, long studentsTotal, long applicationsThisYear, long staffActive, long staffTotal,
                        long programmes, long smsBalance, long smsPartsThisMonth, OffsetDateTime lastStaffSignIn) {
    }

    public record SetupStep(String key, String label, boolean done, String hint) {
    }

    public record InstitutionRow(Long id, String code, String name, String shortName, String status, String statusReason, String ownership,
                                 String nactvetRegNo, String primaryHost, OffsetDateTime createdAt, Usage usage, int setupDone, int setupTotal,
                                 long integrationFailures24h, /* b442: COLLEGE or SCHOOL */ String kind) {
    }

    public record InstitutionDetail(Long id, String code, String name, String shortName, String nactvetRegNo, String ownership,
                                    String status, String statusReason, OffsetDateTime statusChangedAt, String statusChangedBy,
                                    String contactEmail, String contactPhone, String primaryColor, String notes, String onboardedBy,
                                    OffsetDateTime createdAt, String staffSignInUrl, List<DomainView> domains, List<AdminView> administrators,
                                    Usage usage, List<SetupStep> setup, List<SystemHealth> health,
                                    List<PlatformAuditService.Entry> recentActions, NactvetLink nactvet,
                                    /* b323: payments can be simulated for the institution until then (its testing period) */ OffsetDateTime paymentSimulationUntil,
                                    /* b440: COLLEGE or SCHOOL, and its entry in the schools register */ String kind,
                                    tz.co.msingi.cims.console.schools.SchoolRegisterService.SchoolView school) {
    }

    /** b323: allow simulated payments for so many days (1 to 30), or 0 to stop now. */
    public record PaymentSimulationRequest(@jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(30) int days) {
    }

    /** The NACTVET catalogue entry the institution was onboarded from (or linked to), and its programmes not yet in CIMS. */
    public record NactvetLink(Long id, String name, String registrationNumber, String region, String district, String ownership,
                              boolean active, OffsetDateTime lastSeenAt, long programmesOnNactvet, long notImported) {
    }

    public record NactvetImport(InstitutionDetail institution, tz.co.msingi.cims.console.nactvet.CatalogueDtos.ImportResult result) {
    }

    /** A new institution, or a password issued to one of its administrators: the temporary password is shown once. */
    public record IssuedAdmin(InstitutionDetail institution, String username, String temporaryPassword, String signInUrl) {
    }

    public record Overview(long institutions, long active, long suspended, long studentsActive, long staffActive, long applicationsThisYear,
                           List<SystemHealth> health, List<InstitutionRow> attention, List<PlatformAuditService.Entry> recentActions) {
    }
}
