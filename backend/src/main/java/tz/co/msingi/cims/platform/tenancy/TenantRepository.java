package tz.co.msingi.cims.platform.tenancy;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface TenantRepository extends JpaRepository<Tenant, Long> {

    Optional<Tenant> findByCodeIgnoreCase(String code);

    @Query("select d.tenant from TenantDomain d where lower(d.host) = lower(:host)")
    Optional<Tenant> findByHost(String host);

    /** b445: the level of the school in the schools register that this institution runs (PRE_PRIMARY, PRIMARY, SECONDARY, ADVANCED), if linked. */
    @Query(value = "select level from schools where tenant_id = :tenantId", nativeQuery = true)
    Optional<String> schoolLevel(Long tenantId);
}
