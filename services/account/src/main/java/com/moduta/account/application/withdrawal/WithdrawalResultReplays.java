package com.moduta.account.application.withdrawal;

import com.moduta.account.config.WithdrawalReplaySettings;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-ACC-26 시민 탈퇴 결과 재확인 4단계. 최초 발행과 함께 남긴 원본에서만 복구한다. */
@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(WithdrawalReplaySettings.class)
@Slf4j
class WithdrawalResultReplays {
    private static final int LAST_ROUND = 9;
    private static final int PAGE_SIZE = 100;
    private final WithdrawalReplaySettings settings;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final DatabaseTime time;
    private final JsonMapper json;
    private final Outbox outbox;

    void capture(String id, UUID event) {
        if (!settings.captureEnabled()) return;
        int rows = jdbc.sql("""
                INSERT INTO withdrawal_result_replay(withdrawal_id,event_type,occurred_at,payload,next_replay_at)
                SELECT ?,event_type,occurred_at,payload,occurred_at + interval '10 minutes'
                FROM outbox_event WHERE event_id=? AND tenant_id IS NULL AND schema_version=1
                """).params(id, event).update();
        if (rows != 1) throw new IllegalStateException("탈퇴 결과 원본 누락");
    }

    void captureRegion(String id, String tenant, UUID event) {
        if (!settings.captureEnabled()) return;
        int rows = jdbc.sql("""
                INSERT INTO withdrawal_replay_region(withdrawal_id,tenant_id,account_request_ids)
                SELECT ?,tenant_id,payload->'accountRequestIds' FROM outbox_event
                WHERE event_id=? AND tenant_id=? AND event_type='EV-ACC-04' AND schema_version=1
                  AND payload->>'withdrawalRequestId'=?
                """).params(id, event, tenant, id).update();
        if (rows != 1) throw new IllegalStateException("탈퇴 확정 지역 원본 누락");
    }

    private record Due(String id, Instant occurredAt, int lastRound, Instant nextReplayAt) {}

    void replayDue() {
        if (!settings.captureEnabled() || !settings.dispatchEnabled()) return;
        Instant cutoff = time.now();
        // 한 요청이 계속 실패해도 뒤의 요청과 다음 회차를 막지 않는다.
        var page = due(cutoff, null);
        while (!page.isEmpty()) {
            for (Due due : page) {
                String previous = MDC.get(LogContext.BUSINESS_ID);
                try {
                    LogContext.businessId(due.id());
                    tx.executeWithoutResult(s -> replay(due, cutoff));
                } catch (RuntimeException failure) {
                    log.warn(
                            "탈퇴 결과 재전송을 다음 점검에서 다시 시도합니다. ({})",
                            failure.getClass().getSimpleName());
                } finally {
                    LogContext.put(LogContext.BUSINESS_ID, previous);
                }
            }
            if (page.size() < PAGE_SIZE) break;
            page = due(cutoff, page.getLast());
        }
    }

    private List<Due> due(Instant cutoff, @Nullable Due after) {
        String cursor = after == null ? "" : " AND (next_replay_at,withdrawal_id) > (?,?)";
        var query = jdbc.sql("""
                SELECT withdrawal_id,occurred_at,last_round,next_replay_at
                FROM withdrawal_result_replay WHERE next_replay_at<=?
                """ + cursor + " ORDER BY next_replay_at,withdrawal_id LIMIT ?")
                .param(Timestamp.from(cutoff));
        if (after != null) query.params(Timestamp.from(after.nextReplayAt()), after.id());
        return query.param(PAGE_SIZE)
                .query((r, n) -> new Due(
                        r.getString(1),
                        r.getTimestamp(2).toInstant(),
                        r.getInt(3),
                        r.getTimestamp(4).toInstant()))
                .list();
    }

    private static Instant scheduled(Instant completed, int round) {
        return completed.plus(Duration.ofHours(1)).plus(Duration.ofDays(round - 2L));
    }

    private record Original(String type, ObjectNode payload) {}

    private void replay(Due due, Instant cutoff) {
        int round = due.lastRound() + 1;
        while (round < LAST_ROUND && !scheduled(due.occurredAt(), round + 1).isAfter(cutoff)) round++;
        // 다른 작업기가 먼저 같은 회차를 커밋하면 원본을 받지 못한다. 발행 실패 시 회차도 되돌린다.
        var claimed = jdbc.sql("""
                UPDATE withdrawal_result_replay SET last_round=?,next_replay_at=?
                WHERE withdrawal_id=? AND last_round=? AND next_replay_at<=?
                RETURNING event_type,payload
                """)
                .param(round)
                .param(round == LAST_ROUND ? null : Timestamp.from(scheduled(due.occurredAt(), round + 1)))
                .params(due.id(), due.lastRound(), Timestamp.from(cutoff))
                .query((r, n) -> new Original(r.getString(1), json.readValue(r.getString(2), ObjectNode.class)))
                .optional();
        if (claimed.isEmpty()) return;
        Original original = claimed.get();
        boolean confirmed = original.type().equals("EV-ACC-04");
        var type = new EventType<>(original.type(), 1, ObjectNode.class);
        String owner = original.payload().path("userId").asString();
        outbox.add(OutboxEvent.of(
                        type, confirmed ? "withdrawal-confirmed" : "withdrawal-canceled", owner, original.payload())
                .withOccurredAt(due.occurredAt()));
        if (!confirmed) return;
        var regions = jdbc.sql("""
                SELECT tenant_id,account_request_ids FROM withdrawal_replay_region
                WHERE withdrawal_id=? ORDER BY tenant_id
                """)
                .param(due.id())
                .query((r, n) -> {
                    var tenant = new TenantId(r.getString(1));
                    var payload = original.payload().deepCopy();
                    payload.set("accountRequestIds", json.readTree(r.getString(2)));
                    return OutboxEvent.of(type, "withdrawal-confirmed-region-" + tenant.value(), owner, payload)
                            .withTenant(tenant)
                            .withOccurredAt(due.occurredAt());
                })
                .list();
        regions.forEach(outbox::add);
    }
}
