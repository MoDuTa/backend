package com.moduta.notification.application.ops;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.port.RootAlertChannel.Alert;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 운영 채널의 전송 시도를 선점하고 같은 시도의 결과만 반영한다. */
@Repository
@RequiredArgsConstructor
class RootAlertStore {
    private final JdbcClient jdbc;
    private final DatabaseTime time;

    record Candidate(String id, String tenant) {}

    record Attempt(Alert alert, int number) {}

    // 모의 채널로 검증할 두 종류만 선점한다. 같은 토픽의 다른 경보는 대기 상태를 유지한다.
    private static final String DUE = """
        FROM delivery d JOIN send_request r USING(request_id)
        WHERE d.channel='OPS' AND d.destination_key='ROOT' AND r.target_type='OPS' AND r.target_id='ROOT'
          AND d.tenant_id=r.tenant_id AND d.status IN ('PENDING','TEMP_FAILED')
          AND d.next_attempt_at<=? AND r.expires_at IS NOT NULL AND d.expires_at IS NOT NULL
          AND ((r.source_service='TENANT' AND r.kind='TNT_NAME_CONFLICT_REPEATED' AND r.priority='URGENT')
            OR (r.source_service='SETTLEMENT' AND r.kind='SET_UNCLOSED_OVERDUE' AND r.priority='NORMAL'))
        """;

    List<Candidate> due() {
        return jdbc.sql("SELECT d.delivery_id,d.tenant_id " + DUE + """
            ORDER BY CASE r.priority WHEN 'URGENT' THEN 0 ELSE 1 END,d.next_attempt_at,d.delivery_id LIMIT 32
            """)
                .param(time.now().atOffset(ZoneOffset.UTC))
                .query((rs, n) -> new Candidate(rs.getString(1), rs.getString(2)))
                .list();
    }

    Optional<Attempt> claim(Candidate candidate) {
        String id = candidate.id();
        var alert = jdbc.sql("""
            SELECT d.delivery_id,r.source_service,r.kind,r.tenant_id,r.cause_id,r.business_ref,
                   r.priority,r.payload,least(r.expires_at,d.expires_at)
            """ + DUE + " AND d.delivery_id=? AND d.tenant_id=? FOR UPDATE OF d SKIP LOCKED")
                .params(time.now().atOffset(ZoneOffset.UTC), id, candidate.tenant())
                .query((rs, n) -> new Alert(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5),
                        rs.getString(6),
                        rs.getString(7),
                        rs.getString(8),
                        rs.getObject(9, OffsetDateTime.class)))
                .optional();
        if (alert.isEmpty()) return Optional.empty();
        var target = alert.get();
        jdbc.sql("""
            UPDATE delivery SET status='UNKNOWN',next_attempt_at=NULL WHERE delivery_id=? AND tenant_id=?
            """).params(id, target.tenant()).update();
        int number = jdbc.sql("""
            INSERT INTO delivery_attempt(delivery_id,tenant_id,attempt_no,attempted_at,result)
            SELECT ?,?,coalesce(max(attempt_no),0)+1,clock_timestamp(),'UNKNOWN'
            FROM delivery_attempt WHERE delivery_id=? AND tenant_id=? RETURNING attempt_no
            """)
                .params(id, target.tenant(), id, target.tenant())
                .query(Integer.class)
                .single();
        return Optional.of(new Attempt(target, number));
    }

    void finish(Attempt attempt, String status, @Nullable String reason, @Nullable OffsetDateTime next) {
        var a = attempt.alert();
        int updated = jdbc.sql("""
            UPDATE delivery_attempt SET result=?,reason=?,finished_at=clock_timestamp()
            WHERE delivery_id=? AND tenant_id=? AND attempt_no=? AND finished_at IS NULL
            """)
                .param(status)
                .param(reason)
                .params(a.deliveryId(), a.tenant(), attempt.number())
                .update();
        if (updated == 0) return;
        jdbc.sql("""
            UPDATE delivery SET status=?,next_attempt_at=?
            WHERE delivery_id=? AND tenant_id=? AND status='UNKNOWN'
            """)
                .param(status)
                .param(next)
                .params(a.deliveryId(), a.tenant())
                .update();
    }
}
