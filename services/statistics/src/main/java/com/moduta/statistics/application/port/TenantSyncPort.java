package com.moduta.statistics.application.port;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-STT-04 지자체 사본 대조용 tenant 내부 API(API-TNT-29·30) 포트. */
public interface TenantSyncPort {

    /** API-TNT-30 지자체 기본 정보 전체 목록 조회. 무응답·503·totalCount 불일치·형식 오류는 empty 반환. */
    Optional<List<TenantInfoItem>> fetchTenantInfoList();

    /** API-TNT-29 지자체 최신 상태 확인. 무응답·503·404·형식 오류는 empty 반환. */
    Optional<TenantStatusSnapshot> fetchTenantStatus(String tenantId);

    record TenantInfoItem(String tenantId, String tenantName, long infoChangeNo) {}

    record TenantReservation(long reservationNo, TenantStatus targetStatus, Instant effectiveAt) {}

    record TenantStatusSnapshot(
            String tenantId,
            TenantStatus operationStatus,
            long appliedNo,
            Instant appliedAt,
            long latestChangeNo,
            @Nullable TenantReservation reservation) {}
}
