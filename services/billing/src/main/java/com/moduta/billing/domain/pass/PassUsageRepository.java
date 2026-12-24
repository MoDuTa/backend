package com.moduta.billing.domain.pass;

import java.util.Optional;
import org.springframework.data.repository.Repository;

/** 이용권 사용 기록. 번호를 rental이 정해 {@code save}는 먼저 온 기록을 덮어쓸 수 있으므로 열지 않는다. */
public interface PassUsageRepository extends Repository<PassUsage, String>, PassUsageRepositoryCustom {

    Optional<PassUsage> findById(String rentRequestId);

    /** 다른 지자체의 요청은 없는 것으로 본다. */
    Optional<PassUsage> findByRentRequestIdAndTenantId(String rentRequestId, String tenantId);
}
