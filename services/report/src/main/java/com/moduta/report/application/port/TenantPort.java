package com.moduta.report.application.port;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-RPT-08 중앙 tenant 최신 상태 조회 포트(API-TNT-29). */
public interface TenantPort {

    /** 배포 지자체의 최신 상태와 유효 예정을 조회한다. 무응답·503·403·404 등 실패 시 empty를 반환한다. */
    Optional<TenantStatusSnapshot> fetchStatus(String tenantId);

    record TenantStatusSnapshot(
            TenantStatus operationStatus,
            long appliedNo,
            Instant appliedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt) {}
}
