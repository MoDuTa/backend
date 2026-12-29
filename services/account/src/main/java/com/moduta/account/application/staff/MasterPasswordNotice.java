package com.moduta.account.application.staff;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-ACC-07 비밀번호 변경, F-ACC-23 지자체 상태 변경 반영. 호출자가 지자체 행을 잠근 트랜잭션에서 EV-ACC-07을 보존한다. */
@Component
@RequiredArgsConstructor
public class MasterPasswordNotice {
    private final JdbcClient jdbc;
    private final Outbox outbox;

    private record Changed(String tenantId, String accountId, Instant changedAt) {}

    public void changed(String tenant, String master, Instant now) {
        var first = jdbc.sql("""
            SELECT pending_work->>'masterAccountId' IS NULL FROM tenant_followup
            WHERE tenant_id=? AND NOT is_ready_confirmed AND ended_at IS NULL
              AND pending_work->>'ready' IS NULL AND pending_work->>'eventId' IS NULL
            """).param(tenant).query(Boolean.class).optional();
        if (first.isEmpty()) return;
        if (first.get()) {
            send(tenant, master, now);
            return;
        }
        // 구버전 원본이 없을 때만 재발급 후 실제 변경 시각을 기록한다. 등록 대기 확인 전에는 발행하지 않는다.
        if (!preserveLegacy(tenant)) {
            jdbc.sql("""
                UPDATE tenant_followup SET pending_work=pending_work||jsonb_build_object('reconfirmedAt',?::timestamptz)
                WHERE tenant_id=? AND pending_work->>'masterAccountId'=? AND pending_work->>'changedAt' IS NOT NULL
                """).params(Timestamp.from(now), tenant, master).update();
        }
    }

    void registered(String tenant, long applied) {
        var pending = jdbc.sql("""
            SELECT pending_work->>'eventId' IS NULL FROM tenant_followup
            WHERE tenant_id=? AND applied_no=? AND NOT is_ready_confirmed AND ended_at IS NULL
              AND pending_work->>'masterAccountId' IS NOT NULL AND pending_work->>'ready' IS NULL
            """).params(tenant, applied).query(Boolean.class).optional();
        if (pending.isEmpty()) return;
        if (pending.get() && !preserveLegacy(tenant)) {
            // 재발급만 했거나 다른 MASTER이면 복구 근거가 없다. 원본이 뒤늦게 확인되면 원본이 우선한다.
            jdbc.sql("""
                SELECT a.account_id,(f.pending_work->>'reconfirmedAt')::timestamptz
                FROM tenant_followup f JOIN account a ON a.tenant_id=f.tenant_id
                    AND a.account_id=f.pending_work->>'masterAccountId'
                WHERE f.tenant_id=? AND f.pending_work->>'reconfirmedAt' IS NOT NULL
                  AND a.role_code='TENANT_MASTER' AND a.status='ACTIVE' AND NOT a.is_change_required
                FOR SHARE OF a
                """)
                    .param(tenant)
                    .query((r, n) -> new Changed(
                            tenant, r.getString(1), r.getTimestamp(2).toInstant()))
                    .optional()
                    .ifPresent(c -> send(tenant, c.accountId(), c.changedAt()));
            return;
        }
        jdbc.sql("""
            INSERT INTO outbox_event(event_id,event_type,schema_version,topic,message_key,tenant_id,
                payload,occurred_at,status,attempt_count,next_attempt_at)
            SELECT (pending_work->>'eventId')::uuid,'EV-ACC-07',1,pending_work->>'topic',tenant_id,tenant_id,
                pending_work->'payload',(pending_work->>'changedAt')::timestamptz,'PENDING',0,clock_timestamp()
            FROM tenant_followup WHERE tenant_id=? AND pending_work->>'topic' IS NOT NULL
              AND pending_work->'payload'->>'tenantId'=tenant_id
              AND pending_work->'payload'->>'accountId'=pending_work->>'masterAccountId'
            ON CONFLICT(event_id) DO NOTHING
            """).param(tenant).update();
        jdbc.sql("""
            SELECT o.event_id FROM tenant_followup f JOIN outbox_event o ON o.tenant_id=f.tenant_id
            WHERE f.tenant_id=? AND o.event_type='EV-ACC-07' AND o.message_key=f.tenant_id
              AND o.payload->>'accountId'=f.pending_work->>'masterAccountId'
              AND o.payload->>'tenantId'=f.tenant_id AND o.event_id=(f.pending_work->>'eventId')::uuid
            """).param(tenant).query(UUID.class).optional().ifPresent(outbox::resend);
    }

    private boolean preserveLegacy(String tenant) {
        var original = jdbc.sql("""
            SELECT o.event_id FROM tenant_followup f JOIN outbox_event o ON o.tenant_id=f.tenant_id
            WHERE f.tenant_id=? AND o.event_type='EV-ACC-07' AND o.message_key=f.tenant_id
              AND o.payload->>'accountId'=f.pending_work->>'masterAccountId'
              AND o.payload->>'tenantId'=f.tenant_id AND o.occurred_at=(f.pending_work->>'changedAt')::timestamptz
            FOR UPDATE OF o
            """).param(tenant).query(UUID.class).optional();
        original.ifPresent(id -> remember(tenant, id));
        return original.isPresent();
    }

    private void send(String tenant, String master, Instant at) {
        var event = OutboxEvent.of(
                        new EventType<>("EV-ACC-07", 1, Changed.class),
                        "tenant-master-password-changed",
                        tenant,
                        new Changed(tenant, master, at))
                .withTenant(new TenantId(tenant))
                .withOccurredAt(at);
        remember(tenant, outbox.add(event));
    }

    private void remember(String tenant, UUID id) {
        int saved = jdbc.sql("""
            UPDATE tenant_followup f SET pending_work=
                (coalesce(f.pending_work,'{"attempts":0}'::jsonb)-'reconfirmedAt')||
                jsonb_build_object('masterAccountId',o.payload->>'accountId','changedAt',o.occurred_at,
                    'eventId',o.event_id,'topic',o.topic,'payload',o.payload)
            FROM outbox_event o WHERE o.event_id=? AND f.tenant_id=? AND o.tenant_id=f.tenant_id
              AND f.pending_work->>'eventId' IS NULL AND NOT f.is_ready_confirmed AND f.ended_at IS NULL
            """).params(id, tenant).update();
        if (saved != 1) throw new IllegalStateException("준비 확인 대기 통지를 저장하지 못했습니다");
    }
}
