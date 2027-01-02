package com.moduta.account.application.withdrawal;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.*;

/** F-ACC-09 시민 회원 탈퇴, F-ACC-26 시민 탈퇴 결과 재확인. 최초 원본과 같은 트랜잭션에서만 발행한다. */
@Component
@RequiredArgsConstructor
class WithdrawalEvents {
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final WithdrawalResultReplays replays;

    record Canceled(String userId, String withdrawalRequestId) {}

    record Confirmed(String userId, String withdrawalRequestId, Instant confirmedAt) {}

    record Regional(String userId, String withdrawalRequestId, Instant confirmedAt, List<String> accountRequestIds) {}

    record Alert(
            String alertType,
            String target,
            Instant occurredAt,
            Instant validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, Object> params) {}

    void cancel(String owner, String id, Instant now) {
        UUID event = outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-03", 1, Canceled.class),
                        "withdrawal-canceled",
                        owner,
                        new Canceled(owner, id))
                .withOccurredAt(now));
        replays.capture(id, event);
    }

    void confirm(String owner, String id, Instant now) {
        UUID event = outbox.add(OutboxEvent.of(
                        new EventType<>("EV-ACC-04", 1, Confirmed.class),
                        "withdrawal-confirmed",
                        owner,
                        new Confirmed(owner, id, now))
                .withOccurredAt(now));
        replays.capture(id, event);
        var regions = jdbc.sql(
                        "SELECT tenant_id,account_request_ids FROM withdrawal_region_refs WHERE withdrawal_id=? ORDER BY tenant_id")
                .param(id)
                .query((r, n) -> Map.entry(
                        r.getString(1), List.of((String[]) r.getArray(2).getArray())))
                .list();
        for (var region : regions) {
            String tenant = region.getKey();
            var payload = new Regional(owner, id, now, region.getValue());
            UUID regional = outbox.add(OutboxEvent.of(
                            new EventType<>("EV-ACC-04", 1, Regional.class),
                            "withdrawal-confirmed-region-" + tenant,
                            owner,
                            payload)
                    .withTenant(new TenantId(tenant))
                    .withOccurredAt(now));
            replays.captureRegion(id, tenant, regional);
        }
    }

    void handoff(String id, Instant now) {
        var params = jdbc.sql("SELECT rental_lock,billing_lock FROM withdrawal_request WHERE withdrawal_id=?")
                .param(id)
                .query((r, n) -> Map.<String, Object>of(
                        "rentalLock", r.getString(1), "billingLock", r.getString(2), "checkCount", 10))
                .single();
        var alert = new Alert(
                "ACC_WITHDRAWAL_UNRESOLVED", "ROOT", now, now.plus(Duration.ofDays(1)), "URGENT", id, id, params);
        var event = outbox.add(
                OutboxEvent.of(new EventType<>("EV-COM-01", 1, Alert.class), "ops-alert-requested", id, alert)
                        .withOccurredAt(now));
        int rows = jdbc.sql("""
             UPDATE withdrawal_request SET manual_at=?,alert_event_id=?,check_count=10,next_check_at=NULL
             WHERE withdrawal_id=? AND status='PENDING' AND check_count=9 AND manual_at IS NULL
             """).params(Timestamp.from(now), event, id).update();
        if (rows != 1) throw new IllegalStateException("탈퇴 자동 확인 횟수 불일치");
        jdbc.sql("""
            INSERT INTO manual_check(manual_check_id,kind,withdrawal_id,opened_at) VALUES (?,'WITHDRAWAL_UNRESOLVED',?,?)
            """).params(numbers.next(), id, Timestamp.from(now)).update();
    }
}
