package com.moduta.mileage.domain.copy;

import com.moduta.common.tenant.TenantStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-MIL-05·06 지자체 상태 사본 및 적용 이력 저장소 구현. */
@Repository
@RequiredArgsConstructor
class TenantSnapshotRepositoryImpl implements TenantSnapshotRepository {

    private final JdbcClient jdbc;

    @Override
    public Optional<TenantSnapshotRow> findByTenantId(String tenantId) {
        return jdbc.sql("""
                        SELECT tenant_id, current_status, is_earn_allowed, applied_no, applied_at,
                               latest_change_no, verified_applied_no, is_history_gap, checked_at
                        FROM tenant_snapshot
                        WHERE tenant_id = :tid
                        """)
                .param("tid", tenantId)
                .query(TenantSnapshotRepositoryImpl::mapSnapshotRow)
                .optional();
    }

    @Override
    public Optional<TenantSnapshotRow> lockByTenantId(String tenantId) {
        return jdbc.sql("""
                        SELECT tenant_id, current_status, is_earn_allowed, applied_no, applied_at,
                               latest_change_no, verified_applied_no, is_history_gap, checked_at
                        FROM tenant_snapshot
                        WHERE tenant_id = :tid
                        FOR UPDATE
                        """)
                .param("tid", tenantId)
                .query(TenantSnapshotRepositoryImpl::mapSnapshotRow)
                .optional();
    }

    @Override
    public List<String> findAllTenantIds() {
        return jdbc.sql("SELECT tenant_id FROM tenant_snapshot ORDER BY tenant_id ASC")
                .query(String.class)
                .list();
    }

    @Override
    public void upsertSnapshot(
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
            @Nullable Instant checkedAt) {
        // 1) 행이 없으면 먼저 멱등 생성
        boolean hasCurrent =
                applyCurrent && currentStatus != null && earnAllowed != null && appliedNo != null && appliedAt != null;
        long effectiveLatestChangeNo = hasCurrent ? Math.max(changeNo, Objects.requireNonNull(appliedNo)) : changeNo;
        boolean hasSchedule =
                reservationNo != null && scheduledStatus != null && scheduledEarnAllowed != null && scheduledAt != null;

        jdbc.sql("""
                        INSERT INTO tenant_snapshot (
                            tenant_id, current_status, is_earn_allowed, applied_no, applied_at,
                            latest_change_no, reservation_no, scheduled_status, is_scheduled_earn_allowed, scheduled_at,
                            checked_at
                        )
                        VALUES (
                            :tid, :curStatus, :curEarn, :appliedNo, :appliedAt,
                            :latestChangeNo, :resNo, :schedStatus, :schedEarn, :schedAt,
                            :checkedAt
                        )
                        ON CONFLICT (tenant_id) DO NOTHING
                        """)
                .param("tid", tenantId)
                .param(
                        "curStatus",
                        hasCurrent ? Objects.requireNonNull(currentStatus).name() : null)
                .param("curEarn", hasCurrent ? earnAllowed : null)
                .param("appliedNo", hasCurrent ? appliedNo : null)
                .param("appliedAt", hasCurrent ? Timestamp.from(Objects.requireNonNull(appliedAt)) : null)
                .param("latestChangeNo", effectiveLatestChangeNo)
                .param("resNo", hasSchedule ? reservationNo : null)
                .param(
                        "schedStatus",
                        hasSchedule ? Objects.requireNonNull(scheduledStatus).name() : null)
                .param("schedEarn", hasSchedule ? scheduledEarnAllowed : null)
                .param("schedAt", hasSchedule ? Timestamp.from(Objects.requireNonNull(scheduledAt)) : null)
                .param("checkedAt", checkedAt == null ? null : Timestamp.from(checkedAt))
                .update();

        // 2) 예정 조건부 갱신을 먼저 실행(latest_change_no가 없거나 더 클 때만, ERD 3.10)
        jdbc.sql("""
                        UPDATE tenant_snapshot
                        SET latest_change_no = :changeNo,
                            reservation_no = :resNo,
                            scheduled_status = :schedStatus,
                            is_scheduled_earn_allowed = :schedEarn,
                            scheduled_at = :schedAt
                        WHERE tenant_id = :tid
                          AND (latest_change_no IS NULL OR latest_change_no < :changeNo)
                        """)
                .param("changeNo", changeNo)
                .param("resNo", hasSchedule ? reservationNo : null)
                .param(
                        "schedStatus",
                        hasSchedule ? Objects.requireNonNull(scheduledStatus).name() : null)
                .param("schedEarn", hasSchedule ? scheduledEarnAllowed : null)
                .param("schedAt", hasSchedule ? Timestamp.from(Objects.requireNonNull(scheduledAt)) : null)
                .param("tid", tenantId)
                .update();

        // 3) 현재 상태 조건부 갱신을 나중에 실행(applied_no가 없거나 더 클 때만, ERD 3.10)
        if (hasCurrent) {
            jdbc.sql("""
                            UPDATE tenant_snapshot
                            SET current_status = :curStatus,
                                is_earn_allowed = :curEarn,
                                applied_no = :appliedNo,
                                applied_at = :appliedAt,
                                latest_change_no = GREATEST(COALESCE(latest_change_no, 0), :appliedNo)
                            WHERE tenant_id = :tid
                              AND (applied_no IS NULL OR applied_no < :appliedNo)
                            """)
                    .param("curStatus", Objects.requireNonNull(currentStatus).name())
                    .param("curEarn", earnAllowed)
                    .param("appliedNo", appliedNo)
                    .param("appliedAt", Timestamp.from(Objects.requireNonNull(appliedAt)))
                    .param("tid", tenantId)
                    .update();
        }

        if (checkedAt != null) {
            jdbc.sql("UPDATE tenant_snapshot SET checked_at = :checkedAt WHERE tenant_id = :tid")
                    .param("checkedAt", Timestamp.from(checkedAt))
                    .param("tid", tenantId)
                    .update();
        }
    }

