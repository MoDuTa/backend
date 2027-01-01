package com.moduta.settlement.domain.anomaly;

import com.moduta.settlement.domain.RecordSource;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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

    /** 조건에 맞는 이상 건. 처음 격리한 시각의 최신순이다. */
    public List<SavedAnomaly> findPage(AnomalyFilter filter, @Nullable AnomalyPosition after, int limit) {
        AnomalyTarget target = filter.targetType();
        AnomalyReason reason = filter.reason();
        return jdbc.sql("""
                SELECT * FROM anomaly_case
                WHERE (CAST(:tenantId AS text) IS NULL OR tenant_id = :tenantId)
                  AND (CAST(:month AS date) IS NULL OR settlement_month = CAST(:month AS date))
                  AND (CAST(:target AS text) IS NULL OR target_type = :target)
                  AND (CAST(:reason AS text) IS NULL OR reason = :reason)
                  AND (CAST(:targetId AS text) IS NULL OR target_id = :targetId)
                  AND (CAST(:afterAt AS timestamptz) IS NULL
                       OR (first_seen_at, anomaly_id) < (CAST(:afterAt AS timestamptz), CAST(:afterId AS bigint)))
                ORDER BY first_seen_at DESC, anomaly_id DESC
                LIMIT :limit
                """)
                .param("tenantId", filter.tenantId())
                .param("month", filter.settlementMonth())
                .param("target", target == null ? null : target.name())
                .param("reason", reason == null ? null : reason.name())
                .param("targetId", filter.targetId())
                .param("afterAt", after == null ? null : after.firstSeenAt())
                .param("afterId", after == null ? null : after.anomalyId())
                .param("limit", limit)
                .query((rs, row) -> new SavedAnomaly(
                        rs.getLong("anomaly_id"),
                        AnomalyTarget.valueOf(rs.getString("target_type")),
                        rs.getString("target_id"),
                        AnomalyReason.valueOf(rs.getString("reason")),
                        rs.getString("payment_id"),
                        rs.getString("payment_item_id"),
                        rs.getString("tenant_id"),
                        rs.getObject("settlement_month", LocalDate.class),
                        json.readTree(rs.getString("received")),
                        RecordSource.valueOf(rs.getString("source")),
                        rs.getObject("first_seen_at", OffsetDateTime.class),
                        rs.getObject("last_seen_at", OffsetDateTime.class),
                        rs.getInt("seen_count")))
                .list();
    }
}
