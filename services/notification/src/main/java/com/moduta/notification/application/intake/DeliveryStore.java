package com.moduta.notification.application.intake;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.notification.application.intake.ReceiveAlert.*;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 최초 기기·웹 접속별 근거만 저장하며 발송기가 이 목록을 늘리지 않는다. */
@Repository
@RequiredArgsConstructor
class DeliveryStore {
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;

    private record Candidate(
            String key,
            @Nullable String account,
            @Nullable String session,
            @Nullable Long revision,
            @Nullable String token,
            @Nullable String connection,
            @Nullable Long version,
            @Nullable String reason) {}

    void ops(String id, Request r, OffsetDateTime at) {
        save(id, r, "OPS", at, r.until(), new Candidate("ROOT", null, null, null, null, null, null, null));
    }

    void push(String id, Request r, String account, OffsetDateTime at) {
        var devices = jdbc.sql("""
            SELECT encode(sha256(convert_to(p.device_id,'UTF8')),'hex'),g.session_id,g.revision,g.token_key,
              CASE WHEN p.os_permission='DENIED' THEN 'OS_PERMISSION_DENIED'
                   WHEN p.choice<>'ON' THEN 'CHOICE_OFF'
                   WHEN p.os_permission<>'GRANTED' OR g.device_id IS NULL THEN 'NOT_REGISTERED'
                   WHEN g.session_id IS NULL OR g.absolute_expires_at IS NULL THEN 'SESSION_INFO_MISSING'
                   WHEN g.absolute_expires_at<=:at THEN 'SESSION_EXPIRED'
                   WHEN EXISTS(SELECT FROM session_block s WHERE s.account_id=p.account_id AND s.session_id=g.session_id) THEN 'SESSION_ENDED'
                   -- F-NTF-01 E3에서 유효 등록을 유지하면 마지막 설정 순서만 앞으로 간다.
                   WHEN c.is_revoked IS NOT FALSE OR g.revision>c.revision THEN 'REGISTRATION_REPLACED'
              END
            FROM app_preference p
            LEFT JOIN push_registration g ON g.account_id=p.account_id AND g.device_id=p.device_id AND g.created_at<=:at
            LEFT JOIN device_cursor c ON c.device_id=p.device_id
            WHERE p.account_id=:account AND p.created_at<=:at
            """)
                .param("at", at)
                .param("account", account)
                .query((rs, n) -> new Candidate(
                        rs.getString(1),
                        account,
                        rs.getString(2),
                        rs.getObject(3, Long.class),
                        rs.getString(4),
                        null,
                        null,
                        rs.getString(5)))
                .list();
        for (var device : devices) save(id, r, "PUSH", at, r.until(), device);
    }

    void popups(String id, Request r, Target t, OffsetDateTime at, OffsetDateTime until) {
        boolean operator = t.type().equals("WEB_OPERATOR");
        String role = operator ? "BILLING_OPERATOR" : t.id();
        var connections = jdbc.sql("""
            SELECT c.connection_id,c.account_id,c.session_id,c.login_state_version,
              CASE WHEN NOT coalesce(w.is_popup_enabled,true) THEN 'POPUP_OFF'
                   WHEN c.role_code='BILLING_OPERATOR' AND (NOT :matches OR NOT EXISTS(
                      SELECT FROM billing_assignment b WHERE b.task_id=:task AND b.tenant_id IS NOT DISTINCT FROM :tenant
                      AND b.operator_id=c.account_id AND b.assigned_state_version=c.login_state_version
                      AND b.assignment_no=:seq AND NOT b.is_pending)) THEN 'VERSION_MISMATCH'
                   WHEN :until<=:at OR :until<=clock_timestamp() THEN 'EXPIRED'
              END
            FROM web_connection c LEFT JOIN web_preference w USING(account_id)
            WHERE c.role_code=:role AND (c.role_code<>'BILLING_OPERATOR' OR c.account_id=:target)
              AND c.tenant_id IS NOT DISTINCT FROM :scope
              AND c.created_at<=:at AND c.expires_at>:at AND c.closed_at IS NULL
            ORDER BY c.connection_id FOR SHARE OF c
            """)
                .param("role", role)
                .param("target", t.id())
                .param("scope", role.startsWith("TENANT_") ? r.tenant() : null)
                .param("tenant", r.tenant())
                .param("matches", t.versionMatches())
                .param("seq", t.sequence())
                .param("task", r.business())
                .param("at", at)
                .param("until", until)
                .query((rs, n) -> new Candidate(
                        rs.getString(1),
                        rs.getString(2),
                        rs.getString(3),
                        null,
                        null,
                        rs.getString(1),
                        rs.getObject(4, Long.class),
                        rs.getString(5)))
                .list();
        for (var connection : connections) save(id, r, "POPUP", at, until, connection);
    }

    private void save(String id, Request r, String channel, OffsetDateTime at, OffsetDateTime until, Candidate c) {
        String delivery = numbers.next();
        String reason = c.reason();
        boolean pending = reason == null;
        jdbc.sql("""
            INSERT INTO delivery(delivery_id,request_id,tenant_id,channel,destination_key,recipient_id,session_id,
                        registration_revision,token_key,connection_id,login_state_version,expires_at,status,next_attempt_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """)
                .params(delivery, id)
                .param(r.tenant())
                .param(channel)
                .param(c.key())
                .param(c.account())
                .param(c.session())
                .param(c.revision())
                .param(c.token())
                .param(c.connection())
                .param(c.version())
                .param(until)
                .param(pending ? "PENDING" : "SKIPPED")
                .param(pending ? at : null)
                .update();
        if (reason != null) {
            jdbc.sql("""
                INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
                VALUES (?,1,?,?,?,'SKIPPED',?)
                """)
                    .param(delivery)
                    .param(r.tenant())
                    .params(at, at, reason)
                    .update();
        }
    }
}
