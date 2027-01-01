package com.moduta.tenant.domain.tenant;

import static com.moduta.tenant.domain.tenant.RentalHandoverCheck.*;

import java.sql.*;
import java.time.*;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. 실제 종료 이력의 PK는 (tenant_id, applied_no) 한 쌍에 대응한다. */
@Repository
@RequiredArgsConstructor
public class RentalHandoverChecks {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    private static final String CURRENT = """
        SELECT h.history_id AS end_id, c.*
        FROM tenant t JOIN status_history h ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
        LEFT JOIN rental_handover_check c ON c.history_id=h.history_id
          AND c.tenant_id=h.tenant_id AND c.end_applied_no=h.applied_no
        WHERE t.tenant_id=? AND h.applied_no=? AND h.operation_status='ENDED'
          AND t.operation_status='ENDED' AND t.cleanup_completed_at IS NOT NULL
          AND NOT EXISTS (SELECT FROM infrastructure_job j WHERE j.tenant_id=t.tenant_id
                           AND j.job_type='TEARDOWN' AND j.status='COMPLETED')
        """;

    public record Row(
            long historyId,
            RentalHandoverCheck check,
            @Nullable Instant startedAt,
            @Nullable Verification last) {}

    public Optional<Row> current(String id, long end, boolean lock) {
        // 잠금을 기다리는 동안 다른 Pod가 시도를 시작할 수 있어 잠근 다음 문장에서 다시 읽는다.
        if (lock
                && jdbc.sql("SELECT tenant_id FROM tenant WHERE tenant_id=? FOR UPDATE")
                        .param(id)
                        .query(String.class)
                        .optional()
                        .isEmpty()) return Optional.empty();
        return jdbc.sql(CURRENT)
                .params(id, end)
                .query((r, n) -> {
                    var status = r.getString("status") == null ? Status.ABSENT : Status.valueOf(r.getString("status"));
                    Instant checked = instant(r, "rental_checked_at");
                    Verification last = checked == null
                            ? null
                            : new Verification(
                                    r.getInt("verify_round"),
                                    r.getBoolean("is_passed"),
                                    r.getTimestamp("verified_at").toInstant(),
                                    r.getInt("source_count"),
                                    r.getInt("received_count"),
                                    r.getInt("missing_count"),
                                    r.getInt("mismatch_count"),
                                    json.readValue(r.getString("query_results"), QueryResults.class),
                                    r.getBoolean("is_switched"),
                                    instant(r, "switched_at"),
                                    instant(r, "invalidated_at"),
                                    r.getBoolean("has_linked_rides"),
                                    r.getBoolean("has_viewable_rides"));
                    return new Row(
                            r.getLong("end_id"),
                            new RentalHandoverCheck(
                                    id,
                                    end,
                                    r.getLong("attempt_no"),
                                    status,
                                    checked,
                                    status == Status.CHECKED ? last : null),
                            instant(r, "attempt_started_at"),
                            last);
                })
                .optional();
    }

    private static @Nullable Instant instant(ResultSet rs, String name) throws SQLException {
        var timestamp = rs.getTimestamp(name);
        return timestamp == null ? null : timestamp.toInstant();
    }

    public boolean claim(Row row, Instant now) {
        return jdbc.sql("""
            INSERT INTO rental_handover_check(history_id,attempt_no,attempt_started_at,status,tenant_id,end_applied_no)
            VALUES(?,?,?,'CHECKING',?,?)
            ON CONFLICT(history_id) DO UPDATE SET attempt_no=excluded.attempt_no,
                attempt_started_at=excluded.attempt_started_at,status='CHECKING'
            WHERE rental_handover_check.attempt_no=excluded.attempt_no-1
              AND rental_handover_check.tenant_id=excluded.tenant_id AND rental_handover_check.end_applied_no=excluded.end_applied_no
            """)
                        .params(
                                row.historyId(),
                                row.check().attemptNo() + 1,
                                Timestamp.from(now),
                                row.check().tenantId(),
                                row.check().endAppliedNo())
                        .update()
                == 1;
    }

    public boolean finish(Row row, Status status, @Nullable Verification v, Instant now) {
        if (v == null) {
            return jdbc.sql("""
                UPDATE rental_handover_check SET status=? WHERE history_id=? AND attempt_no=? AND status='CHECKING'
                  AND tenant_id=? AND end_applied_no=?
                """)
                            .params(
                                    status.name(),
                                    row.historyId(),
                                    row.check().attemptNo(),
                                    row.check().tenantId(),
                                    row.check().endAppliedNo())
                            .update()
                    == 1;
        }
        return jdbc.sql("""
            UPDATE rental_handover_check SET status='CHECKED', rental_checked_at=?,verify_round=?,is_passed=?,
                verified_at=?,source_count=?,received_count=?,missing_count=?,mismatch_count=?,query_results=CAST(? AS jsonb),
                is_switched=?,switched_at=?,invalidated_at=?,has_linked_rides=?,has_viewable_rides=?
            WHERE history_id=? AND attempt_no=? AND status='CHECKING'
              AND tenant_id=? AND end_applied_no=?
            """)
                        .params(
                                Timestamp.from(now),
                                v.verifyRound(),
                                v.isPassed(),
                                Timestamp.from(v.verifiedAt()),
                                v.sourceCount(),
                                v.receivedCount(),
                                v.missingCount(),
                                v.mismatchCount(),
                                json.writeValueAsString(v.queryResults()),
                                v.isSwitched())
                        .param(v.switchedAt() == null ? null : Timestamp.from(v.switchedAt()))
                        .param(v.invalidatedAt() == null ? null : Timestamp.from(v.invalidatedAt()))
                        .params(
                                v.hasLinkedRides(),
                                v.hasViewableRides(),
                                row.historyId(),
                                row.check().attemptNo(),
                                row.check().tenantId(),
                                row.check().endAppliedNo())
                        .update()
                == 1;
    }
}
