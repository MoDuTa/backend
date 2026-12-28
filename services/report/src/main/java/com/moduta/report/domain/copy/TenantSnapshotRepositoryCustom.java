package com.moduta.report.domain.copy;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** F-RPT-08 지자체 상태 사본 조건부 갱신 확장. */
public interface TenantSnapshotRepositoryCustom {

    int insertIfAbsent(
            TenantStatus currentStatus,
            long appliedNo,
            Instant appliedAt,
            Instant reflectedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt);

    int updateCurrentStatusIfNewer(TenantStatus currentStatus, long appliedNo, Instant appliedAt, Instant reflectedAt);

    int updateScheduleIfNewer(
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt);

    int markRecheckNeededIfPresent();

    int clearRecheckNeededIfPresent();
}
