package com.moduta.statistics.domain.copy;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-STT-01·03 지자체 상태·정보 사본(`tenant_snapshot`), 적용 이력(`tenant_status_history`), 활성 기간(`tenant_active_period`) 저장소. */
public interface TenantCopyRepository {

    void ensureSnapshotExists(String tenantId);

    TenantSnapshotRow lockSnapshot(String tenantId);

    Optional<TenantSnapshotRow> findSnapshot(String tenantId);

    List<ListedTenantRow> findListedTenants();

    List<String> findAllSnapshotTenantIds();

    int updateNameIfNewer(String tenantId, String tenantName, long infoChangeNo);

    int initializeStatusIfEmpty(
            String tenantId,
            TenantStatus status,
            long appliedNo,
            Instant appliedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt);

    int updateReservationIfNewer(
            String tenantId,
            long changeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt);

    int updateAppliedStatusIfNewer(String tenantId, TenantStatus status, long appliedNo, Instant appliedAt);

    int insertStatusHistoryIfAbsent(
            String tenantId,
            long appliedNo,
            @Nullable Long prevAppliedNo,
            TenantStatus status,
            Instant appliedAt,
            String historySource);

    List<StatusHistoryRow> findHistoriesAfter(String tenantId, long confirmedNo);

    int advanceHistoryConfirmedIfMatches(
            String tenantId,
            long expectedConfirmedNo,
            long nextAppliedNo,
            boolean activate,
            @Nullable LocalDate activeDate);

    int openActivePeriodIfNoneOpen(String tenantId, LocalDate startDate, long openedAppliedNo);

    int closeOpenActivePeriod(String tenantId, LocalDate endDate, long closedAppliedNo);

    record TenantSnapshotRow(
            String tenantId,
            @Nullable String tenantName,
            @Nullable Long infoChangeNo,
            @Nullable TenantStatus currentStatus,
            @Nullable Long appliedNo,
            @Nullable Instant appliedAt,
            @Nullable Long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt,
            long historyConfirmedNo,
            boolean listed,
            @Nullable LocalDate firstActiveDate) {}

    record ListedTenantRow(
            String tenantId,
            @Nullable String tenantName,
            @Nullable TenantStatus currentStatus) {}

    record StatusHistoryRow(long appliedNo, @Nullable Long prevAppliedNo, TenantStatus status, Instant appliedAt) {}
}