    @Override
    public void insertHistoryIfAbsent(
            String tenantId,
            long appliedNo,
            @Nullable Long previousAppliedNo,
            TenantStatus status,
            boolean earnAllowed,
            Instant appliedAt,
            String source) {
        jdbc.sql("""
                        INSERT INTO tenant_status_history (
                            tenant_id, applied_no, previous_applied_no, status, is_earn_allowed, applied_at, source
                        )
                        VALUES (:tid, :appliedNo, :prevAppliedNo, :status, :earnAllowed, :appliedAt, :source)
                        ON CONFLICT (tenant_id, applied_no) DO NOTHING
                        """)
                .param("tid", tenantId)
                .param("appliedNo", appliedNo)
                .param("prevAppliedNo", previousAppliedNo)
                .param("status", status.name())
                .param("earnAllowed", earnAllowed)
                .param("appliedAt", Timestamp.from(appliedAt))
                .param("source", source)
                .update();
    }

    @Override
    public HistoryVerification recomputeHistoryVerification(String tenantId, @Nullable Long incompleteAfterAppliedNo) {
        Optional<TenantSnapshotRow> snapOpt = lockByTenantId(tenantId);
        if (snapOpt.isEmpty() || snapOpt.get().appliedNo() == null) {
            return new HistoryVerification(null, false);
        }
        long currentAppliedNo = Objects.requireNonNull(snapOpt.get().appliedNo());

        List<HistoryLink> links = jdbc.sql("""
                        SELECT applied_no, previous_applied_no
                        FROM tenant_status_history
                        WHERE tenant_id = :tid
                        ORDER BY applied_no ASC
                        """)
                .param("tid", tenantId)
                .query(TenantSnapshotRepositoryImpl::mapHistoryLink)
                .list();

        Long verified = null;
        for (HistoryLink link : links) {
            if (link.appliedNo() > currentAppliedNo) {
                break;
            }
            if (verified == null) {
                if (link.previousAppliedNo() == null) {
                    verified = link.appliedNo();
                } else {
                    break;
                }
            } else if (Objects.equals(link.previousAppliedNo(), verified)) {
                verified = link.appliedNo();
            } else {
                break;
            }
            if (incompleteAfterAppliedNo != null && verified >= incompleteAfterAppliedNo) {
                break;
            }
        }

        boolean gap = verified == null || verified < currentAppliedNo;
        jdbc.sql("""
                        UPDATE tenant_snapshot
                        SET verified_applied_no = :verified,
                            is_history_gap = :gap
                        WHERE tenant_id = :tid
                        """)
                .param("verified", verified)
                .param("gap", gap)
                .param("tid", tenantId)
                .update();
        return new HistoryVerification(verified, gap);
    }

    @Override
    public Optional<TenantStatusAtTime> findStatusAt(String tenantId, Instant at) {
        return jdbc.sql("""
                        SELECT applied_no, status, is_earn_allowed, applied_at
                        FROM tenant_status_history
                        WHERE tenant_id = :tid AND applied_at <= :at
                        ORDER BY applied_no DESC
                        LIMIT 1
                        """)
                .param("tid", tenantId)
                .param("at", Timestamp.from(at))
                .query(TenantSnapshotRepositoryImpl::mapStatusAtTime)
                .optional();
    }

    private static TenantSnapshotRow mapSnapshotRow(ResultSet rs, int rowNum) throws SQLException {
        String statusText = rs.getString("current_status");
        Boolean earnAllowed = (Boolean) rs.getObject("is_earn_allowed");
        Long appliedNo = (Long) rs.getObject("applied_no");
        Timestamp appliedAtTs = rs.getTimestamp("applied_at");
        Long latestChangeNo = (Long) rs.getObject("latest_change_no");
        Long verifiedAppliedNo = (Long) rs.getObject("verified_applied_no");
        Timestamp checkedAtTs = rs.getTimestamp("checked_at");
        return new TenantSnapshotRow(
                rs.getString("tenant_id"),
                statusText == null ? null : TenantStatus.valueOf(statusText),
                earnAllowed,
                appliedNo,
                appliedAtTs == null ? null : appliedAtTs.toInstant(),
                latestChangeNo,
                verifiedAppliedNo,
                rs.getBoolean("is_history_gap"),
                checkedAtTs == null ? null : checkedAtTs.toInstant());
    }

    private static HistoryLink mapHistoryLink(ResultSet rs, int rowNum) throws SQLException {
        return new HistoryLink(rs.getLong("applied_no"), (Long) rs.getObject("previous_applied_no"));
    }

    private static TenantStatusAtTime mapStatusAtTime(ResultSet rs, int rowNum) throws SQLException {
        return new TenantStatusAtTime(
                rs.getLong("applied_no"),
                TenantStatus.valueOf(rs.getString("status")),
                rs.getBoolean("is_earn_allowed"),
                rs.getTimestamp("applied_at").toInstant());
    }

    private record HistoryLink(long appliedNo, @Nullable Long previousAppliedNo) {}
}
