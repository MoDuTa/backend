package com.moduta.policy.application.notice;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-POL-05·07·08·16 공지 요청. 최초 요청과 재요청 모두 변경 당시의 문서 버전을 사용한다. */
@Component
@RequiredArgsConstructor
public class NoticeRequests {
    static final Duration RETRY_INTERVAL = Duration.ofMinutes(1);
    private static final EventType<Notice> REQUEST = new EventType<>("EV-POL-04", 1, Notice.class);
    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final DatabaseTime databaseTime;

    public void request(
            String changeId,
            @Nullable String tenantId,
            String reservationId,
            String versionId,
            long changeNo,
            String action) {
        var now = databaseTime.now();
        jdbc.sql("""
                INSERT INTO notice_dispatch
                    (change_id, tenant_id, reservation_id, version_id, change_no, action, first_requested_at, next_attempt_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """)
                .param(changeId)
                .param(tenantId)
                .param(reservationId)
                .param(versionId)
                .param(changeNo)
                .param(action)
                .param(Timestamp.from(now))
                .param(Timestamp.from(now.plus(RETRY_INTERVAL)))
                .update();
        enqueue(changeId, tenantId);
    }

    void enqueue(String changeId, @Nullable String tenantId) {
        // 발송 완료된 아웃박스는 정리될 수 있다. 취소된 버전도 원장에 남은 작업 그대로 보낸다.
        var row = jdbc.sql("""
                SELECT n.reservation_id, n.version_id, n.change_no, n.action, n.first_requested_at,
                       d.document_type, d.previous_version_id, d.change_kind, d.effective_at, d.summary,
                       t.tenant_name, c.action AS change_action
                FROM notice_dispatch n
                JOIN document_version d ON d.version_id = n.version_id AND d.tenant_id IS NOT DISTINCT FROM n.tenant_id
                JOIN policy_change c ON c.change_id = n.change_id AND c.tenant_id IS NOT DISTINCT FROM n.tenant_id
                LEFT JOIN tenant_snapshot t ON t.tenant_id = n.tenant_id
                WHERE n.change_id = ? AND n.tenant_id IS NOT DISTINCT FROM ? AND n.completed_at IS NULL
                """)
                .param(changeId)
                .param(tenantId)
                .query((rs, i) -> {
                    String action = rs.getString("action");
                    boolean remove = "REMOVE".equals(action);
                    String version = rs.getString("version_id");
                    Instant effective = rs.getTimestamp("effective_at").toInstant();
                    String when =
                            DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(effective.atOffset(ZoneOffset.ofHours(9)));
                    String reason = "TERMINATE".equals(rs.getString("change_action")) ? "TENANT_ENDED" : "CANCELLED";
                    var notice = new Notice(
                            rs.getString("document_type"),
                            tenantId,
                            rs.getString("tenant_name"),
                            rs.getString("reservation_id"),
                            version,
                            rs.getLong("change_no"),
                            action,
                            "REPLACE".equals(action) ? rs.getString("previous_version_id") : null,
                            remove ? null : when,
                            remove ? null : rs.getString("change_kind"),
                            remove ? null : rs.getString("summary"),
                            remove ? null : "/policy/documents/" + version,
                            remove ? reason : null);
                    return OutboxEvent.of(REQUEST, "notice-requested", tenantId == null ? "TERMS" : tenantId, notice)
                            .withOccurredAt(
                                    rs.getTimestamp("first_requested_at").toInstant());
                })
                .single();
        outbox.add(tenantId == null ? row : row.withTenant(new TenantId(tenantId)));
    }

    private record Notice(
            String documentType,
            @Nullable String tenantId,
            @Nullable String tenantName,
            String reservationId,
            String versionId,
            long changeNo,
            String noticeAction,
            @Nullable String previousVersionId,
            @Nullable String effectiveAt,
            @Nullable String changeKind,
            @Nullable String summary,
            @Nullable String documentRef,
            @Nullable String removeReason) {}
}
