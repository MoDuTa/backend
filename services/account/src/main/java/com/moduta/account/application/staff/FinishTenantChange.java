package com.moduta.account.application.staff;

import com.moduta.account.application.port.SessionReplica;
import com.moduta.account.application.session.SessionTermination;
import com.moduta.account.domain.*;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import com.moduta.common.persistence.DatabaseTime;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-23 지자체 상태 변경 반영. 계정 하나마다 독립적으로 중지·세션 종료·통지를 확정한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class FinishTenantChange {
    private final JdbcClient jdbc;
    private final SessionStore sessions;
    private final SessionSyncStore sync;
    private final SessionReplica cache;
    private final SessionTermination termination;
    private final TransactionTemplate tx;
    private final StaffEvents events;
    private final DatabaseTime time;
    private final Outbox outbox;
    private static final String REMAINING = """
            FROM account WHERE tenant_id=? AND role_code IN ('TENANT_MASTER','TENANT_GENERAL','DRIVER')
            AND stop_reason IS DISTINCT FROM 'TERMINATED'
            """;

    public void execute(String tenant, boolean manual) {
        if (manual) {
            if (jdbc.sql("""
                UPDATE tenant_followup SET pending_work=pending_work-'manualRetryNo'
                WHERE tenant_id=? AND ended_at IS NOT NULL AND pending_work->>'closing'='true'
                  AND pending_work->>'alerted'='true' AND (pending_work->>'attempts')::int>=10
                  AND pending_work->>'manualRetryNo'=applied_no::text
                """).param(tenant).update() == 0) return;
        } else {
            var closing = jdbc.sql("""
            SELECT ended_at IS NOT NULL FROM tenant_followup WHERE tenant_id=? AND pending_work->>'alerted' IS NULL AND
            (pending_work->>'ready'='true' OR pending_work->>'closing'='true')
            """).param(tenant).query(Boolean.class).optional();
            if (closing.isEmpty()) return;
            if (!closing.get()) {
                confirmReady(tenant);
                return;
            }
        }
        for (var id : jdbc.sql("SELECT account_id " + REMAINING + " ORDER BY account_id")
                .param(tenant)
                .query(String.class)
                .list()) {
            try {
                stop(tenant, id);
            } catch (RuntimeException e) {
                log.warn("지자체 종료 미완료 계정을 다음 복구에서 다시 확인합니다. 지자체={}", tenant);
            }
        }
        tx.executeWithoutResult(status -> complete(tenant));
    }

    // B.1 세션을 바꾸기 전에 Redis에 원본 확인을 표시한다. 교체 중이면 새 세션으로 다시 시도한다.
    private void confirmReady(String tenant) {
        var current = master(tenant, false);
        if (current.isPresent() && current.get().sessionId() != null) {
            var state = current.get();
            if (!cache.prepare(state.accountId(), state.recordNo() + 1)) return;
        }
        tx.executeWithoutResult(status -> {
            if (jdbc.sql("""
                           SELECT tenant_id FROM tenant_followup WHERE tenant_id=? AND ended_at IS NULL
                           AND NOT is_ready_confirmed AND pending_work->>'ready'='true' FOR UPDATE
                           """).param(tenant).query(String.class).optional().isEmpty()) return;
            var locked = master(tenant, true);
            if (!locked.equals(current)) return;
            locked.filter(state -> state.sessionId() != null).ifPresent(state -> {
                if (!sessions.promote(state, state.recordNo(), time.now()))
                    throw AccountError.ACC_SESSION_SYNC_FAILED.failure();
            });
            jdbc.sql("UPDATE tenant_followup SET is_ready_confirmed=true,pending_work=NULL WHERE tenant_id=?")
                    .param(tenant)
                    .update();
        });
        current.filter(state -> state.sessionId() != null).ifPresent(state -> publish(state.accountId()));
    }

    private Optional<SessionState> master(String tenant, boolean lock) {
        return jdbc.sql("""
                       SELECT account_id FROM account WHERE tenant_id=? AND role_code='TENANT_MASTER'
                        AND status='ACTIVE' AND NOT is_change_required
                       """ + (lock ? " FOR UPDATE" : ""))
                .param(tenant)
                .query(String.class)
                .optional()
                .flatMap(id -> sessions.find(id, lock));
    }

    private void stop(String tenant, String id) {
        var before = sessions.find(id, false).orElseThrow();
        if (!tenant.equals(before.tenantId())) return;
        if (before.sessionId() != null) {
            try {
                if (!cache.prepare(id, before.recordNo() + 1)) {
                    publish(id);
                    return;
                }
            } catch (org.springframework.dao.DataAccessException e) {
                // 원본은 이미 종료 상태다. 사본 쓰기도 실패하면 DB의 RESTRICT 작업이 남는다.
                publish(id);
                return;
            }
        }
        tx.executeWithoutResult(status -> {
            var ended = jdbc.sql(
                            "SELECT ended_at FROM tenant_followup WHERE tenant_id=? AND ended_at IS NOT NULL FOR SHARE")
                    .param(tenant)
                    .query(OffsetDateTime.class)
                    .single();
            var state = sessions.find(id, true).orElseThrow();
            if (state.recordNo() != before.recordNo() || !tenant.equals(state.tenantId())) return;
            var now = time.now();
            if (jdbc.sql("""
            UPDATE account SET status='STOPPED',stop_reason='TERMINATED',state_version=state_version+1
            WHERE tenant_id=? AND account_id=? AND stop_reason IS DISTINCT FROM 'TERMINATED'
            """).params(tenant, id).update() == 0) return;
            if ("DRIVER".equals(state.roleCode())) {
                jdbc.sql("""
            UPDATE driver_stop_request SET status='CONFIRMED',confirmed_reason=CASE WHEN status='PENDING' THEN 'TERMINATED' ELSE 'ADMIN' END,
            next_check_at=NULL,claim_id=NULL,claim_until=NULL
            WHERE tenant_id=? AND driver_id=? AND (status='PENDING' OR status='CONFIRMED' AND confirmed_reason IS NULL)
            """).params(tenant, id).update();
            }
            if (state.sessionId() != null) {
                if (!sessions.revoke(state, now.plusSeconds(1), now))
                    throw AccountError.ACC_SESSION_SYNC_FAILED.failure();
                termination.ended(state, now, "TENANT_ENDED");
            }
            events.terminated(id, state.roleCode(), tenant, now);
            jdbc.sql("UPDATE staff_contact SET ended_at=? WHERE tenant_id=? AND account_id=? AND ended_at IS NULL")
                    .params(ended, tenant, id)
                    .update();
        });
        if (before.sessionId() != null) publish(id);
    }

    private void publish(String id) {
        try {
            var state = sessions.find(id, false).orElseThrow();
            var now = time.now();
            if (cache.publish(state.current(now)) != SessionReplica.Write.NEWER)
                sync.applied(id, state.recordNo(), now);
        } catch (org.springframework.dao.DataAccessException e) {
            log.warn("세션 동기화 작업에서 다시 반영합니다.");
        }
    }

    private record Alert(
            String alertType,
            String target,
            Instant occurredAt,
            Instant validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, Object> params) {}

    private void complete(String tenant) {
        var change = jdbc.sql("""
            SELECT applied_no FROM tenant_followup WHERE tenant_id=? AND pending_work->>'closing'='true' FOR UPDATE
            """).param(tenant).query(Long.class).optional();
        if (change.isEmpty()) return;
        var remaining = jdbc.sql("SELECT count(*) " + REMAINING)
                .param(tenant)
                .query(Integer.class)
                .single();
        if (remaining == 0) {
            jdbc.sql("UPDATE tenant_followup SET pending_work=NULL WHERE tenant_id=?")
                    .param(tenant)
                    .update();
        } else if (jdbc.sql("""
            UPDATE tenant_followup SET pending_work=pending_work||'{"alerted":true}'::jsonb
            WHERE tenant_id=? AND (pending_work->>'attempts')::int>=10 AND pending_work->>'alerted' IS NULL
            """).param(tenant).update() == 1) {
            var cause = tenant + ":" + change.get();
            var now = time.now();
            var alert = new Alert(
                    "ACC_TENANT_FOLLOWUP_FAILED",
                    "ROOT",
                    now,
                    now.plusSeconds(86400),
                    "URGENT",
                    cause,
                    cause,
                    Map.of("tenantId", tenant, "changeNo", change.get(), "pendingCount", remaining));
            outbox.add(OutboxEvent.of(new EventType<>("EV-COM-01", 1, Alert.class), "ops-alert-requested", cause, alert)
                    .withTenant(new TenantId(tenant))
                    .withOccurredAt(now));
        }
    }
}
