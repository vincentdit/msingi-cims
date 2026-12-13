package tz.co.msingi.cims.academic.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Keeps each programme's NACTVET programme ID (in full) and NACTVET programme category as NACTVET's catalogue gives them
 * ({@code api-out-service/institutionprogrammeall}: programme_id, category_name, category_code), for the college of the current
 * transaction (b94). A programme is matched to its college's NACTVET offering by the ID it has, else by the shortened ID an
 * imported programme kept (the first 30 characters); a programme matching more than one offering is left as it is.
 */
@Component
@RequiredArgsConstructor
public class ProgrammeNactvetLink {

    static final String REFRESH = """
            update programmes p set nactvet_programme_id = m.pid, nactvet_category_name = m.cat_name, nactvet_category_code = m.cat_code
            from (select p2.id, np.nactvet_programme_id as pid, np.category_name as cat_name, np.category_code as cat_code,
                         count(*) over (partition by p2.id) as n
                  from programmes p2
                  join nactvet_institutions ni on ni.tenant_id = p2.tenant_id
                  join nactvet_programmes np on np.institution_id = ni.id and np.nactvet_programme_id is not null
                  where (cast(? as bigint) is null or p2.id = ?)
                    and (np.nactvet_programme_id = nullif(p2.nactvet_programme_id, '')
                         or (nullif(p2.nactvet_programme_id, '') is null and (np.nactvet_programme_id = p2.nactvet_code
                             or (length(coalesce(p2.nactvet_code, '')) >= 8 and np.nactvet_programme_id like p2.nactvet_code || '%'))))) m
            where m.id = p.id and m.n = 1
              and (p.nactvet_programme_id is distinct from m.pid or p.nactvet_category_name is distinct from m.cat_name
                   or p.nactvet_category_code is distinct from m.cat_code)""";

    private final JdbcTemplate jdbc;

    /**
     * What NACTVET's catalogue says about a programme the college offers (b95), for any part of CIMS that needs it: NACTVET's own
     * programme code, category, board, level, fee, capacities, duration, entry requirements, the CSEE/ACSEE subjects
     * (subject_name, subject_code, minimum_points, exam_type) and the NTA routes into it (programme_dip_name, programme_dip_code,
     * minimum_GPA, priority, exam_type), and the row as NACTVET sent it.
     */
    public record CatalogueEntry(String programmeId, String name, String programmeCode, String level, Integer ntaLevel, String categoryName,
                                 String categoryCode, String boardName, String boardCode, String fee, Integer maleCapacity, Integer femaleCapacity,
                                 Integer totalCapacity, Integer durationYears, String entryRequirement, String selectionCriteria,
                                 tools.jackson.databind.JsonNode nectaSubjects, tools.jackson.databind.JsonNode ntaRoutes,
                                 tools.jackson.databind.JsonNode raw, boolean active, java.time.OffsetDateTime lastSeenAt) {
    }

    /**
     * b162: the minimum entry requirements NACTVET publishes for a programme of the college (its catalogue entry), read into routes; the
     * college does not change them. Empty when the programme is not in NACTVET's catalogue, or its text names nothing CIMS can test.
     */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public java.util.Optional<tz.co.msingi.cims.admission.eligibility.EntryRules> published(long programmeId) {
        return entry(programmeId).flatMap(e -> NactvetEntryRules.derive(e.entryRequirement(), e.selectionCriteria(), e.ntaRoutes(), this::namesOfCode));
    }

    /** b331: the names NACTVET's catalogue gives a programme category code (TC0017 → "Technician Certificate In Agriculture Production"). */
    java.util.List<String> namesOfCode(String code) {
        return jdbc.queryForList("select distinct name from nactvet_programmes where upper(category_code) = ? and name is not null limit 5",
                String.class, code.toUpperCase(java.util.Locale.ROOT));
    }

