package com.moduta.report.domain.copy;

import com.moduta.common.tenant.TenantStatus;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-RPT-08 TenantSnapshotRepositoryCustom 구현체. */
@RequiredArgsConstructor
public class TenantSnapshotRepositoryCustomImpl implements TenantSnapshotRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(
            TenantStatus currentStatus,
            long appliedNo,
            Instant appliedAt,
            Instant reflectedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt) {
        return jdbc.sql("""
                INSERT INTO tenant_snapshot (
                    singleton_id,
                    current_status,
                    applied_no,
                    applied_at,
                    reflected_at,
                    latest_change_no,
                    reservation_no,
                    scheduled_status,
                    scheduled_at,
                    is_recheck_needed
                )
                VALUES (
                    1,
                    :currentStatus,
                    :appliedNo,
                    :appliedAt,
                    :reflectedAt,
                    :latestChangeNo,
                    :reservationNo,
                    :scheduledStatus,
                    :scheduledAt,
                    false
                )
                ON CONFLICT (singleton_id) DO NOTHING
                """)
                .param("currentStatus", currentStatus.name())
                .param("appliedNo", appliedNo)
                .param("appliedAt", Timestamp.from(appliedAt))
                .param("reflectedAt", Timestamp.from(reflectedAt))
                .param("latestChangeNo", latestChangeNo)
                .param("reservationNo", reservationNo, Types.BIGINT)
                .param("scheduledStatus", scheduledStatus == null ? null : scheduledStatus.name(), Types.VARCHAR)
                .param("scheduledAt", scheduledAt == null ? null : Timestamp.from(scheduledAt), Types.TIMESTAMP)
                .update();
    }

    @Override
    public int updateCurrentStatusIfNewer(
            TenantStatus currentStatus, long appliedNo, Instant appliedAt, Instant reflectedAt) {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET current_status = :currentStatus,
                       applied_no = :appliedNo,
                       applied_at = :appliedAt,
                       reflected_at = :reflectedAt
                 WHERE singleton_id = 1
                   AND applied_no < :appliedNo
                """)
                .param("currentStatus", currentStatus.name())
                .param("appliedNo", appliedNo)
                .param("appliedAt", Timestamp.from(appliedAt))
                .param("reflectedAt", Timestamp.from(reflectedAt))
                .update();
    }

    @Override
    public int updateScheduleIfNewer(
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt) {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET latest_change_no = :latestChangeNo,
                       reservation_no = :reservationNo,
                       scheduled_status = :scheduledStatus,
                       scheduled_at = :scheduledAt
                 WHERE singleton_id = 1
                   AND latest_change_no < :latestChangeNo
                """)
                .param("latestChangeNo", latestChangeNo)
                .param("reservationNo", reservationNo, Types.BIGINT)
                .param("scheduledStatus", scheduledStatus == null ? null : scheduledStatus.name(), Types.VARCHAR)
                .param("scheduledAt", scheduledAt == null ? null : Timestamp.from(scheduledAt), Types.TIMESTAMP)
                .update();
    }

    @Override
    public int markRecheckNeededIfPresent() {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET is_recheck_needed = true
                 WHERE singleton_id = 1
                """).update();
    }

    @Override
    public int clearRecheckNeededIfPresent() {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET is_recheck_needed = false
                 WHERE singleton_id = 1
                """).update();
    }
}
