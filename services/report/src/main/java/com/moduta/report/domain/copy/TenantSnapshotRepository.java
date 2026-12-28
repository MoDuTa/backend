package com.moduta.report.domain.copy;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** F-RPT-08 지자체 상태 사본 저장소. */
public interface TenantSnapshotRepository extends JpaRepository<TenantSnapshot, Short>, TenantSnapshotRepositoryCustom {

    default Optional<TenantSnapshot> findSingleton() {
        return findById(TenantSnapshot.SINGLETON_ID);
    }
}
