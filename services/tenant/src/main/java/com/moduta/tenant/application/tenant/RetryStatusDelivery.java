package com.moduta.tenant.application.tenant;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-20 지역 대여 사본 저장 확인 E2. 발송기 재시도와 저장 회신 재요청을 구분한다. */
@Service
@RequiredArgsConstructor
public class RetryStatusDelivery {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final Outbox outbox;
    private final TenantTransitions transitions;

    @Value("${moduta.tenant.delivery-retry-interval}")
    private Duration interval;

    @Value("${moduta.tenant.delivery-alert-delay}")
    private Duration delay;

    private record Delivery(
            String id,
            long number,
            UUID event,
            String type,
            @Nullable Instant effective,
            @Nullable Instant first,
            @Nullable String state,
            int attempts,
            boolean alerted,
            @Nullable Instant next) {}

    private static final String SELECT = """
            SELECT a.tenant_id,a.change_no,a.event_id,a.attempt_count,a.alerted_at,a.next_attempt_at,
                CASE WHEN h.operation_type IN ('PREPARE','ACCEPT') THEN 'APPLY' ELSE h.operation_type END AS kind,
                r.effective_at,coalesce(a.first_sent_at,o.sent_at) AS first_sent,o.status
            FROM status_delivery_ack a JOIN operation_history h USING(tenant_id,change_no)
            LEFT JOIN status_reservation r ON r.tenant_id=a.tenant_id AND r.reservation_no=a.change_no AND r.status IN ('RESERVED','APPLIED')
            LEFT JOIN outbox_event o ON o.event_id=a.event_id AND o.tenant_id=a.tenant_id AND o.event_type='EV-TNT-02'
            WHERE a.ack_at IS NULL
            """;

    Optional<Instant> beforeConfirmation(String id, long number) {
        return jdbc.sql(SELECT + " AND a.tenant_id=? AND a.change_no=? FOR UPDATE OF a")
                .params(id, number)
                .query(ROW)
                .optional()
                .map(row -> {
                    Instant now = time.now();
                    process(row, now, true);
                    return now;
                });
    }

    @Transactional
    public void execute() {
        // SKIP LOCKED로 대기 중인 행은 건너뛰고 이번 점검의 기준 시각을 그대로 쓴다.
        Instant now = time.now();
        var rows = jdbc.sql(SELECT + """
            AND (a.next_attempt_at<=:now OR (a.alerted_at IS NULL AND
                (o.status IS NULL OR o.status='FAILED' OR r.effective_at<=:now OR
                (r.effective_at IS NULL AND coalesce(a.first_sent_at,o.sent_at)<=:late))))
            ORDER BY a.next_attempt_at,a.tenant_id,a.change_no LIMIT 100 FOR UPDATE OF a SKIP LOCKED
            """)
                .param("now", Timestamp.from(now))
                .param("late", Timestamp.from(now.minus(delay)))
                .query(ROW)
                .list();
        for (var row : rows) process(row, now, false);
    }

    private static final org.springframework.jdbc.core.RowMapper<Delivery> ROW = (r, n) -> new Delivery(
            r.getString(1),
            r.getLong(2),
            r.getObject(3, UUID.class),
            r.getString("kind"),
            instant(r.getTimestamp("effective_at")),
            instant(r.getTimestamp("first_sent")),
            r.getString("status"),
            r.getInt("attempt_count"),
            r.getTimestamp("alerted_at") != null,
            instant(r.getTimestamp("next_attempt_at")));

    private static @Nullable Instant instant(@Nullable Timestamp stamp) {
        return stamp == null ? null : stamp.toInstant();
    }

    private void process(Delivery row, Instant now, boolean received) {
        boolean failed = row.state == null || row.state.equals("FAILED");
        var deadline = row.effective != null ? row.effective : row.first == null ? null : row.first.plus(delay);
        boolean alert = !row.alerted && (failed || (deadline != null && !deadline.isAfter(now)));
        if (received && !alert) return;
        boolean due = !received && row.next != null && !row.next.isAfter(now);
        int attempts = row.attempts;
        if (due && "SENT".equals(row.state) && outbox.resend(row.event)) attempts++;
        if (alert) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("tenantId", row.id);
            params.put("changeNo", row.number);
            params.put("changeType", row.type);
            params.put(
                    "effectiveAt",
                    row.effective == null
                            ? tools.jackson.databind.node.NullNode.getInstance()
                            : row.effective.atOffset(ZoneOffset.ofHours(9)));
            params.put("attemptCount", attempts);
            transitions.warn(row.id, "TNT_COPY_ACK_MISSING", row.id + ":" + row.number, params);
        }
        jdbc.sql("""
            UPDATE status_delivery_ack SET first_sent_at=coalesce(first_sent_at,?),attempt_count=?,next_attempt_at=?,
              alerted_at=CASE WHEN ? THEN ? ELSE alerted_at END
            WHERE tenant_id=? AND change_no=? AND ack_at IS NULL
            """)
                .param(row.first == null ? null : Timestamp.from(row.first))
                .params(
                        attempts,
                        Timestamp.from(due || row.next == null ? now.plus(interval) : row.next),
                        alert,
                        Timestamp.from(now),
                        row.id,
                        row.number)
                .update();
    }
}
