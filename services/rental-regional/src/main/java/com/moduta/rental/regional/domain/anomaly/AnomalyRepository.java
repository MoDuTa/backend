package com.moduta.rental.regional.domain.anomaly;

import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 이상 건(ERD 3.22). */
@Repository
@RequiredArgsConstructor
public class AnomalyRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final BusinessNumbers numbers;

    /** 같은 키의 이상 건이 이미 있으면 넣지 않는다. */
    public void insertIfAbsent(Anomaly anomaly) {
        jdbc.sql("""
                INSERT INTO anomaly
                    (anomaly_id, anomaly_type, bike_no, station_id, related_id, dedupe_key, evidence, occurred_at)
                VALUES (:anomalyId, :type, :bikeNo, :stationId, :relatedId, :dedupeKey, CAST(:evidence AS jsonb),
                        :occurredAt)
                ON CONFLICT (dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING
                """)
                .param("anomalyId", numbers.next())
                .param("type", anomaly.type().name())
                .param("bikeNo", anomaly.bikeNo())
                .param("stationId", anomaly.stationId())
                .param("relatedId", anomaly.relatedId())
                .param("dedupeKey", anomaly.dedupeKey())
                .param("evidence", json.writeValueAsString(anomaly.evidence()))
                .param("occurredAt", anomaly.occurredAt())
                .update();
    }

    /** 그 키의 이상 건을 남긴 적이 있는지. 관리자가 닫은 것도 센다. */
    public boolean exists(String dedupeKey) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM anomaly WHERE dedupe_key = :dedupeKey)")
                .param("dedupeKey", dedupeKey)
                .query(Boolean.class)
                .single();
    }

    public Optional<AnomalyState> find(String anomalyId) {
        return jdbc.sql("SELECT anomaly_type, related_id, status FROM anomaly WHERE anomaly_id = :anomalyId")
                .param("anomalyId", anomalyId)
                .query((rs, row) -> new AnomalyState(
                        AnomalyType.valueOf(rs.getString("anomaly_type")),
                        rs.getString("related_id"),
                        rs.getString("status").equals("CLOSED")))
                .optional();
    }

    /**
     * 처리 전인 이상 건을 닫는다.
     *
     * @return 0이면 그사이 다른 관리자나 시스템이 닫았다
     */
    public int closeIfOpen(String anomalyId, String closedBy, @Nullable String memo, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE anomaly SET status = 'CLOSED', closed_by = :closedBy, closed_at = :now, close_memo = :memo
                WHERE anomaly_id = :anomalyId AND status = 'OPEN'
                """)
                .param("anomalyId", anomalyId)
                .param("closedBy", closedBy)
                .param("memo", memo)
                .param("now", now)
                .update();
    }
}
