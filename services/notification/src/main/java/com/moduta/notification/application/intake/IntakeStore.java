package com.moduta.notification.application.intake;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.notification.application.intake.ReceiveAlert.*;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-NTF-03 알림 저장 및 전송. 업무 중복은 각 대상의 부분 유일 색인으로 거르고 최초 수신 시각을 바꾸지 않는다. */
@Repository
@RequiredArgsConstructor
class IntakeStore {
    private final BusinessNumbers numbers;
    private final DatabaseTime time;
    private final JdbcClient jdbc;
    private final DeliveryStore deliveries;

    OffsetDateTime now() {
        return time.now().atOffset(java.time.ZoneOffset.UTC);
    }

    boolean withdrawn(String account) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4001))")
                .param(account)
                .query()
                .singleRow();
        return jdbc.sql("SELECT EXISTS(SELECT FROM account_block WHERE account_id=?)")
                .param(account)
                .query(Boolean.class)
                .single();
    }

    private @Nullable String insert(Request r, Target t) {
        String id = numbers.next();
        boolean aggregate = r.kind().equals("RPT_THEFT_HOLD_REALERT")
                && t.id().equals("CENTRAL_MASTER")
                && r.content().path("realertScope").asString().equals("TENANT_AND_CENTRAL");
        int written = jdbc.sql("""
            INSERT INTO send_request(request_id,source_service,kind,cause_id,tenant_id,target_type,target_id,
                    assignment_no,business_ref,occurred_at,requested_at,priority,expires_at,payload)
            SELECT ?,?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb)
            WHERE clock_timestamp() < ?
            ON CONFLICT DO NOTHING
            """)
                .params(id, r.source(), r.kind(), r.cause())
                .param(r.tenant())
                .param(t.type())
                .param(t.id())
                .param(t.sequence())
                .param(aggregate ? null : r.business())
                .params(
                        r.occurred(),
                        r.requested(),
                        r.priority(),
                        r.until(),
                        aggregate
                                ? "{\"realertScope\":\"TENANT_AND_CENTRAL\"}"
                                : r.content().toString(),
                        r.until())
                .update();
        return written == 1 ? id : null;
    }

    void ops(Request r) {
        String id = insert(r, new Target("OPS", "ROOT", null, true, true));
        if (id != null) {
            var at = now();
            if (at.isBefore(r.until())) deliveries.ops(id, r, at);
            else discard(id, r);
        }
    }

    private void discard(String id, Request r) {
        jdbc.sql("DELETE FROM send_request WHERE request_id=? AND tenant_id IS NOT DISTINCT FROM ?")
                .param(id)
                .param(r.tenant())
                .update();
    }

    void personal(Request r, PersonalAlert kind, Target target) {
        String id = insert(r, target);
        if (id == null) return;
        OffsetDateTime at = now();
        if (!at.isBefore(r.until())) {
            discard(id, r);
            return;
        }
        var body = AlertMessage.body(kind, new Fields(r.content()), target.id(), r.business());
        jdbc.sql("""
            INSERT INTO inbox_item(notification_id,request_id,tenant_id,title,body,received_at)
            VALUES (?,?,?,?,?,?)
            """)
                .params(numbers.next(), id)
                .param(r.tenant())
                .params(kind.title, body, at)
                .update();
        if (!target.additional()) return;
        if (target.type().equals("APP")) deliveries.push(id, r, target.id(), at);
        else
            deliveries.popups(
                    id,
                    r,
                    target,
                    at,
                    kind == PersonalAlert.STN_BEACON_INSPECTION_RECEIVED
                            ? r.occurred().plusMinutes(10)
                            : r.until());
    }
}