    /** The catalogue entry of a programme of the current college, matched by its NACTVET programme ID. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public java.util.Optional<CatalogueEntry> entry(long programmeId) {
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        java.util.function.Function<String, tools.jackson.databind.JsonNode> json = v -> v == null ? null : mapper.readTree(v);
        return jdbc.query("""
                select np.*, np.necta_subjects::text as necta_json, np.nta_routes::text as nta_json, np.raw::text as raw_json
                from programmes p
                join nactvet_institutions ni on ni.tenant_id = p.tenant_id
                join nactvet_programmes np on np.institution_id = ni.id and np.nactvet_programme_id = p.nactvet_programme_id
                where p.id = ? order by np.active desc limit 1""", rs -> {
            if (!rs.next()) return java.util.Optional.<CatalogueEntry>empty();
            return java.util.Optional.of(new CatalogueEntry(rs.getString("nactvet_programme_id"), rs.getString("name"), rs.getString("course_code"),
                    rs.getString("programme_level"), (Integer) rs.getObject("nta_level", Integer.class), rs.getString("category_name"),
                    rs.getString("category_code"), rs.getString("board_name"), rs.getString("board_code"), rs.getString("programme_fee"),
                    (Integer) rs.getObject("male_capacity", Integer.class), (Integer) rs.getObject("female_capacity", Integer.class),
                    (Integer) rs.getObject("total_capacity", Integer.class), (Integer) rs.getObject("duration_years", Integer.class),
                    rs.getString("entry_requirement"), rs.getString("selection_criteria"), json.apply(rs.getString("necta_json")),
                    json.apply(rs.getString("nta_json")), json.apply(rs.getString("raw_json")), rs.getBoolean("active"),
                    rs.getObject("last_seen_at", java.time.OffsetDateTime.class)));
        }, programmeId);
    }

    /**
     * What NACTVET gives, brought into the programme on every catalogue reading (b97): the registered name (unless another programme
     * of the college already has it), the capacity and the duration. NACTVET corrects these; the college cannot change them in CIMS.
     */
    static final String FROM_CATALOGUE = """
            update programmes p set
              name = case when exists (select 1 from programmes o where o.tenant_id = p.tenant_id and o.id <> p.id
                                         and lower(btrim(o.name)) = lower(btrim(m.name))) then p.name else btrim(m.name) end,
              accredited_capacity = coalesce(nullif(m.total_capacity, 0), p.accredited_capacity),
              duration_semesters = case when m.duration_years between 1 and 8 then m.duration_years * 2 else p.duration_semesters end
            from (select distinct on (p2.id) p2.id, np.name, np.total_capacity, np.duration_years
                  from programmes p2
                  join nactvet_institutions ni on ni.tenant_id = p2.tenant_id
                  join nactvet_programmes np on np.institution_id = ni.id and np.nactvet_programme_id = p2.nactvet_programme_id
                  where (cast(? as bigint) is null or p2.id = ?)
                  order by p2.id, np.active desc) m
            where m.id = p.id and nullif(btrim(m.name), '') is not null
              and (p.name is distinct from btrim(m.name) or p.accredited_capacity is distinct from coalesce(nullif(m.total_capacity, 0), p.accredited_capacity)
                   or p.duration_semesters is distinct from (case when m.duration_years between 1 and 8 then m.duration_years * 2 else p.duration_semesters end))""";

    /** Brings every programme of the current college up to date with the catalogue; returns how many changed. */
    public int refreshAll() {
        int n = jdbc.update(REFRESH, new Object[]{null, null});
        return n + jdbc.update(FROM_CATALOGUE, new Object[]{null, null});
    }

    /** Brings one programme up to date with the catalogue. */
    public int refresh(long programmeId) {
        int n = jdbc.update(REFRESH, programmeId, programmeId);
        return n + jdbc.update(FROM_CATALOGUE, programmeId, programmeId);
    }

    /** The current college's programmes that NACTVET's catalogue has (their NACTVET details are not editable). */
    public java.util.Set<Long> fromNactvet() {
        return new java.util.HashSet<>(jdbc.queryForList("""
                select distinct p.id from programmes p
                join nactvet_institutions ni on ni.tenant_id = p.tenant_id
                join nactvet_programmes np on np.institution_id = ni.id and np.nactvet_programme_id = p.nactvet_programme_id""", Long.class));
    }

