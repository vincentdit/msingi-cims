package tz.co.msingi.cims.quality.standards;

import java.util.List;

/**
 * The self-assessment checklist (b133): the performance descriptors of NACTVET's Standards for TVET in Tanzania (2025), grouped by
 * the 8 audit criteria of section 1.2.11. Items with an {@code auto} key are measured by CIMS from its own records; the others take
 * the office's judgement and evidence. b134 measures the governance, QA, curriculum and employer items too, and adds 1.6, 3.9, 5.5
 * and 7.5; an open self-assessment takes up the new items when it is refreshed. b139 measures the last ones: 2.3, 2.5, 3.9, 6.5,
 * 7.4, 8.2 and 8.3, so every item is now measured from CIMS's records.
 */
public final class StandardsChecklist {

    private StandardsChecklist() {
    }

    public record Criterion(int no, String name) {
    }

    public record Item(int criterion, String code, String statement, String reference, String auto) {
    }

    public static final List<Criterion> CRITERIA = List.of(
            new Criterion(1, "Leadership and governance"),
            new Criterion(2, "Physical facilities"),
            new Criterion(3, "Human resources"),
            new Criterion(4, "Teaching and learning"),
            new Criterion(5, "Programme evaluation and assessment"),
            new Criterion(6, "Trainee support"),
            new Criterion(7, "Research, innovation and co-operation"),
            new Criterion(8, "Financial sustainability"));

