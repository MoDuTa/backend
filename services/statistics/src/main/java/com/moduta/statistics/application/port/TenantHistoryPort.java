package com.moduta.statistics.application.port;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-STT-03 3단계 tenant 실제 상태 변경 이력 조회 포트(API-TNT-31). */
public interface TenantHistoryPort {

    Optional<TenantHistoryPage> fetchStatusHistories(String tenantId, long afterAppliedNo);

    record TenantHistoryPage(
            List<TenantHistoryItem> items,
            boolean complete,
            @Nullable Long incompleteAfterAppliedNo) {}

    record TenantHistoryItem(
            long appliedNo, @Nullable Long previousAppliedNo, TenantStatus operationStatus, Instant appliedAt) {}
}
