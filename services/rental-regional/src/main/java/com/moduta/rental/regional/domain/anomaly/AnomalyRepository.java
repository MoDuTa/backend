package com.moduta.rental.regional.domain.anomaly;

import com.moduta.common.core.number.BusinessNumbers;
import lombok.RequiredArgsConstructor;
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
}