    public static final List<Item> ITEMS = List.of(
            new Item(1, "1.1", "A strategic plan less than five years old, with vision, mission and core values, approved by the Governing Board", "Std 1, Part I", "STRATEGIC_PLAN"),
            new Item(1, "1.2", "The Governing Board meets at least twice a year; members serve three-year terms, renewable once", "Std 1, Part II", "BOARD"),
            new Item(1, "1.3", "An approved organisational structure with job descriptions, and the required committees in place", "Std 1, Part II", "COMMITTEES"),
            new Item(1, "1.4", "A quality assurance committee chaired by the Principal, a quality assurance policy and an annual internal quality assurance work plan", "Section 1.2.7; Std 1, Part III", "QA_SYSTEM"),
            new Item(1, "1.5", "A monitoring and evaluation framework revised at least every three years", "Std 1, Part III", "ME_FRAMEWORK"),
            new Item(1, "1.6", "For a vocational centre: the Board, the occupations and the levels offered meet the centre's category (A to D)", "Std 6, Parts I-II", "VTC_CATEGORY"),
            new Item(2, "2.1", "A digital inventory of assets with maintenance schedules", "Std 5", "ASSETS"),
            new Item(2, "2.2", "Admission capacity worked out for every programme from rooms, trainers, equipment and placements", "Appendix 3", "CAPACITY"),
            new Item(2, "2.3", "Classrooms, workshops and laboratories of the required size, equipped for the programmes offered", "Std 5, Parts II-IV", "FACILITIES"),
            new Item(2, "2.4", "A library with a management system, seats for at least 10% of trainees and digital resources", "Std 5, Part VI", "LIBRARY"),
            new Item(2, "2.5", "ICT and internet access for trainees, safety (fire, first aid) and facilities for people with disabilities", "Std 5", "SAFETY_ICT"),
            new Item(3, "3.1", "Every trainer holds a valid NACTVET trainer licence", "Std 2, Part I; section 1.2.10", "LICENCE"),
            new Item(3, "3.2", "Every trainer holds a qualification at least one level above the level taught", "Std 2, Part I", "QUALIFICATION"),
            new Item(3, "3.3", "Trainers have at least 12 months' industry experience", "Std 2, Part I", "INDUSTRY"),
            new Item(3, "3.4", "Trainers have at least three months' continuous professional development every two years", "Std 2, Part I", "TRAINING"),
            new Item(3, "3.5", "Trainers spend a month a year in industrial attachment", "Std 2, Part I", "ATTACHMENT"),
            new Item(3, "3.6", "Trainee-to-trainer ratios within 1:20 (practical) and 1:45 (others)", "Std 2 (c)", "TRAINER_RATIO"),
            new Item(3, "3.7", "Trainee-to-technician ratios within 1:10 (practical) and 1:20 (others)", "Std 2 (d)", "TECHNICIAN_RATIO"),
            new Item(3, "3.8", "An approved HR policy and scheme of service", "Std 2, Part II", "HR_POLICY"),
            new Item(3, "3.9", "Staff appraised every year", "Std 2, Part II", "APPRAISAL"),
            new Item(3, "3.10", "Trainers' timetabled hours within the 40-hour working week", "Std 2, Part I", "TRAINER_WORKLOAD"),
            new Item(4, "4.1", "Every programme offered is registered with NACTVET", "Std 3, Part I", "NACTVET_PROGRAMMES"),
            new Item(4, "4.2", "Attendance of trainees monitored", "Std 3, Part I", "ATTENDANCE"),
            new Item(4, "4.3", "Trainees evaluate teaching every year and the results are acted on", "Section 1.2.7", "EVALUATION"),
            new Item(4, "4.4", "At least 75% practical training and 20% soft skills (40% in hospitality) in the curricula delivered", "Std 3, Part I", "CURRICULUM_HOURS"),
            new Item(4, "4.5", "At least 5% of delivery digitised (e-learning materials and platforms)", "Std 3, Part I", "DIGITAL_DELIVERY"),
            new Item(5, "5.1", "Examination results confirmed by the Governing Board and uploaded to NACTVET", "Std 3, Part III", "RESULTS_SENT"),
            new Item(5, "5.2", "External examiners approved by NACTVET, within their terms, with yearly reports", "Std 3, Part III (c)", "EXAMINERS"),
            new Item(5, "5.3", "Tracer studies of graduates at six months, one year and three years", "Std 3, Part II", "TRACER"),
            new Item(5, "5.4", "Curricula reviewed after two cycles with employers and other stakeholders", "Std 3, Part I", "CURRICULUM_REVIEW"),
            new Item(5, "5.5", "Every graduate has a NACTVET Award Verification Number", "Std 3, Part III", "AVN"),
            new Item(6, "6.1", "Every enrolled trainee verified by NACTVET", "Std 4, Part I", "VERIFIED"),
            new Item(6, "6.2", "An online help desk and a register of complaints, answered", "Std 4, Part III", "HELPDESK"),
            new Item(6, "6.3", "Accommodation offered first to trainees under 20", "Std 4, Part III (g)", "UNDER20"),
            new Item(6, "6.4", "Guidance, counselling and mentoring (at most five trainees per mentor a day); gender and special-needs desks", "Std 4, Part III", "MENTORING"),
            new Item(6, "6.5", "At least 95% of the information trainees need available online (prospectus, almanac, regulations)", "Std 4, Part II", "ONLINE_INFO"),
            new Item(7, "7.1", "MoUs of at least five years with every placement organisation", "Std 3, Part II", "MOU"),
            new Item(7, "7.2", "Attachment places guaranteed for every trainee placed", "Std 3, Part II", "PLACES"),
            new Item(7, "7.3", "Every trainee on attachment insured (workplace compensation)", "Std 3, Part II", "INSURANCE"),
            new Item(7, "7.4", "Applied research, innovation and links with industry and the community", "Std 1; Std 3", "RESEARCH_LINKS"),
            new Item(7, "7.5", "Employers give feedback on trainees and graduates every year", "Section 1.2.7", "EMPLOYER_FEEDBACK"),
            new Item(8, "8.1", "An approved budget and audited financial statements every year", "Std 1, Part IV", "FINANCE_DOCS"),
            new Item(8, "8.2", "Sources of income beyond trainees' fees", "Std 1, Part IV", "OTHER_INCOME"),
            new Item(8, "8.3", "The NACTVET quality assurance fee paid for the year", "Section 1.2.13", "QA_FEE_PAID"));
}
