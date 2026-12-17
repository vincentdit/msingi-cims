package tz.co.msingi.cims.platform.tenancy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tz.co.msingi.cims.support.IntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * b377 (security assessment M-4): when the backend signs in as cims_app it can read and change data, but cannot switch
 * row-level security or the audit triggers off, nor change Flyway's history. Skipped where the backend signs in as the
 * owner (a developer's machine without cims_app); run with CIMS_TEST_DB_USER=cims_app to check it.
 */
@IntegrationTest
class DatabaseRoleIT {

    @Autowired JdbcTemplate jdbc;

    @Test
    void theApplicationRoleOwnsNothingAndCannotLiftTheSafeguards() {
        String me = jdbc.queryForObject("select current_user", String.class);
        String owner = jdbc.queryForObject("select tableowner from pg_tables where tablename = 'students'", String.class);
        // b401 (review R-7): CI sets CIMS_TEST_EXPECT_APP_ROLE, so there signing in as the owner fails the build instead of skipping
        if ("true".equalsIgnoreCase(System.getenv("CIMS_TEST_EXPECT_APP_ROLE"))) {
            assertThat(me).as("CI must sign in as cims_app, not as the owner of the tables").isNotEqualTo(owner).isEqualTo("cims_app");
        }
        assumeFalse(me.equals(owner), "the backend signs in as the owner here (" + me + ")");

        assertThat(jdbc.queryForObject("select count(*) from pg_tables where schemaname = 'public' and tableowner = current_user", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select rolbypassrls or rolsuper from pg_roles where rolname = current_user", Boolean.class)).isFalse();
        assertThatThrownBy(() -> jdbc.execute("alter table students no force row level security")).rootCause().hasMessageContaining("must be owner");
        assertThatThrownBy(() -> jdbc.execute("alter table audit_logs disable trigger all")).rootCause().hasMessageContaining("must be owner");
        assertThatThrownBy(() -> jdbc.execute("create table cims_app_probe (id int)")).isNotNull();
        assertThatThrownBy(() -> jdbc.queryForObject("select count(*) from flyway_schema_history", Integer.class)).rootCause().hasMessageContaining("permission denied");
        // and it still works with the data
        assertThat(jdbc.queryForObject("select has_table_privilege('students', 'select, insert, update, delete')", Boolean.class)).isTrue();
    }
}
