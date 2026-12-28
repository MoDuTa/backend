package com.moduta.policy.application.operating;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.policy.application.notice.NoticeRequests;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-POL-16 지자체 변경 반영과 정기 대조. 지자체 잠금 안에서 미처리 예약만 시행 순으로 취소한다. */
@Component
@RequiredArgsConstructor
class TerminateReservations {
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final OperatingEvents events;
    private final NoticeRequests notices;

    void cancel(String id, OffsetDateTime end, OffsetDateTime now) {
        record Target(String version, String reservation, OffsetDateTime effective) {}
        var targets = jdbc.sql("""
                WITH cancelled AS (
                    UPDATE document_version SET recorded_status='CANCELLED', cancelled_at=?, cancel_reason='TERMINATE'
                    WHERE tenant_id=? AND reservation_id IS NOT NULL AND cancelled_at IS NULL AND effective_at>=?
                    RETURNING version_id,reservation_id,effective_at
                )
                SELECT * FROM cancelled ORDER BY effective_at
                """)
                .params(now, id, end)
                .query((r, n) -> new Target(r.getString(1), r.getString(2), r.getObject(3, OffsetDateTime.class)))
                .list();
        long last = jdbc.sql("SELECT coalesce(max(change_no),0) FROM policy_change WHERE tenant_id=?")
                .param(id)
                .query(Long.class)
                .single();
        for (var target : targets) {
            String change = numbers.next();
            long number = ++last;
            jdbc.sql("""
                    INSERT INTO policy_change(change_id,tenant_id,version_id,change_no,action)
                    VALUES (?,?,?,?,'TERMINATE')
                    """).params(change, id, target.version(), number).update();
            events.cancelled(id, number, target.version(), target.reservation(), target.effective(), now, null, end);
            notices.request(change, id, target.reservation(), target.version(), number, "REMOVE");
        }
    }
}
