package com.moduta.notification.application.popup;

import com.moduta.notification.application.popup.dto.WebConnectionCommand;
import com.moduta.notification.application.popup.dto.WebConnectionResult.Popup;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 최초 접속에 배정된 전달 건만 가져온다. */
@Repository
@RequiredArgsConstructor
class PopupStore {
    private final JdbcClient jdbc;

    // 등록·조회 때 같은 계정과 관할의 끝난 접속도 정리한다. 설정·배정 변경이 잠근 건은 기다리지 않는다.
    List<Popup> claim(WebConnectionCommand command, boolean enabled) {
        return jdbc.sql("""
WITH pending AS MATERIALIZED (
    SELECT d.delivery_id FROM delivery d JOIN web_connection c USING(connection_id)
    WHERE c.account_id=:account AND c.tenant_id IS NOT DISTINCT FROM :tenant
      AND (c.connection_id=:connection OR c.closed_at IS NOT NULL OR c.expires_at<=clock_timestamp())
      AND d.channel='POPUP' AND d.status IN ('PENDING','TEMP_FAILED')
    FOR UPDATE OF c,d SKIP LOCKED
), checked AS MATERIALIZED (
    SELECT d.delivery_id,d.tenant_id,i.notification_id,r.source_service,r.kind,i.title,i.body,r.priority,i.received_at,
           d.next_attempt_at,d.status,
           CASE
             WHEN c.connection_id IS DISTINCT FROM :connection OR c.closed_at IS NOT NULL
               OR c.expires_at<=clock_timestamp() OR i.received_at<c.created_at
               THEN 'CONNECTION_CLOSED'
             WHEN NOT :enabled OR EXISTS (SELECT FROM web_preference w WHERE w.account_id=c.account_id AND NOT w.is_popup_enabled)
               THEN 'POPUP_OFF'
             WHEN d.expires_at<=clock_timestamp() OR r.expires_at<=clock_timestamp() THEN 'EXPIRED'
             WHEN r.notice_id IS NOT NULL OR r.kind='NTF_IMPORTANT_NOTICE' THEN 'IMPORTANT_NOTICE'
             WHEN i.notification_id IS NULL OR i.tenant_id IS DISTINCT FROM d.tenant_id
               OR d.tenant_id IS DISTINCT FROM r.tenant_id OR d.recipient_id<>c.account_id OR d.session_id<>c.session_id
               OR (c.tenant_id IS NOT NULL AND c.tenant_id IS DISTINCT FROM r.tenant_id)
               OR (r.target_type='WEB_ROLE' AND (c.role_code<>r.target_id OR c.role_code='BILLING_OPERATOR'))
               OR r.target_type NOT IN ('WEB_ROLE','WEB_OPERATOR') THEN 'SCOPE_MISMATCH'
             WHEN d.login_state_version IS DISTINCT FROM c.login_state_version THEN 'VERSION_MISMATCH'
             WHEN r.target_type='WEB_OPERATOR' AND (c.role_code<>'BILLING_OPERATOR' OR r.target_id<>c.account_id
               OR i.marked_at IS NOT NULL OR NOT EXISTS (
                 SELECT FROM billing_assignment b WHERE b.task_id=r.business_ref
                   AND b.tenant_id IS NOT DISTINCT FROM r.tenant_id AND b.assignment_no=r.assignment_no
                   AND b.operator_id=c.account_id AND NOT b.is_pending)) THEN 'ASSIGNMENT_CHANGED'
             WHEN r.target_type='WEB_OPERATOR' AND NOT operator_popup_allowed(
               d.delivery_id,c.connection_id,c.session_id,c.login_state_version) THEN 'VERSION_MISMATCH'
           END reason
    FROM pending p JOIN delivery d USING(delivery_id) JOIN web_connection c USING(connection_id)
    JOIN send_request r ON r.request_id=d.request_id
    LEFT JOIN inbox_item i ON i.request_id=r.request_id
), changed AS (
    UPDATE delivery d SET status=CASE WHEN x.reason IS NULL THEN 'UNKNOWN' ELSE 'SKIPPED' END,next_attempt_at=NULL
    FROM checked x WHERE d.delivery_id=x.delivery_id AND d.status IN ('PENDING','TEMP_FAILED')
      AND (x.reason IS NOT NULL OR x.next_attempt_at<=clock_timestamp()
           OR (x.status='PENDING' AND x.next_attempt_at IS NULL))
    RETURNING d.delivery_id,d.tenant_id,d.status,x.reason
), attempts AS (
    INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
    SELECT d.delivery_id,coalesce((SELECT max(attempt_no) FROM delivery_attempt WHERE delivery_id=d.delivery_id),0)+1,
           d.tenant_id,statement_timestamp(),clock_timestamp(),d.status,d.reason
    FROM changed d
    RETURNING delivery_id,result
)
SELECT x.* FROM checked x JOIN attempts a USING(delivery_id)
WHERE a.result='UNKNOWN' ORDER BY x.received_at,x.notification_id
""")
                .param("account", command.getAccountId())
                .param("tenant", command.getTenantId())
                .param("connection", command.getConnectionId())
                .param("enabled", enabled)
                .query((r, n) -> Popup.builder()
                        .deliveryId(r.getString("delivery_id"))
                        .notificationId(r.getString("notification_id"))
                        .sourceService(r.getString("source_service"))
                        .kind(r.getString("kind"))
                        .title(r.getString("title"))
                        .body(r.getString("body"))
                        .priority(r.getString("priority"))
                        .tenantId(r.getString("tenant_id"))
                        .receivedAt(r.getObject("received_at", OffsetDateTime.class)
                                .withOffsetSameInstant(ZoneOffset.ofHours(9)))
                        .build())
                .list();
    }
}
