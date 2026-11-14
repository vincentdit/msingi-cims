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

    /** Brings every programme of the current college up to date with the catalogue; returns how many changed. */
    public int refreshAll() {
        return jdbc.update(REFRESH, new Object[]{null, null});
    }

    /** Brings one programme up to date with the catalogue. */
    public int refresh(long programmeId) {
        return jdbc.update(REFRESH, programmeId, programmeId);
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
}