    /**
     * Sets the NACTVET programme ID given on the programme (blank clears it, with its category), keeps the shortened code in step,
     * and takes the category from the catalogue when it has the programme.
     */
    public void setId(long programmeId, String nactvetProgrammeId) {
        String id = nactvetProgrammeId == null ? "" : nactvetProgrammeId.trim();
        if (id.isEmpty()) {
            jdbc.update("update programmes set nactvet_programme_id = null, nactvet_code = null, nactvet_category_name = null, nactvet_category_code = null where id = ?",
                    programmeId);
            return;
        }
        jdbc.update("""
                update programmes set nactvet_programme_id = ?, nactvet_code = ?,
                  nactvet_category_name = case when nactvet_programme_id is distinct from ? then null else nactvet_category_name end,
                  nactvet_category_code = case when nactvet_programme_id is distinct from ? then null else nactvet_category_code end
                where id = ?""", id, id.length() > 30 ? id.substring(0, 30) : id, id, id, programmeId);
        refresh(programmeId);
    }

    /**
     * The teacher route into a programme when NACTVET's entry requirements name a teacher qualification (b124): Grade IIIA (GATCE, and the
     * Grade A special course GATSCEE) or a teacher diploma (DSEE, DTE), with the lowest division they name (Credit, Distinction; Pass
     * otherwise). Empty when they name none. The college adds it to the programme's entry requirements in an admission window.
     */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)   // b162: so the programme is read under the college
    public java.util.Optional<tz.co.msingi.cims.admission.eligibility.EntryRules.Pathway> teacherRoute(long programmeId) {
        return entry(programmeId).flatMap(e -> teacherRoute(String.join(" ", java.util.stream.Stream.of(e.entryRequirement(), e.selectionCriteria(),
                e.raw() == null ? null : e.raw().toString()).filter(java.util.Objects::nonNull).toList())));
    }

    static java.util.Optional<tz.co.msingi.cims.admission.eligibility.EntryRules.Pathway> teacherRoute(String text) {
        if (text == null || text.isBlank()) return java.util.Optional.empty();
        String t = text.toUpperCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        java.util.List<String> exams = new java.util.ArrayList<>();
        if (t.matches(".*(GRADE ?(III|3) ?A|GATCE|TEACHER(S'?)? CERTIFICATE|CHETI CHA UALIMU).*")) exams.add("GATCE");
        if (t.matches(".*(GATSCC?EE|SPECIAL COURSE).*") || exams.contains("GATCE")) exams.add("GATSCEE");
        if (t.matches(".*(DIPLOMA IN SECONDARY EDUCATION|DSEE).*")) exams.add("DSEE");
        if (t.matches(".*(DIPLOMA IN (PRIMARY )?TEACHER EDUCATION|DIPLOMA IN EDUCATION|\\bDTE\\b|TEACHER DIPLOMA|STASHAHADA YA UALIMU).*")) exams.add("DTE");
        if (exams.isEmpty()) return java.util.Optional.empty();
        String min = t.matches(".*(GRADE ?(III|3) ?A|TEACHER|DIPLOMA)[^.;]{0,80}DISTINCTION.*") ? "DISTINCTION"
                : t.matches(".*(GRADE ?(III|3) ?A|TEACHER|DIPLOMA)[^.;]{0,80}CREDIT.*") ? "CREDIT" : "PASS";
        String label = exams.contains("GATCE") && !exams.contains("DSEE") && !exams.contains("DTE") ? "Grade IIIA teacher certificate"
                : exams.contains("GATCE") ? "Teacher certificate or diploma" : "Teacher diploma";
        return java.util.Optional.of(new tz.co.msingi.cims.admission.eligibility.EntryRules.Pathway(label, java.util.List.of(
                new tz.co.msingi.cims.admission.eligibility.EntryRules.Condition(tz.co.msingi.cims.admission.eligibility.EntryRules.ConditionType.TEACHER_AWARD,
                        null, min, java.util.List.copyOf(new java.util.LinkedHashSet<>(exams)), null, null))));
    }
}
