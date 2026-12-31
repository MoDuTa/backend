package com.moduta.rental.regional.domain.anomaly;

import com.moduta.common.core.number.BusinessNumbers;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.TimeZone;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 이상 건(ERD 3.22). */
@Repository
@RequiredArgsConstructor
public class AnomalyRepository {

    private static final TimeZone KOREA = TimeZone.getTimeZone("Asia/Seoul");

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
                .param("evidence", json.writer().with(KOREA).writeValueAsString(anomaly.evidence()))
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

    /** 요금 반영이 끝난 대여의 요금 반영 지연을 시스템이 닫는다(D-RNT-85). */
    public void closeFeeDelay(String rentalId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE anomaly SET status = 'CLOSED', closed_by = 'SYSTEM', closed_at = :now
                WHERE anomaly_type = 'FEE_DELAY' AND status = 'OPEN' AND related_id = :rentalId
                """).param("rentalId", rentalId).param("now", now).update();
    }

    /** 반영을 기다리는 차수가 없는데 열려 있는 요금 반영 지연을 모두 닫는다. 다른 쪽이 닫는 중인 것은 기다리지 않는다. */
    public void closeSettledFeeDelays(OffsetDateTime now) {
        jdbc.sql("""
                UPDATE anomaly SET status = 'CLOSED', closed_by = 'SYSTEM', closed_at = :now
                WHERE anomaly_id IN (
                    SELECT a.anomaly_id FROM anomaly a
                    WHERE a.anomaly_type = 'FEE_DELAY' AND a.status = 'OPEN'
                      AND NOT EXISTS (SELECT 1 FROM rental_fee f
                                      WHERE f.rental_id = a.related_id AND f.billing_result IS NULL)
                    FOR UPDATE OF a SKIP LOCKED)
                """).param("now", now).update();
    }
}
