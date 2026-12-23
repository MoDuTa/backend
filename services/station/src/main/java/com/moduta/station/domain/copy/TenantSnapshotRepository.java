package com.moduta.station.domain.copy;

import com.moduta.station.domain.copy.TenantSnapshot.Current;
import com.moduta.station.domain.copy.TenantSnapshot.Reservation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-12 지자체 상태·정보 변경 반영. 등록 측과 같은 한 행을 잠가 종료와 신규 저장의 순서를 정한다. */
@Repository
@RequiredArgsConstructor
public class TenantSnapshotRepository {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** F-STN-01 공개 여부를 직접 결정하지 않고 뒤늦게 온 참고값을 거르는 데만 쓴다. */
    public record StatusVersion(
            @Nullable String currentStatus,
            long appliedNo,
            long latestChangeNo,
            @Nullable OffsetDateTime scheduledAt,
            boolean needsReconciliation) {}

    public Optional<StatusVersion> statusVersion() {
        return jdbc.sql("""
                SELECT current_status, coalesce(applied_no, 0) AS applied_no,
                       coalesce(latest_change_no, 0) AS latest_change_no, scheduled_at, needs_reconciliation
                  FROM tenant_snapshot WHERE singleton_key = 1
                   AND (current_status IS NOT NULL OR needs_reconciliation)
                """).query(StatusVersion.class).optional();
    }

    private void ensureRow() {
        jdbc.sql("INSERT INTO tenant_snapshot (singleton_key) VALUES (1) ON CONFLICT DO NOTHING")
                .update();
    }

    public boolean hasVerifiedStatus() {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM tenant_snapshot
                                WHERE singleton_key = 1 AND current_status IS NOT NULL AND NOT needs_reconciliation)
                """).query(Boolean.class).single();
    }

    public long reconciliationVersion() {
        return jdbc.sql("SELECT reconciliation_version FROM tenant_snapshot WHERE singleton_key = 1")
                .query(Long.class)
                .optional()
                .orElse(0L);
    }

    /** 첫 통지가 잘못된 경우에도 한 문장으로 보류를 기록한다. */
    public void requireReconciliation() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot (singleton_key, needs_reconciliation, reconciliation_version)
                VALUES (1, true, 1)
                ON CONFLICT (singleton_key) DO UPDATE
                   SET needs_reconciliation = true,
                       reconciliation_version = tenant_snapshot.reconciliation_version + 1
                """).update();
    }

    public void completeReconciliation(long version) {
        jdbc.sql("""
                UPDATE tenant_snapshot SET needs_reconciliation = false
                 WHERE singleton_key = 1 AND reconciliation_version = :version AND needs_reconciliation
                """).param("version", version).update();
    }

    public record LockedStatus(TenantSnapshot snapshot, boolean needsReconciliation, long reconciliationVersion) {}

    public LockedStatus lockStatus() {
        ensureRow();
        return jdbc.sql("""
                SELECT current_status, current_flags, applied_no, applied_at, latest_change_no,
                       reservation_no, scheduled_status, scheduled_flags, scheduled_at, ended_at,
                       needs_reconciliation, reconciliation_version
                  FROM tenant_snapshot WHERE singleton_key = 1 FOR UPDATE
                """)
                .query((rs, row) -> new LockedStatus(
                        readStatus(rs), rs.getBoolean("needs_reconciliation"), rs.getLong("reconciliation_version")))
                .single();
    }

    private TenantSnapshot readStatus(ResultSet rs) throws SQLException {
        Timestamp endedAt = rs.getTimestamp("ended_at");
        Current current = rs.getString("current_status") == null
                ? null
                : new Current(
                        rs.getString("current_status"),
                        json.readTree(rs.getString("current_flags")),
                        rs.getLong("applied_no"),
                        rs.getTimestamp("applied_at").toInstant(),
                        endedAt == null ? null : endedAt.toInstant());
        Reservation reservation = rs.getObject("reservation_no") == null
                ? null
                : new Reservation(
                        rs.getLong("reservation_no"),
                        rs.getString("scheduled_status"),
                        json.readTree(rs.getString("scheduled_flags")),
                        rs.getTimestamp("scheduled_at").toInstant());
        return new TenantSnapshot(current, rs.getLong("latest_change_no"), reservation);
    }

    public void saveStatus(TenantSnapshot snapshot) {
        Current current = java.util.Objects.requireNonNull(snapshot.current());
        Reservation reservation = snapshot.reservation();
        // clock_timestamp()는 선행 자산 저장이 잠금을 놓은 뒤의 차단 시각이다. now()는 트랜잭션 시작 시각이다.
        jdbc.sql("""
                UPDATE tenant_snapshot
                   SET current_status = :status, current_flags = CAST(:flags AS jsonb),
                       applied_no = :applied, applied_at = :effective, latest_change_no = :latest,
                       reservation_no = :reservation, scheduled_status = :target,
                       scheduled_flags = CAST(:scheduledFlags AS jsonb), scheduled_at = :scheduled,
                       ended_at = :endTime,
                       blocked_at = CASE WHEN :status = 'ENDED' THEN clock_timestamp() END
                 WHERE singleton_key = 1
                """)
                .param("status", current.status())
                .param("flags", json.writeValueAsString(current.flags()))
                .param("applied", current.appliedNo())
                .param("effective", Timestamp.from(current.appliedAt()))
                .param("latest", snapshot.latestChangeNo())
                .param("reservation", reservation == null ? null : reservation.reservationNo())
                .param("target", reservation == null ? null : reservation.status())
                .param("scheduledFlags", reservation == null ? null : json.writeValueAsString(reservation.flags()))
                .param("scheduled", reservation == null ? null : Timestamp.from(reservation.scheduledAt()))
                .param("endTime", current.endedAt() == null ? null : Timestamp.from(current.endedAt()))
                .update();
    }

    /** 충돌은 원본을 대조한 첫 번째 트랜잭션만 통지한다. 상태 필드는 잠금 중에도 건드리지 않는다. */
    public boolean updateNameAndDetectConflict(String name, long infoChangeNo, boolean fromSource) {
        ensureRow();
        jdbc.sql("SELECT singleton_key FROM tenant_snapshot WHERE singleton_key = 1 FOR UPDATE")
                .query(Integer.class)
                .single();
        int updated =
                jdbc.sql("""
                UPDATE tenant_snapshot
                   SET region_name = :name, info_change_no = :info, is_name_conflict = false
                 WHERE singleton_key = 1 AND (info_change_no IS NULL OR info_change_no < :info)
                """).param("name", name).param("info", infoChangeNo).update();
        return fromSource
                && updated == 0
                && jdbc.sql("""
                UPDATE tenant_snapshot SET is_name_conflict = true
                 WHERE singleton_key = 1 AND info_change_no = :info
                   AND region_name <> :name AND NOT is_name_conflict
                """).param("name", name).param("info", infoChangeNo).update() == 1;
    }
}
