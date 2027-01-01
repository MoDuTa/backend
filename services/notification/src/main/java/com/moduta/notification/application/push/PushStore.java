package com.moduta.notification.application.push;

import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 공지와 전달 순으로 잠그고 발송 시도마다 최초 기기를 다시 대조한다. */
@Repository
@RequiredArgsConstructor
class PushStore {
    private final JdbcClient jdbc;

    record Candidate(
            String id, @Nullable String tenant, @Nullable String notice, boolean field) {}

    record Attempt(Candidate candidate, int number) {}

    @RequiredArgsConstructor
    static final class Target {
        final @Nullable String reason;
        final @Nullable String device;
        final @Nullable String key;
        final byte @Nullable [] cipher;
        final @Nullable String notificationId;
        final @Nullable OffsetDateTime deadline;
    }

    List<Candidate> due() {
        // 후보 조회에서는 전달을 잠그지 않는다. 삭제와 같은 순서로 잠근 후에만 선점한다.
        return jdbc.sql("""
            SELECT d.delivery_id,d.tenant_id,r.notice_id,r.source_service='FIELD_OPS'
            FROM delivery d JOIN send_request r USING(request_id)
            WHERE d.channel='PUSH' AND d.status IN ('PENDING','TEMP_FAILED')
              AND d.next_attempt_at<=statement_timestamp() AND r.tenant_id IS NOT DISTINCT FROM d.tenant_id
            ORDER BY CASE r.priority WHEN 'URGENT' THEN 0 WHEN 'NORMAL' THEN 1 ELSE 2 END,
                     d.next_attempt_at,d.delivery_id LIMIT 32
            """)
                .query((rs, n) -> new Candidate(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)))
                .list();
    }

    private boolean lockSource(Candidate c, boolean skipLocked) {
        // EV-FOP-03 수신과 같은 순서로 잠근다. 전송 중 배정이 바뀌면 옛 순서를 재예약할 수 없다.
        if (c.field()) {
            jdbc.sql("""
                SELECT f.assignment_no FROM delivery d JOIN send_request r USING(request_id)
                JOIN field_assignment f ON f.tenant_id=r.tenant_id AND f.task_id=r.business_ref AND f.driver_id=r.target_id
                WHERE d.delivery_id=? AND d.tenant_id=? AND r.tenant_id=d.tenant_id
                FOR SHARE OF f
                """).param(c.id()).param(c.tenant()).query(Long.class).optional();
        }
        if (c.notice() == null) return true;
        return jdbc.sql("SELECT notice_id FROM notice WHERE notice_id=? FOR SHARE" + (skipLocked ? " SKIP LOCKED" : ""))
                .param(c.notice())
                .query(String.class)
                .optional()
                .isPresent();
    }

    @Nullable
    Attempt claim(Candidate c) {
        if (!lockSource(c, true)) return null;
        boolean acquired = jdbc.sql("""
            SELECT d.delivery_id FROM delivery d JOIN send_request r USING(request_id)
            WHERE d.delivery_id=? AND d.tenant_id IS NOT DISTINCT FROM ? AND d.channel='PUSH'
              AND d.status IN ('PENDING','TEMP_FAILED') AND d.next_attempt_at<=clock_timestamp()
              AND r.notice_id IS NOT DISTINCT FROM ? AND r.tenant_id IS NOT DISTINCT FROM d.tenant_id
            FOR UPDATE OF d SKIP LOCKED
            """)
                .param(c.id())
                .param(c.tenant())
                .param(c.notice())
                .query(String.class)
                .optional()
                .isPresent();
        if (!acquired) return null;

        int number = jdbc.sql("SELECT coalesce(max(attempt_no),0)+1 FROM delivery_attempt WHERE delivery_id=?")
                .param(c.id())
                .query(Integer.class)
                .single();
        String reason = number > 3 ? "RETRY_LIMIT" : target(c).reason;
        String status = reason == null ? "UNKNOWN" : "SKIPPED";
        jdbc.sql("""
            UPDATE delivery SET status=?,next_attempt_at=NULL
            WHERE delivery_id=? AND tenant_id IS NOT DISTINCT FROM ?
            """).param(status).param(c.id()).param(c.tenant()).update();
        jdbc.sql("""
            INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
            VALUES (?,?,?,statement_timestamp(),clock_timestamp(),?,?)
            """)
                .param(c.id())
                .param(number)
                .param(c.tenant())
                .param(status)
                .param(reason)
                .update();
        return reason == null ? new Attempt(c, number) : null;
    }

    // 같은 SQL을 선점 시와 커밋 뒤 실제 호출 직전에 실행한다. 새 기기나 다른 세션으로 대체하지 않는다.
    Target target(Candidate c) {
        return jdbc.sql("""
            SELECT CASE
              WHEN r.target_type<>'APP' OR r.target_id IS DISTINCT FROM d.recipient_id THEN 'SCOPE_MISMATCH'
              WHEN i.notification_id IS NULL THEN 'INBOX_MISSING'
              WHEN r.source_service='FIELD_OPS' AND NOT EXISTS (
                SELECT FROM field_assignment f
                WHERE f.tenant_id=r.tenant_id AND f.task_id=r.business_ref AND f.driver_id=r.target_id
                  AND f.task_id=r.payload->>'taskId' AND f.assignment_no>0
                  AND to_jsonb(f.assignment_no)=r.payload->'assignSeq' AND f.action=r.payload->>'changeType'
                  AND ((r.kind='FOP_MANUAL_REASSIGNED' AND f.action IN ('ASSIGN','RELEASE'))
                    OR (r.kind='FOP_DESTINATION_CHANGED' AND f.action='DESTINATION')
                    OR (r.kind='FOP_URGENT_RECOVERY_ASSIGNED' AND f.action='ASSIGN'))
              ) THEN 'ASSIGNMENT_CHANGED'
              WHEN r.notice_id IS NOT NULL AND (n.status IS DISTINCT FROM 'POSTED' OR n.notice_type<>'IMPORTANT')
                THEN 'NOTICE_REMOVED'
              WHEN d.expires_at IS NULL OR r.expires_at IS NULL OR d.expires_at<=clock_timestamp()
                OR r.expires_at<=clock_timestamp() OR (n.notice_id IS NOT NULL AND
                coalesce((n.audience->>'sendValidUntil')::timestamptz,'-infinity')<=clock_timestamp()) THEN 'EXPIRED'
              WHEN EXISTS(SELECT FROM account_block WHERE account_id=d.recipient_id) THEN 'WITHDRAWN'
              WHEN nullif(btrim(d.session_id),'') IS NULL THEN 'SESSION_INFO_MISSING'
              WHEN EXISTS(SELECT FROM session_block WHERE account_id=d.recipient_id AND session_id=d.session_id)
                THEN 'SESSION_ENDED'
              WHEN p.device_id IS NULL THEN 'NOT_REGISTERED'
              WHEN p.choice<>'ON' THEN 'CHOICE_OFF'
              WHEN p.os_permission<>'GRANTED' THEN 'OS_PERMISSION_DENIED'
              WHEN g.device_id IS NULL THEN 'NOT_REGISTERED'
              WHEN g.absolute_expires_at IS NULL OR nullif(btrim(g.session_id),'') IS NULL THEN 'SESSION_INFO_MISSING'
              WHEN g.session_id<>d.session_id OR g.revision IS DISTINCT FROM d.registration_revision
                OR g.token_key IS DISTINCT FROM d.token_key OR v.is_revoked IS NOT FALSE
                OR g.revision>v.revision THEN 'REGISTRATION_REPLACED'
              WHEN g.absolute_expires_at<=clock_timestamp() THEN 'SESSION_EXPIRED'
            END AS reason,g.device_id,g.token_key,g.token_cipher,i.notification_id,
            least(d.expires_at,r.expires_at,(n.audience->>'sendValidUntil')::timestamptz,g.absolute_expires_at)
            FROM delivery d JOIN send_request r USING(request_id)
            LEFT JOIN inbox_item i ON i.request_id=r.request_id AND i.tenant_id IS NOT DISTINCT FROM d.tenant_id
            LEFT JOIN notice n ON n.notice_id=r.notice_id
            LEFT JOIN app_preference p ON p.account_id=d.recipient_id
              AND encode(sha256(convert_to(p.device_id,'UTF8')),'hex')=d.destination_key
            LEFT JOIN push_registration g ON g.device_id=p.device_id AND g.account_id=p.account_id
            LEFT JOIN device_cursor v ON v.device_id=g.device_id
            WHERE d.delivery_id=? AND d.tenant_id IS NOT DISTINCT FROM ?
              AND d.channel='PUSH' AND r.tenant_id IS NOT DISTINCT FROM d.tenant_id
            """)
                .param(c.id())
                .param(c.tenant())
                .query((rs, n) -> new Target(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getBytes(4),
                        rs.getString(5),
                        rs.getObject(6, OffsetDateTime.class)))
                .single();
    }

    boolean lockResult(Attempt a) {
        Candidate c = a.candidate();
        return lockSource(c, false)
                && jdbc.sql("""
            SELECT d.delivery_id FROM delivery d JOIN delivery_attempt a USING(delivery_id)
            WHERE d.delivery_id=? AND d.tenant_id IS NOT DISTINCT FROM ? AND a.attempt_no=?
              AND a.tenant_id IS NOT DISTINCT FROM d.tenant_id AND d.status='UNKNOWN' AND d.channel='PUSH'
              AND a.result='UNKNOWN' AND a.reason IS NULL
              AND NOT EXISTS(SELECT FROM delivery_attempt x WHERE x.delivery_id=d.delivery_id AND x.attempt_no>a.attempt_no)
            FOR UPDATE OF d
            """)
                        .param(c.id())
                        .param(c.tenant())
                        .param(a.number())
                        .query(String.class)
                        .optional()
                        .isPresent();
    }

    void finish(Attempt a, String status, @Nullable String reason, @Nullable OffsetDateTime next) {
        Candidate c = a.candidate();
        jdbc.sql("""
            UPDATE delivery SET status=?,next_attempt_at=? WHERE delivery_id=? AND tenant_id IS NOT DISTINCT FROM ?
            """).param(status).param(next).param(c.id()).param(c.tenant()).update();
        jdbc.sql("""
            UPDATE delivery_attempt SET result=?,reason=?,finished_at=clock_timestamp()
            WHERE delivery_id=? AND tenant_id IS NOT DISTINCT FROM ? AND attempt_no=?
            """)
                .param(status)
                .param(reason)
                .param(c.id())
                .param(c.tenant())
                .param(a.number())
                .update();
    }

    void unlink(Candidate c) {
        jdbc.sql("""
            DELETE FROM push_registration g USING delivery d
            WHERE d.delivery_id=? AND d.tenant_id IS NOT DISTINCT FROM ? AND g.account_id=d.recipient_id
              AND g.session_id=d.session_id AND g.revision=d.registration_revision AND g.token_key=d.token_key
              AND encode(sha256(convert_to(g.device_id,'UTF8')),'hex')=d.destination_key
            """).param(c.id()).param(c.tenant()).update();
    }
}
