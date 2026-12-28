package com.moduta.mileage.application.port;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-05 tenant 최신 상태 확인(API-TNT-29) 및 실제 상태 변경 이력 조회(API-TNT-31) 포트. */
public interface TenantPort {

    Optional<TenantStatusSnapshot> fetchStatus(String tenantId);

    Optional<TenantHistoryPage> fetchStatusHistories(String tenantId, @Nullable Long afterAppliedNo);

    record TenantStatusSnapshot(
            TenantStatus operationStatus,
            boolean earnAllowed,
            long appliedNo,
            Instant appliedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Boolean scheduledEarnAllowed,
            @Nullable Instant scheduledAt) {}

    record TenantHistoryItem(
            long appliedNo,
            @Nullable Long previousAppliedNo,
            TenantStatus status,
            boolean earnAllowed,
            Instant appliedAt) {}

    record TenantHistoryPage(
            List<TenantHistoryItem> items,
            boolean complete,
            @Nullable Long incompleteAfterAppliedNo,
            @Nullable Long nextAfterAppliedNo) {}
}
