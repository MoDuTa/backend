package com.moduta.billing.domain.pass;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/** 이용권 사용 기록. 번호를 rental이 정해 {@code save}는 먼저 온 기록을 덮어쓸 수 있으므로 열지 않는다. */
public interface PassUsageRepository extends Repository<PassUsage, String>, PassUsageRepositoryCustom {

    Optional<PassUsage> findById(String rentRequestId);

    /** 다른 지자체의 요청은 없는 것으로 본다. */
    Optional<PassUsage> findByRentRequestIdAndTenantId(String rentRequestId, String tenantId);

    /** 진행 중 대여나 해제 대기가 있는 이용권. 사용이 확정됐는데 요금 확정을 받지 못한 대여는 아직 진행 중으로 본다(R-BIL-04). */
    @NativeQuery("""
            SELECT DISTINCT u.pass_id FROM pass_usage u
            WHERE u.pass_id IN (:passIds)
              AND (u.status = 'MARKED'
                   OR (u.status = 'USED'
                       AND NOT EXISTS (SELECT 1 FROM rental_charge c WHERE c.rental_id = u.rental_id)))
            """)
    List<String> findPassIdsInUse(Collection<String> passIds);
}
