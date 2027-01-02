package com.moduta.mileage.domain.copy;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-05·06 지자체 상태 사본(tenant_snapshot) 및 적용 이력(tenant_status_history) 저장소. */
public interface TenantSnapshotRepository {

    Optional<TenantSnapshotRow> findByTenantId(String tenantId);

    Optional<TenantSnapshotRow> lockByTenantId(String tenantId);

    List<String> findAllTenantIds();

    /**
     * 지자체 상태 사본을 조건부 upsert한다.
     * - 현재 상태는 applyCurrent=true이고 기존 applied_no가 없거나 더 작을 때만 갱신
     * - 예정은 기존 latest_change_no가 없거나 더 작을 때만 갱신
     */
    void upsertSnapshot(
            String tenantId,
            boolean applyCurrent,
            @Nullable TenantStatus currentStatus,
            @Nullable Boolean earnAllowed,
            @Nullable Long appliedNo,
            @Nullable Instant appliedAt,
            long changeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Boolean scheduledEarnAllowed,
            @Nullable Instant scheduledAt,
            @Nullable Instant checkedAt);

    void insertHistoryIfAbsent(
            String tenantId,
            long appliedNo,
            @Nullable Long previousAppliedNo,
            TenantStatus status,
            boolean earnAllowed,
            Instant appliedAt,
            String source);

    /**
     * tenant_status_history를 처음부터(previous_applied_no IS NULL) 연속 연결해 verified_applied_no와 is_history_gap을 갱신한다.
     */
    HistoryVerification recomputeHistoryVerification(String tenantId, @Nullable Long incompleteAfterAppliedNo);

    /** 특정 시각(at)에 적용되어 있던 지자체 적용 이력(applied_at <= at 중 가장 큰 applied_no)을 조회한다. */
    Optional<TenantStatusAtTime> findStatusAt(String tenantId, Instant at);

    record TenantSnapshotRow(
            String tenantId,
            @Nullable TenantStatus currentStatus,
            @Nullable Boolean earnAllowed,
            @Nullable Long appliedNo,
            @Nullable Instant appliedAt,
            @Nullable Long latestChangeNo,
            @Nullable Long verifiedAppliedNo,
            boolean historyGap,
            @Nullable Instant checkedAt) {}

    record HistoryVerification(@Nullable Long verifiedAppliedNo, boolean historyGap) {}

    record TenantStatusAtTime(long appliedNo, TenantStatus status, boolean earnAllowed, Instant appliedAt) {}
}
