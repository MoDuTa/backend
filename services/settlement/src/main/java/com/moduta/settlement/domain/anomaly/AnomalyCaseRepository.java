package com.moduta.settlement.domain.anomaly;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 격리한 이상 건(ERD 3.6). 같은 대상의 같은 까닭은 한 건이다(D-SET-15). */
@Repository
@RequiredArgsConstructor
public class AnomalyCaseRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * 처음이면 받은 값을 남기고, 다시 받은 것이면 횟수만 올린다.
     *
     * @return 지금까지 받은 횟수. 처음이면 1
     */
    public int record(AnomalyCase anomaly, OffsetDateTime seenAt) {
        return jdbc.sql("""
                INSERT INTO anomaly_case AS a
                    (target_type, target_id, reason, payment_id, payment_item_id, tenant_id, settlement_month,
                     received, source, first_seen_at, last_seen_at)
                VALUES (:target, :targetId, :reason, :paymentId, :paymentItemId, :tenantId, :month,
                        CAST(:received AS jsonb), :source, :seenAt, :seenAt)
                ON CONFLICT (target_type, target_id, reason) DO UPDATE
                SET seen_count = a.seen_count + 1, last_seen_at = GREATEST(a.last_seen_at, EXCLUDED.last_seen_at)
                RETURNING seen_count
                """)
                .param("target", anomaly.target().name())
                .param("targetId", anomaly.targetId())
                .param("reason", anomaly.reason().name())
                .param("paymentId", anomaly.paymentId())
                .param("paymentItemId", anomaly.paymentItemId())
                .param("tenantId", anomaly.tenantId())
                .param("month", anomaly.settlementMonth())
                .param("received", json.writeValueAsString(anomaly.received()))
                .param("source", anomaly.source().name())
                .param("seenAt", seenAt)
                .query(Integer.class)
                .single();
    }
}
